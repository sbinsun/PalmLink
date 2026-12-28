package com.palmlink.app

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One authenticated session per listener, no wildcard bind and no LAN fallback. */
class Wire internal constructor(private val onReady:(String)->Unit, private val onMessage:(String)->Unit,private val onClosed:(String)->Unit, private val writer:ScheduledExecutorService=Executors.newSingleThreadScheduledExecutor()) {
    companion object { 
        const val PORT=38467
        // The host closes first on local stop. Rebind the same private endpoint
        // while a previous connection is in TIME_WAIT, without SO_REUSEPORT.
        internal fun newListener() = ServerSocket().apply { reuseAddress=true }
        private val closeTimer=Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r,"PalmLinkClose").apply { isDaemon=true }
        }
    }
    private val closed=AtomicBoolean(false)
    private val closing=AtomicBoolean(false)
    private val reader=Executors.newSingleThreadExecutor()
    @Volatile private var socket:Socket?=null
    @Volatile private var listener:ServerSocket?=null
    @Volatile private var link:SecureLink?=null
    @Volatile var endpoints:WireEndpoints?=null
        private set
    val isConnected:Boolean get()=link!=null && !closed.get() && !closing.get()

    internal val direct:Boolean get()=link?.direct==true
    internal val rememberRequested:Boolean get()=link?.rememberRequested==true
    internal val trustSecret:String? get()=link?.trustSecret

    private fun verifyPath(s:Socket,local:String,expectedPeer:String?=null):WireEndpoints {
        val peer=s.inetAddress.hostAddress.orEmpty()
        require(s.localAddress.hostAddress==local && (expectedPeer==null || peer==expectedPeer))
        return WireEndpoints(local,peer)
    }

    private fun listen(ip:String,code:String,lookup:(String)->String?,onStage:(String)->Unit):SecureLink {
        val srv=newListener().also { listener=it }
        return srv.use {
            check(!closed.get())
            srv.bind(InetSocketAddress(InetAddress.getByName(ip),PORT),1)
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120)
            // A revoked device can still pair manually during the original window.
            // Only pre-auth failures are retryable, never a stopped/accepted session.
            for(attempt in 1..3) {
                check(!closed.get())
                val remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime())
                if(remaining<=0) throw java.net.SocketTimeoutException()
                srv.soTimeout=remaining.toInt()
                val s=srv.accept().also { socket=it }
                if(closed.get()) { s.close(); throw java.net.SocketException() }
                try {
                    val path=verifyPath(s,ip)
                    s.tcpNoDelay=true; s.soTimeout=10_000
                    onStage("收到连接请求，正在验证设备")
                    val secure=SecureLink.server(s,code,lookup)
                    if(System.nanoTime()-deadline>=0) throw java.net.SocketTimeoutException()
                    endpoints=path
                    return@use secure
                } catch(e:Exception) {
                    s.close()
                    socket=null
                    if(closed.get() || (e !is IllegalArgumentException && e !is java.io.IOException)) throw e
                    if(attempt<3) onStage("验证未完成，请在倒计时内重新扫码配对。")
                }
            }
            throw IllegalArgumentException("Pairing attempts exhausted")
        }
    }

    internal fun start(ip:String,code:String,host:Boolean,path:TailnetPath,direct:Boolean=false,remember:Boolean=false,
                       lookup:(String)->String?={null},onStage:(String)->Unit={}) {
        require(tailnetIp(ip) && validCode(code))
        require(if(host) path.localIp==ip else path.localIp!=ip)
        reader.execute {
            try {
                val secure=if(host) {
                    listen(ip,code,lookup,onStage).also { listener=null }
                } else {
                    val s=Socket().also { socket=it }
                    if(closed.get()) { s.close(); return@execute }
                    onStage("正在联系共享端，请确认对方已开启共享")
                    path.bind(s)
                    s.connect(InetSocketAddress(ip,PORT),10_000)
                    val verified=verifyPath(s,path.localIp,ip)
                    s.tcpNoDelay=true; s.soTimeout=10_000
                    onStage(if(direct) "已联系共享端，正在验证可信设备" else "已联系共享端，正在验证配对码")
                    SecureLink.client(s,code,direct,remember).also { endpoints=verified }
                }
                val s=requireNotNull(socket)
                if(closed.get() || closing.get()) { s.close(); return@execute }
                link=secure
                s.soTimeout=15_000
                onReady(requireNotNull(endpoints).peerIp)
                writer.scheduleAtFixedRate({ if(isConnected) sendNow("ping") },0,4,TimeUnit.SECONDS)
                var bucket=System.nanoTime()
                var received=0
                while(!closed.get() && !closing.get()) {
                    val m=secure.receive()
                    val now=System.nanoTime()
                    if(now-bucket>=1_000_000_000L){bucket=now;received=0}
                    require(++received<=120) {"Message rate exceeded"}
                    if(!closed.get() && !closing.get()) onMessage(m)
                }
            } catch(e:Exception) {
                if(!closed.get() && !closing.get()) {
                    val reason=when {
                        e is java.net.BindException -> "无法绑定该本机地址。请确认 Tailscale 已连接，地址属于本机，且没有其他共享会话。"
                        e is SecurityException -> "网络权限不足，请检查系统设置。"
                        e is java.net.SocketTimeoutException && link==null && host -> "配对等待已过期，请重新开始共享。"
                        link==null && !host && socket?.isConnected!=true -> "未能联系共享端。请检查两端 Tailscale、地址和网络访问规则，确认对方正在等待连接。"
                        link==null && remember && e is java.io.IOException -> "对方未完成验证。请确认两端已安装相同新版，仍在等待共享，网络可用。"
                        link==null && direct -> "未能验证可信设备。请检查网络及双方版本，或重新扫码配对。"
                        link==null && host && e is IllegalArgumentException -> "多次设备验证失败，已停止等待。请重新开启共享。"
                        e is java.net.SocketTimeoutException -> "连接超时。请检查 Tailscale 网络并重试。"
                        e is java.io.EOFException || e is java.net.SocketException -> if(link==null) "配对未完成。请检查网络和共享状态，重新扫码配对。" else "对方断开或网络中断，请确认共享端状态后重试。"
                        e is IllegalArgumentException -> if(link==null) "配对认证失败。请核对地址和配对码，或重新扫码。" else "会话校验失败，连接已断开。"
                        else -> "安全连接无法继续。请重新开启共享并配对。"
                    }
                    close(reason)
                }
            }
        }
    }
    fun send(message:String) {
        if(isConnected) runCatching { writer.execute { sendNow(message) } }
    }
    private fun sendNow(message:String) {
        if(closed.get() || closing.get()) return
        try { link?.send(message) } catch(e:Exception) { close("网络发送失败，请重新配对。") }
    }
    fun closeAfterNotice(message:String, reason:String) {
        if(closed.get() || !closing.compareAndSet(false,true))return
        // Independent deadline: a stalled TCP writer cannot delay closing the socket.
        closeTimer.schedule({close(reason)},500,TimeUnit.MILLISECONDS)
        runCatching {
            writer.execute {
                try { if(!closed.get()) link?.send(message) }
                catch(_:Exception) {}
                finally { close(reason) }
            }
        }.onFailure { close(reason) }
    }
    fun close(reason:String="已断开") {
        if(!closed.compareAndSet(false,true)) return
        runCatching { listener?.close() }; runCatching { socket?.close() }
        reader.shutdownNow(); writer.shutdownNow()
        onClosed(reason)
    }
}
