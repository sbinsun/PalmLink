package com.palmlink.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Performs only a locally authorized, session-gated gesture. Never reads node text
 * or collects/persists accessibility data. Rejects permission, system and credential surfaces.
 */
class PalmAccessibility:AccessibilityService() {
    companion object { @Volatile var current:PalmAccessibility?=null; private set }
    override fun onServiceConnected() { current=this; HostState.access.value=true }
    override fun onAccessibilityEvent(event:AccessibilityEvent?) {
        if(!HostState.streaming.value) return
        if(event?.isPassword==true) ShareService.current?.end("检测到密码输入界面，已停止共享")
    }
    override fun onInterrupt() { ShareService.current?.revoke() }
    override fun onUnbind(intent:android.content.Intent?):Boolean { current=null; HostState.access.value=false; ShareService.current?.revoke(); return super.onUnbind(intent) }
    override fun onDestroy() { if(current===this) current=null; HostState.access.value=false; ShareService.current?.revoke(); super.onDestroy() }

    private fun blockedPackage(p:String):Boolean {
        val name=p.lowercase()
        return name.isEmpty() || name in listOf("com.palmlink.app","android","com.android.settings","com.android.systemui","com.android.packageinstaller","com.google.android.packageinstaller","com.google.android.permissioncontroller","com.android.permissioncontroller") ||
            listOf("permissioncontroller","packageinstaller","credential","keyguard","password","knox","samsung.android.settings","biometrics","authenticator","wallet","payment").any { name.contains(it) }
    }
    private fun hasPassword(root:AccessibilityNodeInfo):Boolean {
        val q=ArrayDeque<AccessibilityNodeInfo>(); q.add(root); var n=0
        while(q.isNotEmpty()) {
            val node=q.removeFirst()
            if(node.isPassword) return true
            if(++n>2000) return true // fail closed when window cannot be safely inspected
            for(i in 0 until node.childCount) node.getChild(i)?.let { q.add(it) }
        }
        return false
    }
    fun perform(action:Action,w:Int,h:Int) {
        if(!HostState.control.value || ShareService.current==null) return
        if(!(getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive || (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked) {
            ShareService.current?.end("锁屏，已终止"); return
        }
        val root=rootInActiveWindow ?: return
        val pkg=root.packageName?.toString() ?: return
        if(blockedPackage(pkg) || windows.any { it.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD || it.type==AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused) }) return
        if(hasPassword(root)) { ShareService.current?.end("检测到密码控件，已停止共享"); return }
        when(action.kind){
            "home"->performGlobalAction(GLOBAL_ACTION_HOME)
            "back"->performGlobalAction(GLOBAL_ACTION_BACK)
            "recents"->performGlobalAction(GLOBAL_ACTION_RECENTS)
            "tap","long","swipe"->{
                if(w<=0||h<=0) return
                val c=action.coordinates
                // Do not touch status/navigation edges or areas outside the current active application.
                if(c.indices.any { idx->if(idx%2==0)c[idx]<.025f||c[idx]>.975f else c[idx]<.06f||c[idx]>.94f }) return
                val bounds=android.graphics.Rect().also(root::getBoundsInScreen)
                fun x(v:Float)=v*(w-1)
                fun y(v:Float)=v*(h-1)
                if(!bounds.contains(x(c[0]).toInt(),y(c[1]).toInt()) || (c.size==4 && !bounds.contains(x(c[2]).toInt(),y(c[3]).toInt()))) return
                val path=Path().apply { moveTo(x(c[0]),y(c[1]));if(c.size==4)lineTo(x(c[2]),y(c[3])) }
                dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path,0,action.duration)).build(),null,null)
            }
        }
    }
}
