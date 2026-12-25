package com.palmlink.app

import android.content.Intent
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Real service termination code, simulated Android broadcasts; no real screen capture is claimed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class HostTerminationTest {
    private fun fixture(pending:Boolean) {
        HostState.active.value=true
        HostState.pending.value=pending
        HostState.streaming.value=!pending
        HostState.control.value=!pending
        HostState.address.value="100.64.0.1"
        HostState.peer.value="100.64.0.2"
        HostState.code.value=if(pending)"" else "0123456789abcdef0123456789abcdef"
    }
    private fun assertStopped() {
        assertFalse(HostState.active.value)
        assertFalse(HostState.pending.value)
        assertFalse(HostState.streaming.value)
        assertFalse(HostState.control.value)
        assertEquals("", HostState.code.value)
        assertEquals("", HostState.peer.value)
    }
    @Test fun explicitRejectEndsSession() {
        val sc=Robolectric.buildService(ShareService::class.java).create()
        try {fixture(true);sc.get().reject();assertStopped()} finally {sc.destroy()}
    }
    @Test fun screenOffBroadcastEndsSession() {
        val sc=Robolectric.buildService(ShareService::class.java).create()
        try {
            fixture(false)
            RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertStopped()
        } finally {sc.destroy()}
    }
    @Test fun unsolicitedViewerFirstFrameBeforeLocalApprovalCannotEnableSharing() {
        val sc=Robolectric.buildService(ShareService::class.java).create()
        try {
            fixture(true)
            ReflectionHelpers.callInstanceMethod<Unit>(sc.get(),"handle",ClassParameter.from(String::class.java,"""{"type":"viewer_ready"}"""))
            assertTrue(HostState.pending.value)
            assertFalse(HostState.streaming.value)
            assertFalse(HostState.control.value)
        } finally { sc.destroy() }
    }
    @Test fun explicitDisconnectEndsSession() {
        val sc=Robolectric.buildService(ShareService::class.java).create()
        try {fixture(false);sc.get().end("连接中断");assertStopped()} finally {sc.destroy()}
    }
}
