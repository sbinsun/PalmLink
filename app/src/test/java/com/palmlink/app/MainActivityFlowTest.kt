package com.palmlink.app

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Android Activity and actual Compose navigation; platform permission result is injected by Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="w360dp-h800dp")
class MainActivityFlowTest {
    @get:Rule val rule=createAndroidComposeRule<MainActivity>()

    @Test fun noVpnShowsUnsentRequestAndRetainsInput() {
        rule.onNodeWithText("配对并保存").performScrollTo().performClick()
        val ip=rule.onNode(hasSetTextAction() and hasText("Tailscale IPv4"))
        val code=rule.onNode(hasSetTextAction() and hasText("当次配对码"))
        ip.performTextInput("100.64.0.1")
        code.performTextInput("123456789abcdef0123456789abcdef0")
        rule.onNodeWithText("请求连接").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithText("请求未发出").assertIsDisplayed()
        // The underlying device page also shows the most recent status.
        // Only the foreground dialog is evidence of an actionable error.
        rule.onNode(hasText("请先连接 Tailscale",substring=true) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        rule.onNodeWithText("返回检查").performClick()
        rule.onNodeWithText("请求连接").assertIsEnabled()
        ip.assertTextContains("100.64.0.1")
        rule.onNodeWithText("正在连接").assertDoesNotExist()
    }

    @Test fun firstLaunchNoVpnThenCameraDenialAndReturn() {
        rule.runOnIdle {
            assertTrue(rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        }
        rule.onNodeWithText("先安装并连接 Tailscale",substring=true).assertIsDisplayed()
        rule.onNodeWithText("连接临时设备").performScrollTo().performClick()
        rule.onNodeWithText("扫码填入配对信息").assertIsDisplayed()
        rule.onNodeWithText("请求连接").assertIsNotEnabled()
        rule.onNodeWithText("扫码填入配对信息").performClick()
        rule.runOnIdle {
            val shadow=shadowOf(rule.activity)
            val request=shadow.lastRequestedPermission
            assertNotNull(request)
            assertArrayEquals(arrayOf(Manifest.permission.CAMERA),request.requestedPermissions)
            // Robolectric retains the system permission request in its activity-launch queue.
            // Consume only that verified request before checking that no scanner was launched.
            val permissionLaunch=shadow.nextStartedActivityForResult
            assertEquals("android.content.pm.action.REQUEST_PERMISSIONS",permissionLaunch.intent.action)
            assertEquals(request.requestCode,permissionLaunch.requestCode)
            rule.activity.onRequestPermissionsResult(request.requestCode,request.requestedPermissions,intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        rule.onNodeWithText("相机未授权",substring=true).assertIsDisplayed()
        rule.onNodeWithText("请求连接").assertIsNotEnabled()
        rule.runOnIdle { assertNull(shadowOf(rule.activity).peekNextStartedActivityForResult()) }
        rule.onNodeWithText("取消 / 关闭").performScrollTo().performClick()
        rule.onNodeWithText("连接临时设备").assertIsDisplayed()
        rule.onNodeWithText("扫码填入配对信息").assertDoesNotExist()
    }
}
