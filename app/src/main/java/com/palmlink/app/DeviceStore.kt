package com.palmlink.app
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject

/** Only local, explicitly saved address book, confirmed successful connection timestamps and visual preference. */
class DeviceStore(context:Context) {
 private val prefs=context.getSharedPreferences("palmlink_devices",Context.MODE_PRIVATE)
 val book=mutableStateOf(read())
 val theme=mutableStateOf(prefs.getString("theme","system")!!.takeIf{it in listOf("system","light","dark")} ?: "system")
 fun setTheme(value:String){if(value in listOf("system","light","dark")){theme.value=value;prefs.edit().putString("theme",value).apply()}}
 fun update(value:DeviceBook) {
  book.value=value
  val d=JSONArray();value.devices.forEach{d.put(JSONObject().put("alias",it.alias).put("address",it.address).put("model",it.model).put("pinned",it.pinned).put("last",it.lastConnected))}
  val h=JSONArray();value.history.forEach{h.put(JSONObject().put("address",it.address).put("alias",it.alias).put("time",it.time))}
  prefs.edit().putString("devices",d.toString()).putString("history",h.toString()).apply()
 }
 private fun read():DeviceBook=runCatching{
  val a=JSONArray(prefs.getString("devices","[]"));val d=(0 until minOf(a.length(),100)).mapNotNull{i->a.getJSONObject(i).let{j->
    j.optString("address").takeIf(::tailnetIp)?.let{DeviceEntry(j.optString("alias").take(40),it,j.optString("model").take(40),j.optBoolean("pinned"),j.optLong("last"))}
  }}.distinctBy{it.address}
  val b=JSONArray(prefs.getString("history","[]"));val h=(0 until minOf(b.length(),50)).mapNotNull{i->b.getJSONObject(i).let{j->
    d.firstOrNull{it.address==j.optString("address")}?.let{ConnectionEntry(it.address,it.alias,j.optLong("time"))}
  }}
  DeviceBook(d.sortedWith(compareByDescending<DeviceEntry>{it.pinned}.thenByDescending{it.lastConnected}),h)
 }.getOrDefault(DeviceBook())
}
