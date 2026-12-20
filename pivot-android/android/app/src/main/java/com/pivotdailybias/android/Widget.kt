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
import androidx.glance.appwidget.cornerRadius
import androidx.glance.layout.Alignment
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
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
 override val sizeMode=SizeMode.Exact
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
 Label(label,12,ink,true,modifier.background(well).cornerRadius(14.dp).padding(horizontal=10.dp,vertical=6.dp))
}
@Composable private fun Controls(state:JSONObject,small:Boolean=false,large:Boolean=false){
 val (inst,pair)=State.selection(state)
 Row(GlanceModifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  Chip(if(small)inst.name.substringBefore(" (") else inst.short,GlanceModifier.clickable(actionRunCallback<SwitchInstrument>()))
  if(!small){
   Spacer(GlanceModifier.width(7.dp))
   Chip(pair.ltf+"/"+pair.htf,GlanceModifier.clickable(actionRunCallback<SwitchTimeframe>()))
   Spacer(GlanceModifier.defaultWeight())
   Label(if(state.optBoolean("ha",false))"◉ HA" else "◯ HA",12,if(state.optBoolean("ha",false))gold else grey,true,GlanceModifier.clickable(actionRunCallback<SwitchHA>()).padding(3.dp))
   if(large){Spacer(GlanceModifier.width(8.dp));Label("✦",15,gold,true,GlanceModifier.clickable(actionStartActivity(Intent(LocalContext.current,MainActivity::class.java))))}
   Spacer(GlanceModifier.width(9.dp))
   Label("↻",19,grey,true,GlanceModifier.clickable(actionRunCallback<ManualRefresh>()))
  }
 }
}
@Composable private fun Header(s:JSONObject,small:Boolean=false){
 val dp=if(s.optString("symbol")=="GC=F")2 else 0
 val verdict=s.optString("verdict","No edge")
 val shade=when(verdict){"Buys"->up;"Sells"->down;else->gold}
 val minutes=age(s)/60000
 Row(GlanceModifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  Image(provider=ImageProvider(candleGlyph(s)),contentDescription="Prior confirmed candle and pivots",modifier=GlanceModifier.size(width=if(small)38.dp else 50.dp,height=if(small)42.dp else 68.dp))
  Spacer(GlanceModifier.width(if(small)5.dp else 8.dp))
  Column{
   Label(verdict,if(small)19 else 22,shade,true)
   if(!small)Label("Trend "+arrow(s.optInt("trend")),11,grey)
  }
  Spacer(GlanceModifier.defaultWeight())
  Column(horizontalAlignment=Alignment.End){
   Label(fmt(s.num("price"),dp),if(small)17 else 19,if(small)ink else gold,true)
   Label(if(minutes>=30)"● "+minutes+" min old" else "Last",11,if(minutes>=30)gold else grey)
   if(!small){
    val day=s.obj("vwap")?.num("day")?:Double.NaN
    Label("VWAP "+signed(s.num("price")-day,if(dp==2)1 else 0),11,if(s.num("price")>=day)up else down)
   }
  }
 }
}
@Composable private fun Factor(s:JSONObject){
 val ff=s.obj("firstFvg");val fvg=ff?.optInt("effectiveDir",0)?:0
 val ci=s.obj("cisd")?.optInt("dir",0)?:0
 val liquidity=s.optJSONArray("liquidity")
 val hit=(0 until (liquidity?.length()?:0)).mapNotNull{liquidity?.optJSONObject(it)}.firstOrNull{it.optInt("rank")>=2}
 Row(GlanceModifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  Row(verticalAlignment=Alignment.CenterVertically){
   Label("Trend",11,grey);Spacer(GlanceModifier.width(3.dp));Label(arrow(s.optInt("trend")),11,tone(s.optInt("trend")),true)
  }
  Spacer(GlanceModifier.width(9.dp))
  Row(verticalAlignment=Alignment.CenterVertically){
   Label(if(ff?.optBoolean("inverted")==true)"1st iFVG"else"1st FVG",11,grey)
   Spacer(GlanceModifier.width(3.dp));Label(arrow(fvg),11,tone(fvg),true)
  }
  Spacer(GlanceModifier.width(9.dp))
  Row(verticalAlignment=Alignment.CenterVertically){
   Label("CISD",11,grey);Spacer(GlanceModifier.width(3.dp));Label(arrow(ci),11,tone(ci),true)
  }
  if(hit!=null){
   Spacer(GlanceModifier.width(9.dp))
   Row(verticalAlignment=Alignment.CenterVertically){
    Label(hit.optString("name"),11,grey);Spacer(GlanceModifier.width(3.dp))
    val d=hit.optInt("side")*(if(hit.optString("state")=="swept")-1 else 1)
    Label(arrow(d),11,tone(d),true)
   }
  }
 }
}
@Composable private fun Sessions(s:JSONObject){
 val sessions=s.obj("vwap")?.optJSONArray("sessions")
 val price=s.num("price")
 val gp=if(s.optString("symbol")=="GC=F")1 else 0
 Row(GlanceModifier.fillMaxWidth()){
  for(i in 0..2){
   val v=sessions?.optJSONObject(i)
   val n=v?.num("value")?:Double.NaN
   Row(GlanceModifier.defaultWeight(),verticalAlignment=Alignment.CenterVertically){
    Label(listOf("Asia","LDN","NY")[i],11,grey)
    Spacer(GlanceModifier.width(3.dp))
    Label(signed(price-n,gp),11,if(price>=n)up else down,true)
    Spacer(GlanceModifier.width(3.dp))
    Label(arrow(v?.optInt("slope")?:0),11,tone(v?.optInt("slope")?:0))
   }
  }
 }
}
@Composable private fun Vwaps(s:JSONObject){
 val v=s.obj("vwap")?:return;val sessions=v.optJSONArray("sessions")
 val price=s.num("price");val dp=if(s.optString("symbol")=="GC=F")1 else 0
 Row(GlanceModifier.fillMaxWidth()){
  for(i in 0..3){
   val a=if(i==0)null else sessions?.optJSONObject(i-1)
   val n=if(i==0)v.num("day") else a?.num("value")?:Double.NaN
   val d=if(i==0)v.optInt("daySlope")else a?.optInt("slope")?:0
   Column(GlanceModifier.defaultWeight()){
    Label(listOf("VWAP","Asia","LDN","NY")[i],11,grey)
    Row(verticalAlignment=Alignment.CenterVertically){
     Label(signed(price-n,dp),12,if(price>=n)up else down,true)
     Spacer(GlanceModifier.width(4.dp));Label(arrow(d),11,tone(d))
    }
   }
  }
 }
}
@Composable private fun Plan(s:JSONObject){
 val p=s.obj("plan")?:return
 val d=p.optInt("direction");val dp=if(s.optString("symbol")=="GC=F")2 else 0
 Row(GlanceModifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
  Label("ATR plan",12,ink,true)
  Spacer(GlanceModifier.width(5.dp))
  Label("· "+s.optString("htf")+" "+(if(d>0)"long"else if(d<0)"short"else"neutral")+" · flip "+fmt(p.num("flip"),dp),11,grey)
 }
 if(d==0)return
 Pad(3)
 Row(GlanceModifier.fillMaxWidth()){
  for(name in listOf("SL","TP1","TP2","TP3")){
   Column(GlanceModifier.defaultWeight()){
    Label(name,11,grey)
    Label(fmt(p.num(name.lowercase(Locale.US)),dp),12,if(name=="SL"){if(d>0)down else up}else{if(d>0)up else down},true)
   }
  }
 }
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
 val dp=if(s.optString("symbol")=="GC=F")2 else 0;val gp=if(dp==2)1 else 0
 val all=(0 until levels.length()).mapNotNull{levels.optJSONObject(it)}
 val order=listOf("R3","R2","R1","P","S1","S2","S3")
 val display=if(maxRows==7)all else all.sortedBy{abs(it.num("distance"))}.take(maxRows).sortedBy{order.indexOf(it.optString("name"))}
 for(x in display){
  Row(GlanceModifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
   Label(if(x.optString("name")=="P")"Pivot"else x.optString("name"),12,ink,true,GlanceModifier.width(39.dp))
   Label(fmt(x.num("value"),dp),12,grey,false,GlanceModifier.width(if(dp==2)82.dp else 64.dp))
   Row(GlanceModifier.defaultWeight(),verticalAlignment=Alignment.CenterVertically){
    val tags=x.optJSONArray("tags")
    for(j in 0 until min(3,tags?.length()?:0)){
     val t=tags?.optJSONObject(j)?:continue;val name=t.optString("name")
     Label(name,11,if(name=="VWAP")gold else if(name=="OB"&&!t.optBoolean("heavy"))grey else tone(t.optInt("dir")),name=="OB"&&t.optBoolean("heavy"))
     Spacer(GlanceModifier.width(4.dp))
    }
   }
   Label(signed(x.num("distance"),gp),11,if(x.num("distance")>=0)up else down,true)
  }
 }
}
@Composable private fun MiniLadder(s:JSONObject){
 val levels=s.optJSONArray("levels")?:return
 val gp=if(s.optString("symbol")=="GC=F")1 else 0
 val nearest=(0 until levels.length()).mapNotNull{levels.optJSONObject(it)}.sortedBy{abs(it.num("distance"))}.take(3)
 Row(GlanceModifier.fillMaxWidth()){
  for(x in nearest){
   Row(GlanceModifier.defaultWeight(),verticalAlignment=Alignment.CenterVertically){
    Label(x.optString("name"),12,ink,true)
    Spacer(GlanceModifier.width(3.dp));Label(signed(x.num("distance"),gp),11,if(x.num("distance")>=0)up else down,true)
    if((x.optJSONArray("tags")?.length()?:0)>0){Spacer(GlanceModifier.width(3.dp));Label("●",9,gold)}
   }
  }
 }
}
/**
 * 1:1 Claude layout is rendered as one coherent high-quality Canvas graphic.
 * An invisible row of real Android Glance tap targets retains every control.
 */
