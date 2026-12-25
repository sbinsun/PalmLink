package com.palmlink.app

import android.view.WindowManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Robolectric: real protected surface checks; no injected or dispatched gestures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ProtectedSurfaceTest {
    @Test fun mainActivityRemainsSecure() {
        val activity=Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            assertTrue(activity.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        } finally { activity.destroy() }
    }
    @Test fun ownSystemAndCredentialPackagesRemainBlocked() {
        val service=Robolectric.buildService(PalmAccessibility::class.java).create()
        try {
            for(packageName in listOf("com.palmlink.app","android","com.android.systemui","com.android.settings","com.google.android.permissioncontroller","com.example.payment","com.samsung.android.knox")) {
                val blocked=ReflectionHelpers.callInstanceMethod<Boolean>(service.get(),"blockedPackage",ClassParameter.from(String::class.java,packageName))
                assertTrue(packageName,blocked)
            }
            assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(service.get(),"blockedPackage",ClassParameter.from(String::class.java,"com.example.notes")))
        } finally { service.destroy() }
    }
}
