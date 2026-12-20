package com.pivotdailybias.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Calculations ported from the supplied Dec 20 Android specification.
 * ATR Trend Channel attribution: BigBeluga, CC BY-NC-SA 4.0.
 * VWAP Divergence attribution: Flux Charts, MPL 2.0.
 */
object MarketEngine {
 const val HOUR = 3_600_000L
 const val DAY = 24 * HOUR
 val ny: ZoneId = ZoneId.of("America/New_York")
 val utc: ZoneId = ZoneOffset.UTC
 data class Instrument(val symbol:String,val name:String,val short:String,val dp:Int,val gp:Int,val zone:ZoneId,val anchor:Int)
 val instruments=listOf(Instrument("GC=F","Gold (GC)","Gold",2,1,ny,18),Instrument("BTC-USD","Bitcoin","BTC",0,0,utc,0))
 data class PairSpec(val id:String,val ltf:String,val htf:String,val lowIv:String,val lowRange:String,val highIv:String,val highRange:String,val lowMs:Long,val highMs:Long)
 val pairs=listOf(
  PairSpec("1h","1H","D","60m","5d","1d","1y",HOUR,DAY),
  PairSpec("15m","15m","4H","15m","2d","60m","2mo",15*60_000L,4*HOUR),
  PairSpec("5m","5m","1H","5m","2d","60m","1mo",5*60_000L,HOUR)
 )
 fun key(s:Instrument,p:PairSpec)="${s.symbol}|${p.id}"
 data class Bar(val t:Long,val o:Double,val h:Double,val l:Double,val c:Double,val v:Double)
 data class Feed(val bars:List<Bar>,val live:Double?,val marketTime:Long)
 data class Trend(val dir:Int,val flip:Double?)
 data class Zone(val kind:String,val dir:Int,val lo:Double,val hi:Double,val at:Int,val rv:Double?=null)
 data class VwapPoint(val value:Double?,val slope:Int,val active:Boolean=false)
 data class Liquidity(val name:String,val level:Double,val side:Int,val state:String,val at:Long,val rank:Int)
 fun number(x:Double?):Any = if(x!=null&&x.isFinite())x else JSONObject.NULL
 private fun JSONObject.optPositive(key:String):Double? = optDouble(key,Double.NaN).takeIf{it>0&&it.isFinite()}
 private fun Double?.json():Any=number(this)
 private fun arr(items:List<JSONObject>):JSONArray=JSONArray().also{a->items.forEach{a.put(it)}}

 /** Exactly one HTTP request per URL. No hidden Yahoo fallback request or retry wave. */
 suspend fun fetch(symbol:String,interval:String,range:String):Feed = withContext(Dispatchers.IO){
  val s=URLEncoder.encode(symbol,"UTF-8")
  val connection=URL("https://query1.finance.yahoo.com/v8/finance/chart/$s?interval=$interval&range=$range").openConnection() as HttpURLConnection
  connection.connectTimeout=12_000;connection.readTimeout=12_000
  connection.setRequestProperty("Accept","application/json")
  connection.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
  try {
   val status=connection.responseCode
   val body=(if(status in 200..299)connection.inputStream else connection.errorStream)?.bufferedReader()?.use{it.readText()}?:""
   if(status!=200)error("Yahoo HTTP $status: ${body.take(70)}")
   val root=try{JSONObject(body)}catch(e:Exception){error("Invalid Yahoo JSON: ${body.take(70)}")}
   val first=root.optJSONObject("chart")?.optJSONArray("result")?.optJSONObject(0)
     ?:error("Yahoo result missing: ${body.take(70)}")
   val quote=first.optJSONObject("indicators")?.optJSONArray("quote")?.optJSONObject(0)
     ?:error("Yahoo quote missing: ${body.take(70)}")
   val times=first.optJSONArray("timestamp")?:error("Yahoo timestamps missing: ${body.take(70)}")
   val opens=quote.optJSONArray("open")?:error("Yahoo opens missing")
   val highs=quote.optJSONArray("high")?:error("Yahoo highs missing")
   val lows=quote.optJSONArray("low")?:error("Yahoo lows missing")
   val closes=quote.optJSONArray("close")?:error("Yahoo closes missing")
   val volumes=quote.optJSONArray("volume")
   val result=ArrayList<Bar>()
   for(i in 0 until times.length()){
    val o=opens.optDouble(i,Double.NaN); val h=highs.optDouble(i,Double.NaN)
    val l=lows.optDouble(i,Double.NaN);val c=closes.optDouble(i,Double.NaN)
    if(!(o>0&&h>0&&l>0&&c>0&&h>=l&&listOf(o,h,l,c).all{it.isFinite()}))continue
    val t=times.optLong(i,0)*1000L
    if(t>0) result.add(Bar(t,o,h,l,c,volumes?.optDouble(i,0.0)?.takeIf{it.isFinite()&&it>0}?:0.0))
   }
   if(result.isEmpty())error("Yahoo has no valid $symbol/$interval candles")
   val meta=first.optJSONObject("meta")
   Feed(result,meta?.optPositive("regularMarketPrice"),meta?.optLong("regularMarketTime",0)?.times(1000L)?.takeIf{it>0}?:result.last().t)
  } finally {connection.disconnect()}
 }

