package com.palmlink.app

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class TrustedWireTest {
    private val loopback=InetAddress.getByName("127.0.0.1")

    private fun exchange(pairing:String,credential:String,direct:Boolean,remember:Boolean=false,lookup:(String)->String?):Pair<SecureLink?,SecureLink?> {
        ServerSocket(0,1,loopback).use { server ->
            server.soTimeout=5000
            val pool=Executors.newSingleThreadExecutor()
            try {
                val host=pool.submit<SecureLink?> {
                    server.accept().use { s ->
                        s.soTimeout=3000
                        val link=runCatching { SecureLink.server(s,pairing,lookup) }.getOrNull()
                        if(link!=null) {
                            assertEquals("request",link.receive())
                            link.send("ready")
                        }
                        link
                    }
                }
                val client=Socket(loopback,server.localPort).use { s ->
                    s.soTimeout=3000
                    val link=runCatching { SecureLink.client(s,credential,direct,remember) }.getOrNull()
                    if(link!=null) {
                        link.send("request")
                        assertEquals("ready",link.receive())
                    }
                    link
                }
                return host.get(5,TimeUnit.SECONDS) to client
            } finally { pool.shutdownNow() }
        }
    }

    @Test fun initialPairingDerivesFreshCredentialAndIgnoresStore() {
        val code=newCode()
        var lookups=0
        val (host,client)=exchange(code,code,false) { lookups++; null }
        val secret=requireNotNull(host).trustSecret
        assertFalse(host.direct)
        assertFalse(requireNotNull(client).direct)
        assertTrue(validCode(secret) && secret!=code && secret==client.trustSecret)
        val again=exchange(code,code,false) { lookups++; null }
        assertTrue(requireNotNull(again.first).trustSecret!=secret)
        assertEquals(0,lookups)
    }

    @Test fun enrollmentIsKnownBeforeDisplayingAnyApprovalAction() {
        val code=newCode()
        val (host,client)=exchange(code,code,false,remember=true) { error("Manual pairing cannot use saved credentials") }
        assertTrue(requireNotNull(host).rememberRequested)
        assertTrue(requireNotNull(client).rememberRequested)
        assertFalse(host.direct)
        assertEquals(host.trustSecret,client.trustSecret)
        assertFalse(requireNotNull(exchange(code,code,false) { null }.first).rememberRequested)
    }

    @Test fun directModeUsesAuthenticatedSourceAndAgreesOnSavedCredential() {
        val code=newCode()
        val saved=requireNotNull(exchange(code,code,false) { null }.first).trustSecret
        var source:String?=null
        val (host,client)=exchange(newCode(),saved,true) { source=it; saved }
        assertEquals(loopback.hostAddress,source)
        assertTrue(requireNotNull(host).direct)
        assertTrue(requireNotNull(client).direct)
        assertTrue(host.trustSecret==saved && client.trustSecret==saved)
    }

    @Test fun directModeCannotFallBackToCurrentPairingCode() {
        val code=newCode()
        for(saved in listOf(null,newCode(),"invalid")) {
            val (host,client)=exchange(code,code,true) { saved }
            assertNull(host)
            assertNull(client)
        }
    }

    @Test fun manualPairingCannotUseDirectCredential() {
        val saved=newCode()
        val (host,client)=exchange(newCode(),saved,false) { saved }
        assertNull(host)
        assertNull(client)
    }
}
