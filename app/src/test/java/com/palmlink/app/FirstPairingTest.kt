package com.palmlink.app

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class FirstPairingTest {
    @Test fun localCaptureAndLocalConsentCannotGrantBeforeViewerFirstFrame() {
        val gate=ControlGate()
        gate.peer(true)
        gate.share(true)
        gate.grant(1)
        assertFalse("Host capture alone must not enable control",gate.allowed(2))
    }

    @Test fun acknowledgementMayArriveBeforeHostMediaButCannotGrantOnItsOwn() {
        val gate=ControlGate()
        gate.peer(true)
        gate.viewer(true)
        assertFalse(gate.ready())
        gate.grant(1)
        gate.share(true)
        assertTrue(gate.ready())
        assertFalse("previous premature consent must not carry over",gate.allowed(2))
        gate.grant(3)
        assertTrue(gate.allowed(4))
        gate.revoke()
        gate.beat(5)
        assertFalse(gate.allowed(6))
    }

    @Test fun losesReadinessOnRouteOrMediaLoss() {
        val gate=ControlGate()
        gate.peer(true); gate.share(true); gate.viewer(true); gate.grant(1)
        assertTrue(gate.allowed(2))
        gate.peer(false); gate.peer(true); gate.share(true)
        assertFalse(gate.ready())
        gate.viewer(true)
        assertFalse(gate.allowed(3))
        gate.grant(4); assertTrue(gate.allowed(5))
        gate.share(false); gate.share(true)
        assertFalse(gate.ready())
    }

    /** Actual encrypted TCP in both directions, synthetic frame, ICE and consent events.
     * No Tailscale, native WebRTC, MediaProjection or remote input is exercised. */
    @Test fun duplexPairingFirstFrameConsentAndRevocation() {
        val code=newCode()
        val executor=Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0,1,InetAddress.getLoopbackAddress()).use { listener ->
                val host=executor.submit {
                    listener.accept().use { socket ->
                        socket.soTimeout=5000
                        val wire=SecureLink.server(socket,code)
                        val gate=ControlGate()
                        gate.peer(true)
                        wire.send("""{"type":"accepted","width":720,"height":1280,"viewerReadyRequired":true}""")
                        gate.share(true) // synthetic local capture + ICE
                        assertEquals("action-before-first-frame",wire.receive())
                        assertFalse(gate.ready()); assertFalse(gate.allowed(1))
                        wire.send("ignored")
                        assertEquals("""{"type":"viewer_ready"}""",wire.receive())
                        gate.viewer(true)
                        assertTrue(gate.ready()); assertFalse(gate.allowed(2))
                        wire.send("view-only")
                        assertEquals("action-before-grant",wire.receive())
                        assertFalse(gate.allowed(3))
                        gate.grant(4) // synthetic explicit local authorization
                        wire.send("control:true")
                        assertEquals("tap,0.5,0.5",wire.receive())
                        assertTrue(gate.allowed(5))
                        assertEquals("tap",Action.parse("tap,0.5,0.5")?.kind)
                        gate.revoke()
                        wire.send("control:false")
                        assertEquals("tap,0.5,0.5",wire.receive())
                        assertFalse(gate.allowed(6))
                        gate.peer(false)
                        wire.send("closed")
                        assertFalse(gate.ready())
                    }
                }
                Socket(InetAddress.getLoopbackAddress(),listener.localPort).use { socket ->
                    socket.soTimeout=5000
                    val wire=SecureLink.client(socket,code)
                    assertEquals("""{"type":"accepted","width":720,"height":1280,"viewerReadyRequired":true}""",wire.receive())
                    wire.send("action-before-first-frame")
                    assertEquals("ignored",wire.receive())
                    wire.send("""{"type":"viewer_ready"}""")
                    assertEquals("view-only",wire.receive())
                    wire.send("action-before-grant")
                    assertEquals("control:true",wire.receive())
                    wire.send("tap,0.5,0.5")
                    assertEquals("control:false",wire.receive())
                    wire.send("tap,0.5,0.5")
                    assertEquals("closed",wire.receive())
                }
                host.get(6,TimeUnit.SECONDS)
            }
        } finally { executor.shutdownNow() }
    }
}
