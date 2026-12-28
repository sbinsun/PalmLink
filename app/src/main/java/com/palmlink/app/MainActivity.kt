package com.palmlink.app

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

data class NetworkInfo(val vpn:Boolean,val addresses:List<String>) {
 fun guidance():String=when {
  !vpn -> "先安装并连接 Tailscale，两台手机加入同一 Tailnet 后再配对。"
  addresses.isEmpty() -> "检测到 VPN，但没有可用的 Tailscale IPv4。请核对 Tailscale 在线状态及 PalmLink 是否被应用分流排除。"
  addresses.size>1 -> "检测到多个 VPN IPv4，请核对 Tailscale 本机地址。控制端须有唯一可用地址。"
  else -> ""
 }
}
@Suppress("DEPRECATION")
fun networkInfo(context:Context):NetworkInfo=runCatching{
 val cm=context.getSystemService(ConnectivityManager::class.java)
 val vpn=cm.allNetworks.filter{cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true}
 val ips=vpn.flatMap{cm.getLinkProperties(it)?.linkAddresses.orEmpty()}.mapNotNull{it.address.hostAddress}.filter(::tailnetIp).distinct()
 NetworkInfo(vpn.isNotEmpty(),ips)
}.getOrDefault(NetworkInfo(false,emptyList()))

