package com.palmlink.app

fun normalizePairCode(raw:String):String = raw.trim().filterNot { it.isWhitespace() || it=='-' }.lowercase()
fun formatPairCode(raw:String):String = raw.uppercase().chunked(4).joinToString(" ")
fun fitPoint(x:Float,y:Float,vw:Int,vh:Int,fw:Int,fh:Int,pw:Int,ph:Int):Pair<Float,Float>? {
 if(!x.isFinite()||!y.isFinite()||listOf(vw,vh,fw,fh,pw,ph).any{it<=0}) return null
 if(kotlin.math.abs(fw.toDouble()/fh-pw.toDouble()/ph)>.035) return null
 val scale=minOf(vw.toFloat()/fw,vh.toFloat()/fh)
 val w=fw*scale; val h=fh*scale
 val u=(x-(vw-w)/2)/w; val v=(y-(vh-h)/2)/h
 return if(u in 0f..1f&&v in 0f..1f)u to v else null
}
data class DeviceEntry(val alias:String,val address:String,val model:String="",val pinned:Boolean=false,val lastConnected:Long=0L)
data class ConnectionEntry(val address:String,val alias:String,val time:Long)
data class DeviceBook(val devices:List<DeviceEntry> = emptyList(), val history:List<ConnectionEntry> = emptyList()) {
 private fun sorted(ds:List<DeviceEntry>)=ds.sortedWith(compareByDescending<DeviceEntry>{it.pinned}.thenByDescending{it.lastConnected})
 fun add(alias:String,address:String,model:String):DeviceBook {
  if(!tailnetIp(address)||alias.isBlank()||devices.any{it.address==address}||devices.size>=100)return this
  return copy(devices=sorted(devices+DeviceEntry(alias.trim().take(40),address,model.trim().take(40),devices.isEmpty())))
 }
 fun rename(address:String,alias:String)=if(alias.isBlank())this else copy(devices=devices.map{if(it.address==address)it.copy(alias=alias.trim().take(40))else it},history=history.map{if(it.address==address)it.copy(alias=alias.trim().take(40))else it})
 fun pin(address:String)=if(devices.none{it.address==address})this else copy(devices=sorted(devices.map{it.copy(pinned=it.address==address)}))
 fun remove(address:String):DeviceBook {
  val remaining=devices.filterNot{it.address==address}
  val adjusted=if(remaining.isNotEmpty()&&remaining.none{it.pinned}) listOf(remaining.first().copy(pinned=true))+remaining.drop(1) else remaining
  return copy(devices=sorted(adjusted),history=history.filterNot{it.address==address})
 }
 fun clearHistory()=copy(devices=sorted(devices.map{it.copy(lastConnected=0L)}),history=emptyList())
 fun successfulConnection(address:String,time:Long,remember:Boolean):DeviceBook {
  val saved=if(remember)add("手机 · "+address.substringAfterLast('.'),address,"") else this
  return saved.connected(address,time)
 }
 fun connected(address:String,time:Long):DeviceBook {
  val d=devices.find{it.address==address}?:return this
  return copy(devices=sorted(devices.map{if(it.address==address)it.copy(lastConnected=time)else it}), history=(listOf(ConnectionEntry(address,d.alias,time))+history).take(50))
 }
}
