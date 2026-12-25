package com.palmlink.app
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class CoreTest {
    @Test fun tailnetOnly() {
        assertTrue(tailnetIp("100.64.0.1")); assertTrue(tailnetIp("100.127.255.254"))
        for (s in listOf("127.0.0.1","192.168.1.1","100.128.0.1","100.63.0.1","100.64.0.256","100.64.1","example.com","0.0.0.0")) assertFalse(s, tailnetIp(s))
    }
    @Test fun tailnetIcePolicy() {
        assertTrue(tailnetCandidate("candidate:1 1 udp 123 100.64.10.7 42000 typ host"))
        assertFalse(tailnetCandidate("candidate:1 1 udp 123 192.168.1.7 42000 typ host"))
        assertFalse(tailnetCandidate("candidate:1 1 udp 123 100.64.10.7 42000 typ relay"))
        assertFalse(tailnetCandidate("candidate:1 1 udp 123 peer.local 42000 typ host"))
    }
    @Test fun consentFailsClosed() {
        val g = ControlGate()
        assertFalse(g.allowed(0)); g.peer(true); g.share(true); g.viewer(true)
        assertFalse(g.allowed(1)); g.grant(2); assertTrue(g.allowed(3))
        assertFalse(g.allowed(20_001)); g.revoke(); assertFalse(g.allowed(3))
        g.grant(4); g.peer(false); assertFalse(g.allowed(5)); g.peer(true); assertFalse(g.allowed(5))
    }
    @Test fun expiredConsentCannotBeRenewedByNetwork() {
        val g=ControlGate(); g.peer(true);g.share(true);g.viewer(true);g.grant(0)
        g.beat(13_000);assertFalse(g.allowed(13_001))
        g.beat(13_002);assertFalse(g.allowed(13_003))
        g.grant(14_000);assertTrue(g.allowed(14_001))
        g.share(false);g.share(true);g.viewer(true);assertFalse(g.allowed(14_002))
    }
    @Test fun normalizedOnly() {
        assertNotNull(Action.parse("tap,0.5,0.5")); assertNotNull(Action.parse("swipe,0,0,1,1,500"))
        assertNotNull(Action.parse("home")); assertNotNull(Action.parse("long,0.1,0.9"))
        for(s in listOf("tap,NaN,0","tap,-1,0","tap,0,2","text,password","swipe,0,0,1,1,9999","home,1","unlock")) assertNull(s, Action.parse(s))
    }
    @Test fun encryptedDuplex() {
        val code = newCode(); assertEquals(32,code.length)
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val pool = Executors.newSingleThreadExecutor()
            try {
                val f = pool.submit<String> {
                    server.accept().use { socket ->
                        socket.soTimeout=5000
                        val c=SecureLink.server(socket,code); val m=c.receive()
                        c.send("answer"); m
                    }
                }
                Socket("127.0.0.1",server.localPort).use { socket ->
                    socket.soTimeout=5000
                    val c=SecureLink.client(socket,code); c.send("offer"); assertEquals("answer",c.receive())
                }
                assertEquals("offer",f.get())
            } finally { pool.shutdownNow() }
        }
    }
    @Test fun wrongCodeRejected() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val pool=Executors.newSingleThreadExecutor()
            try {
                val f=pool.submit<Boolean> { server.accept().use { s -> s.soTimeout=2000; runCatching { SecureLink.server(s,newCode()) }.isFailure } }
                Socket("127.0.0.1",server.localPort).use { s -> s.soTimeout=2000; assertTrue(runCatching { SecureLink.client(s,newCode()) }.isFailure) }
                assertTrue(f.get())
            } finally { pool.shutdownNow() }
        }
    }
}