private enum class Sheet { NONE,ADD,PAIR,MANAGE,HISTORY,NETWORK,SETTINGS,SESSION }
class MainActivity:ComponentActivity() {
 private lateinit var controller:Controller
 private lateinit var store:DeviceStore
 private val trust by lazy { TrustedDevices(applicationContext) }
 private var viewers by mutableStateOf(emptySet<String>())
 private var hosts by mutableStateOf(emptySet<String>())
 private var rememberTarget by mutableStateOf(false)
 private var checking by mutableStateOf(false)
 private var preflight by mutableStateOf("")
 private var attemptedDirect=false
 private var trustLoaded by mutableStateOf(false)
 private var offeredViewers=emptyArray<String>()
 private var requestIp=""
 private var notice by mutableStateOf("")
 private var tab by mutableIntStateOf(0)
 private var network by mutableStateOf(NetworkInfo(false,emptyList()))
 private var ip by mutableStateOf("")
 private var manuallyEdited=false
 private var sheet by mutableStateOf(Sheet.NONE)
 private var selected by mutableStateOf<DeviceEntry?>(null)
 private var displayName by mutableStateOf("远程设备")
 private var fullscreen by mutableStateOf(false)
 private var toolsExpanded by mutableStateOf(false)
 private var scanned by mutableStateOf<PairQr?>(null)
 private var scanNotice by mutableStateOf("")
 private val scanLauncher=registerForActivityResult(ScanContract()){result->
  if(sheet==Sheet.PAIR&&!HostState.active.value&&!controller.active.value){
   val raw=result.contents
   if(raw!=null){
    val pair=PairQr.parse(raw)
    if(pair==null){scanned=null;scanNotice="二维码不是有效的 PalmLink 配对信息，请重新扫码或手动输入。"}
    else if(selected!=null&&selected?.address!=pair.address){scanned=null;scanNotice="二维码地址与当前已选设备不一致，请核对设备或使用临时连接。"}
    else {scanned=pair;scanNotice=""; }
   }else scanNotice="已返回配对页，仍可扫码、手动输入或粘贴。"
  }
 }
 private val cameraPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){granted->
  if(sheet==Sheet.PAIR){if(granted)launchScanner() else scanNotice="相机未授权，仍可手动输入或粘贴配对码。"}
 }
 private fun launchScanner(){
  if(sheet!=Sheet.PAIR||HostState.active.value||controller.active.value)return
  scanNotice=""
  if(!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)){scanNotice="本机没有可用相机，请手动输入配对码。";return}
  runCatching{scanLauncher.launch(ScanOptions().setCaptureActivity(SecureScanActivity::class.java).setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("请扫描共享端的 PalmLink 二维码").setBeepEnabled(false).setBarcodeImageEnabled(false).setOrientationLocked(false))}
   .onFailure{scanNotice="无法打开相机，请手动输入配对信息。"}
 }
 private fun startScan(){
  if(sheet!=Sheet.PAIR||HostState.active.value||controller.active.value)return
  if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)cameraPermission.launch(Manifest.permission.CAMERA)
  else launchScanner()
 }
 private val notificationPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){ granted->
  notice=if(granted)"通知已授权，请再次点击开启共享。" else "通知未授权。请在系统设置允许 PalmLink 通知后重试。"
 }
 private val projection=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
  if(it.resultCode!=Activity.RESULT_OK||it.data==null){notice="你已取消系统录屏授权。再次点击开启共享即可重试。";return@registerForActivityResult}
  if(!tailnetIp(requestIp)||TailnetPath.resolve(this,requestIp)==null||!getSystemService(NotificationManager::class.java).areNotificationsEnabled()){notice="地址或通知权限已失效，请检查后重试。";return@registerForActivityResult}
  runCatching{startForegroundService(Intent(this,ShareService::class.java).putExtra("ip",requestIp).putExtra("projection",it.data).putExtra("viewers",offeredViewers))}
   .onFailure{notice="系统未允许启动共享服务，请返回前台后重试。"}
 }
 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  WindowCompat.setDecorFitsSystemWindows(window,false)
  window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  controller=Controller(this);store=DeviceStore(this);refreshNetwork()
  controller.persistTrust={ address,secret ->
   lifecycleScope.launch {
    val saved=withContext(Dispatchers.IO){trust.save(false,address,secret)}
    if(saved)hosts=hosts+address
    if(controller.peerAddress.value==address)controller.trustNotice.value=
     if(saved)"已保存，下次可直接连接" else "未能保存信任，下次请重新配对"
   }
  }
  if(HostState.active.value)tab=1
  setContent{PalmTheme(store.theme.value){App()}}
 }
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);if(HostState.active.value){tab=1;sheet=Sheet.NONE}}
 override fun onResume(){super.onResume();HostState.access.value=PalmAccessibility.current!=null;refreshNetwork()}
 override fun onStop(){super.onStop();if(::controller.isInitialized&&controller.active.value)controller.end("控制端已离开前台，请重新连接。")}
 override fun onConfigurationChanged(c:Configuration){super.onConfigurationChanged(c);if(::controller.isInitialized)controller.resetTouch()}
 private fun refreshNetwork(){
  network=networkInfo(this)
  if(!manuallyEdited&&!HostState.active.value)ip=network.addresses.singleOrNull()?:""
 }
 private fun startHost(){
  if(!trustLoaded || checking || HostState.active.value || controller.active.value)return
  if(!tailnetIp(ip)){notice="请输入有效的本机 Tailscale IPv4 地址。";return}
  if(TailnetPath.resolve(this,ip)==null){notice="该地址不属于当前可用 VPN，或 VPN 路径不明确。请先连接 Tailscale 并核对本机地址。";return}
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);return}
  if(!getSystemService(NotificationManager::class.java).areNotificationsEnabled()){notice="请在系统设置启用 PalmLink 通知。";return}
  offeredViewers=viewers.toTypedArray()
  requestIp=ip;notice=""
  val m=getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
  val capture=if(Build.VERSION.SDK_INT>=34)m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())else m.createScreenCaptureIntent()
  projection.launch(capture)
 }
 private fun openLocalApps(){
  // Local click only. Never remove FLAG_SECURE or launch a Home action from the wire.
  if(HostState.active.value&&!HostState.pending.value&&HostState.code.value.isBlank()){
   if(!moveTaskToBack(true))notice="请使用本机主页键切换到允许录屏的应用。可从共享通知返回或停止。"
  }
 }
 private fun copyCode(){
  val code=HostState.code.value
  if(!validCode(code))return
  val clip=ClipData.newPlainText("一次性配对码",formatPairCode(code))
  if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
  getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
  notice="已复制当次配对码。"
 }
 private fun pair(d:DeviceEntry?,save:Boolean){
  selected=d;scanned=null;scanNotice="";preflight="";rememberTarget=save;sheet=Sheet.PAIR
 }
 private fun connect(d:DeviceEntry?){
  if(checking || controller.active.value || HostState.active.value)return
  if(d==null || d.address !in hosts){pair(d,d!=null);return}
  selected=d;sheet=Sheet.NONE;rememberTarget=true;attemptedDirect=true
  displayName=d.alias
  checking=true
  lifecycleScope.launch {
   try {
    val key=withContext(Dispatchers.IO){trust.load(false,d.address)}
    if(!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || HostState.active.value)return@launch
    if(key==null){
     hosts=hosts-d.address
     controller.failure.value="本机直连凭据已失效，请重新配对。"
    }else if(!controller.connect(d.address,key,direct=true)) controller.failure.value=controller.status.value
   }finally{checking=false}
  }
 }
 private fun removeTrust(address:String,host:Boolean){
  if(checking || HostState.active.value || controller.active.value)return
  checking=true
  lifecycleScope.launch {
   try{
    val erased=withContext(Dispatchers.IO){trust.remove(host,address)}
    if(host){
     if(erased)viewers=viewers-address
     notice=if(erased)"已撤销该设备的直连权限" else "撤销失败，请重试。撤销前请勿开启共享。"
    }else if(erased){
     hosts=hosts-address
     store.update(store.book.value.remove(address))
    }else controller.status.value="无法删除信任记录，请重试。"
   }finally{checking=false}
  }
 }
 private fun disconnect(){controller.end();fullscreen=false;toolsExpanded=false;sheet=Sheet.NONE;requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
 private fun setBars(dark:Boolean,immersive:Boolean){
  val c=WindowInsetsControllerCompat(window,window.decorView)
  c.isAppearanceLightStatusBars=!dark&&!immersive;c.isAppearanceLightNavigationBars=!dark&&!immersive
  c.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
  if(immersive)c.hide(WindowInsetsCompat.Type.systemBars())else c.show(WindowInsetsCompat.Type.systemBars())
 }
 @OptIn(ExperimentalMaterial3Api::class)
 @Composable private fun App(){
  val active=controller.active.value
  val connected=controller.connected.value
  val themeDark=MaterialTheme.colorScheme.background.red<.3f
  val accent=MaterialTheme.colorScheme.background
  val book=store.book.value
  val host=HostUi(HostState.active.value,HostState.pending.value,HostState.streaming.value,HostState.control.value,HostState.access.value,
   HostState.address.value,HostState.peer.value,HostState.code.value,HostState.remaining.value,HostState.status.value)
  LaunchedEffect(host.active,active){
   if(!host.active && !active){
    val saved=withContext(Dispatchers.IO){trust.addresses(true) to trust.addresses(false)}
    viewers=saved.first;hosts=saved.second;trustLoaded=true
   }else trustLoaded=false
  }
  LaunchedEffect(active,host.active,host.streaming,fullscreen,themeDark){
   if(active || (host.active && !host.streaming))window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
   else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
   if(!active){fullscreen=false;toolsExpanded=false;requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;if(sheet==Sheet.SESSION)sheet=Sheet.NONE}
   setBars(themeDark||active,active&&fullscreen)
  }
  LaunchedEffect(connected){if(connected)store.update(store.book.value.successfulConnection(controller.peerAddress.value,System.currentTimeMillis(),controller.rememberDevice))}
  LaunchedEffect(host.active){if(host.active)tab=1}
  BackHandler(enabled=active||sheet!=Sheet.NONE){
   if(sheet!=Sheet.NONE){scanned=null;scanNotice="";sheet=Sheet.NONE} else if(fullscreen){fullscreen=false;toolsExpanded=false}else disconnect()
  }
  if(active)SessionPage(controller,displayName,fullscreen,toolsExpanded,{toolsExpanded=!toolsExpanded},{sheet=Sheet.SESSION},::disconnect,::disconnect)
  else Scaffold(containerColor=accent,topBar={PalmHeader(settingsEnabled=!host.active){sheet=Sheet.SETTINGS}},bottomBar={PalmBottom(tab,host.active){tab=it;notice=""}},
   contentWindowInsets=WindowInsets(0,0,0,0)){
   pad->
   Box(Modifier.fillMaxSize().padding(pad).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()){
    // Compose tween respects the platform animation duration scale, including zero.
    Crossfade(targetState=tab,animationSpec=tween(180),label="PalmLink tab"){t->
     if(t==0)DevicePage(book,{sheet=Sheet.ADD},::connect,{selected=it;sheet=Sheet.MANAGE},{sheet=Sheet.HISTORY},{refreshNetwork();sheet=Sheet.NETWORK},controller.status.value,network.guidance(),hosts,{pair(null,true)})
     else SharePage(host,ip,{ip=it.trim();manuallyEdited=true},Build.MODEL,network.addresses.singleOrNull()==ip,
      ::startHost,{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))},{ShareService.current?.acceptShare()},
      {ShareService.current?.reject()},{ShareService.current?.grant()},{ShareService.current?.revoke()},
      {ShareService.current?.end("本机已停止共享")},::copyCode,notice,::openLocalApps,network.guidance(),::refreshNetwork,
      viewers,{removeTrust(it,true)},HostState.rememberRequested.value,{ShareService.current?.acceptShare(true)},HostState.trustStatus.value,trustLoaded)
    }
   }
  }
  if(checking) AlertDialog(onDismissRequest={},title={Text("正在核对设备")},text={LinearProgressIndicator(Modifier.fillMaxWidth())},confirmButton={})
  val error=controller.failure.value
  if(error.isNotBlank() && !active && !host.active){
   val direct=attemptedDirect && selected?.address?.let{it in hosts}==true
   AlertDialog(onDismissRequest={controller.failure.value=""},title={Text("未能连接")},text={
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
     Text(error)
     if(direct)Secondary("请先在共享手机开启共享并允许系统录屏。若已撤销信任，请重新配对。")
    }
   },confirmButton={TextButton(onClick={
    controller.failure.value=""
    if(direct)connect(selected) else pair(selected,rememberTarget)
   }){Text(if(direct)"重试" else "重新配对")}},dismissButton={
    Row{
     if(direct)TextButton(onClick={controller.failure.value="";pair(selected,true)}){Text("重新配对")}
     TextButton(onClick={controller.failure.value=""}){Text("关闭")}
    }
   })
  }
  if(sheet!=Sheet.NONE) {
   val state=rememberModalBottomSheetState(skipPartiallyExpanded=true)
   ModalBottomSheet(onDismissRequest={scanned=null;scanNotice="";sheet=Sheet.NONE},sheetState=state,containerColor=MaterialTheme.colorScheme.surface){
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start=20.dp,end=20.dp,bottom=22.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
     when(sheet){
      Sheet.ADD->AddForm(book){alias,address,model->
       store.update(store.book.value.add(alias,address,model));sheet=Sheet.NONE
      }
      Sheet.PAIR->PairForm(selected,scanned,scanNotice,::startScan,{scanned=null},rememberTarget,preflight,{preflight=""}){address,code->
       displayName=selected?.alias?:address
       attemptedDirect=false
       if(rememberTarget && book.devices.size>=100 && book.devices.none{it.address==address})preflight="设备已满，请先移除一台设备或使用临时连接。"
       else if(controller.connect(address,code,rememberTarget)){sheet=Sheet.NONE;notice=""}else preflight=controller.status.value
      }
      Sheet.MANAGE->selected?.let{d->ManageForm(d,{alias->store.update(store.book.value.rename(d.address,alias));sheet=Sheet.NONE},{store.update(store.book.value.pin(d.address));sheet=Sheet.NONE},{sheet=Sheet.NONE;removeTrust(d.address,false)},{connect(d)},{pair(d,true)},d.address in hosts)}
      Sheet.HISTORY->HistoryForm(book,{store.update(store.book.value.clearHistory())})
      Sheet.NETWORK->NetworkForm(network,::refreshNetwork)
      Sheet.SETTINGS->{
       Text("设置",style=MaterialTheme.typography.headlineSmall)
       Text("外观",style=MaterialTheme.typography.titleMedium)
       listOf("system" to "跟随系统","light" to "浅色","dark" to "深色").forEach{(key,label)->Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(selected=store.theme.value==key,onClick={store.setTheme(key)});TextButton(onClick={store.setTheme(key)}){Text(label)}}}
       HorizontalDivider();Text("关于 PalmLink",style=MaterialTheme.typography.titleMedium);Secondary("版本 ${BuildConfig.VERSION_NAME} · 本地授权远程协助")
       Secondary("地址簿仅存本机。直连凭据加密保存，不保留配对码。可在共享本机页面撤销信任。")
       PalmOutline("完成",{sheet=Sheet.NONE})
      }
      Sheet.SESSION->{
       Text("显示与会话",style=MaterialTheme.typography.headlineSmall)
       PalmButton(if(fullscreen)"退出全屏" else "进入全屏",{fullscreen=!fullscreen;toolsExpanded=false;sheet=Sheet.NONE})
       Text("显示选项",style=MaterialTheme.typography.titleMedium)
       Secondary("视频按原比例适配，不裁切。黑边区域不会发送操作。")
       PalmOutline("横屏观看",{sheet=Sheet.NONE;controller.resetTouch();requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE})
       PalmOutline("竖屏观看",{sheet=Sheet.NONE;controller.resetTouch();requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT})
       PalmOutline("跟随系统方向",{sheet=Sheet.NONE;controller.resetTouch();requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED})
       HorizontalDivider();Text("会话信息",style=MaterialTheme.typography.titleMedium)
       if(controller.localAddress.value.isNotBlank())Secondary("本机 VPN 地址：${controller.localAddress.value}")
       Secondary("对端 VPN 地址：${controller.peerAddress.value}")
       Secondary("状态：${controller.status.value}")
       val (fw,fh)=controller.frameSize.value
       if(fw>0&&fh>0)Secondary("接收画面：${fw} × ${fh}")
       if(controller.connectedAt.value>0)Secondary("连接时间：${timeText(controller.connectedAt.value)}")
       Secondary(if(controller.connected.value)"WebRTC 媒体候选对已匹配认证地址，且已收到首帧。" else "正在建立 WebRTC 媒体路径。")
       Secondary("Tailscale VPN 内连接 · 独立加密信令；Tailscale 可能自行中继。")
       PalmButton("断开连接",::disconnect,destructive=true)
      }
      else->Unit
     }
     if(sheet!=Sheet.NONE)TextButton(onClick={scanned=null;scanNotice="";sheet=Sheet.NONE},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("取消 / 关闭")}
    }
   }
  }
 }
}

