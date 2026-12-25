package com.palmlink.app

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One connection, no reconnection, no wildcard bind and no LAN fallback. */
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

    internal fun start(ip:String,code:String,host:Boolean,path:TailnetPath) {
        require(tailnetIp(ip) && validCode(code))
        require(if(host) path.localIp==ip else path.localIp!=ip)
        reader.execute {
            try {
                val s=if(host) {
                    val srv=newListener().also { listener=it }
                    if(closed.get()) { srv.close(); return@execute }
                    srv.bind(InetSocketAddress(InetAddress.getByName(ip),PORT),1)
                    srv.soTimeout=120_000
                    srv.accept().also { socket=it; srv.close(); listener=null }
                } else {
                    Socket().also { socket=it; if(closed.get()) { it.close(); return@execute }; path.bind(it); it.connect(InetSocketAddress(ip,PORT),10_000) }
                }
                if(closed.get()) { s.close(); return@execute }
                val local=s.localAddress.hostAddress.orEmpty()
                val peer=s.inetAddress.hostAddress.orEmpty()
                require(local==path.localIp && (host || peer==ip) && tailnetIp(peer) && peer!=local) {
                    "连接没有使用 Tailscale IPv4，已拒绝"
                }
                s.tcpNoDelay=true; s.soTimeout=10_000
                val secure=if(host) SecureLink.server(s,code) else SecureLink.client(s,code)
                if(closed.get() || closing.get()) { s.close(); return@execute }
                endpoints=WireEndpoints(local,peer)
                link=secure
                s.soTimeout=15_000
                onReady(s.inetAddress.hostAddress ?: "")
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
                    val reason=when(e) {
                        is java.net.BindException -> "无法绑定该本机地址。请确认 Tailscale 已连接，地址属于本机，且没有其他共享会话。"
                        is java.net.ConnectException, is java.net.NoRouteToHostException, is java.net.UnknownHostException -> "连接不到共享端。请确认双方 Tailscale 在线、地址正确且共享端正在等待。"
                        is java.net.SocketTimeoutException -> if(host && link==null) "配对等待已过期，请重新开始共享。" else "连接超时。请检查 Tailscale 网络并使用新配对码重试。"
                        is java.io.EOFException, is java.net.SocketException -> if(link==null) "配对未完成。可能是配对码不匹配、对方取消或网络中断，请使用新配对码。" else "对方断开或网络中断，请确认共享端状态后重新配对。"
                        is SecurityException -> "网络权限不足，请检查系统设置。"
                        is IllegalArgumentException -> if(link==null) "配对认证失败。请核对地址并使用共享端新生成的配对码。" else "会话校验失败，连接已断开。"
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