@Composable private fun WidgetFace(state:JSONObject) {
 val size=LocalSize.current
 val mode=ReferenceArt.mode(size)
 val rendered=ReferenceArt.render(state,State.chosen(state),size)
 val designW=if(mode==ReferenceArt.Mode.SMALL)286f else 610f
 val designH=when(mode){ReferenceArt.Mode.SMALL->286f;ReferenceArt.Mode.MEDIUM->288f;ReferenceArt.Mode.LARGE->640f}
 val w=size.width.value
 val h=size.height.value
 fun width(v:Float)=((v/designW)*w).dp
 fun height(v:Float)=((v/designH)*h).dp
 Box(GlanceModifier.fillMaxSize()) {
  Image(
   provider=ImageProvider(rendered),
   contentDescription="Pivot Daily Bias with Claude-reference style and real market values",
   contentScale=ContentScale.FillBounds,
   modifier=GlanceModifier.fillMaxSize().clickable(actionStartActivity(Intent(LocalContext.current,MainActivity::class.java)))
  )
  Column(GlanceModifier.fillMaxSize()) {
   Spacer(GlanceModifier.height(height(if(mode==ReferenceArt.Mode.SMALL)34f else 31f)))
   Row(GlanceModifier.fillMaxWidth()) {
    Spacer(GlanceModifier.width(width(if(mode==ReferenceArt.Mode.SMALL)35f else 34f)))
    Spacer(GlanceModifier.size(width=width(if(mode==ReferenceArt.Mode.SMALL)191f else 101f),height=height(59f)).clickable(actionRunCallback<SwitchInstrument>()))
    if(mode!=ReferenceArt.Mode.SMALL) {
     Spacer(GlanceModifier.width(width(12f)))
     Spacer(GlanceModifier.size(width=width(141f),height=height(59f)).clickable(actionRunCallback<SwitchTimeframe>()))
     Spacer(GlanceModifier.width(width(59f)))
     Spacer(GlanceModifier.size(width=width(92f),height=height(59f)).clickable(actionRunCallback<SwitchHA>()))
     Spacer(GlanceModifier.width(width(18f)))
     if(mode==ReferenceArt.Mode.LARGE){
      Spacer(GlanceModifier.size(width=width(51f),height=height(59f)).clickable(actionStartActivity(Intent(LocalContext.current,MainActivity::class.java))))
     }else{
      Spacer(GlanceModifier.width(width(51f)))
     }
     Spacer(GlanceModifier.width(width(15f)))
     Spacer(GlanceModifier.size(width=width(63f),height=height(59f)).clickable(actionRunCallback<ManualRefresh>()))
    }
   }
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
