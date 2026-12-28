package com.palmlink.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="w360dp-h800dp")
class PalmRenderTest {
 @get:Rule val rule=createAndroidComposeRule<ComponentActivity>()
 @Composable private fun Shell(mode:String,tab:Int,large:Boolean=false,body:@Composable ()->Unit){
  PalmTheme(mode){
   val d=LocalDensity.current
   CompositionLocalProvider(LocalDensity provides Density(d.density,if(large)1.35f else d.fontScale)){
    Scaffold(topBar={PalmHeader{}},bottomBar={PalmBottom(tab,false){}},contentWindowInsets=WindowInsets(0,0,0,0)){padding->Box(Modifier.fillMaxSize().padding(padding)){body()}}
   }
  }
 }
 private fun save(name:String){
  rule.waitForIdle()
  // Native graphics draw of the actual measured Android Compose view. PixelCopy requires a hardware window.
  val bmp=rule.runOnIdle {
   val root=rule.activity.findViewById<ViewGroup>(android.R.id.content)
   val view=root.getChildAt(0) ?: root
   require(view.width>0&&view.height>0)
   Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888).also { image->view.draw(Canvas(image)) }
  }
  val dir=File("build/palmlink-rendered");dir.mkdirs()
  File(dir,name).outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)}
 }
 @Test fun trustedCardAndButtonBothRequestDirectConnection(){
  val ip="100.64.0.1"
  val fixture=DeviceBook().add("三星",ip,"")
  val requests=mutableListOf<DeviceEntry?>()
  rule.setContent{Shell("light",0){DevicePage(fixture,{},{requests.add(it)},{},{},{},"未连接",trusted=setOf(ip))}}
  rule.onNodeWithText("三星").performClick()
  rule.onNodeWithText("直接连接").performClick()
  rule.runOnIdle{assertEquals(listOf(ip,ip),requests.map{it?.address})}
 }
 @Test fun oneTimeApprovalDoesNotTrustTheViewer(){
  val fixture=HostUi(active=true,pending=true,address="100.64.0.1",peer="100.64.0.2",remaining=59)
  var once=0
  var trusted=0
  rule.setContent{Shell("light",1){SharePage(fixture,fixture.address,{},"测试手机",true,{},{},{once++},{},{},{},{},{},"",canTrust=true,onTrust={trusted++})}}
  rule.onNodeWithText("信任并允许查看").assertIsDisplayed()
  rule.onNodeWithText("仅本次查看").performClick()
  rule.runOnIdle { assertEquals(1,once);assertEquals(0,trusted) }
 }
 @Test fun emptyLight(){
  rule.setContent{Shell("light",0){DevicePage(DeviceBook(),{},{},{},{},{},"未连接")}}
  rule.onAllNodesWithText("我的设备").assertCountEquals(2)
  rule.onNodeWithText("添加设备").assertIsDisplayed()
  save("01-empty-light.png")
 }
 @Test fun savedDark(){
  val fixture=DeviceBook().add("测试设备","100.64.0.1","测试机型")
  rule.setContent{Shell("dark",0,true){DevicePage(fixture,{},{},{},{},{},"未连接")}}
  rule.onNodeWithText("连接设备").assertIsDisplayed()
  save("02-saved-dark-fixture.png")
 }
 @Test @Config(sdk=[34],qualifiers="w360dp-h640dp") fun shareCompactLarge(){
  rule.setContent{Shell("light",1,true){val address=remember{mutableStateOf("")};SharePage(HostUi(),address.value,{address.value=it},"Android",false,{},{},{},{},{},{},{},{},"")}}
  rule.onNodeWithTag("bottom-navigation").assertIsDisplayed()
  save("03-share-360-large.png")
  rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("100.64.0.1")
  rule.onNodeWithText("开启共享").assertIsEnabled()
  rule.onNodeWithText("隐私与安全").performScrollTo().assertIsDisplayed()
  rule.onNodeWithText("不打开密码、支付和系统授权界面。不会读取文字、录音或后台录制。").performScrollTo().assertIsDisplayed()
  val nav=rule.onNodeWithTag("bottom-navigation").fetchSemanticsNode().boundsInRoot
  val text=rule.onNodeWithText("不打开密码、支付和系统授权界面。不会读取文字、录音或后台录制。").fetchSemanticsNode().boundsInRoot
  assertTrue(text.bottom <= nav.top + 1f)
  save("04-share-360-large-privacy.png")
 }
 @Test @Config(sdk=[34],qualifiers="w360dp-h640dp") fun waitingSmallFixture(){
  val fixture=HostUi(active=true,address="100.64.0.1",code="0123456789abcdef0123456789abcdef",remaining=93,status="等待控制端连接")
  var stops=0
  rule.setContent{Shell("light",1){val state=remember{mutableStateOf(fixture)};SharePage(state.value,fixture.address,{},"测试手机",true,{},{},{},{},{},{},{stops++;state.value=HostUi()},{ },"")}}
  rule.onNodeWithText("等待另一台设备").assertIsDisplayed()
  val stop=rule.onNodeWithTag("fixed-stop")
  val nav=rule.onNodeWithTag("bottom-navigation")
  stop.assertIsDisplayed().assertIsEnabled()
  assertTrue(stop.fetchSemanticsNode().boundsInRoot.bottom<=nav.fetchSemanticsNode().boundsInRoot.top+1f)
  save("07-share-waiting-fixture.png")
  rule.onNodeWithText("显示配对二维码").performScrollTo().assertIsDisplayed().performClick()
  rule.onNodeWithText("近距离扫码配对").assertIsDisplayed()
  rule.onNodeWithContentDescription("一次性离线配对二维码").assertIsDisplayed()
  rule.onNodeWithText("关闭").performClick()
  val codeRows=rule.onAllNodesWithText("0123 4567 89AB CDEF")
  codeRows.assertCountEquals(2);codeRows[1].performScrollTo().assertIsDisplayed()
  val privacy=rule.onNodeWithText("不打开密码、支付和系统授权界面。不会读取文字、录音或后台录制。")
  privacy.performScrollTo().assertIsDisplayed()
  assertTrue(privacy.fetchSemanticsNode().boundsInRoot.bottom<=stop.fetchSemanticsNode().boundsInRoot.top+1f)
  stop.assertIsDisplayed().performClick();rule.runOnIdle{assertEquals(1,stops)}
  stop.assertDoesNotExist()
 }
 @Test @Config(sdk=[34],qualifiers="w360dp-h640dp") fun sharingStopAtLargeFont(){
  val fixture=HostUi(active=true,streaming=true,control=true,address="100.64.0.1",peer="100.64.0.2")
  var stopped=false
  rule.setContent{Shell("dark",1,true){SharePage(fixture,fixture.address,{},"测试手机",true,{},{},{},{},{},{},{stopped=true},{},"")}}
  val stop=rule.onNodeWithTag("fixed-stop")
  stop.assertIsDisplayed().assertIsEnabled()
  assertTrue(stop.fetchSemanticsNode().boundsInRoot.bottom<=rule.onNodeWithTag("bottom-navigation").fetchSemanticsNode().boundsInRoot.top+1f)
  save("08-sharing-fixed-stop.png")
  stop.performClick();rule.runOnIdle{assertTrue(stopped)}
 }
 @Test @Config(sdk=[34],qualifiers="w800dp-h360dp-land") fun waitingStopLandscape(){
  val fixture=HostUi(active=true,pending=true,address="100.64.0.1",peer="100.64.0.2",remaining=41)
  var stopped=false
  rule.setContent{Shell("light",1){SharePage(fixture,fixture.address,{},"测试手机",true,{},{},{},{},{},{},{stopped=true},{},"")}}
  val stop=rule.onNodeWithTag("fixed-stop")
  stop.assertIsDisplayed().assertIsEnabled()
  assertTrue(stop.fetchSemanticsNode().boundsInRoot.bottom<=rule.onNodeWithTag("bottom-navigation").fetchSemanticsNode().boundsInRoot.top+1f)
  stop.performClick();rule.runOnIdle{assertTrue(stopped)}
 }
 @Test fun scanOnlyStartsFromExplicitButton(){
  var scans=0; var requests=0
  rule.setContent{PalmTheme("light"){androidx.compose.material3.Surface(Modifier.fillMaxSize()){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()){
   PairForm(null,onScan={scans++},onConnect={_,_->requests++})
  }}}}
  rule.runOnIdle{assertEquals(0,scans);assertEquals(0,requests)}
  rule.onNodeWithText("扫码填入配对信息").performClick()
  rule.onNodeWithText("请求连接").assertIsNotEnabled()
  rule.runOnIdle{assertEquals(1,scans);assertEquals(0,requests)}
 }
 @Test fun scanFillsButDoesNotConnect(){
  val scan=PairQr.parse("palmlink:v1:100.64.0.7:0123456789abcdef0123456789abcdef")!!
  var requests=0
  rule.setContent{PalmTheme("light"){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()){
   PairForm(null,scan,onConnect={address,code->assertEquals(scan.address,address);assertEquals(scan.code,code);requests++})
  }}}
  rule.onNodeWithText("请求连接").assertIsEnabled()
  rule.runOnIdle{assertEquals(0,requests)}
  rule.onNodeWithText("请求连接").performClick();rule.runOnIdle{assertEquals(1,requests)}
 }
 @Test fun mismatchedSavedDeviceCannotConnect(){
  val scan=PairQr.parse("palmlink:v1:100.64.0.7:0123456789abcdef0123456789abcdef")!!
  var requests=0
  rule.setContent{PalmTheme("light"){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()){
   PairForm(DeviceEntry("测试","100.64.0.8"),scan,onConnect={_,_->requests++})
  }}}
  rule.onNodeWithText("请求连接").assertIsNotEnabled()
  rule.onNodeWithText("二维码地址与已选设备不一致。").assertExists()
  rule.runOnIdle{assertEquals(0,requests)}
 }
 @Test fun rejectedConnectionPreservesScannedCodeForRetry() {
  val scan=PairQr.parse("palmlink:v1:100.64.0.7:0123456789abcdef0123456789abcdef")!!
  var requests=0
  rule.setContent{PalmTheme("light"){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()){
   PairForm(null,scan,onConnect={address,code->assertEquals(scan.address,address);assertEquals(scan.code,code);requests++})
  }}}
  rule.onNodeWithText("请求连接").assertIsEnabled().performClick()
  // A synchronous preflight failure leaves the sheet open. Retry without scanning again.
  rule.onNodeWithText("请求连接").assertIsEnabled().performClick()
  rule.runOnIdle{assertEquals(2,requests)}
 }
 @Test fun sharingExplainsProtectedPalmLinkAndLocalSwitch() {
  val fixture=HostUi(active=true,streaming=true,address="100.64.0.1",peer="100.64.0.2",access=true)
  var localSwitches=0
  rule.setContent{Shell("light",1){SharePage(fixture,fixture.address,{},"测试手机",true,{},{},{},{},{},{},{},{ },"",onOpenLocalApps={localSwitches++})}}
  rule.onNodeWithText("PalmLink 自身受保护",substring=true).performScrollTo().assertIsDisplayed()
  rule.onNodeWithText("返回本机桌面").performScrollTo().assertIsEnabled().performClick()
  rule.runOnIdle{assertEquals(1,localSwitches)}
  rule.onNodeWithTag("fixed-stop").assertIsDisplayed()
 }
 @Test fun cameraDenialStillAllowsManualPairing() {
  var requests=0
  rule.setContent{PalmTheme("light"){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()){
   PairForm(null,scanNotice="相机未授权，仍可手动输入或粘贴配对码。",onConnect={address,code->
    assertEquals("100.64.0.7",address);assertTrue(validCode(code));requests++
   })
  }}}
  rule.onNodeWithText("相机未授权",substring=true).assertIsDisplayed()
  rule.onNode(hasSetTextAction() and hasText("Tailscale IPv4")).performTextInput("100.64.0.7")
  rule.onNode(hasSetTextAction() and hasText("当次配对码")).performTextInput("0123456789abcdef0123456789abcdef")
  rule.onNodeWithText("请求连接").assertIsEnabled().performClick()
  rule.runOnIdle{assertEquals(1,requests)}
 }
 @Test fun offlineQrRendered(){
  val scan=PairQr.parse("palmlink:v1:100.64.0.7:0123456789abcdef0123456789abcdef")!!
  rule.setContent{PalmTheme("light"){androidx.compose.material3.Surface(Modifier.fillMaxSize()){androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(20.dp),horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)){
   androidx.compose.material3.Text("近距离扫码配对 · 测试载荷")
   PairQrArt(scan.address,scan.code,Modifier.size(240.dp))
   androidx.compose.material3.Text("测试二维码，不是真实会话。")
  }}}}
  rule.onNodeWithContentDescription("一次性离线配对二维码").assertIsDisplayed()
  save("09-offline-qr-fixture.png")
 }
 @Test @Config(sdk=[34],qualifiers="w800dp-h360dp-land") fun sessionLandscapeWaiting() {
  val c=Controller(org.robolectric.RuntimeEnvironment.getApplication())
  c.status.value="等待共享端本人确认共享";c.active.value=true
  rule.setContent{PalmTheme("dark"){SessionPage(c,"测试会话",false,false,{},{},{},{})}}
  rule.onNodeWithText("断开").assertIsDisplayed()
  rule.onNodeWithText("更多").assertIsDisplayed()
  rule.onNodeWithText("返回").assertIsNotEnabled()
  save("06-session-landscape-waiting.png")
 }
 @Test @Config(sdk=[34],qualifiers="w800dp-h360dp-land") fun shareLandscape(){
  rule.setContent{Shell("dark",1){SharePage(HostUi(),"",{},"Android",false,{},{},{},{},{},{},{},{},"")}}
  rule.onNodeWithText("隐私与安全").performScrollTo().assertIsDisplayed()
  val privacy=rule.onNodeWithText("不打开密码、支付和系统授权界面。不会读取文字、录音或后台录制。")
  privacy.performScrollTo().assertIsDisplayed()
  rule.onNodeWithTag("bottom-navigation").assertIsDisplayed()
  assertTrue(privacy.fetchSemanticsNode().boundsInRoot.bottom<=rule.onNodeWithTag("bottom-navigation").fetchSemanticsNode().boundsInRoot.top+1f)
  save("05-share-landscape-dark.png")
 }
}
