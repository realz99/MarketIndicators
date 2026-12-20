package com.pivotdailybias.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.LocalContext
import androidx.glance.background
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.WorkManager
import org.json.JSONObject
import org.json.JSONArray
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private val ground=Color(0xFF0B0D11)
private val well=Color(0xFF1C2029)
private val ink=Color(0xFFF2F4F8)
private val grey=Color(0xFFB0B4BF)
private val up=Color(0xFF3FD17F)
private val down=Color(0xFFFF6B7A)
private val gold=Color(0xFFD4AF37)
private fun arrow(d:Int):String=when{d>0->"▲";d<0->"▼";else->"—"}
private fun tone(d:Int):Color=if(d>0)up else if(d<0)down else grey
private fun fmt(n:Double,dp:Int):String=if(n.isFinite())String.format(Locale.US,"%,.${dp}f",n)else "—"
private fun signed(n:Double,dp:Int):String=if(n.isFinite())String.format(Locale.US,"%+,.${dp}f",n)else "—"
private fun JSONObject.obj(name:String)=optJSONObject(name)
private fun JSONObject.num(name:String)=optDouble(name,Double.NaN)
private fun lineOf(snapshot:JSONObject):String{
 val p=snapshot.optJSONArray("levels")?:return "No pivots"
 val price=snapshot.num("price")
 val nearest=(0 until p.length()).mapNotNull{p.optJSONObject(it)}.minByOrNull{abs(price-it.num("value"))}?:return "No pivots"
 return snapshot.optString("htf")+"  "+nearest.optString("name")+"  "+signed(price-nearest.num("value"),1)
}
private fun age(s:JSONObject):Long=(System.currentTimeMillis()-s.optLong("marketTime",0L)).coerceAtLeast(0L)
private fun isOld(s:JSONObject):Boolean=age(s)>=30*60_000L
private fun textStyle(size:Int=12,color:Color=ink,bold:Boolean=false)=TextStyle(fontSize=size.sp,color=ColorProvider(color),fontWeight=if(bold)FontWeight.Bold else FontWeight.Normal)

class PivotWidgetReceiver:GlanceAppWidgetReceiver(){
 override val glanceAppWidget:GlanceAppWidget=PivotWidget()
 override fun onEnabled(context:Context){super.onEnabled(context);State.schedule(context);State.refresh(context)}
 override fun onUpdate(context:Context,appWidgetManager:android.appwidget.AppWidgetManager,appWidgetIds:IntArray){
  super.onUpdate(context,appWidgetManager,appWidgetIds)
  State.schedule(context)
 }
}
class PivotWidget:GlanceAppWidget(){
 override val sizeMode=SizeMode.Responsive(setOf(DpSize(150.dp,120.dp),DpSize(280.dp,190.dp),DpSize(280.dp,365.dp),DpSize(560.dp,365.dp)))
 override suspend fun provideGlance(context:Context,id:GlanceId){
  val state=State.read(context)
  provideContent { WidgetFace(state) }
 }
}
suspend fun PivotWidget.updateAllSafely(context:Context){runCatching{updateAll(context)}}

class SwitchInstrument:ActionCallback{
 override suspend fun onAction(context:Context,glanceId:GlanceId,parameters:androidx.glance.action.ActionParameters){
  State.patch(context){it.put("instrument",1-it.optInt("instrument",0))}
  PivotWidget().updateAllSafely(context)
 }
}
class SwitchTimeframe:ActionCallback{
 override suspend fun onAction(context:Context,glanceId:GlanceId,parameters:androidx.glance.action.ActionParameters){
  State.patch(context){it.put("tf",(it.optInt("tf",0)+1)%3)}
  PivotWidget().updateAllSafely(context)
 }
}
class SwitchHA:ActionCallback{
 override suspend fun onAction(context:Context,glanceId:GlanceId,parameters:androidx.glance.action.ActionParameters){
  State.patch(context){it.put("ha",!it.optBoolean("ha",false))}
  PivotWidget().updateAllSafely(context)
 }
}
class ManualRefresh:ActionCallback{
 override suspend fun onAction(context:Context,glanceId:GlanceId,parameters:androidx.glance.action.ActionParameters){
  // No network on tap. Worker fetches exactly the selected bundle's two URLs.
  State.refresh(context,manual=true)
 }
}

