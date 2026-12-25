package com.palmlink.app

internal data class IceReport(val type:String,val fields:Map<String,Any?>)

internal fun WireEndpoints.matchesTransport(stats:Map<String,IceReport>):Boolean {
    val transport=stats.values.singleOrNull { it.type=="transport" } ?: return false
    fun lookup(row:IceReport,key:String,type:String):IceReport? {
        val id=row.fields[key] as? String ?: return null
        return stats[id]?.takeIf { it.type==type }
    }
    val pair=lookup(transport,"selectedCandidatePairId","candidate-pair") ?: return false
    if(pair.fields["state"]!="succeeded" || pair.fields["nominated"]!=true) return false
    fun matches(side:String,ip:String):Boolean {
        val c=lookup(pair,side+"CandidateId",side+"-candidate")?.fields ?: return false
        val port=c["port"] as? Number ?: return false
        return c["ip"]==ip && (c["address"] ?: ip)==ip &&
            c["protocol"]=="udp" && port.toLong() in 1L..65535L &&
            (c["candidateType"]=="host" || c["candidateType"]=="prflx")
    }
    return matches("local",localIp) && matches("remote",peerIp)
}
