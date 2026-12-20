package com.pivotdailybias.android

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity:Activity(){
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
 private lateinit var content:LinearLayout
 private lateinit var info:TextView
 private lateinit var proxyField:EditText
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  window.statusBarColor=Color.rgb(11,13,17)
  val scroller=ScrollView(this).apply{setBackgroundColor(Color.rgb(11,13,17))}
  content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(30,34,30,60)}
  scroller.addView(content);setContentView(scroller)
  State.schedule(this);State.refresh(this)
  scope.launch{State.observe(this@MainActivity).collectLatest{render(it)}}
 }
 override fun onDestroy(){scope.cancel();super.onDestroy()}
 private fun label(msg:String,size:Float=14f,tint:Int=Color.rgb(242,244,248),bold:Boolean=false):TextView{
  return TextView(this).apply{text=msg;textSize=size;setTextColor(tint);setPadding(0,10,0,10)
    if(bold)setTypeface(typeface,1)}
 }
 private fun button(msg:String,action:()->Unit):Button=Button(this).apply{text=msg;setOnClickListener{action()}}
 private fun JSONObject.money(key:String,dp:Int):String{val v=optDouble(key,Double.NaN);return if(v.isFinite())String.format(Locale.US,"%,.${dp}f",v)else "—"}
 private fun render(state:JSONObject){
  content.removeAllViews()
  content.addView(label("PIVOT DAILY BIAS",25f,Color.rgb(212,175,55),true))
  content.addView(label("Yahoo · keyless · six cached market/timeframe bundles",12f))
  val (symbol,pair)=State.selection(state)
  val key=MarketEngine.key(symbol,pair)
  content.addView(button("Instrument: ${symbol.name}  ⇄"){
   scope.launch{State.patch(this@MainActivity){it.put("instrument",1-it.optInt("instrument",0))};PivotWidget().updateAllSafely(this@MainActivity)}
  })
  content.addView(button("Timeframe: ${pair.ltf}/${pair.htf}  ⇄"){
   scope.launch{State.patch(this@MainActivity){it.put("tf",(it.optInt("tf",0)+1)%3)};PivotWidget().updateAllSafely(this@MainActivity)}
  })
  content.addView(button("Heikin Ashi: ${if(state.optBoolean("ha"))"ON" else "OFF"}"){
   scope.launch{State.patch(this@MainActivity){it.put("ha",!it.optBoolean("ha"))};PivotWidget().updateAllSafely(this@MainActivity)}
  })
  content.addView(button("Refresh selected bundle · 2 Yahoo requests") {State.refresh(this,manual=true)})
  val snapshot=State.chosen(state)
  if(snapshot==null){content.addView(label("Waiting for ${symbol.name} ${pair.ltf}/${pair.htf} data…",16f,Color.rgb(212,175,55)))}
  else{
   val dp=symbol.dp
   val verdict=snapshot.optString("verdict","No edge")
   val c=when(verdict){"Buys"->Color.rgb(63,209,127);"Sells"->Color.rgb(255,107,122);else->Color.rgb(212,175,55)}
   content.addView(label(verdict,28f,c,true))
   content.addView(label("Last ${snapshot.money("price",dp)}",21f,Color.WHITE,true))
   content.addView(label("Trend ${snapshot.optInt("trend")}  ·  ATR ${snapshot.money("atr",dp)}",14f))
   val plan=snapshot.optJSONObject("plan")
   if(plan!=null){content.addView(label("SL ${plan.money("sl",dp)}  ·  TP1 ${plan.money("tp1",dp)}\nTP2 ${plan.money("tp2",dp)}  ·  TP3 ${plan.money("tp3",dp)}",14f))}
   val levels=snapshot.optJSONArray("levels")
   if(levels!=null)for(i in 0 until levels.length()){
    val l=levels.optJSONObject(i)?:continue
    val tags=l.optJSONArray("tags")
    val words=(0 until (tags?.length()?:0)).joinToString(" · "){tags?.optJSONObject(it)?.optString("name")?:""}
    content.addView(label("${l.optString("name")}  ${l.money("value",dp)}  ${if(words.isNotBlank())"[$words]" else ""}",13f))
   }
  }
  val err=state.optJSONObject("errors")?.optString(key,"")?:""
  if(err.isNotBlank())content.addView(label("⚠ Yahoo: $err\nCached data has been preserved.",13f,Color.rgb(212,175,55),true))
  val bundles=state.optJSONObject("bundles")
  content.addView(label("CACHE / ALL SIX BUNDLES",17f,Color.rgb(212,175,55),true))
  for(i in MarketEngine.instruments)for(p in MarketEngine.pairs){
   val k=MarketEngine.key(i,p)
   val b=bundles?.optJSONObject(k)
   val error=state.optJSONObject("errors")?.optString(k,"")?:""
   val status=if(b==null)"Not loaded" else "Saved · ${((System.currentTimeMillis()-b.optLong("loadedAt"))/60_000L).coerceAtLeast(0)}m ago"
   content.addView(label("${i.short} ${p.ltf}/${p.htf}  ·  $status${if(error.isNotBlank())" · ERROR" else ""}",12f,if(error.isNotBlank())Color.rgb(212,175,55) else Color.LTGRAY))
  }
  content.addView(label("TRADE READ",17f,Color.rgb(212,175,55),true))
  content.addView(label("Rule-based brief uses cached analysis inputs. AI requires your own HTTPS proxy; no key is embedded in the APK.",12f))
  if(snapshot!=null){
   val local=buildBrief(snapshot)
   content.addView(label(local,12f,Color.rgb(242,244,248)))
   val saved=state.optJSONObject("analyses")?.optString(key,"")?:""
   if(saved.isNotBlank())content.addView(label("AI proxy response:\n$saved",13f,Color.rgb(63,209,127)))
  }
  proxyField=EditText(this).apply{
   setText(state.optString("proxy",""));hint="https://your-server.example/analysis";textSize=13f
   setSingleLine(true);setTextColor(Color.WHITE);setHintTextColor(Color.GRAY)
  }
  content.addView(proxyField)
  content.addView(button("Save HTTPS analysis proxy"){
   val input=proxyField.text.toString().trim()
   scope.launch{State.patch(this@MainActivity){it.put("proxy",input)}}
  })
  content.addView(button("✦ Request AI trade read (max 30/day)"){
   val url=proxyField.text.toString().trim()
   scope.launch {
    State.patch(this@MainActivity){it.put("proxy",url)}
    val request=OneTimeWorkRequestBuilder<AnalysisWorker>().setInputData(workDataOf("key" to key))
     .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    WorkManager.getInstance(this@MainActivity).enqueueUniqueWork("pivot-analysis-$key",ExistingWorkPolicy.KEEP,request)
   }
  })
  val last=state.optString("analysisError","")
  if(last.isNotBlank())content.addView(label(last,12f,Color.rgb(212,175,55)))
  content.addView(label("Yahoo GC=F tracks front-month COMEX futures, not spot XAU/USD. Background refresh is requested every 15 minutes; Android may delay jobs. No confirmed-bar signal is recomputed from a live candle.",12f))
 }
}

