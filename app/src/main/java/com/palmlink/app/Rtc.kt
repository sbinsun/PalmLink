package com.palmlink.app

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.webrtc.*
import java.util.concurrent.atomic.AtomicBoolean

/** WebRTC video only. Candidate exchange is limited to tailnet IPv4 host candidates. */
class Rtc(private val context:Context, private val endpoints:WireEndpoints, private val send:(String)->Unit, private val ended:(String)->Unit,private val connected:(Boolean)->Unit,private val geometry:(Int,Int)->Unit) {
    private val main=Handler(Looper.getMainLooper())
    private val egl=EglBase.create()
    private val factory:PeerConnectionFactory
    private val pc:PeerConnection
    private var capturer:ScreenCapturerAndroid?=null
    private var helper:SurfaceTextureHelper?=null
    private var source:VideoSource?=null
    private var local:VideoTrack?=null
    private var remote:VideoTrack?=null
    private var renderer:SurfaceViewRenderer?=null
    private var remoteSet=false
    private var remoteSetting=false
    private val iceQueue=ArrayList<IceCandidate>()
    @Volatile private var stopped=false
    private var localDescriptionSent=false
    private val frameSeen=AtomicBoolean(false)
    private val readiness=MediaReadiness()
    private var pathGeneration=0L
    private var videoReady=false
    private val frameSink=VideoSink { frame ->
        if(!stopped && frame.rotatedWidth>0 && frame.rotatedHeight>0) {
            geometry(frame.rotatedWidth,frame.rotatedHeight)
            if(frameSeen.compareAndSet(false,true)) {
                val width=frame.rotatedWidth; val height=frame.rotatedHeight
                post { readiness.frame(width,height); markReady() }
            }
        }
    }
    private fun markReady() {
        if(!videoReady && readiness.ready) {
            videoReady=true
            connected(true)
        }
    }
    private fun post(f:()->Unit) { main.post { if(!stopped) f() } }
    private fun failure(reason:MediaFailure) = post { ended(reason.message) }

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        factory=PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options().apply {
                // On Android 15 the native monitor can omit split-tunnel VPN addresses.
                // Enumerate interfaces directly. Only authenticated VPN endpoints may
                // be signalled or selected; Controller and ShareService watch the VPN.
                disableNetworkMonitor=true
                // Do not let Wi-Fi or cellular probe the peer as an alternative path.
                networkIgnoreMask=PeerConnectionFactory.Options.ADAPTER_TYPE_VPN.inv()
                disableEncryption=false
            })
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext,true,true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        val cfg=PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType=PeerConnection.IceTransportsType.ALL
            networkPreference=PeerConnection.AdapterType.VPN
            tcpCandidatePolicy=PeerConnection.TcpCandidatePolicy.DISABLED
        }
        pc=requireNotNull(factory.createPeerConnection(cfg,object:PeerConnection.Observer {
            override fun onSignalingChange(s:PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s:PeerConnection.IceConnectionState) { post {
                when(s) {
                    PeerConnection.IceConnectionState.CONNECTED,PeerConnection.IceConnectionState.COMPLETED->Unit
                    PeerConnection.IceConnectionState.DISCONNECTED,PeerConnection.IceConnectionState.FAILED,PeerConnection.IceConnectionState.CLOSED-> { connected(false); ended(MediaFailure.TRANSPORT.message) }
                    else->Unit
                }
            } }
            override fun onConnectionChange(s:PeerConnection.PeerConnectionState) { post {
                when(s) {
                    PeerConnection.PeerConnectionState.CONNECTED -> {
                        readiness.dtlsConnected()
                        markReady()
                        main.postDelayed({ if(!stopped && !videoReady) readiness.timeout()?.let { ended(it.message) } },15_000)
                    }
                    PeerConnection.PeerConnectionState.DISCONNECTED,PeerConnection.PeerConnectionState.FAILED,PeerConnection.PeerConnectionState.CLOSED -> { connected(false); ended(MediaFailure.TRANSPORT.message) }
                    else -> Unit
                }
            } }
            override fun onIceConnectionReceivingChange(v:Boolean) {}
            override fun onIceGatheringChange(s:PeerConnection.IceGatheringState) {
                if(s==PeerConnection.IceGatheringState.COMPLETE) post { publishLocalDescription() }
            }
            override fun onIceCandidate(c:IceCandidate) {
                // Send candidates together with the SDP, never ahead of the description.
            }
            override fun onIceCandidatesRemoved(c:Array<out IceCandidate>) {}
            override fun onSelectedCandidatePairChanged(event:CandidatePairChangeEvent) {
                post {
                    val generation=++pathGeneration
                    val verified=endpoints.selectedPair(event.local.sdp,event.remote.sdp)
                    readiness.pathVerified(verified)
                    val peer=event.remote.sdp.trim().split(Regex("\\s+"))
                    when {
                        verified -> markReady()
                        !videoReady && peer.getOrNull(7)=="prflx" &&
                            exactTailnetCandidate(event.local.sdp,endpoints.localIp,true) ->
                            verifySelectedTransport(generation,6)
                        else -> rejectPath()
                    }
                }
            }
            override fun onAddStream(s:MediaStream) { s.videoTracks.firstOrNull()?.let { t->post { attachTrack(t) } } }
            override fun onRemoveStream(s:MediaStream) {}
            override fun onDataChannel(c:DataChannel) { c.close() }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver:RtpReceiver,streams:Array<out MediaStream>) {
                (receiver.track() as? VideoTrack)?.let { post { attachTrack(it) } }
            }
            override fun onTrack(transceiver:RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let { post { attachTrack(it) } }
            }
        }))
        main.postDelayed({ if(!stopped && !videoReady) readiness.timeout()?.let { ended(it.message) } },30_000)
    }
    private fun rejectPath() {
        pathGeneration++
        connected(false)
        ended(MediaFailure.PATH.message)
    }

    // The initial peer-reflexive event may hide the peer IP until SDP arrives.
    // Never infer it from signaling. Inspect only the active transport's pair.
    private fun verifySelectedTransport(generation:Long, attempts:Int) {
        main.postDelayed({
            if(!stopped && generation==pathGeneration) {
                pc.getStats { report ->
                    val stats=report.statsMap.mapValues { (_,s) -> IceReport(s.type,s.members) }
                    post {
                        if(generation==pathGeneration) {
                            when {
                                endpoints.matchesTransport(stats) -> {
                                    readiness.pathVerified(true)
                                    markReady()
                                }
                                attempts>1 -> verifySelectedTransport(generation,attempts-1)
                                else -> rejectPath()
                            }
                        }
                    }
                }
            }
        },500)
    }

    private fun attachTrack(track:VideoTrack) {
        if(remote?.id()==track.id()) return
        renderer?.let { remote?.removeSink(it) }; remote?.removeSink(frameSink); remote=track
        track.addSink(frameSink)
        renderer?.let(track::addSink)
    }
    fun createRenderer():SurfaceViewRenderer = SurfaceViewRenderer(context).apply {
        init(egl.eglBaseContext,null); setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT); setMirror(false)
        renderer=this; remote?.addSink(this)
    }
    fun removeRenderer(r:SurfaceViewRenderer) {
        if(renderer===r) { remote?.removeSink(r); renderer=null; r.release() }
    }
    fun startCapture(data:Intent,width:Int,height:Int,fullW:Int,fullH:Int) {
        val c=ScreenCapturerAndroid(data,object:MediaProjection.Callback() {
            override fun onStop() { failure(MediaFailure.PROJECTION) }
            override fun onCapturedContentResize(width:Int,height:Int) {
                if(width!=fullW || height!=fullH) failure(MediaFailure.CAPTURE_REGION)
            }
        })
        capturer=c
        val s=factory.createVideoSource(true); source=s
        val h=SurfaceTextureHelper.create("PalmLinkCapture",egl.eglBaseContext); helper=h
        c.initialize(h,context.applicationContext,s.capturerObserver)
        c.startCapture(width,height,24)
        local=factory.createVideoTrack("screen",s).also { it.addSink(frameSink); pc.addTrack(it,listOf("palmlink")) }
        pc.createOffer(object:SimpleSdp(){
            override fun onCreateSuccess(d:SessionDescription) { setLocal(d) }
        },MediaConstraints())
    }
    private fun setLocal(d:SessionDescription) {
        pc.setLocalDescription(SimpleSdp(),d)
    }

    /** On a private network we need no STUN servers. Wait for the matching host
     * candidate before advertising the offer or answer, so both descriptions
     * carry the authenticated endpoint when connectivity checks start. */
    private fun publishLocalDescription() {
        if(stopped || localDescriptionSent) return
        val d=pc.localDescription ?: return failure(MediaFailure.SDP)
        val filtered=scopedSdp(d.description,endpoints::localCandidate)
        if(filtered.lineSequence().none { it.startsWith("a=candidate:") }) {
            failure(MediaFailure.NO_CANDIDATE)
            return
        }
        localDescriptionSent=true
        send(JSONObject().put("type",d.type.canonicalForm()).put("sdp",filtered).toString())
    }
    fun receive(message:JSONObject) {
        val kind=message.optString("type")
        if(kind=="ice") {
            val s=message.getString("sdp")
            if(!endpoints.peerCandidate(s)) return
            val index=message.getInt("index")
            require(index>=0)
            val c=IceCandidate(message.optString("mid"),index,s)
            if(remoteSet) pc.addIceCandidate(c) else { require(iceQueue.size<128); iceQueue.add(c) }
        } else if(kind=="offer"||kind=="answer") {
            require(!remoteSet && !remoteSetting)
            remoteSetting=true
            val type=if(kind=="offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
            val raw=message.getString("sdp")
            val safe=scopedSdp(raw,endpoints::peerCandidate)
            pc.setRemoteDescription(object:SimpleSdp(){
                override fun onSetSuccess() = post {
                    remoteSet=true; iceQueue.forEach { pc.addIceCandidate(it) }; iceQueue.clear()
                    if(kind=="offer") pc.createAnswer(object:SimpleSdp(){
                        override fun onCreateSuccess(d:SessionDescription) { setLocal(d) }
                    },MediaConstraints())
                }
            },SessionDescription(type,safe))
        }
    }
    private open inner class SimpleSdp:SdpObserver {
        override fun onCreateSuccess(d:SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(s:String) { failure(MediaFailure.SDP) }
        override fun onSetFailure(s:String) { failure(MediaFailure.SDP) }
    }
    fun close() {
        if(stopped) return; stopped=true
        runCatching { capturer?.stopCapture() }; runCatching { capturer?.dispose() }
        runCatching { local?.removeSink(frameSink) }; runCatching { remote?.removeSink(frameSink) }
        renderer?.let { runCatching { remote?.removeSink(it); it.release() } }; renderer=null
        runCatching { pc.close(); pc.dispose() }
        runCatching { local?.dispose() }; runCatching { source?.dispose() }; runCatching { helper?.dispose() }
        runCatching { factory.dispose() }; runCatching { egl.release() }
    }
}