 fun confirmed(bars:List<Bar>,period:Long,now:Long):List<Bar> = bars.filter {it.t+period<=now}
 fun dayKey(t:Long,inst:Instrument):Long{
  val local=Instant.ofEpochMilli(t).atZone(inst.zone)
  val day=if(inst.anchor!=0&&local.hour>=inst.anchor)local.toLocalDate().plusDays(1) else local.toLocalDate()
  return day.toEpochDay()
 }
 fun newYorkCalendarDay(t:Long):LocalDate=Instant.ofEpochMilli(t).atZone(ny).toLocalDate()
 fun fourHours(bars:List<Bar>,inst:Instrument):List<Bar>{
  val groups=linkedMapOf<Long,MutableList<Bar>>()
  for(b in bars){
   val local=Instant.ofEpochMilli(b.t).atZone(inst.zone)
   val offset=((local.hour-inst.anchor+24)%24)%4
   val start=b.t-offset*HOUR
   groups.getOrPut(start){mutableListOf()}.add(b)
  }
  return groups.map{(t,b)->Bar(t,b.first().o,b.maxOf{it.h},b.minOf{it.l},b.last().c,b.sumOf{it.v})}
 }
 fun heikin(bars:List<Bar>):List<Bar>{
  val out=ArrayList<Bar>(bars.size)
  for(b in bars){
   val c=(b.o+b.h+b.l+b.c)/4.0
   val o=out.lastOrNull()?.let{(it.o+it.c)/2.0}?:((b.o+b.c)/2)
   out.add(Bar(b.t,o,max(b.h,max(o,c)),min(b.l,min(o,c)),c,b.v))
  }
  return out
 }
 fun atr(bars:List<Bar>,n:Int):List<Double?>{
  var sum=0.0;var last:Double?=null
  return bars.mapIndexed {i,b->
   val prev=bars.getOrNull(i-1)?.c
   val tr=if(prev==null)b.h-b.l else max(b.h-b.l,max(abs(b.h-prev),abs(b.l-prev)))
   if(i<n){sum+=tr;if(i==n-1)last=sum/n}
   else last=last?.let{(it*(n-1)+tr)/n}
   last
  }
 }
 fun channel(bars:List<Bar>):Trend{
  if(bars.size<101)return Trend(0,null)
  val a=atr(bars,100);var upper:Double?=null;var lower:Double?=null;var direction=0
  for((i,b) in bars.withIndex()){
   val x=a[i]?:continue
   val mid=(b.h+b.l)/2.0;val w=2.5*x
   if(i==100){upper=mid+w;lower=mid-w}
   // The channel can flip only on a confirmed CLOSE outside a frozen band.
   if(upper!=null&&b.c>upper){direction=1;upper=mid+w;lower=mid-w}
   else if(lower!=null&&b.c<lower){direction=-1;upper=mid+w;lower=mid-w}
  }
  return Trend(direction,if(direction>0)lower else if(direction<0)upper else null)
 }
 fun pivots(c:Bar):LinkedHashMap<String,Double>{
  val p=(c.h+c.l+c.c)/3;val r=c.h-c.l
  return linkedMapOf("R3" to c.h+2*(p-c.l),"R2" to p+r,"R1" to 2*p-c.l,"P" to p,"S1" to 2*p-c.h,"S2" to p-r,"S3" to c.l-2*(c.h-p))
 }
 fun bias(price:Double,p:Double,range:Double,dir:Int):String = when {
  price>p+range*0.08&&dir>=0->"Buys"
  price<p-range*0.08&&dir<=0->"Sells"
  else->"No edge"
 }
 fun zones(bars:List<Bar>,minGap:Double):List<Zone>{
  val bs=bars.takeLast(48);val out=ArrayList<Zone>()
  val vols=bs.map{it.v}.filter{it>0}.sorted()
  val med=if(vols.isEmpty())null else if(vols.size%2==0)(vols[vols.size/2-1]+vols[vols.size/2])/2 else vols[vols.size/2]
  fun survived(i:Int,d:Int,low:Double,high:Double)= (i+1 until bs.size).none{j->if(d>0)bs[j].c<low else bs[j].c>high}
  for(i in 1 until bs.size){
   val p=bs[i-1];val b=bs[i]
   if(b.l<p.l&&b.c>p.l)out.add(Zone("C2",1,b.l,p.l,i))
   if(b.h>p.h&&b.c<p.h)out.add(Zone("C2",-1,p.h,b.h,i))
  }
  for(i in 2 until bs.size){
   val a=bs[i-2];val m=bs[i-1];val b=bs[i]
   if(m.l<a.l&&m.h<=a.h&&m.c>a.l&&b.c>a.h)out.add(Zone("CISD",1,a.h,a.h,i))
   if(m.h>a.h&&m.l>=a.l&&m.c<a.h&&b.c<a.l)out.add(Zone("CISD",-1,a.l,a.l,i))
   for(d in listOf(1,-1)){
    val lo=if(d>0)a.h else b.h;val hi=if(d>0)b.l else a.l
    if(hi-lo<minGap||!survived(i,d,lo,hi))continue
    out.add(Zone("FVG",d,lo,hi,i))
    val j=(i-2 downTo max(0,i-4)).firstOrNull{k->if(d>0)bs[k].c<bs[k].o else bs[k].c>bs[k].o}
    if(j!=null&&survived(i,d,bs[j].l,bs[j].h)){
     val mean=(j..i).sumOf{bs[it].v}/(i-j+1)
     val rv=med?.takeIf{it>0}?.let{round(mean/it*10)/10}
     out.add(Zone("OB",d,bs[j].l,bs[j].h,i,rv))
    }
   }
  }
  val counts=mutableMapOf<String,Int>()
  return out.sortedByDescending{it.at}.filter{z->val c=counts.getOrDefault(z.kind,0);counts[z.kind]=c+1;c<8}
 }
 fun firstFvg(bs:List<Bar>,gap:Double):JSONObject?{
  if(bs.size<3)return null
  val today=newYorkCalendarDay(bs.last().t)
  val start=bs.indexOfFirst{newYorkCalendarDay(it.t)==today}
  if(start<0)return null
  for(i in max(2,start+2) until bs.size){
   for(d in listOf(1,-1)){
    val a=bs[i-2];val c=bs[i]
    val lo=if(d>0)a.h else c.h;val hi=if(d>0)c.l else a.l
    if(hi-lo<gap)continue
    val inverted=(i+1 until bs.size).any{j->if(d>0)bs[j].c<lo else bs[j].c>hi}
    return JSONObject().put("dir",d).put("inverted",inverted).put("effectiveDir",if(inverted)-d else d).put("lo",lo).put("hi",hi).put("at",c.t)
   }
  }
  return null
 }
 private fun session(t:Long):Int{
  val x=Instant.ofEpochMilli(t).atZone(ny)
  val m=x.hour*60+x.minute
  return when{m>=1140||m<180->0;m<570->1;m<960->2;else->-1}
 }
 private fun sessionKey(t:Long):String?{
  val s=session(t)
  if(s<0)return null
  val local=Instant.ofEpochMilli(t).atZone(ny)
  val date=if(s==0&&local.hour<3)local.toLocalDate().minusDays(1) else local.toLocalDate()
  return "$s|$date"
 }
 private data class VW(val values:List<Double?>,val keys:List<String?>)
 private fun vwap(bs:List<Bar>,key:(Bar)->String?):VW{
  val a=ArrayList<Double?>();val k=ArrayList<String?>();var prev:String?=null;var sv=0.0;var sp=0.0
  for(b in bs){
   val label=key(b)
   if(label!=prev){sv=0.0;sp=0.0;prev=label}
   k.add(label)
   if(label==null){a.add(null);continue}
   val v=b.v.coerceAtLeast(0.0)
   sv+=v;sp+=((b.h+b.l+b.c)/3.0)*v
   a.add(if(sv>0)sp/sv else null)
  }
  return VW(a,k)
 }
 private fun slope(w:VW,at:Int,ltfAtr:List<Double?>):Int{
  val current=w.values.getOrNull(at)?:return 0
  val old=w.values.getOrNull(at-5)?:return 0
  if(w.keys.getOrNull(at)!=w.keys.getOrNull(at-5))return 0
  val threshold=(ltfAtr.getOrNull(at)?:return 0)*0.05
  return when{current-old>threshold->1;old-current>threshold->-1;else->0}
 }
 private fun vwapDivergence(bs:List<Bar>,day:VW,atr:List<Double?>):Int{
  var bullish=-100;var bearish=-100;var last=0
  for(i in 21 until bs.size){
   val a=atr[i]?:continue
   if(a<=0)continue
   if((i-5 until i).any{j->abs(bs[j+1].o-bs[j].c)>a})continue
   val cur=day.values[i]?:continue;val previous=day.values[i-5]?:continue
   if(day.keys[i]!=day.keys[i-5])continue
   val longRange=bs.subList(i-19,i+1).maxOf{it.h}-bs.subList(i-19,i+1).minOf{it.l}
   val cool=if(longRange>2*a)10 else 15
   val up=bs[i].c>bs[i-5].c&&cur<previous&&bs[i].h-bs[i-5].l>3*a
   val down=bs[i].c<bs[i-5].c&&cur>previous&&bs[i-5].h-bs[i].l>3*a
   if(up&&i-bullish>=cool){bullish=i;last=1}
   if(down&&i-bearish>=cool){bearish=i;last=-1}
  }
  val whenFired=if(last>0)bullish else bearish
  return if(bs.lastIndex-whenFired<=12)last else 0
 }
 private fun vwaps(bs:List<Bar>,inst:Instrument,now:Long):JSONObject{
  val ltfAtr=atr(bs,14)
  val day=vwap(bs){dayKey(it.t,inst).toString()}
  val sessions=(0..2).map {s->
   val w=vwap(bs){b->sessionKey(b.t)?.takeIf{it.startsWith("$s|")}}
   val i=bs.indexOfLast{session(it.t)==s&&w.values[bs.indexOf(it)]!=null}
   // Find latest non-null value in the session without using an index lookup for duplicate bars.
   val j=w.values.indices.lastOrNull{w.values[it]!=null}
   if(j==null)JSONObject().put("name",listOf("Asia","LDN","NY")[s]).put("value",JSONObject.NULL).put("slope",0).put("live",false)
   else JSONObject().put("name",listOf("Asia","LDN","NY")[s]).put("value",number(w.values[j])).put("slope",slope(w,j,ltfAtr)).put("live",session(now)==s&&sessionKey(now)==w.keys[j])
  }
  return JSONObject().put("day",number(day.values.lastOrNull())).put("daySlope",slope(day,bs.lastIndex,ltfAtr))
   .put("sessions",arr(sessions)).put("divergence",vwapDivergence(bs,day,ltfAtr))
 }
 private fun liquidities(htf:List<Bar>,ltf:List<Bar>,inst:Instrument,now:Long,price:Double,atr:Double):JSONArray{
  val today=dayKey(now,inst)
  val dayBuckets=htf.groupBy{dayKey(it.t,inst)}.toSortedMap()
  val previous=dayBuckets.entries.lastOrNull{it.key<today}
  val week=(today-4).floorDiv(7)
  val weeks=dayBuckets.entries.groupBy{(it.key-4).floorDiv(7)}
  val prevWeek=weeks.entries.filter{it.key<week}.maxByOrNull{it.key}
  val candidates=ArrayList<Triple<String,Double,Int>>()
  if(previous!=null){candidates.add(Triple("PDH",previous.value.maxOf{it.h},1));candidates.add(Triple("PDL",previous.value.minOf{it.l},-1))}
  if(prevWeek!=null){val all=prevWeek.value.flatMap{it.value};candidates.add(Triple("PWH",all.maxOf{it.h},1));candidates.add(Triple("PWL",all.minOf{it.l},-1))}
  fun state(t:Triple<String,Double,Int>):Liquidity{
   val (name,level,side)=t
   val first=ltf.firstOrNull{dayKey(it.t,inst)==today&&(if(side>0)it.h>level else it.l<level)}
   val outside=if(side>0)price>level else price<level
   val s=when{first!=null&&!outside->"swept";first==null&&outside->"testing";first!=null->"taken";else->"resting"}
   val rank=when(s){"swept"->4;"testing"->3;"taken"->2;else->if(abs(price-level)<=0.5*atr)1 else 0}
   return Liquidity(name,level,side,s,first?.t?:0,rank)
  }
  val picked=candidates.map(::state).filter{it.rank>0}.groupBy{it.side}.values.map{items->items.sortedWith(compareByDescending<Liquidity>{it.rank}.thenBy{if(it.name.startsWith("PD"))0 else 1}).first()}
  return arr(picked.sortedByDescending{it.side}.map{l->JSONObject().put("name",l.name).put("level",l.level).put("side",l.side).put("state",l.state).put("at",l.at).put("rank",l.rank)})
 }
 private fun tags(level:Double,zones:List<Zone>,vwap:JSONObject,price:Double,near:Double):JSONArray{
  val selected=ArrayList<JSONObject>()
  val dw=vwap.optDouble("day",Double.NaN)
  if(dw.isFinite()&&abs(dw-level)<=near)selected.add(JSONObject().put("name","VWAP").put("dir",0))
  for(kind in listOf("C2","CISD","OB","FVG")){
   val touching=zones.filter{it.kind==kind&&level>=it.lo-near&&level<=it.hi+near}
   val hit=if(kind=="OB")touching.maxByOrNull{it.rv?:0.0}else touching.maxByOrNull{it.at}
   if(hit!=null)selected.add(JSONObject().put("name",kind).put("dir",hit.dir).put("rv",number(hit.rv)).put("heavy",kind=="OB"&&(hit.rv?:0.0)>=1.5))
  }
  return arr(selected)
 }
 /** Caller has already fetched exactly two chart responses. No network here. */
 fun snapshot(inst:Instrument,pair:PairSpec,high:Feed,low:Feed,now:Long):JSONObject{
  val highBars=if(pair.id=="15m")fourHours(high.bars,inst) else high.bars
  // Daily Yahoo candles carry a trading-date timestamp, not a necessarily accurate
  // interval-open UTC timestamp. Use the instrument's anchored day for daily completion.
  val ht=if(pair.id=="1h")highBars.filter{dayKey(it.t,inst)<dayKey(now,inst)}
         else confirmed(highBars,pair.highMs,now)
  require(ht.size>=101){"Need 101 confirmed HTF candles; got ${ht.size}"}
  val lt=confirmed(low.bars,pair.lowMs,now)
  require(lt.size>=20){"Need 20 confirmed LTF candles; got ${lt.size}"}
  val price=low.live?:high.live?:low.bars.lastOrNull()?.c?:highBars.last().c
  val a14=atr(ht,14).last()?:error("ATR unavailable")
  val trend=channel(ht)
  val structures=zones(lt,0.02*a14)
  val first=firstFvg(lt,0.02*a14)
  val ci=structures.firstOrNull{it.kind=="CISD"}
  val vw=vwaps(lt,inst,now)
  val liquidity=liquidities(ht,lt,inst,now,price,a14)
  fun build(prior:Bar,ha:Boolean):JSONObject{
   val ps=pivots(prior)
   val direction=if(ha)0 else trend.dir
   val verdict=bias(price,ps.getValue("P"),prior.h-prior.l,direction)
   val pivotLevels=ps.map{(name,value)->JSONObject().put("name",name).put("value",value).put("distance",price-value).put("tags",tags(value,structures,vw,price,0.15*a14))}
   val stop=if(trend.dir==0)null else price-trend.dir*1.5*a14
   fun target(n:Int)=if(trend.dir==0)null else price+trend.dir*n*a14
   val plan=JSONObject().put("direction",trend.dir).put("entry",price).put("atr",a14).put("flip",number(trend.flip))
     .put("sl",number(stop)).put("tp1",number(target(1))).put("tp2",number(target(2))).put("tp3",number(target(3)))
   val staleAge=(now-high.marketTime).coerceAtLeast(0L)
   return JSONObject().put("symbol",inst.symbol).put("pair",pair.id).put("ltf",pair.ltf).put("htf",pair.htf)
    .put("price",price).put("priceTime",max(low.marketTime,high.marketTime)).put("stale",staleAge>30*60_000L)
    .put("verdict",verdict).put("trend",trend.dir).put("ha",ha).put("levels",arr(pivotLevels))
    .put("prior",JSONObject().put("o",prior.o).put("h",prior.h).put("l",prior.l).put("c",prior.c))
    .put("atr",a14).put("plan",plan).put("vwap",vw).put("liquidity",liquidity)
    .put("firstFvg",first?:JSONObject.NULL).put("cisd",ci?.let{JSONObject().put("dir",it.dir).put("price",it.lo)}?:JSONObject.NULL)
    .put("fvgCount",structures.count{it.kind=="FVG"}).put("marketTime",max(high.marketTime,low.marketTime))
  }
  val normal=build(ht.last(),false)
  val ha=build(heikin(ht).last(),true)
  return JSONObject().put("normal",normal).put("ha",ha).put("loadedAt",now).put("marketTime",max(high.marketTime,low.marketTime))
 }
 suspend fun fetchBundle(inst:Instrument,pair:PairSpec,now:Long=System.currentTimeMillis()):JSONObject=coroutineScope{
  val h=async { fetch(inst.symbol,pair.highIv,pair.highRange) }
  val l=async { fetch(inst.symbol,pair.lowIv,pair.lowRange) }
  snapshot(inst,pair,h.await(),l.await(),now)
 }
}
