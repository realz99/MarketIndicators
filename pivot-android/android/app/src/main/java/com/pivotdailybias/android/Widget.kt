package com.pivotdailybias.android

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.Bundle
import android.graphics.Color
import android.widget.*
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.Locale

private val pairs = arrayOf("1H/D","15m/4H","5m/1H")
private fun prefs(c:Context) = c.getSharedPreferences("pivot_daily_bias",Context.MODE_PRIVATE)
private fun sym(c:Context) = if(prefs(c).getInt("sym",0)==0) "GC=F" else "BTC-USD"
private fun pair(c:Context) = pairs[prefs(c).getInt("tf",0).coerceIn(0,2)]
private fun fmt(x:Double) = if(x.isFinite()) String.format(Locale.US,"%,.2f",x) else "—"
private fun sign(x:Int)=if(x>0) "▲" else if(x<0) "▼" else "—"
class MainActivity:Activity(){
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(32,46,32,20);setBackgroundColor(Color.rgb(11,13,17))}
  fun text(s:String)=TextView(this).apply{text=s;textSize=17f;setTextColor(Color.WHITE);setPadding(0,16,0,8)}
  root.addView(text("Pivot Daily Bias · Yahoo Edition"))
  root.addView(text("Gold: GC=F futures  ·  Bitcoin: BTC-USD"))
  root.addView(text("Yahoo prices need no account, API key or broker server."))
  val info=text("Refreshing every 30 minutes (Android may delay updates).")
  root.addView(info)
  val refresh=Button(this).apply{text="Refresh Yahoo markets now"}
  root.addView(refresh)
  val note=text("The feed is unofficial and may be delayed or rate-limited. Last confirmed candles only.")
  root.addView(note)
  fun reload(){
   refresh.isEnabled=false;info.text="Downloading Yahoo candles for Gold and BTC..."
   Thread{
    val result=runCatching{
     val prefs=prefs(this)
     val old=runCatching{JSONObject(prefs.getString("bundle","")?:"")}.getOrNull()
     YahooEngine.loadBundle(old)
    }
    runOnUiThread{
     refresh.isEnabled=true
     result.onSuccess {bundle->
      prefs(this).edit().putString("bundle",bundle.toString()).apply()
      BiasWidgetProvider.update(this)
      val count=bundle.optJSONObject("errors")?.length()?:0
      info.text=if(count==0)"All 6 market/timeframe pairs updated." else "Refresh complete; "+count+" pairs unavailable. Check widget messages."
     }.onFailure{info.text="Yahoo refresh failed: "+(it.message?:"Unknown error")}
    }
   }.start()
  }
  refresh.setOnClickListener{reload()}
  setContentView(ScrollView(this).apply{addView(root)})
  reload()
 }
}
class BiasWidgetProvider:AppWidgetProvider(){
 companion object {
   const val ACTION="com.pivotdailybias.android.ACTION"
   private fun button(c:Context,kind:String):PendingIntent {
     val i=Intent(c,BiasWidgetProvider::class.java).apply { action=ACTION;putExtra("kind",kind) }
     return PendingIntent.getBroadcast(c,when(kind){"symbol"->1;"tf"->2;"ha"->3;else->4},i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
   }
   fun update(c:Context) {
     val manager=AppWidgetManager.getInstance(c)
     val ids=manager.getAppWidgetIds(ComponentName(c,BiasWidgetProvider::class.java))
     for(id in ids) {
       val rv=RemoteViews(c.packageName,R.layout.widget_main)
       val p=prefs(c)
       rv.setTextViewText(R.id.btn_symbol,if(sym(c)=="GC=F")"Gold" else "BTC")
       rv.setTextViewText(R.id.btn_tf,pair(c))
       rv.setTextViewText(R.id.btn_ha,if(p.getBoolean("ha",false))"● HA" else "○ HA")
       rv.setOnClickPendingIntent(R.id.btn_symbol,button(c,"symbol"))
       rv.setOnClickPendingIntent(R.id.btn_tf,button(c,"tf"))
       rv.setOnClickPendingIntent(R.id.btn_ha,button(c,"ha"))
       rv.setOnClickPendingIntent(R.id.btn_refresh,button(c,"refresh"))
       val open=PendingIntent.getActivity(c,9,Intent(c,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
       rv.setOnClickPendingIntent(R.id.bias,open)
       val bundle=runCatching{JSONObject(p.getString("bundle","")?:"")}.getOrNull()
       val entry=bundle?.optJSONObject("data")?.optJSONObject(sym(c))?.optJSONObject(pair(c))
       val snapshot=entry?.optJSONObject(if(p.getBoolean("ha",false))"ha" else "normal")
       val pairError=bundle?.optJSONObject("errors")?.optString(sym(c)+"|"+pair(c))?:""
       if(snapshot==null){
         rv.setTextViewText(R.id.bias,"No data")
         rv.setTextViewText(R.id.price,"—")
         rv.setTextViewText(R.id.notice,if(pairError.isNotBlank())pairError.take(120) else "Open app to refresh Yahoo market data")
       }else {
         val bias=snapshot.optString("bias","No edge")
         rv.setTextViewText(R.id.bias,bias)
         rv.setTextColor(R.id.bias,when(bias){"Buys"->Color.rgb(63,209,127);"Sells"->Color.rgb(255,107,122);else->Color.rgb(212,175,55)})
         val price=snapshot.optDouble("price",Double.NaN)
         rv.setTextViewText(R.id.price,fmt(price))
         val fvg=snapshot.optJSONObject("firstFvg")?.optInt("direction")?:0
         val cisd=snapshot.optJSONObject("cisd")?.optInt("direction")?:0
         rv.setTextViewText(R.id.confluence,"Trend "+sign(snapshot.optInt("trend"))+"   1st FVG "+sign(fvg)+"   CISD "+sign(cisd))
         val vw=snapshot.optJSONObject("vwap")
         val ss=vw?.optJSONArray("sessions")
         fun dist(v:Double)=if(v.isFinite() && price.isFinite()) String.format(Locale.US,"%+.1f",price-v) else "—"
         rv.setTextViewText(R.id.vwap,"VWAP "+dist(vw?.optDouble("day",Double.NaN)?:Double.NaN)+"   Asia "+dist(ss?.optJSONObject(0)?.optDouble("value",Double.NaN)?:Double.NaN)+"\nLDN "+dist(ss?.optJSONObject(1)?.optDouble("value",Double.NaN)?:Double.NaN)+"   NY "+dist(ss?.optJSONObject(2)?.optDouble("value",Double.NaN)?:Double.NaN))
         val plan=snapshot.optJSONObject("plan")
         rv.setTextViewText(R.id.plan,"ATR plan · "+snapshot.optString("higherTimeframe")+" · flip "+fmt(snapshot.optDouble("flip",Double.NaN))+"\nSL "+fmt(plan?.optDouble("sl",Double.NaN)?:Double.NaN)+"   TP1 "+fmt(plan?.optDouble("tp1",Double.NaN)?:Double.NaN)+"\nTP2 "+fmt(plan?.optDouble("tp2",Double.NaN)?:Double.NaN)+"   TP3 "+fmt(plan?.optDouble("tp3",Double.NaN)?:Double.NaN))
         val levels=snapshot.optJSONArray("levels")
         rv.setTextViewText(R.id.levels,listOf("R1","Pivot","S1","S2").joinToString("\n"){ name ->
            var text="$name —"
            for(j in 0 until (levels?.length()?:0)){
              val obj=levels?.optJSONObject(j)?:continue
              if(obj.optString("name")==name){
                  text="$name  "+fmt(obj.optDouble("value",Double.NaN))+"   "+dist(obj.optDouble("value",Double.NaN))
                  val tags=obj.optJSONArray("tags")
                  if(tags!=null && tags.length()>0)text+="   "+(0 until minOf(tags.length(),2)).joinToString(" "){tags.optJSONObject(it)?.optString("name")?:""}
                  break
              }
            }
            text
         })
         val stale=entry.optBoolean("dataOutdated",false) || snapshot.optBoolean("dataOutdated",false) || pairError.isNotBlank()
         rv.setTextViewText(R.id.notice,if(stale)"STALE — "+pairError.take(65) else snapshot.optString("provider","Price source not verified")+" · "+snapshot.optString("asOf"))
       }
       manager.updateAppWidget(id,rv)
     }
   }
 }
 override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray){update(c);refresh(c)}
 override fun onReceive(c:Context,intent:Intent){
   super.onReceive(c,intent)
   if(intent.action!=ACTION)return
   when(intent.getStringExtra("kind")){
     "symbol"->prefs(c).edit().putInt("sym",1-prefs(c).getInt("sym",0)).apply()
     "tf"->prefs(c).edit().putInt("tf",(prefs(c).getInt("tf",0)+1)%3).apply()
     "ha"->prefs(c).edit().putBoolean("ha",!prefs(c).getBoolean("ha",false)).apply()
     "refresh"->{refresh(c)}
   }
   update(c)
 }
 private fun refresh(c:Context){
  val pending=goAsync()
  Thread{
   try{
    val p=prefs(c)
    val old=runCatching{JSONObject(p.getString("bundle","")?:"")}.getOrNull()
    val bundle=YahooEngine.loadBundle(old)
    p.edit().putString("bundle",bundle.toString()).apply()
   }catch(e:Exception){prefs(c).edit().putString("error",e.message).apply()}
   finally{update(c);pending.finish()}
  }.start()
 }
}
