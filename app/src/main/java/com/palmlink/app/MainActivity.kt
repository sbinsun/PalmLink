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
  runCatching{startForegroundService(Intent(this,ShareService::class.java).putExtra("ip",requestIp).putExtra("projection",it.data))}
   .onFailure{notice="系统未允许启动共享服务，请返回前台后重试。"}
 }
 override fun onCreate(savedInstanceState:Bundle?) {
  super.onCreate(savedInstanceState)
  WindowCompat.setDecorFitsSystemWindows(window,false)
  window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  controller=Controller(this);store=DeviceStore(this);refreshNetwork()
  if(HostState.active.value)tab=1
  setContent{PalmTheme(store.theme.value){App()}}
 }
 override fun onNewIntent(intent:Intent){super.onNewIntent(intent);if(HostState.active.value){tab=1;sheet=Sheet.NONE}}
 override fun onResume(){super.onResume();HostState.access.value=PalmAccessibility.current!=null;refreshNetwork()}
 override fun onStop(){super.onStop();if(::controller.isInitialized&&controller.active.value)controller.end("控制端已离开前台。请使用新配对码连接。")}
 override fun onConfigurationChanged(c:Configuration){super.onConfigurationChanged(c);if(::controller.isInitialized)controller.resetTouch()}
 private fun refreshNetwork(){
  network=networkInfo(this)
  if(!manuallyEdited&&!HostState.active.value)ip=network.addresses.singleOrNull()?:""
 }
 private fun startHost(){
  if(!tailnetIp(ip)){notice="请输入有效的本机 Tailscale IPv4 地址。";return}
  if(TailnetPath.resolve(this,ip)==null){notice="该地址不属于当前可用 VPN，或 VPN 路径不明确。请先连接 Tailscale 并核对本机地址。";return}
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);return}
  if(!getSystemService(NotificationManager::class.java).areNotificationsEnabled()){notice="请在系统设置启用 PalmLink 通知。";return}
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
 private fun connect(d:DeviceEntry?){selected=d;scanned=null;scanNotice="";sheet=Sheet.PAIR}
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
  LaunchedEffect(active,fullscreen,themeDark){
   if(active)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)else{window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);fullscreen=false;toolsExpanded=false;requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;if(sheet==Sheet.SESSION)sheet=Sheet.NONE}
   setBars(themeDark||active,active&&fullscreen)
  }
  LaunchedEffect(connected){if(connected)store.update(store.book.value.connected(controller.peerAddress.value,System.currentTimeMillis()))}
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
     if(t==0)DevicePage(book,{sheet=Sheet.ADD},::connect,{selected=it;sheet=Sheet.MANAGE},{sheet=Sheet.HISTORY},{refreshNetwork();sheet=Sheet.NETWORK},controller.status.value,network.guidance())
     else SharePage(host,ip,{ip=it.trim();manuallyEdited=true},Build.MODEL,network.addresses.singleOrNull()==ip,
      ::startHost,{startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))},{ShareService.current?.acceptShare()},
      {ShareService.current?.reject()},{ShareService.current?.grant()},{ShareService.current?.revoke()},
      {ShareService.current?.end("本机已停止共享")},::copyCode,notice,::openLocalApps,network.guidance(),::refreshNetwork)
    }
   }
  }
  if(sheet!=Sheet.NONE) {
   val state=rememberModalBottomSheetState(skipPartiallyExpanded=true)
   ModalBottomSheet(onDismissRequest={scanned=null;scanNotice="";sheet=Sheet.NONE},sheetState=state,containerColor=MaterialTheme.colorScheme.surface){
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start=20.dp,end=20.dp,bottom=22.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){
     when(sheet){
      Sheet.ADD->AddForm(book){alias,address,model->
       store.update(store.book.value.add(alias,address,model));sheet=Sheet.NONE
      }
      Sheet.PAIR->PairForm(selected,scanned,scanNotice,::startScan,{scanned=null}){address,code->
       displayName=selected?.alias?:address
       if(controller.connect(address,code)){sheet=Sheet.NONE;notice=""}else scanNotice=controller.status.value
      }
      Sheet.MANAGE->selected?.let{d->ManageForm(d,{alias->store.update(store.book.value.rename(d.address,alias));sheet=Sheet.NONE},{store.update(store.book.value.pin(d.address));sheet=Sheet.NONE},{store.update(store.book.value.remove(d.address));sheet=Sheet.NONE},{connect(d)})}
      Sheet.HISTORY->HistoryForm(book,{store.update(store.book.value.clearHistory())})
      Sheet.NETWORK->NetworkForm(network,::refreshNetwork)
      Sheet.SETTINGS->{
       Text("设置",style=MaterialTheme.typography.headlineSmall)
       Text("外观",style=MaterialTheme.typography.titleMedium)
       listOf("system" to "跟随系统","light" to "浅色","dark" to "深色").forEach{(key,label)->Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(selected=store.theme.value==key,onClick={store.setTheme(key)});TextButton(onClick={store.setTheme(key)}){Text(label)}}}
       HorizontalDivider();Text("关于 PalmLink",style=MaterialTheme.typography.titleMedium);Secondary("版本 ${BuildConfig.VERSION_NAME} · 本地授权远程协助")
       Secondary("地址簿仅存本机。不会保存配对码，也不会自动连接。")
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
@Composable internal fun PairForm(device:DeviceEntry?,previewScan:PairQr?=null,scanNotice:String="",onScan:()->Unit={},onConsumed:()->Unit={},onConnect:(String,String)->Unit){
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
 Text(device?.alias?.let{"连接 $it"}?:"连接临时设备",style=MaterialTheme.typography.headlineSmall)
 Secondary("扫描二维码或手动输入配对码。两端使用相同版本，连接后仍需对方本人确认。")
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
 PalmButton("请求连接",{if(tailnetIp(address)&&validCode(code)){onConnect(address,code)}},enabled=tailnetIp(address)&&validCode(code))
 Secondary("扫码仅本机识别，不自动连接，不保存配对码。过期或断开后需重新配对。")
}
@Composable private fun ManageForm(d:DeviceEntry,onRename:(String)->Unit,onPin:()->Unit,onRemove:()->Unit,onConnect:()->Unit){
 var alias by remember(d){mutableStateOf(d.alias)};var confirm by remember{mutableStateOf(false)}
 Text("管理设备",style=MaterialTheme.typography.headlineSmall);Secondary(d.address)
 OutlinedTextField(alias,{alias=it.take(40)},label={Text("设备别名")},singleLine=true,modifier=Modifier.fillMaxWidth())
 PalmButton("保存名称",{onRename(alias)},enabled=alias.isNotBlank()&&alias!=d.alias)
 PalmOutline("连接设备",onConnect)
 if(!d.pinned)PalmOutline("设为常用设备",onPin)
 TextButton(onClick={confirm=true},modifier=Modifier.heightIn(min=48.dp)){Text("移除设备",color=MaterialTheme.colorScheme.onSurfaceVariant)}
 if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("移除此设备？")},text={Text("对应的本机连接记录也将删除。")},confirmButton={TextButton(onClick={confirm=false;onRemove()}){Text("移除")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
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