@Composable private fun AddForm(book:DeviceBook,onSave:(String,String,String)->Unit){
 var alias by remember{mutableStateOf("")};var address by remember{mutableStateOf("")};var model by remember{mutableStateOf("")}
 val duplicate=book.devices.any{it.address==address}
 Text("添加设备",style=MaterialTheme.typography.headlineSmall);Secondary("仅保存你自己的设备地址及必要信息。")
 OutlinedTextField(alias,{alias=it.take(40)},label={Text("设备别名")},singleLine=true,modifier=Modifier.fillMaxWidth())
 OutlinedTextField(address,{address=it.trim().take(15)},label={Text("Tailscale IPv4 地址")},singleLine=true,modifier=Modifier.fillMaxWidth(),supportingText={if(duplicate)Text("该地址已保存")else if(address.isNotEmpty()&&!tailnetIp(address))Text("请输入有效的 Tailscale IPv4 地址")else Text("例如共享端显示的 100.x 地址")})
 OutlinedTextField(model,{model=it.take(40)},label={Text("机型（可选）")},singleLine=true,modifier=Modifier.fillMaxWidth())
 PalmButton("保存设备",{onSave(alias,address,model)},enabled=alias.isNotBlank()&&tailnetIp(address)&&!duplicate&&book.devices.size<100)
}
/** Group only the rendered hex digits. Keep raw characters and selection in the
 * editor; both visual positions on either side of an inserted space map to the
 * same raw boundary. Literal pasted separators and invalid input stay editable. */