private fun buildBrief(s:JSONObject):String{
 val plan=s.optJSONObject("plan")
 val first=s.optJSONObject("firstFvg")
 val liq=s.optJSONArray("liquidity")
 val levels=s.optJSONArray("levels")
 val vw=s.optJSONObject("vwap")
 val desc=StringBuilder()
 desc.append("${s.optString("symbol")} ${s.optString("ltf")}/${s.optString("htf")} · ${s.optString("verdict")} · Last ${s.optDouble("price")}\n")
 desc.append("Channel ${s.optInt("trend")} · ATR ${s.optDouble("atr")} · flip ${plan?.optDouble("flip")}\n")
 desc.append("Plan SL ${plan?.opt("sl")}, TP1 ${plan?.opt("tp1")}, TP2 ${plan?.opt("tp2")}, TP3 ${plan?.opt("tp3")}\n")
 desc.append("VWAP day ${vw?.opt("day")}, slope ${vw?.opt("daySlope")}; sessions ${vw?.opt("sessions")}\n")
 if(first!=null)desc.append("First ${if(first.optBoolean("inverted"))"inverted "else""}FVG ${first.opt("lo")}-${first.opt("hi")} dir ${first.optInt("effectiveDir")}\n")
 desc.append("Liquidity ${liq?:"none"}\n")
 desc.append("Floor levels ${levels?:"none"}")
 return desc.toString()
}

/** Optional BYO HTTPS model proxy. Only the proxy knows the model key. */
class AnalysisWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result {
  val key=inputData.getString("key")?:return Result.failure()
  val state=State.read(applicationContext)
  val url=state.optString("proxy","")
  if(!url.startsWith("https://")){
   State.patch(applicationContext){it.put("analysisError","Configure a valid HTTPS analysis proxy first.")};return Result.success()
  }
  val parts=key.split("|");if(parts.size!=2)return Result.failure()
  val bundle=state.optJSONObject("bundles")?.optJSONObject(key)
  val s=bundle?.optJSONObject(if(state.optBoolean("ha"))"ha"else"normal")
  if(s==null){State.patch(applicationContext){it.put("analysisError","Fetch this market bundle before requesting analysis.")};return Result.success()}
  val today=Instant.now().atZone(ZoneOffset.UTC).toLocalDate().toString()
  val countKey=state.optString("analysisDay","")
  val used=if(countKey==today)state.optInt("analysisUsed")else 0
  if(used>=30){State.patch(applicationContext){it.put("analysisError","Daily AI limit reached (30).")};return Result.success()}
  State.patch(applicationContext){it.put("analysisDay",today);it.put("analysisUsed",used+1);it.put("analysisError","Sending trade read…")}
  val result=runCatching{withContext(Dispatchers.IO){
   val conn=URL(url).openConnection() as HttpURLConnection
   conn.connectTimeout=12_000;conn.readTimeout=20_000;conn.requestMethod="POST";conn.doOutput=true
   conn.setRequestProperty("Content-Type","application/json")
   val payload=JSONObject().put("brief",buildBrief(s)).put("format","Return 5 fixed rows: Bias, Trigger, Invalid, Targets, Risk. Do not promise outcomes.")
   try{
    conn.outputStream.use{it.write(payload.toString().toByteArray(Charsets.UTF_8))}
    val responseCode=conn.responseCode
    val body=(if(responseCode in 200..299)conn.inputStream else conn.errorStream)?.bufferedReader()?.use{it.readText()}?:""
    if(responseCode !in 200..299)error("Analysis proxy HTTP $responseCode: ${body.take(100)}")
    runCatching{JSONObject(body).optString("text","")}.getOrNull()?.takeIf{it.isNotBlank()}?:body.take(3200)
   }finally{conn.disconnect()}
  }}
  State.patch(applicationContext){root->
   result.onSuccess{val a=root.optJSONObject("analyses")?:JSONObject().also{root.put("analyses",it)};a.put(key,it);root.put("analysisError","")}
    .onFailure{root.put("analysisError","Analysis failed: ${it.message?.take(150)}")}
  }
  return Result.success()
 }
}
