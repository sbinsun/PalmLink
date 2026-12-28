package com.palmlink.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min

class Controller(private val context:Context) {
    internal var persistTrust:(String,String)->Unit={_,_->}
    internal val trustNotice=mutableStateOf("")
    internal val failure=mutableStateOf("")
    internal var rememberDevice=false
        private set
    internal var direct=false
        private set
    private var trustRequested=false
    private val main=Handler(Looper.getMainLooper())
    val status=mutableStateOf("未连接")
    val active=mutableStateOf(false)
    val connected=mutableStateOf(false)
    val allowed=mutableStateOf(false)
    val rtc=mutableStateOf<Rtc?>(null)
    val peerAddress=mutableStateOf("")
    val localAddress=mutableStateOf("")
    val connectedAt=mutableStateOf(0L)
    val frameSize=mutableStateOf(0 to 0)
    @Volatile private var frameW=0; @Volatile private var frameH=0
    @Volatile private var lastFrame=0L
    private var hostGrant=false
    private var projectedW=0; private var projectedH=0
    @Volatile private var generation=0
    private var wire:Wire?=null
    private var startX=0f; private var startY=0f; private var downTime=0L; private var validDown=false

    fun connect(ip:String,code:String,remember:Boolean=false,direct:Boolean=false):Boolean {
        failure.value=""
        if(active.value||!tailnetIp(ip)||!validCode(code)) return false
        val path=TailnetPath.resolve(context)
        if(path==null || path.localIp==ip) {
            status.value=if(path==null) "请求未发出。请先连接 Tailscale，并确认本机只有一个可用的 VPN 地址。"
                else "请求未发出。填写的是本机地址，请改用共享手机的 Tailscale 地址。"
            return false
        }
        peerAddress.value=ip; localAddress.value=path.localIp
        val gen=++generation
        rememberDevice=remember || direct
        this.direct=direct
        trustRequested=remember && !direct
        trustNotice.value=""
        active.value=true; status.value="正在联系共享手机，请保持对方的共享页开启"
        val w=Wire(
            onReady={_->main.post {
                if(gen==generation) {
                    status.value=if(direct)"已连接，正在复核信任" else "配对码已验证，等待共享端确认"
                }
            }},
            onMessage={raw->main.post { if(gen==generation) handle(raw,gen) }},
            onClosed={why->main.post { if(gen==generation) end(why) }})
        wire=w
        w.start(ip,code,false,path,direct=direct,remember=trustRequested,onStage={ stage ->
            main.post { if(gen==generation && rtc.value==null) status.value=stage }
        })
        val pathWatch=object:Runnable {
            override fun run() {
                if(gen!=generation) return
                val lock=context.getSystemService(android.app.KeyguardManager::class.java)
                val power=context.getSystemService(android.os.PowerManager::class.java)
                if(!power.isInteractive || lock.isKeyguardLocked) {
                    end("控制端已锁屏，请重新配对。"); return
                }
                if(!path.stillPresent(context)) { end("Tailscale VPN 路径已断开，请重新连接 VPN 后配对。"); return }
                main.postDelayed(this,1000)
            }
        }
        main.post(pathWatch)
        main.postDelayed({ if(gen==generation&&!connected.value) end("连接超时。请确认共享端仍在等待并检查两端的 Tailscale 网络。") },180_000)
        return true
    }
    private fun handle(raw:String,gen:Int) {
        if(raw=="ping") return
        try {
            val m=JSONObject(raw)
            when(m.optString("type")) {
                "pending" -> if(trustRequested && rtc.value==null) {
                    status.value="对方已收到请求，请在共享手机上选择是否信任"
                }
                "trust_result" -> {
                    if(trustRequested && connected.value && !direct) {
                        trustRequested=false
                        val secret=wire?.trustSecret
                        if(m.optBoolean("saved") && secret!=null) persistTrust(peerAddress.value,secret)
                        else trustNotice.value="未能保存直连权限，下次请重新配对"
                    }
                }
                "accepted"->{
                    require(rtc.value==null)
                    if(trustRequested && !m.optBoolean("remember")) {
                        trustRequested=false
                        trustNotice.value="仅本次查看 · 本次未新增信任"
                    }
                    projectedW=m.getInt("width"); projectedH=m.getInt("height")
                    require(projectedW in 1..10000 && projectedH in 1..10000)
                    val sessionWire=requireNotNull(wire)
                    val viewerReadyRequired=m.optBoolean("viewerReadyRequired",false)
                    rtc.value=Rtc(context,requireNotNull(sessionWire.endpoints),{if(gen==generation)sessionWire.send(it)},{why->if(gen==generation)end(why)},{ ok->
                        if(gen==generation) {
                            val firstReady=ok && !connected.value
                            connected.value=ok
                            if(firstReady) {
                                if(direct)trustNotice.value="已验证信任 · 直连成功"
                                connectedAt.value=System.currentTimeMillis()
                                if(viewerReadyRequired)sessionWire.send("""{"type":"viewer_ready"}""")
                            }
                            allowed.value=ok && hostGrant
                            if(!allowed.value)resetTouch()
                            status.value=if(allowed.value)"已连接 · 本机可操作" else if(ok)"已连接 · 只读" else "视频连接中断"
                        }
                    },{w,h->if(gen==generation){if(frameW!=w||frameH!=h)main.post{if(gen==generation)frameSize.value=w to h}; frameW=w; frameH=h; lastFrame=SystemClock.elapsedRealtime()}})
                    status.value="共享端已同意，正在建立视频"
                }
                "offer","ice" -> rtc.value?.receive(m) ?: error("共享尚未确认")
                "control"-> {
                    hostGrant=m.optBoolean("allowed"); allowed.value=hostGrant && connected.value; if(!allowed.value)resetTouch()
                    status.value=if(!connected.value)"共享端已同意，正在建立视频" else if(allowed.value)"已连接 · 本机可操作" else "已连接 · 只读"
                }
                "stop"->end("共享端已停止会话")
                "closed"->end(when(m.optString("reason")){
                    "untrusted"->"信任已失效，请重新配对。"
                    "rejected"->"对方拒绝了查看请求。如需连接，请与对方确认后重新配对。"
                    "expired"->"配对已过期，请让对方生成新配对码。"
                    "locked"->"共享端已锁屏。请由对方解锁并重新开启共享。"
                    "rotation"->"共享端屏幕方向改变，请重新授权。"
                    "permission"->"共享端权限已关闭，请由对方检查系统授权。"
                    "network"->"共享端 VPN 路径已断开，请确认双方 Tailscale 已连接且未排除 PalmLink。"
                    "viewer_ready"->"共享端未收到首帧确认。请双方使用支持首帧确认的新版，并由共享端本人切换到普通应用后重试。"
                    else->MediaFailure.entries.firstOrNull{it.reason==m.optString("reason")}?.message?:"共享端已停止会话。如需继续，请重新配对。"
                })
                else->end("不支持的会话消息")
            }
        } catch(e:Exception) { end("视频建立失败，请确认双方 Tailscale 网络后重新配对。") }
    }
    fun action(value:String) {
        if(active.value && connected.value && allowed.value && SystemClock.elapsedRealtime()-lastFrame in 0..2000 && lastFrame>0 && Action.parse(value)!=null) {
            wire?.send(JSONObject().put("type","action").put("action",value).toString())
        }
    }
    private fun normalize(x:Float,y:Float,v:View)=fitPoint(x,y,v.width,v.height,frameW,frameH,projectedW,projectedH)
    fun resetTouch() { validDown=false }
    fun touch(v:View,e:MotionEvent):Boolean {
        if(!allowed.value || !connected.value) { validDown=false;return false }
        if(e.pointerCount!=1) {validDown=false;return true}
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                validDown=normalize(e.x,e.y,v)!=null
                startX=e.x;startY=e.y;downTime=e.eventTime
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN -> validDown=false
            MotionEvent.ACTION_UP -> {
                if(!validDown) return true
                validDown=false
                val a=normalize(startX,startY,v) ?: return true
                val b=normalize(e.x,e.y,v) ?: return true
                val duration=e.eventTime-downTime
                val dist=hypot(e.x-startX,e.y-startY)
                val threshold=12*v.resources.displayMetrics.density
                if(dist>threshold) action("swipe,${a.first},${a.second},${b.first},${b.second},${duration.coerceIn(100,1500)}")
                else action("${if(duration>=500)"long" else "tap"},${a.first},${a.second}")
                v.performClick()
            }
        }
        return true
    }
    fun end(why:String="本机已断开") {
        if(active.value && !connected.value && why!="本机已断开") failure.value=why
        trustRequested=false
        generation++; allowed.value=false; connected.value=false;active.value=false
        wire?.let{if(it.isConnected)it.closeAfterNotice("""{"type":"stop"}""",why) else it.close(why)};wire=null
        rtc.value?.close();rtc.value=null
        frameW=0;frameH=0;projectedW=0;projectedH=0;validDown=false;lastFrame=0;hostGrant=false
        connectedAt.value=0L;frameSize.value=0 to 0;localAddress.value="";main.removeCallbacksAndMessages(null);status.value=why
    }
}