internal val PairCodeVisualTransformation=VisualTransformation { raw->
 val text=raw.text
 if(text.length>64||text.any{it !in "0123456789abcdefABCDEF"})TransformedText(raw,OffsetMapping.Identity)
 else {
  val spaces=(text.length-1).coerceAtLeast(0)/4
  TransformedText(AnnotatedString(formatPairCode(text)),object:OffsetMapping{
   override fun originalToTransformed(offset:Int)=offset+minOf(offset/4,spaces)
   override fun transformedToOriginal(offset:Int)=offset-offset/5
  })
 }
}
@Composable internal fun PairForm(device:DeviceEntry?,previewScan:PairQr?=null,scanNotice:String="",onScan:()->Unit={},onConsumed:()->Unit={},saveDevice:Boolean=false,preflight:String="",dismissError:()->Unit={},onConnect:(String,String)->Unit){
 var address by remember(device){mutableStateOf(device?.address?:"")}
 // No saveable state or formatter feedback: retain exactly the IME's text and selection.
 var codeInput by remember{mutableStateOf(TextFieldValue())}
 val code=normalizePairCode(codeInput.text)
 var hint by remember{mutableStateOf("")}
 LaunchedEffect(previewScan){
  if(previewScan!=null){
   if(device==null||device.address==previewScan.address){
    address=previewScan.address;codeInput=TextFieldValue(previewScan.code,TextRange(previewScan.code.length))
    hint="已填入扫码信息。请核对 Tailscale 地址后，主动点击请求连接。"
   }else hint="二维码地址与已选设备不一致。"
   onConsumed()
  }
 }
 val context=LocalContext.current
 Text(device?.alias?.let{"连接 $it"}?:if(saveDevice)"配对并保存" else "连接临时设备",style=MaterialTheme.typography.headlineSmall)
 Secondary(if(saveDevice)"两端请使用相同新版。在对方手机选择「信任并允许查看」，下次免扫码。" else "本次不建立信任。请使用相同版本，由对方确认查看。")
 PalmButton("扫码填入配对信息",onScan)
 if(scanNotice.isNotBlank())Secondary(scanNotice)
 if(device!=null)PalmCard{Text("Tailscale 地址",style=MaterialTheme.typography.labelMedium);Text(address,fontFamily=FontFamily.Monospace)}
 else OutlinedTextField(address,{address=it.trim().take(15)},label={Text("Tailscale IPv4")},singleLine=true,modifier=Modifier.fillMaxWidth())
 OutlinedTextField(codeInput,{if(it.text!=codeInput.text)hint="";codeInput=it},visualTransformation=PairCodeVisualTransformation,label={Text("当次配对码")},textStyle=MaterialTheme.typography.bodyLarge.copy(fontFamily=FontFamily.Monospace),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Ascii),modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=3,supportingText={Text(if(code.length>32||code.any{it !in "0123456789abcdef"})"格式无效，需要 32 位十六进制码" else "${code.length}/32 位 · 支持粘贴或空格分组")})
 PalmOutline("粘贴配对码",{
  val clip=context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
  if(clip!=null){val c=normalizePairCode(clip);if(validCode(c)){codeInput=TextFieldValue(c,TextRange(c.length));hint=""}else hint="剪贴板不是有效的 32 位配对码。"}else hint="剪贴板中没有可用的配对码。"
 })
 if(hint.isNotBlank())Secondary(hint)
 if(preflight.isNotBlank())AlertDialog(
  onDismissRequest=dismissError,
  title={Text("请求未发出")},
  text={Text(preflight.removePrefix("请求未发出。"))},
  confirmButton={TextButton(onClick=dismissError){Text("返回检查")}}
 )
 PalmButton("请求连接",{if(tailnetIp(address)&&validCode(code)){onConnect(address,code)}},enabled=tailnetIp(address)&&validCode(code))
 Secondary("扫码只填入本次信息，不保存配对码。")
}
@Composable private fun ManageForm(d:DeviceEntry,onRename:(String)->Unit,onPin:()->Unit,onRemove:()->Unit,onConnect:()->Unit,onPair:()->Unit,trusted:Boolean){
 var alias by remember(d){mutableStateOf(d.alias)};var confirm by remember{mutableStateOf(false)}
 Text("管理设备",style=MaterialTheme.typography.headlineSmall);Secondary(d.address)
 OutlinedTextField(alias,{alias=it.take(40)},label={Text("设备别名")},singleLine=true,modifier=Modifier.fillMaxWidth())
 PalmButton("保存名称",{onRename(alias)},enabled=alias.isNotBlank()&&alias!=d.alias)
 PalmOutline(if(trusted)"直接连接" else "连接设备",onConnect)
 if(trusted)PalmOutline("重新配对",onPair)
 if(!d.pinned)PalmOutline("设为常用设备",onPin)
 TextButton(onClick={confirm=true},modifier=Modifier.heightIn(min=48.dp)){Text("移除设备",color=MaterialTheme.colorScheme.onSurfaceVariant)}
 if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("移除此设备？")},text={Text("本机连接记录和直连凭据将一并删除。对方可在共享本机页撤销信任。")},confirmButton={TextButton(onClick={confirm=false;onRemove()}){Text("移除")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}
@Composable private fun HistoryForm(book:DeviceBook,onClear:()->Unit){
 var confirm by remember{mutableStateOf(false)}
 Text("连接记录",style=MaterialTheme.typography.headlineSmall)
 if(book.history.isEmpty())Secondary("尚无已保存设备的成功连接记录。")
 else{book.history.forEach{r->PalmCard{Text(r.alias,style=MaterialTheme.typography.titleMedium);Secondary(r.address);Secondary(timeText(r.time))}};PalmOutline("清空记录",{confirm=true})}
 if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("清空连接记录？")},text={Text("保留已添加的设备。")},confirmButton={TextButton(onClick={onClear();confirm=false}){Text("清空")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}
@Composable private fun NetworkForm(info:NetworkInfo,onRefresh:()->Unit){
 Text("网络与连接",style=MaterialTheme.typography.headlineSmall)
 PalmCard{Text("本机 VPN",style=MaterialTheme.typography.titleMedium);Secondary(if(info.vpn)"系统检测到 VPN 网络" else "暂未检测到 VPN 网络");if(info.addresses.isEmpty())Secondary("未找到可自动识别的 Tailscale IPv4，请打开 Tailscale 核对地址。")else info.addresses.forEach{Text(it,fontFamily=FontFamily.Monospace)}}
 PalmCard{Text("连接检查",style=MaterialTheme.typography.titleMedium);Secondary("1. 双方加入同一 Tailnet。");Secondary("2. 共享端开启共享并获得新配对码。");Secondary("3. 核对对端 100.64–100.127 地址及 ACL 是否允许直连端口 38467。");Secondary("4. 确认 Tailscale 的应用分流没有排除 PalmLink，并且没有其他正在运行的 VPN。");Secondary("5. 若已显示视频但画面黑屏，请共享端本人返回桌面打开允许录屏的普通应用；受保护界面不会被显示。")}
 PalmButton("重新检查本机网络",onRefresh)
}
