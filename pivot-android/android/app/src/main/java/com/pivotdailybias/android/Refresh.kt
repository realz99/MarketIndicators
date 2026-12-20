package com.pivotdailybias.android

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val Context.pivotStore by preferencesDataStore(name="pivot_state_v4")
object State {
 private val state=stringPreferencesKey("state")
 private val mutex=Mutex()
 fun observe(c:Context)=c.applicationContext.pivotStore.data.map { p ->
  runCatching{JSONObject(p[state]?:"")}.getOrDefault(JSONObject())
 }
 suspend fun read(c:Context):JSONObject {
  val s=c.applicationContext.pivotStore.data.first()[state]
  return runCatching{JSONObject(s?:"")}.getOrDefault(JSONObject())
 }
 suspend fun patch(c:Context,block:(JSONObject)->Unit):JSONObject=mutex.withLock {
  var latest=JSONObject()
  c.applicationContext.pivotStore.edit {p->
   latest=runCatching{JSONObject(p[state]?:"")}.getOrDefault(JSONObject())
   block(latest)
   p[state]=latest.toString()
  }
  latest
 }
 fun selection(root:JSONObject):Pair<MarketEngine.Instrument,MarketEngine.PairSpec>{
  val s=root.optInt("instrument",0).coerceIn(0,1)
  val tf=root.optInt("tf",0).coerceIn(0,2)
  return MarketEngine.instruments[s] to MarketEngine.pairs[tf]
 }
 fun chosen(root:JSONObject):JSONObject?{
  val (i,p)=selection(root)
  val bundle=root.optJSONObject("bundles")?.optJSONObject(MarketEngine.key(i,p))
  return bundle?.optJSONObject(if(root.optBoolean("ha",false))"ha" else "normal")
 }
 fun schedule(c:Context){
  val cons=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
  val scheduled=PeriodicWorkRequestBuilder<RefreshWorker>(15,TimeUnit.MINUTES).setConstraints(cons).build()
  WorkManager.getInstance(c).enqueueUniquePeriodicWork("pivot-market-15m",ExistingPeriodicWorkPolicy.KEEP,scheduled)
 }
 fun refresh(c:Context,manual:Boolean=false){
  val cons=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
  val request=OneTimeWorkRequestBuilder<RefreshWorker>().setInputData(
   androidx.work.workDataOf("manual" to manual)).setConstraints(cons).build()
  WorkManager.getInstance(c).enqueueUniqueWork("pivot-market-once",ExistingWorkPolicy.REPLACE,request)
 }
}
/** Single parallel request wave. Manual=one pair (2 GETs), scheduled<=two pairs (4 GETs).
 * No polling/network from click callbacks or Glance composition.
 */
class RefreshWorker(c:Context,parameters:WorkerParameters):CoroutineWorker(c,parameters){
 override suspend fun doWork():Result {
  val now=System.currentTimeMillis();val manual=inputData.getBoolean("manual",false)
  val old=State.read(applicationContext)
  val (instrument,pair)=State.selection(old)
  val bundles=old.optJSONObject("bundles")?:JSONObject()
  val chosen=MarketEngine.key(instrument,pair)
  val last=bundles.optJSONObject(chosen)?.optLong("loadedAt",0)?:0
  if(!manual && now-last<14*60_000L&&last>0){PivotWidget().updateAllSafely(applicationContext);return Result.success()}
  val wanted=mutableListOf(instrument to pair)
  if(!manual){
   val others=MarketEngine.instruments.flatMap{i->MarketEngine.pairs.map{p->i to p}}
     .filter{MarketEngine.key(it.first,it.second)!=chosen}
   // Oldest first, with never-fetched bundles ranked before cached ones.
   val stalest=others.minByOrNull{bundles.optJSONObject(MarketEngine.key(it.first,it.second))?.optLong("loadedAt",0)?:0}
   if(stalest!=null)wanted.add(stalest)
  }
  // start both bundles before awaiting: four network requests maximum (manual two).
  val outcome=coroutineScope{wanted.map{(i,p)->async {
    Triple(MarketEngine.key(i,p),i to p,runCatching{MarketEngine.fetchBundle(i,p,now)})
  }}.map{it.await()}}
  State.patch(applicationContext){root->
   val data=root.optJSONObject("bundles")?:JSONObject().also{root.put("bundles",it)}
   val errors=root.optJSONObject("errors")?:JSONObject().also{root.put("errors",it)}
   for((key,_,result) in outcome){
    result.onSuccess{data.put(key,it);errors.remove(key)}
      .onFailure{errors.put(key,(it.message?:it.javaClass.simpleName).take(180))}
   }
   root.put("lastRefreshAttempt",now)
  }
  PivotWidget().updateAllSafely(applicationContext)
  return Result.success()
 }
}