@Composable private fun Label(value:String,size:Int=12,color:Color=ink,bold:Boolean=false,modifier:GlanceModifier=GlanceModifier){
 Text(value,modifier=modifier,style=textStyle(size,color,bold),maxLines=1)
}
@Composable private fun Pad(h:Int=6){Spacer(GlanceModifier.height(h.dp))}
@Composable private fun Chip(label:String,modifier:GlanceModifier=GlanceModifier){
 Label(label,12,gold,true,modifier.background(well).padding(horizontal=7.dp,vertical=5.dp))
}
@Composable private fun Controls(state:JSONObject,small:Boolean=false){
 val (inst,pair)=State.selection(state)
 Row {
  Chip(inst.short,GlanceModifier.clickable(actionRunCallback<SwitchInstrument>()))
  if(!small){
   Spacer(GlanceModifier.width(7.dp));Chip(pair.ltf+"/"+pair.htf,GlanceModifier.clickable(actionRunCallback<SwitchTimeframe>()))
   Spacer(GlanceModifier.width(7.dp));Chip(if(state.optBoolean("ha",false))"● HA" else "○ HA",GlanceModifier.clickable(actionRunCallback<SwitchHA>()))
   Spacer(GlanceModifier.width(7.dp));Chip("↻",GlanceModifier.clickable(actionRunCallback<ManualRefresh>()))
  }
 }
}
@Composable private fun Header(s:JSONObject,small:Boolean=false){
 val dp=if(s.optString("symbol")=="GC=F")2 else 0
 val verdict=s.optString("verdict","No edge")
 val color=when(verdict){"Buys"->up;"Sells"->down;else->gold}
 Row {
  if(!small){Image(provider=ImageProvider(candleGlyph(s)),contentDescription="Previous completed candle, pivot rules and live-price rail",modifier=GlanceModifier.size(width=68.dp,height=86.dp));Spacer(GlanceModifier.width(10.dp))}
  Column {
   Label(verdict,if(small)28 else 24,color,true)
   Pad(2)
   Label(fmt(s.num("price"),dp),if(small)20 else 20,ink,true)
   Label(if(isOld(s))"${age(s)/60_000L} min ago  ●" else "Last",11,if(isOld(s))gold else grey)
  }
 }
}
@Composable private fun Factor(s:JSONObject){
 val trend=s.optInt("trend",0)
 val ff=s.obj("firstFvg")
 val fvg=ff?.optInt("effectiveDir",0)?:0
 val ci=s.obj("cisd")?.optInt("dir",0)?:0
 val liquidity=s.optJSONArray("liquidity")
 val liquidFlag=(0 until (liquidity?.length()?:0)).mapNotNull{liquidity?.optJSONObject(it)}.firstOrNull{it.optInt("rank")>=2}
 Label("Trend ${arrow(trend)}  ·  ${if(ff?.optBoolean("inverted") == true)"1st iFVG" else "1st FVG"} ${arrow(fvg)}  ·  CISD ${arrow(ci)}${if(liquidFlag!=null)"  ·  ${liquidFlag.optString("name")} ${if(liquidFlag.optString("state")=="swept")arrow(-liquidFlag.optInt("side"))else arrow(liquidFlag.optInt("side"))}"else""}",11,grey)
}
@Composable private fun Sessions(s:JSONObject){
 val v=s.obj("vwap")?.optJSONArray("sessions")
 val price=s.num("price")
 val gp=if(s.optString("symbol")=="GC=F")1 else 0
 val line=(0..2).joinToString("  ·  "){i->
  val x=v?.optJSONObject(i)
  val amount=x?.num("value")?:Double.NaN
  (x?.optString("name")?:listOf("Asia","LDN","NY")[i])+" "+signed(price-amount,gp)+" "+arrow(x?.optInt("slope")?:0)
 }
 Label(line,11,grey)
}
@Composable private fun Vwaps(s:JSONObject){
 val v=s.obj("vwap")?:return
 val dp=if(s.optString("symbol")=="GC=F")2 else 0
 Label("VWAP day  "+fmt(v.num("day"),dp)+" "+arrow(v.optInt("daySlope")),12,gold,true)
 Sessions(s)
 val diverge=v.optInt("divergence")
 if(diverge!=0)Label("VWAP divergence "+arrow(diverge),11,tone(diverge),true)
}
@Composable private fun Plan(s:JSONObject){
 val p=s.obj("plan")?:return
 val d=p.optInt("direction")
 Label("ATR plan · "+s.optString("htf")+" "+(if(d>0)"long" else if(d<0)"short" else "neutral")+" · flip "+fmt(p.num("flip"),if(s.optString("symbol")=="GC=F")2 else 0),12,gold,true)
 if(d==0)return
 val dp=if(s.optString("symbol")=="GC=F")2 else 0
 Label("SL "+fmt(p.num("sl"),dp)+"    TP1 "+fmt(p.num("tp1"),dp),12,if(d>0)down else up)
 Label("TP2 "+fmt(p.num("tp2"),dp)+"    TP3 "+fmt(p.num("tp3"),dp),12,if(d>0)up else down)
}
@Composable private fun LiquidityRow(s:JSONObject,showEmpty:Boolean=false){
 val values=s.optJSONArray("liquidity")
 if(values==null||values.length()==0){if(showEmpty)Label("Liquidity —",11,grey);return}
 Row{
  for(i in 0 until min(2,values.length())){
   val obj=values.optJSONObject(i)?:continue
   val state=obj.optString("state")
   val side=obj.optInt("side")
   val at=obj.optLong("at")
   val zone=if(s.optString("symbol")=="GC=F")MarketEngine.ny else MarketEngine.utc
   val hhmm=if(at>0) Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm")) else "now"
   val phrase=when(state){"testing"->"testing";"taken"->"taken";"swept"->"swept";else->fmt(obj.num("level"),if(s.optString("symbol")=="GC=F")2 else 0)}
   val arrow=if(state=="swept")arrow(-side)else arrow(side)
   val t=obj.optString("name")+" "+phrase+if(state=="resting")"" else " $hhmm $arrow"
   Label(t,11,if(state=="swept")tone(-side)else grey,state=="swept")
   Spacer(GlanceModifier.width(7.dp))
  }
 }
}
@Composable private fun PivotRows(s:JSONObject,maxRows:Int){
 val levels=s.optJSONArray("levels")?:return
 val dp=if(s.optString("symbol")=="GC=F")2 else 0
 val gp=if(dp==2)1 else 0
 val all=(0 until levels.length()).mapNotNull{levels.optJSONObject(it)}
 val display=if(maxRows==7)all else all.sortedBy{abs(it.num("distance"))}.take(maxRows).sortedBy{listOf("R3","R2","R1","P","S1","S2","S3").indexOf(it.optString("name"))}
 for(x in display){
  val tags=x.optJSONArray("tags")
  val tagWords=(0 until min(tags?.length()?:0,3)).mapNotNull{tags?.optJSONObject(it)?.optString("name")}.joinToString("·")
  val level=x.num("value");val dist=x.num("distance")
  Row {
   Label(x.optString("name"),12,ink,true,GlanceModifier.width(29.dp))
   Label(fmt(level,dp),12,grey,false,GlanceModifier.width(if(dp==2)94.dp else 76.dp))
   Label(signed(dist,gp),11,if(dist>=0)up else down,true)
   if(tagWords.isNotEmpty()){Spacer(GlanceModifier.width(6.dp));Label(tagWords,11,gold)}
  }
  Pad(4)
 }
}
@Composable private fun WidgetFace(state:JSONObject){
 val s=State.chosen(state)
 val size=LocalSize.current
 val xl=size.width>=500.dp
 val large=xl||size.height>=300.dp
 val small=!large&&size.width<260.dp
 Column(GlanceModifier.fillMaxSize().background(ground).padding(12.dp)){
  Controls(state,small)
  Pad(if(small)8 else 6)
  if(s==null){
   Label("Waiting for market data",15,gold,true)
   Pad()
   val (i,p)=State.selection(state)
   val issue=state.obj("errors")?.optString(MarketEngine.key(i,p),"")?:""
   Label(if(issue.isNotBlank())"Yahoo error: ${issue.take(90)}" else "Refresh in progress. Try ↻ or open the app.",12,grey)
   if(small)Label("Open app to fetch new bundle",11,grey)
  }else if(small){
   Header(s,true)
   Pad(8)
   Label(lineOf(s),12,grey,true)
   if(isOld(s))Label("● Delayed Yahoo quote",11,gold)
  }else if(xl){
   Row{
    Column(GlanceModifier.width(265.dp)){
     Header(s);Pad(5);Factor(s);Pad(8)
     Vwaps(s);Pad(8);Plan(s);Pad(7)
     LiquidityRow(s,true);Pad(6)
     Label("✦ Trade read",12,gold,true,GlanceModifier.clickable(actionStartActivity(Intent(LocalContext.current,MainActivity::class.java))))
    }
    Spacer(GlanceModifier.width(12.dp))
    Column{
     Label("Floor pivots · "+s.optString("htf"),12,gold,true)
     Pad(8);PivotRows(s,7)
     val ff=s.obj("firstFvg")
     if(ff!=null){Label((if(ff.optBoolean("inverted"))"1st iFVG "else"1st FVG ")+fmt(ff.num("lo"),2)+"–"+fmt(ff.num("hi"),2),11,grey)}
    }
   }
  }else if(large){
   Header(s);Pad(5);Factor(s);Pad(6)
   Vwaps(s);Pad(8);Plan(s);Pad(6)
   val liquidity=s.optJSONArray("liquidity")
   val hasLiquidity=(liquidity?.length()?:0)>0
   if(hasLiquidity){LiquidityRow(s);Pad(6)}
   PivotRows(s,if(hasLiquidity)3 else 4)
   Label("✦ Trade read",12,gold,true,GlanceModifier.clickable(actionStartActivity(Intent(LocalContext.current,MainActivity::class.java))))
  }else{
   Row{
    Column{Label(s.optString("verdict"),20,when(s.optString("verdict")){"Buys"->up;"Sells"->down;else->gold},true);Label("Day VWAP "+fmt(s.obj("vwap")?.num("day")?:Double.NaN,2),11,grey)}
    Spacer(GlanceModifier.width(12.dp))
    Column{Label(fmt(s.num("price"),if(s.optString("symbol")=="GC=F")2 else 0),20,ink,true);Label(if(isOld(s))"● ${age(s)/60_000} min old"else"Last",11,if(isOld(s))gold else grey)}
   }
   Pad(6);Factor(s);Pad(6);Sessions(s);Pad(7);PivotRows(s,3)
  }
  if(s!=null&&state.obj("errors")?.has(MarketEngine.key(State.selection(state).first,State.selection(state).second))==true){
   Label("⚠ Yahoo fetch failed · showing cached values",11,gold,true)
  }
 }
}

