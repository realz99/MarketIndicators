package com.pivotdailybias.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Yahoo chart API, no credentials; confirmed candles only. Not an official service. */
object YahooEngine {
 private const val HOUR=3600000L
 private val NY=ZoneId.of("America/New_York")
 private val UTC=ZoneOffset.UTC
 private val instruments=arrayOf("GC=F","BTC-USD")
 private val pairs=arrayOf("1H/D","15m/4H","5m/1H")
 private data class Bar(val t:Long,val o:Double,val h:Double,val l:Double,val c:Double,val v:Double)
 private data class Feed(val bars:List<Bar>,val price:Double,val time:Long)
 private data class Zone(val kind:String,val dir:Int,val lo:Double,val hi:Double,val i:Int,val rv:Double?=null)
 private fun n(x:Double?):Any=if(x!=null && x.isFinite())round(x*100)/100 else JSONObject.NULL
 private fun date(ms:Long,zone:ZoneId)=Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
 private fun hour(ms:Long,zone:ZoneId)=Instant.ofEpochMilli(ms).atZone(zone).hour
 private fun minute(ms:Long,zone:ZoneId)=Instant.ofEpochMilli(ms).atZone(zone).minute
 private fun session(ms:Long):Int {
  val m=hour(ms,NY)*60+minute(ms,NY)
  return when { m>=1140 || m<180 -> 0; m<570 -> 1; m<960 -> 2; else -> -1 }
 }
 private fun get(symbol:String,interval:String,range:String):Feed {
  val sym=URLEncoder.encode(symbol,"UTF-8")
  var issue="Yahoo chart unavailable"
  for(domain in arrayOf("query1.finance.yahoo.com","query2.finance.yahoo.com")){
   val url=URL("https://"+domain+"/v8/finance/chart/"+sym+"?interval="+interval+"&range="+range)
   val conn=url.openConnection() as HttpURLConnection
   conn.connectTimeout=9500;conn.readTimeout=9500
   conn.setRequestProperty("Accept","application/json")
   conn.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36")
   try {
    val status=conn.responseCode
    if(status!=200){issue="Yahoo "+symbol+" "+interval+" HTTP "+status;continue}
    val chart=JSONObject(conn.inputStream.bufferedReader().use{it.readText()}).getJSONObject("chart")
    val r=chart.optJSONArray("result")?.optJSONObject(0) ?: error(chart.optJSONObject("error")?.optString("description")?:"Missing Yahoo chart")
    val q=r.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
    val ts=r.getJSONArray("timestamp")
    val os=q.getJSONArray("open");val hs=q.getJSONArray("high");val ls=q.getJSONArray("low");val cs=q.getJSONArray("close");val vs=q.optJSONArray("volume")
    val list=ArrayList<Bar>()
    for(i in 0 until ts.length()){
     if(os.isNull(i)||hs.isNull(i)||ls.isNull(i)||cs.isNull(i))continue
     val o=os.optDouble(i);val h=hs.optDouble(i);val l=ls.optDouble(i);val c=cs.optDouble(i)
     if(o>0 && h>=l && l>0 && c>0)list.add(Bar(ts.getLong(i)*1000,o,h,l,c,if(vs!=null && !vs.isNull(i))vs.optDouble(i) else 0.0))
    }
    if(list.isEmpty())error("No valid "+symbol+" candles")
    val meta=r.optJSONObject("meta");val quote=meta?.optDouble("regularMarketPrice",Double.NaN)?:Double.NaN
    return Feed(list,if(quote.isFinite()&&quote>0)quote else list.last().c,(meta?.optLong("regularMarketTime",0)?:0)*1000)
   }catch(e:Exception){issue=e.message?:"Invalid Yahoo data"}finally{conn.disconnect()}
  }
  error(issue)
 }
 private fun atr(bs:List<Bar>,length:Int):List<Double?>{
  val out=ArrayList<Double?>();var sum=0.0;var a:Double?=null
  for((i,x) in bs.withIndex()){
   val tr=if(i==0)x.h-x.l else max(x.h-x.l,max(abs(x.h-bs[i-1].c),abs(x.l-bs[i-1].c)))
   if(i<length){sum+=tr;if(i==length-1)a=sum/length}
   else if(a!=null)a=(a!!*(length-1)+tr)/length
   out.add(a)
  }
  return out
 }
 private fun channel(bs:List<Bar>):Pair<Int,Double?>{
  val series=atr(bs,100);var upper:Double?=null;var lower:Double?=null;var trend=-1
  for((i,b) in bs.withIndex()){
   val middle=(b.h+b.l)/2;val width=(series[i]?:0.0)*2.5
   if(i==100){upper=middle+width;lower=middle-width}
   if(upper!=null && b.c>upper!!){trend=1;upper=middle+width;lower=middle-width}
   if(lower!=null && b.c<lower!!){trend=-1;upper=middle+width;lower=middle-width}
  }
  return if(upper==null)0 to null else trend to (if(trend>0)lower else upper)
 }
 private fun ha(bs:List<Bar>):List<Bar>{
  val out=ArrayList<Bar>()
  for(x in bs){
   val c=(x.o+x.h+x.l+x.c)/4.0
   val o=if(out.isEmpty())(x.o+x.c)/2.0 else (out.last().o+out.last().c)/2.0
   out.add(Bar(x.t,o,max(x.h,max(o,c)),min(x.l,min(o,c)),c,x.v))
  }
  return out
 }
 private fun fourHours(bs:List<Bar>,gold:Boolean):List<Bar>{
  val out=ArrayList<Bar>();val zone=if(gold)NY else UTC;val anchor=if(gold)18 else 0
  for(b in bs){
   val start=b.t-((hour(b.t,zone)-anchor+24)%4)*HOUR
   val prev=out.lastOrNull()
   if(prev!=null && prev.t==start)out[out.lastIndex]=prev.copy(h=max(prev.h,b.h),l=min(prev.l,b.l),c=b.c,v=prev.v+b.v)
   else out.add(b.copy(t=start))
  }
  return out
 }
 private fun zones(bs:List<Bar>,minGap:Double):List<Zone>{
  val z=ArrayList<Zone>()
  val v=bs.map{it.v}.filter{it>0}.sorted()
  val median=if(v.isEmpty())0.0 else v[v.size/2]
  fun held(i:Int,rule:(Bar)->Boolean)=!(i+1 until bs.size).any{rule(bs[it])}
  for(i in 1 until bs.size){
   val p=bs[i-1];val c=bs[i]
   if(c.l<p.l&&c.c>p.l)z.add(Zone("C2",1,c.l,p.l,i))
   if(c.h>p.h&&c.c<p.h)z.add(Zone("C2",-1,p.h,c.h,i))
  }
  for(i in 2 until bs.size){
   val a=bs[i-2];val m=bs[i-1];val c=bs[i]
   if(m.l<a.l&&m.h<=a.h&&m.c>a.l&&c.c>a.h)z.add(Zone("CISD",1,a.h,a.h,i))
   if(m.h>a.h&&m.l>=a.l&&m.c<a.h&&c.c<a.l)z.add(Zone("CISD",-1,a.l,a.l,i))
   for(d in listOf(1,-1)){
    val lo=if(d>0)a.h else c.h;val hi=if(d>0)c.l else a.l
    if(hi-lo<minGap || !held(i){if(d>0)it.c<lo else it.c>hi})continue
    z.add(Zone("FVG",d,lo,hi,i))
    val j=(i-2 downTo max(0,i-4)).firstOrNull{if(d>0)bs[it].c<bs[it].o else bs[it].c>bs[it].o}
    if(j!=null && held(i){if(d>0)it.c<bs[j].l else it.c>bs[j].h}){
     val rv=if(median>0)round(((j..i).sumOf{bs[it].v}/(i-j+1))/median*10)/10 else null
     z.add(Zone("OB",d,bs[j].l,bs[j].h,i,rv))
    }
   }
  }
  val counts=mutableMapOf<String,Int>()
  return z.sortedByDescending{it.i}.filter{val next=(counts[it.kind]?:0)+1;counts[it.kind]=next;next<=8}
 }
 private fun firstFvg(bs:List<Bar>,gap:Double):JSONObject?{
  if(bs.size<3)return null
  val today=date(bs.last().t,NY)
  var s=bs.lastIndex
  while(s>0 && date(bs[s-1].t,NY)==today)s--
  for(i in max(2,s+1) until bs.size)for(d in listOf(1,-1)){
   val a=bs[i-2];val c=bs[i];val lo=if(d>0)a.h else c.h;val hi=if(d>0)c.l else a.l
   if(hi-lo>=gap){
    val inverted=(i+1 until bs.size).any{if(d>0)bs[it].c<lo else bs[it].c>hi}
    return JSONObject().put("direction",if(inverted)-d else d).put("inverted",inverted).put("lo",n(lo)).put("hi",n(hi))
   }
  }
  return null
 }
 private fun vwap(bs:List<Bar>,key:(Bar)->String?):List<Double?>{
  val out=ArrayList<Double?>();var prior:String?=null;var sumPV=0.0;var sumV=0.0
  for(b in bs){
   val k=key(b)
   if(k!=prior){prior=k;sumPV=0.0;sumV=0.0}
   if(k==null){out.add(null);continue}
   sumPV+=(b.h+b.l+b.c)/3.0*b.v;sumV+=b.v;out.add(if(sumV>0)sumPV/sumV else null)
  }
  return out
 }
 private fun vwaps(bs:List<Bar>,gold:Boolean,now:Long):JSONObject{
  val anchor=if(gold)18 else 0;val zone=if(gold)NY else UTC
  val daily=vwap(bs){date(it.t+(24-anchor)%24*HOUR,zone)}
  val sessionValues=vwap(bs){val s=session(it.t);if(s<0)null else s.toString()+":"+date(it.t+5*HOUR,NY)}
  val a=atr(bs,14)
  fun slope(series:List<Double?>,i:Int):Int{
   val x=series.getOrNull(i);val y=series.getOrNull(i-5)
   if(x==null||y==null)return 0
   val e=(a.getOrNull(i)?:0.0)*0.05
   return if(x-y>e)1 else if(y-x>e)-1 else 0
  }
  val entries=JSONArray()
  for(s in 0..2){
   val idx=bs.indexOfLast{session(it.t)==s}
   if(idx<0 || sessionValues[idx]==null)entries.put(JSONObject.NULL)
   else entries.put(JSONObject().put("value",n(sessionValues[idx])).put("slope",slope(sessionValues,idx)).put("live",idx==bs.lastIndex&&session(now)==s))
  }
  return JSONObject().put("day",n(daily.lastOrNull())).put("slope",slope(daily,bs.lastIndex)).put("sessions",entries).put("divergence",0)
 }
 private fun snapshot(symbol:String,pair:String,high:Feed,low:Feed,now:Long):JSONObject{
  val gold=symbol=="GC=F"
  val hDuration=when(pair){"1H/D"->24*HOUR;"15m/4H"->4*HOUR;else->HOUR}
  val hi=if(pair=="15m/4H")fourHours(high.bars,gold) else high.bars
  val history=if(pair=="1H/D")hi.filter{date(it.t,UTC)!=date(now,UTC)}else hi.filter{it.t+hDuration<=now}
  require(history.size>100){"Not enough confirmed HTF history"}
  val lowDuration=when(pair){"1H/D"->HOUR;"15m/4H"->15*60000L;else->5*60000L}
  val ltf=low.bars.filter{it.t+lowDuration<=now}
  require(ltf.size>=20){"Not enough confirmed lower timeframe candles"}
  val prev=history.last()
  val prevHa=ha(history).last()
  val atr14=atr(history,14).last()?:0.0
  val channel=channel(history)
  val zz=zones(ltf.takeLast(48),atr14*0.02)
  val ff=firstFvg(ltf,atr14*0.02)
  val ci=zz.firstOrNull{it.kind=="CISD"}
  val vw=vwaps(ltf,gold,now)
  val price=high.price
  fun build(p:Bar,isHa:Boolean):JSONObject{
   val P=(p.h+p.l+p.c)/3.0;val r=p.h-p.l;val band=r*0.08
   val haTrend=if(!isHa)0 else if(p.c>p.o)1 else if(p.c<p.o)-1 else 0
   val bias=if(price>P+band&&haTrend>=0)"Buys"else if(price<P-band&&haTrend<=0)"Sells"else "No edge"
   val points=listOf("R3" to p.h+2*(P-p.l),"R2" to P+r,"R1" to 2*P-p.l,"Pivot" to P,"S1" to 2*P-p.h,"S2" to P-r,"S3" to p.l-2*(p.h-P))
   val levels=JSONArray()
   for((name,v) in points){
    val tags=JSONArray()
    for(z in zz.filter{v>=it.lo-atr14*0.15 && v<=it.hi+atr14*0.15}.take(3))
     tags.put(JSONObject().put("name",z.kind).put("direction",z.dir).put("relativeVolume",n(z.rv)))
    levels.put(JSONObject().put("name",name).put("value",n(v)).put("tags",tags))
   }
   val dir=channel.first
   val plan=JSONObject().put("sl",if(dir!=0) n(price-dir*1.5*atr14) else JSONObject.NULL)
    .put("tp1",if(dir!=0)n(price+dir*atr14)else JSONObject.NULL)
    .put("tp2",if(dir!=0)n(price+dir*2*atr14)else JSONObject.NULL)
    .put("tp3",if(dir!=0)n(price+dir*3*atr14)else JSONObject.NULL)
   return JSONObject().put("bias",bias).put("price",n(price)).put("trend",dir).put("higherTimeframe",pair.substringAfter("/"))
    .put("atr",n(atr14)).put("flip",n(channel.second)).put("plan",plan).put("levels",levels).put("vwap",vw)
    .put("firstFvg",ff?:JSONObject.NULL).put("cisd",if(ci!=null)JSONObject().put("direction",ci.dir).put("value",n(ci.lo)) else JSONObject.NULL)
    .put("asOf",high.time).put("provider","Yahoo "+symbol).put("dataOutdated",false)
  }
  return JSONObject().put("normal",build(prev,false)).put("ha",build(prevHa,true)).put("dataOutdated",false)
 }
 fun loadBundle(old:JSONObject?=null):JSONObject{
  val now=System.currentTimeMillis();val data=JSONObject();val errors=JSONObject()
  val pool=Executors.newFixedThreadPool(6)
  val futures=mutableMapOf<String,java.util.concurrent.Future<Feed>>()
  for(s in instruments)for(p in pairs){
   val hIv=if(p=="1H/D")"1d" else "60m";val hRange=if(p=="1H/D")"2y" else "3mo"
   val lIv=when(p){"1H/D"->"60m";"15m/4H"->"15m";else->"5m"}
   for((iv,r) in listOf(hIv to hRange,lIv to "5d")){
    val key=s+"|"+iv+"|"+r
    if(!futures.containsKey(key))futures[key]=pool.submit<Feed>{get(s,iv,r)}
   }
  }
  try {
   for(s in instruments){
    val ob=JSONObject()
    for(p in pairs){
     try {
      val hIv=if(p=="1H/D")"1d" else "60m";val hRange=if(p=="1H/D")"2y" else "3mo"
      val lIv=when(p){"1H/D"->"60m";"15m/4H"->"15m";else->"5m"}
      val h=futures.getValue(s+"|"+hIv+"|"+hRange).get(30,TimeUnit.SECONDS)
      val l=futures.getValue(s+"|"+lIv+"|5d").get(30,TimeUnit.SECONDS)
      ob.put(p,snapshot(s,p,h,l,now))
     }catch(e:Exception){
      errors.put(s+"|"+p,(e.cause?.message?:e.message?:"Yahoo unavailable").take(120))
      val saved=old?.optJSONObject("data")?.optJSONObject(s)?.optJSONObject(p)
      if(saved!=null)ob.put(p,JSONObject(saved.toString()).put("dataOutdated",true))
     }
    }
    data.put(s,ob)
   }
  }finally{pool.shutdownNow()}
  return JSONObject().put("data",data).put("errors",errors).put("asOf",now)
 }
}
