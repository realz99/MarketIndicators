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
private fun sym(c:Context) = if(prefs(c).getInt("sym",0)==0) "XAUUSD" else "BTCUSDT"
private fun pair(c:Context) = pairs[prefs(c).getInt("tf",0).coerceIn(0,2)]
private fun fmt(x:Double) = if(x.isFinite()) String.format(Locale.US,"%,.2f",x) else "—"
private fun sign(x:Int)=if(x>0) "▲" else if(x<0) "▼" else "—"
private fun request(c:Context,path:String):JSONObject {
    val host = prefs(c).getString("url","")!!.trimEnd('/')
    require(host.startsWith("https://")) { "Configure an HTTPS server in the app" }
    val conn = URL(host+path).openConnection() as HttpsURLConnection
    conn.connectTimeout=12000;conn.readTimeout=60000
    conn.setRequestProperty("Accept","application/json")
    prefs(c).getString("key","")?.takeIf{it.isNotBlank()}?.let{ conn.setRequestProperty("Authorization","Bearer "+it) }
    try {
       val status=conn.responseCode
       val body=(if(status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()} ?: ""
       if(status !in 200..299) error("Server HTTP $status: "+body.take(100))
       return JSONObject(body)
    } finally { conn.disconnect() }
}
class MainActivity:Activity() {
 override fun onCreate(savedInstanceState:Bundle?) {
   super.onCreate(savedInstanceState)
   val p=prefs(this)
   val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(32,46,32,20);setBackgroundColor(Color.rgb(11,13,17)) }
   fun label(s:String):TextView = TextView(this).apply{ text=s;textSize=17f;setTextColor(Color.WHITE);setPadding(0,16,0,8) }
   root.addView(label("Pivot Daily Bias — Android"))
   root.addView(label("Secure market-data server (HTTPS)"))
   val url=EditText(this).apply{setSingleLine(true);setText(p.getString("url",""));hint="https://your-server.example";setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY)}
   root.addView(url)
   root.addView(label("Widget read-only API key"))
   val key=EditText(this).apply{setSingleLine(true);setText(p.getString("key",""));setTextColor(Color.WHITE);hint="Access key";setHintTextColor(Color.LTGRAY)}
   root.addView(key)
   val status=label("No trading orders are sent. Data refresh requires your server.")
   root.addView(status)
   val save=Button(this).apply{text="Save settings and refresh widgets"}
   root.addView(save)
   save.setOnClickListener {
      val endpoint=url.text.toString().trim().trimEnd('/')
      if(!endpoint.startsWith("https://")){status.text="Use HTTPS, not HTTP";return@setOnClickListener}
      p.edit().putString("url",endpoint).putString("key",key.text.toString()).apply()
      status.text="Settings saved. Loading all market snapshots..."
      Thread {
        val result=runCatching{request(this,"/v1/bundle").toString()}
        runOnUiThread { if(result.isSuccess) {
            p.edit().putString("bundle",result.getOrThrow()).putString("error","").apply()
            status.text="Market data loaded. Add the widget from your home screen."
            BiasWidgetProvider.update(this)
          } else {status.text=result.exceptionOrNull()?.message?:"Connection failed"} }
      }.start()
   }
   setContentView(ScrollView(this).apply{addView(root)})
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
       rv.setTextViewText(R.id.btn_symbol,if(sym(c)=="XAUUSD")"Gold" else "BTC")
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
         rv.setTextViewText(R.id.notice,if(pairError.isNotBlank())pairError.take(120) else "Open app to configure data feed")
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
 private fun refresh(c:Context) {
   if(!prefs(c).getString("url","").orEmpty().startsWith("https://"))return
   val go=goAsync()
   Thread{
       try{
         val s=request(c,"/v1/bundle").toString()
         prefs(c).edit().putString("bundle",s).putString("error","").apply()
       }catch(e:Exception){prefs(c).edit().putString("error",e.message).apply()}
       finally{update(c);go.finish()}
   }.start()
 }
}
