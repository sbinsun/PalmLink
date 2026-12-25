package com.palmlink.app

import org.junit.Assert.*
import org.junit.Test

class SelectedTransportTest {
    private val endpoints=WireEndpoints("100.64.0.1","100.64.0.2")
    private fun candidate(side:String,ip:String)=IceReport("$side-candidate",mapOf(
        "protocol" to "udp","port" to 40302,"ip" to ip,"candidateType" to "host"))
    private val stats=mapOf(
        "t" to IceReport("transport",mapOf("selectedCandidatePairId" to "p")),
        "p" to IceReport("candidate-pair",mapOf("state" to "succeeded","nominated" to true,
            "localCandidateId" to "l","remoteCandidateId" to "r")),
        "l" to candidate("local",endpoints.localIp),
        "r" to candidate("remote",endpoints.peerIp))
    @Test fun requireSelectedPair() {
        assertTrue(endpoints.matchesTransport(stats))
        for(id in stats.keys) assertFalse(endpoints.matchesTransport(stats-id))
        assertFalse(endpoints.matchesTransport(stats+("t2" to stats.getValue("t"))))
        assertFalse(endpoints.matchesTransport(stats+("l" to candidate("local",endpoints.peerIp))))
    }
    @Test fun rejectUnverifiedRemoteEvenWithValidUnusedCandidate() {
        val remote=stats.getValue("r")
        for(field in listOf("ip" to "", "ip" to "100.64.0.3","address" to "100.64.0.3",
            "candidateType" to "relay","port" to 0,"protocol" to "tcp")) {
            val changed=stats+("unused" to remote)+("r" to remote.copy(fields=remote.fields+field))
            assertFalse(endpoints.matchesTransport(changed))
        }
    }
}
