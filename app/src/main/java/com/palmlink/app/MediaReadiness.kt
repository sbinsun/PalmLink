package com.palmlink.app

/** Main-thread-only media readiness, independent of Android and native WebRTC.
 * A decoded video frame is evidence of media delivery, not evidence that pixels
 * are visible: secure windows may correctly produce black frames. */
internal class MediaReadiness {
    private var dtls=false
    private var path=false
    private var frameSeen=false
    val ready get()=dtls && path && frameSeen
    fun dtlsConnected() { dtls=true }
    fun pathVerified(verified:Boolean) { path=verified }
    fun frame(width:Int,height:Int) { if(width>0 && height>0)frameSeen=true }
    fun timeout():MediaFailure?=when {
        !dtls -> MediaFailure.TRANSPORT
        !path -> MediaFailure.PATH
        !frameSeen -> MediaFailure.NO_FRAME
        else -> null
    }
}

/** Fixed user-facing diagnostic codes; no addresses, SDP or exception details. */
internal enum class MediaFailure(val reason:String,val message:String) {
    NO_CANDIDATE("ice_candidates","WebRTC 未发现认证地址的 Tailscale IPv4 候选。请检查两端 Tailscale 是否在线、PalmLink 未被分流排除，并关闭其他 VPN 后重试。"),
    TRANSPORT("media_transport","WebRTC 加密连接未建立或已中断。请检查双方 Tailscale 可达性并使用新配对码。"),
    PATH("media_path","WebRTC 选定的媒体路径未通过认证地址校验，已停止。请确认两端使用同一 Tailnet 且未排除 PalmLink。"),
    NO_FRAME("no_frame","媒体路径已验证，但尚未收到首帧。请共享端本人确认系统录屏授权并打开允许录屏的普通应用后重试。"),
    PROJECTION("permission","系统已停止屏幕共享，请由共享端本人重新授权。"),
    CAPTURE_REGION("rotation","捕获区域不是完整屏幕或尺寸已变化，请重新授权。"),
    SDP("media_sdp","WebRTC 视频协商失败，请重新配对；确认两端使用相同新版。")
}
