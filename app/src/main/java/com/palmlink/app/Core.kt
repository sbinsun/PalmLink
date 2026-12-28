package com.palmlink.app

import java.io.*
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

fun tailnetIp(ip: String): Boolean {
    val p = ip.split(".")
    if (p.size != 4 || p.any { it.isEmpty() || it.length > 3 || it.any { c -> c !in '0'..'9' } || (it.length>1 && it[0]=='0') }) return false
    val n = p.map { it.toIntOrNull() ?: return false }
    return n.all { it in 0..255 } && n[0] == 100 && n[1] in 64..127
}
fun tailnetCandidate(s:String):Boolean {
    val p=s.trim().split(Regex("\\s+"))
    return p.size>=8 && tailnetIp(p[4]) && p[6]=="typ" && p[7]=="host"
}
private val rng = SecureRandom()
fun newCode(): String = ByteArray(16).also(rng::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
fun validCode(s:String) = s.length == 32 && s.all { it in "0123456789abcdef" }
private fun key(s:String): ByteArray {
    require(validCode(s)); return s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
private fun hmac(key:ByteArray, data:ByteArray):ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256")); doFinal(data)
}

/** Host permission: authenticated peer, live local media and a viewer first-frame
 * acknowledgement are separate prerequisites; none substitutes for local consent. */
class ControlGate {
    private var connected=false; private var sharing=false; private var viewerReady=false
    private var granted=false
    private var heartbeat=0L
    @Synchronized fun peer(value:Boolean) {
        connected=value
        if(!value) { viewerReady=false; sharing=false; granted=false }
    }
    @Synchronized fun share(value:Boolean) {
        sharing=value
        if(!value) { viewerReady=false; granted=false }
    }
    @Synchronized fun viewer(value:Boolean) {
        viewerReady=value && connected
        if(!viewerReady) granted=false
    }
    @Synchronized fun ready() = connected && sharing && viewerReady
    @Synchronized fun grant(now:Long) { granted=ready(); heartbeat=now }
    @Synchronized fun beat(now:Long) { if(granted && now>=heartbeat && now-heartbeat<=12_000) heartbeat=now else granted=false }
    @Synchronized fun revoke() { granted=false }
    @Synchronized fun allowed(now:Long) = ready() && granted && now >= heartbeat && now-heartbeat <= 12_000
}

data class Action(val kind:String, val coordinates:List<Float> = emptyList(),val duration:Long=0) {
    companion object {
        fun parse(s:String):Action? {
            if(s.length>100) return null
            val p=s.split(",")
            if(p.size==1 && p[0] in listOf("home","back","recents")) return Action(p[0])
            val count=when(p.firstOrNull()) {"tap","long"->2; "swipe"->4; else->return null}
            if(p.size!=(if(count==4) 6 else 3)) return null
            val nums=p.drop(1).take(count).map { it.toFloatOrNull() ?: return null }
            if(nums.any { !it.isFinite() || it !in 0f..1f }) return null
            val dur=if(count==4) p.last().toLongOrNull()?.takeIf {it in 100..1500} ?: return null else if(p[0]=="long") 650 else 70
            return Action(p[0],nums,dur)
        }
    }
}

/** Authenticated, ordered, encrypted, size-bounded channel over a single tailnet TCP connection. */
class SecureLink private constructor(
    private val input:DataInputStream, private val output:DataOutputStream,
    private val sendKey:ByteArray, private val recvKey:ByteArray,
    internal val direct:Boolean, internal val rememberRequested:Boolean, internal val trustSecret:String
) {
    private var tx=0L; private var rx=0L
    private fun cipher(mode:Int,k:ByteArray,n:Long):Cipher {
        require(n >= 0)
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode,SecretKeySpec(k,"AES"),GCMParameterSpec(128,ByteBuffer.allocate(12).putInt(0).putLong(n).array())); updateAAD("PalmLink/1".toByteArray()) }
    }
    @Synchronized fun send(message:String) {
        val bytes=message.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX)
        val encrypted=cipher(Cipher.ENCRYPT_MODE,sendKey,tx++).doFinal(bytes)
        output.writeInt(encrypted.size); output.write(encrypted); output.flush()
    }
    fun receive():String {
        val size=input.readInt(); require(size in 17..MAX+16) {"Invalid encrypted frame size"}
        val data=ByteArray(size); input.readFully(data)
        return cipher(Cipher.DECRYPT_MODE,recvKey,rx++).doFinal(data).toString(Charsets.UTF_8)
    }
    companion object {
        const val MAX=512*1024
        private val pairingMagic="PALMLINK1".toByteArray()
        private val saveMagic="PALMLINKS".toByteArray()
        private val directMagic="PALMLINKD".toByteArray()
        fun server(s:Socket,code:String):SecureLink = server(s,code) { null }
        fun client(s:Socket,code:String):SecureLink = client(s,code,false)
        internal fun server(s:Socket,code:String,lookup:(String)->String?):SecureLink =
            handshake(s,code,server=true,mode=pairingMagic,lookup=lookup)
        internal fun client(s:Socket,code:String,direct:Boolean,remember:Boolean=false):SecureLink {
            val mode=when { direct -> directMagic; remember -> saveMagic; else -> pairingMagic }
            return handshake(s,code,server=false,mode=mode) { null }
        }

        private fun handshake(s:Socket,code:String,server:Boolean,mode:ByteArray,lookup:(String)->String?):SecureLink {
            val i=DataInputStream(BufferedInputStream(s.getInputStream()))
            val o=DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            // Bind the mode to all authentication proofs and traffic keys. A failed direct
            // handshake must never try the QR code or reuse a client-supplied identity.
            val magic=if(server) ByteArray(pairingMagic.size).also { i.readFully(it) } else mode
            val direct=magic.contentEquals(directMagic)
            val remember=magic.contentEquals(saveMagic)
            require(direct || remember || magic.contentEquals(pairingMagic))
            val credential=if(server && direct) requireNotNull(lookup(requireNotNull(s.inetAddress.hostAddress))) else code
            val ps=key(credential)
            val a=ByteArray(32); val b=ByteArray(32)
            fun proof(label:String)=hmac(ps,magic+label.toByteArray()+a+b)
            fun write(bytes:ByteArray) { o.write(bytes); o.flush() }
            fun read(bytes:ByteArray) { i.readFully(bytes) }
            if(server) {
                read(a)
                rng.nextBytes(b); write(b); write(proof("host"))
                val p=ByteArray(32); read(p); require(MessageDigest.isEqual(p,proof("controller"))) {"Pairing failed"}
            } else {
                rng.nextBytes(a); write(magic); write(a); read(b)
                val p=ByteArray(32); read(p); require(MessageDigest.isEqual(p,proof("host"))) {"Pairing failed"}; write(proof("controller"))
            }
            val h=proof("host-to-controller"); val c=proof("controller-to-host")
            // Both peers derive the same independent credential for this pairing.
            // It is never sent, and storage still requires local consent in the app.
            val secret=if(direct) credential else proof("trusted-device-v1").copyOf(16)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return SecureLink(i,o,if(server)h else c,if(server)c else h,direct,remember,secret)
        }
    }
}
