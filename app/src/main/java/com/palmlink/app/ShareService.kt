package com.palmlink.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.*
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import kotlin.math.min
import kotlinx.coroutines.*

object HostState {
    val status=mutableStateOf("未共享")
    val code=mutableStateOf("")
    val active=mutableStateOf(false)
    val rememberRequested=mutableStateOf(false)
    val trustStatus=mutableStateOf("")
    val pending=mutableStateOf(false)
    val streaming=mutableStateOf(false)
    val control=mutableStateOf(false)
    val access=mutableStateOf(false)
    val address=mutableStateOf("")
    val peer=mutableStateOf("")
    val remaining=mutableStateOf(0)
    val connectedAt=mutableStateOf(0L)
}

@Suppress("DEPRECATION")
class ShareService:Service() {
    companion object {
        @Volatile var current:ShareService?=null
            private set
        const val STOP="com.palmlink.app.STOP"
        const val CHANNEL="PalmLink visible session"
        const val NOTIFICATION=391
    }
    private val main=Handler(Looper.getMainLooper())
    private val gate=ControlGate()
    private var wire:Wire?=null
    private var tailnetPath:TailnetPath?=null
    private var rtc:Rtc?=null
    private var projectionData:Intent?=null
    private var stopped=false
    private val trust by lazy { TrustedDevices(applicationContext) }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var saveAfterFrame=false
    private var peerReady=false
    private var videoConnected=false
    private var deadline=0L
    private var initialRotation=0
    private var lastAction=0L
    private var screenW=0; private var screenH=0
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val power by lazy { getSystemService(POWER_SERVICE) as PowerManager }
    private val lock by lazy { getSystemService(KEYGUARD_SERVICE) as KeyguardManager }
    private val check=object:Runnable {
        override fun run() {
            if(stopped) return
            if(!notificationsVisible()) { end("通知权限已关闭，请开启通知后重试。","permission"); return }
            if(tailnetPath?.stillPresent(this@ShareService)!=true) { end("Tailscale VPN 路径已断开，请重新连接 VPN 后配对。","network"); return }
            if(!safeDevice()) { end("屏幕已锁定，共享结束。解锁后请重新授权。","locked"); return }
            if(windowManager.defaultDisplay.rotation!=initialRotation) { end("共享端屏幕方向改变，请重新授权。","rotation"); return }
            HostState.remaining.value=((deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0L)/1000).toInt()
            if(SystemClock.elapsedRealtime()>deadline && !videoConnected) {
                if(rtc!=null) end("未收到控制端首帧确认。请检查 Tailscale、由本机打开普通应用，并确认两端都是支持首帧确认的新版。","viewer_ready")
                else end("配对已过期，请重新配对。","expired")
                return
            }
            if(HostState.control.value && (!gate.allowed(SystemClock.elapsedRealtime()) || PalmAccessibility.current==null)) revoke()
            main.postDelayed(this,500)
        }
    }
    private val screenReceiver=object:BroadcastReceiver() {
        override fun onReceive(c:Context,i:Intent) { end("屏幕已锁定，共享结束。解锁后请重新授权。","locked") }
    }
    private fun notificationsVisible():Boolean {
        val nm=getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    private fun safeDevice()=power.isInteractive && !lock.isKeyguardLocked
    override fun onBind(i:Intent?)=null
    override fun onCreate() {
        super.onCreate(); current=this
        val nm=getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL,"PalmLink 正在共享",NotificationManager.IMPORTANCE_HIGH).apply { description="显示共享或控制状态，可立即停止" })
        HostState.access.value=PalmAccessibility.current!=null
        if(Build.VERSION.SDK_INT>=33) registerReceiver(screenReceiver,IntentFilter(Intent.ACTION_SCREEN_OFF),RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver,IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
    override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int {
        if(i?.action==STOP) { end("本机已停止共享","stopped");return START_NOT_STICKY }
        if(HostState.active.value) return START_NOT_STICKY
        try {
            val nm=getSystemService(NotificationManager::class.java)
            require(nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE) {"通知已禁用"}
            val ip=i?.getStringExtra("ip") ?: error("缺少本机地址")
            require(tailnetIp(ip))
            val path=TailnetPath.resolve(this,ip)
            if(path==null) {
                end("该地址未分配给本机活动 VPN，请确认 Tailscale 已连接，且本机地址正确。","network")
                return START_NOT_STICKY
            }
            tailnetPath=path
            projectionData=if(Build.VERSION.SDK_INT>=33) i.getParcelableExtra("projection",Intent::class.java) else i.getParcelableExtra("projection")
            require(projectionData!=null && safeDevice())
            HostState.trustStatus.value=""
            HostState.rememberRequested.value=false
            startForeground(NOTIFICATION,notification("等待配对 · 已信任设备可直连查看"),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            HostState.active.value=true; HostState.address.value=ip; HostState.peer.value=""; HostState.status.value="等待控制端连接"; HostState.remaining.value=120
            val code=newCode()
            HostState.code.value=code
            initialRotation=windowManager.defaultDisplay.rotation
            deadline=SystemClock.elapsedRealtime()+120_000
            val w=Wire(
                onReady={ source-> main.post { if(!stopped) authenticated(source) } },
                onMessage={ m->main.post { if(!stopped) handle(m) } },
                onClosed={ reason->main.post { end(reason) } })
            val approvedViewers=i?.getStringArrayExtra("viewers")?.toSet().orEmpty()
            wire=w
            w.start(ip,code,true,path,lookup={ source -> if(source in approvedViewers)trust.load(true,source) else null },onStage={ stage ->
                main.post { if(!stopped && !peerReady) HostState.status.value=stage }
            })
            main.post(check)
        } catch(e:Exception) { end("无法启动共享，请检查本机 Tailscale 地址、通知及录屏授权。","permission") }
        return START_NOT_STICKY
    }
    private fun notification(message:String):Notification {
        val stop=PendingIntent.getService(this,1,Intent(this,ShareService::class.java).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,2,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setContentTitle("PalmLink · ${if(HostState.control.value) "远程操作已授权" else "屏幕共享会话"}")
            .setContentText(message).setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(open).setDeleteIntent(stop).addAction(Notification.Action.Builder(null,"立即停止",stop).build()).build()
    }
    private fun updateNotification() {
        if(!stopped) runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(HostState.status.value)) }.onFailure { end("无法显示共享通知") }
    }
    private fun authenticated(source:String) {
        val session=wire ?: return
        if(!session.isConnected || SystemClock.elapsedRealtime()>=deadline) { end("等待已结束","expired"); return }
        HostState.peer.value=source
        HostState.code.value=""
        peerReady=true
        gate.peer(true)
        if(!session.direct) {
            // Set the choice before displaying any action, so a late packet
            // cannot move a persistent grant under a finger about to tap once.
            HostState.rememberRequested.value=session.rememberRequested
            HostState.pending.value=true
            if(session.rememberRequested)session.send("""{"type":"pending"}""")
            HostState.status.value="收到查看请求，请打开 PalmLink 确认"
            deadline=SystemClock.elapsedRealtime()+60_000
            updateNotification()
            return
        }
        // Direct viewing is possible only inside a locally started, visible share.
        // Never restore a previous control grant or reuse a projection token.
        HostState.status.value="正在复核已信任设备"
        scope.launch {
            val currentSecret=withContext(Dispatchers.IO) { trust.load(true,source) }
            if(stopped || wire!==session) return@launch
            if(currentSecret==null || currentSecret!=session.trustSecret) {
                end("该设备的信任已失效，请重新配对。","untrusted")
                return@launch
            }
            HostState.trustStatus.value="已信任设备直连 · 仅查看"
            beginViewing()
        }
    }

    /** Only an explicit local action on the incoming request may create trust. */
    fun acceptShare(remember:Boolean=false) {
        if(stopped || !peerReady || !HostState.pending.value || wire?.direct!=false) return
        if(remember && !HostState.rememberRequested.value) return
        saveAfterFrame=remember
        beginViewing()
    }

    private fun beginViewing() {
        if(stopped || !peerReady || rtc!=null) return
        if(wire?.isConnected!=true || !safeDevice() || !notificationsVisible() ||
            SystemClock.elapsedRealtime()>=deadline || tailnetPath?.stillPresent(this)!=true) {
            end("共享条件已变化，请检查网络、通知和锁屏状态后重试。")
            return
        }
        try {
            val data=projectionData ?: error("授权已失效")
            projectionData=null
            if(Build.VERSION.SDK_INT>=30) {
                val bounds=windowManager.maximumWindowMetrics.bounds
                screenW=bounds.width(); screenH=bounds.height()
            } else {
                val metrics=DisplayMetrics(); windowManager.defaultDisplay.getRealMetrics(metrics)
                screenW=metrics.widthPixels; screenH=metrics.heightPixels
            }
            require(screenW>0 && screenH>0)
            val scale=min(1.0,1280.0/maxOf(screenW,screenH))
            val w=(screenW*scale).toInt()/2*2; val h=(screenH*scale).toInt()/2*2
            HostState.pending.value=false
            HostState.status.value="正在建立视频 · 仅查看"
            deadline=SystemClock.elapsedRealtime()+45_000
            val r=Rtc(this,requireNotNull(wire?.endpoints),{ wire?.send(it) },{ reason->end(reason,MediaFailure.entries.firstOrNull{it.message==reason}?.reason?:"stopped") },{ ok->
                gate.share(ok)
                if(!ok) { videoConnected=false; HostState.streaming.value=false; revoke() }
                else {
                    if(!gate.ready()) { HostState.status.value="本机视频已就绪，等待控制端收到首帧"; updateNotification() }
                    publishMediaReady()
                }
            },{_,_->})
            rtc=r
            wire?.send(JSONObject().put("type","accepted").put("width",screenW).put("height",screenH).put("remember",saveAfterFrame).put("viewerReadyRequired",true).toString())
            r.startCapture(data,w,h,screenW,screenH)
            updateNotification()
        } catch(e:Exception) { end("屏幕共享授权失效，请重新允许系统录屏。","permission") }
    }
    /** Both local media and the authenticated viewer's decoded first-frame acknowledgement
     * must be ready before a host displays the connected state or permits local grant. */
    private fun publishMediaReady() {
        if(stopped || videoConnected || !gate.ready()) return
        videoConnected=true
        HostState.streaming.value=true
        HostState.connectedAt.value=System.currentTimeMillis()
        HostState.status.value=if(wire?.direct==true) "已信任设备正在查看" else "正在共享 · 仅查看"
        updateNotification()
        if(saveAfterFrame && !stopped) {
            saveAfterFrame=false
            val session=wire ?: return
            val secret=session.trustSecret ?: return
            val source=HostState.peer.value
            scope.launch {
                val saved=withContext(Dispatchers.IO) { trust.save(true,source,secret) }
                if(stopped || wire!==session) return@launch
                HostState.trustStatus.value=if(saved)"已信任此设备，下次可直接查看" else "未能保存信任，下次仍需配对"
                session.send(JSONObject().put("type","trust_result").put("saved",saved).toString())
            }
        }
    }
    /** A separate, local, per-session explicit permission. */
    fun grant() {
        if(stopped || !videoConnected || !gate.ready() || !safeDevice() || PalmAccessibility.current==null) return
        gate.grant(SystemClock.elapsedRealtime())
        HostState.control.value=true; HostState.status.value="正在共享 · 已允许操作"
        wire?.send("""{"type":"control","allowed":true}"""); updateNotification()
    }
    fun revoke() {
        gate.revoke(); HostState.control.value=false
        if(videoConnected) HostState.status.value="正在共享 · 仅查看"
        wire?.send("""{"type":"control","allowed":false}"""); updateNotification()
    }
    private fun handle(raw:String) {
        try {
            val now=SystemClock.elapsedRealtime()
            if(raw=="ping") { gate.beat(now); return }
            val m=JSONObject(raw)
            when(m.optString("type")) {
                "ice","answer" -> rtc?.receive(m) ?: error("未确认共享")
                "viewer_ready" -> {
                    // It is not sufficient to have an authenticated socket: the local owner
                    // must already have allowed capture, and the Rtc must exist.
                    if(peerReady && !HostState.pending.value && projectionData==null && rtc!=null) {
                        gate.viewer(true)
                        publishMediaReady()
                    }
                }
                "stop" -> end("控制端已断开")
                "action" -> {
                    if(!safeDevice() || !notificationsVisible()) { end("设备已锁定或通知已关闭"); return }
                    if(tailnetPath?.stillPresent(this)!=true) { end("Tailscale VPN 路径已断开，请重新配对。","network"); return }
                    if(wire?.isConnected!=true || !gate.allowed(now) || !videoConnected || now-lastAction<100) return
                    val a=Action.parse(m.getString("action")) ?: return
                    lastAction=now
                    PalmAccessibility.current?.perform(a,screenW,screenH) ?: revoke()
                }
                else->end("不支持的消息")
            }
        } catch(e:Exception) { end("会话协议异常，已终止") }
    }
    fun reject() { if(HostState.pending.value) end("已拒绝本次查看请求。","rejected") }
    fun end(reason:String,remoteReason:String="stopped") {
        if(stopped) return; stopped=true; gate.revoke(); gate.share(false); gate.peer(false)
        scope.cancel()
        HostState.rememberRequested.value=false; HostState.trustStatus.value=""
        HostState.control.value=false; HostState.pending.value=false; HostState.streaming.value=false
        HostState.active.value=false; HostState.code.value=""; HostState.peer.value=""; HostState.remaining.value=0; HostState.connectedAt.value=0L; HostState.status.value=reason
        main.removeCallbacksAndMessages(null)
        wire?.let { if(it.isConnected)it.closeAfterNotice(JSONObject().put("type","closed").put("reason",remoteReason).toString(),reason) else it.close(reason) }; wire=null; rtc?.close(); rtc=null; projectionData=null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onConfigurationChanged(newConfig:Configuration) { super.onConfigurationChanged(newConfig); if(windowManager.defaultDisplay.rotation!=initialRotation) end("屏幕方向变化，请重新授权") }
    override fun onTaskRemoved(rootIntent:Intent?) { end("共享任务已关闭") }
    override fun onDestroy() {
        end("共享服务已结束"); runCatching { unregisterReceiver(screenReceiver) }; if(current===this) current=null
        super.onDestroy()
    }
}