/** Scaled prior HTF candle, pivot dashed rules, and last-price rail.
 * Image is derived from cached price state; no network or recomputations.
 */
private fun candleGlyph(s:JSONObject):Bitmap{
 val bitmap=Bitmap.createBitmap(136,172,Bitmap.Config.ARGB_8888)
 val canvas=Canvas(bitmap)
 val paint=Paint(Paint.ANTI_ALIAS_FLAG)
 val levels=s.optJSONArray("levels")?:JSONArray()
 val prior=s.obj("prior")?:JSONObject()
 val high=prior.num("h");val low=prior.num("l");val open=prior.num("o");val close=prior.num("c")
 if(!high.isFinite()||!low.isFinite()||high<=low)return bitmap
 val price=s.num("price")
 val all=mutableListOf(high,low,price)
 for(i in 0 until levels.length()){val v=levels.optJSONObject(i)?.num("value")?:continue;if(v.isFinite())all.add(v)}
 val max=all.maxOrNull()?:high;val min=all.minOrNull()?:low
 fun y(v:Double):Float=(10+152*(max-v)/(max-min).coerceAtLeast(0.0001)).toFloat()
 for(i in 0 until levels.length()){
  val obj=levels.optJSONObject(i)?:continue;val n=obj.num("value");if(!n.isFinite())continue
  paint.color=AndroidColor.argb(68,242,244,248);paint.strokeWidth=1.4f
  paint.pathEffect=DashPathEffect(floatArrayOf(6f,5f),0f)
  canvas.drawLine(4f,y(n),132f,y(n),paint)
 }
 paint.pathEffect=null
 paint.color=AndroidColor.argb(170,242,244,248);paint.strokeWidth=3f
 canvas.drawLine(52f,y(high),52f,y(low),paint)
 paint.color=if(close>=open)AndroidColor.rgb(63,209,127) else AndroidColor.rgb(255,107,122)
 canvas.drawRoundRect(36f,y(max(open,close)),68f,y(min(open,close)),4f,4f,paint)
 paint.color=when(s.optString("verdict")){"Buys"->AndroidColor.rgb(63,209,127);"Sells"->AndroidColor.rgb(255,107,122);else->AndroidColor.rgb(212,175,55)}
 paint.strokeWidth=4f
 if(price.isFinite())canvas.drawLine(4f,y(price),132f,y(price),paint)
 return bitmap
}
