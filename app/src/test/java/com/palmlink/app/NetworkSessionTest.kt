package com.palmlink.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NetworkSessionTest {
    private fun candidate(ip: String, type: String = "host") =
        "candidate:1 1 udp 123 $ip 42000 typ $type"
    @Test fun exactAuthenticatedEndpoints() {
        val path=WireEndpoints("100.64.10.5","100.64.10.7")
        assertTrue(path.localCandidate(candidate(path.localIp)))
        assertFalse(path.localCandidate(candidate(path.peerIp)))
        assertTrue(path.peerCandidate(candidate(path.peerIp)))
        assertFalse(path.peerCandidate(candidate("100.64.10.8")))
        assertFalse(path.peerCandidate(candidate(path.peerIp,"relay")))
        assertFalse(path.peerCandidate(candidate("192.168.1.1")))
        assertFalse(path.peerCandidate("not-a-candidate 1 udp 123 100.64.10.7 42000 typ host"))
        assertFalse(path.peerCandidate("candidate:1 1 udp 123 100.64.10.7 0 typ host"))
    }
    @Test fun selectedPairRequiresAuthenticatedAddresses() {
        val path=WireEndpoints("100.64.10.5","100.64.10.7")
        assertTrue(path.selectedPair(candidate(path.localIp),candidate(path.peerIp,"prflx")))
        assertFalse(path.selectedPair(candidate("100.64.10.8"),candidate(path.peerIp)))
        assertFalse(path.selectedPair(candidate(path.localIp),candidate(path.peerIp,"relay")))
    }
    @Test fun stopClosesEvenIfWriterIsBlocked() {
        val writer=Executors.newSingleThreadScheduledExecutor()
        val entered=CountDownLatch(1)
        val hold=CountDownLatch(1)
        val closed=CountDownLatch(1)
        val calls=AtomicInteger()
        val wire=Wire({}, {}, { calls.incrementAndGet(); closed.countDown() },writer)
        try {
            writer.execute { entered.countDown(); try { hold.await() } catch(_:InterruptedException) {} }
            assertTrue(entered.await(1,TimeUnit.SECONDS))
            wire.closeAfterNotice("stop","done")
            assertTrue("close must not wait for the socket writer",closed.await(2,TimeUnit.SECONDS))
            wire.close("duplicate")
            assertEquals(1,calls.get())
        } finally { hold.countDown(); wire.close("test cleanup");writer.shutdownNow() }
    }
    @Test fun sdpFilterAndLineEnding() {
        val keep=candidate("100.64.10.7")
        val remove=candidate("100.64.10.8")
        val source="v=0\r\na=$keep\r\na=$remove\r\n"
        assertEquals("v=0\r\na=$keep\r\n", scopedSdp(source,WireEndpoints("100.64.10.5","100.64.10.7")::peerCandidate))
    }
}
