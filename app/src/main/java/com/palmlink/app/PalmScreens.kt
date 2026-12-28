package com.palmlink.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

data class HostUi(val active:Boolean=false,val pending:Boolean=false,val streaming:Boolean=false,val control:Boolean=false,
                  val access:Boolean=false,val address:String="",val peer:String="",val code:String="",val remaining:Int=0,val status:String="未共享")

@Composable fun SharePage(state:HostUi,ip:String,onIp:(String)->Unit,deviceName:String,detected:Boolean,
                          onStart:()->Unit,onAccessibility:()->Unit,onApprove:()->Unit,onReject:()->Unit,onGrant:()->Unit,
                          onRevoke:()->Unit,onStop:()->Unit,onCopy:()->Unit,notice:String,
                          onOpenLocalApps:()->Unit={},networkHint:String="",onNetworkCheck:()->Unit={},
                          viewers:Set<String> = emptySet(),onForget:(String)->Unit={},canTrust:Boolean=false,
                          onTrust:()->Unit={},trustStatus:String="",trustLoaded:Boolean=true) {
 var forgetting by remember(state.active){mutableStateOf<String?>(null)}
 val compact=LocalConfiguration.current.screenHeightDp<720||LocalDensity.current.fontScale>1.2f
 val approved=state.active&&!state.pending&&state.code.isBlank()
 var qrOpen by remember(state.code,state.active,state.pending){mutableStateOf(false)}
 Column(Modifier.fillMaxSize()) {
 Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(15.dp)) {
  Text("共享本机",style=MaterialTheme.typography.headlineMedium)
  if(!state.active||!compact)Secondary("由你决定谁可以查看这台手机。")
  if(!state.active){
   if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodyMedium)
   PalmCard {
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
     Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.primaryContainer){Box(Modifier.size(54.dp),contentAlignment=Alignment.Center){Glyph("devices",Modifier.size(30.dp),MaterialTheme.colorScheme.primary)}}
     Column(Modifier.weight(1f)){Text("本机",style=MaterialTheme.typography.titleMedium);Secondary(deviceName)}
    }
    if(networkHint.isNotBlank()) {
     Secondary(networkHint)
     TextButton(onClick=onNetworkCheck,modifier=Modifier.heightIn(min=48.dp)){Text("重新检查网络")}
    }
    OutlinedTextField(value=ip,onValueChange=onIp,label={Text("本机 Tailscale IPv4")},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("share-ip"),supportingText={Text(if(detected)"已识别唯一 VPN 地址；仍可手动核对。" else "输入 Tailscale 应用中本机显示的 100.x 地址。")})
    if(viewers.isNotEmpty())Secondary("开启后，以下已信任设备可直接查看。需要操作时仍须单独授权。")
    PalmButton("开启共享",onStart,enabled=trustLoaded && tailnetIp(ip))
   }
   if(viewers.isNotEmpty())PalmCard {
    Text("已信任的控制设备",style=MaterialTheme.typography.titleMedium)
    viewers.sorted().forEach { address ->
     Row(verticalAlignment=Alignment.CenterVertically){
      Text(address,Modifier.weight(1f),fontFamily=FontFamily.Monospace)
      TextButton(onClick={forgetting=address}){Text("撤销信任",color=MaterialTheme.colorScheme.error)}
     }
    }
   }
   PalmCard {
    Text("操作权限",style=MaterialTheme.typography.titleMedium)
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Glyph("shield",color=MaterialTheme.colorScheme.primary);Text(if(state.access)"无障碍服务已启用" else "无障碍服务未启用",style=MaterialTheme.typography.bodyLarge)}
    Secondary("仅查看不需要无障碍。允许点击、长按、滑动和导航时，仍需本人单独确认。")
    if(!state.access)PalmOutline("前往系统授权",onAccessibility)
   }
   if(state.status!="未共享") PalmCard {Text("上次共享",style=MaterialTheme.typography.titleMedium);Secondary(state.status)}
  } else {
   PalmCard {
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){RippleArt(Modifier.size(if(compact)84.dp else 134.dp))}
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){StatePill(if(state.streaming)if(state.control)"可操作" else "仅查看 · 已连接" else if(state.pending)"来访请求" else if(approved)"视频连接中" else "等待连接",state.streaming)}
    Text(if(state.pending)"请核对来访设备" else if(state.streaming)"正在共享本机" else if(approved)"正在连接画面" else "等待另一台设备",modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,style=if(compact)MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall)
    if(compact)Text("$deviceName · ${state.address}",modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
    else {Text(deviceName,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(state.address,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,style=MaterialTheme.typography.bodyLarge,fontFamily=FontFamily.Monospace)}
    if(trustStatus.isNotBlank())Text(trustStatus,color=MaterialTheme.colorScheme.primary)
    if(validCode(state.code)&&tailnetIp(state.address)&&!state.pending&&!state.streaming){
     if(state.status!="等待控制端连接" && state.status!="未共享")Secondary(state.status)
     if(viewers.isNotEmpty())Secondary("已信任的设备可点「直接连接」")
     PalmButton("显示配对二维码",{qrOpen=true},enabled=state.remaining>0)
     HorizontalDivider(color=MaterialTheme.colorScheme.outline)
     Text("一次性配对码",style=MaterialTheme.typography.titleMedium)
     val groups=state.code.uppercase().chunked(4)
     Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant,androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally){
      groups.chunked(4).forEach{ row->Text(row.joinToString(" "),fontFamily=FontFamily.Monospace,fontSize=19.sp,lineHeight=29.sp,fontWeight=FontWeight.Bold,textAlign=TextAlign.Center)}
      Text("剩余 ${state.remaining} 秒",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
     PalmOutline("复制配对码",onCopy)
    }
    if(state.pending)Secondary("请核对来访地址，首次允许后仅查看。")
    if(approved) {
     HorizontalDivider(color=MaterialTheme.colorScheme.outline)
     Text("在本机打开要共享的应用",style=MaterialTheme.typography.titleMedium)
     Secondary("PalmLink 自身受保护，因此控制端可能看到黑屏。请由本机本人返回桌面、打开允许录屏的普通应用。共享通知会保留，可随时返回或停止。")
     PalmOutline("返回本机桌面",onOpenLocalApps)
    }
    if(state.streaming){
     if(state.peer.isNotBlank())Secondary("对端 · ${state.peer}")
     if(state.control){Secondary("本次操作已授权。你可以立即降回仅查看。");PalmOutline("降回仅查看",onRevoke)}
     else {Secondary("仅查看不会执行远程手势。需要时由你本人允许本次操作。");PalmButton("允许本次操作",onGrant,enabled=state.access);if(!state.access)Secondary("请停止共享，先启用无障碍服务后重新配对。")}
    }
    if(!state.streaming&&!state.pending&&state.code.isEmpty())Secondary(state.status)
   }
  }
  if(state.active && notice.isNotBlank())PalmCard{Text("提示",style=MaterialTheme.typography.titleMedium);Secondary(notice)}
  PalmCard(Modifier.testTag("privacy-panel")) {
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Glyph("shield",color=MaterialTheme.colorScheme.primary);Text("隐私与安全",style=MaterialTheme.typography.titleMedium)}
   Secondary("每次开启共享都需要系统授权，已信任设备可直接查看。可以随时停止；锁屏、断开或共享端方向改变即结束。")
   Secondary("不打开密码、支付和系统授权界面。不会读取文字、录音或后台录制。")
  }
  Spacer(Modifier.height(16.dp))
 }
 // Always in the Scaffold's safe content region, never over the scroll body or bottom bar.
 if(state.active) Surface(color=MaterialTheme.colorScheme.surface,tonalElevation=2.dp,modifier=Modifier.fillMaxWidth()) {
  Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=6.dp)) {
   PalmButton(if(state.streaming)"立即停止共享" else if(state.pending)"停止共享" else "停止等待", {qrOpen=false;onStop()},destructive=true,modifier=Modifier.testTag("fixed-stop"))
  }
 }
 }
 forgetting?.let { address ->
  AlertDialog(onDismissRequest={forgetting=null},title={Text("撤销这台设备的信任？")},
   text={Text("撤销后，$address 必须重新配对才能查看。")},
   confirmButton={TextButton(onClick={forgetting=null;onForget(address)}){Text("确认撤销")}},
   dismissButton={TextButton(onClick={forgetting=null}){Text("取消")}})
 }
 if(state.active && state.pending){
  AlertDialog(onDismissRequest=onReject,
   properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn,dismissOnClickOutside=false),
   title={Text("有设备请求查看")},text={
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Text(state.peer,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.titleMedium)
     Text(if(canTrust)"仅信任自己的设备。以后开启共享时，它可免扫码、免确认查看。操作权限另行授权。" else "请核对控制手机的地址。只允许这一次查看，不授予操作权限。")
     if(canTrust)PalmButton("信任并允许查看",onTrust)
     if(canTrust)PalmOutline("仅本次查看",onApprove) else PalmButton("允许查看",onApprove)
    }
   },confirmButton={TextButton(onClick=onReject){Text("拒绝请求",color=MaterialTheme.colorScheme.error)}},
   dismissButton={TextButton(onClick=onStop){Text("停止共享")}})
 }
 if(qrOpen&&state.active&&!state.pending&&!state.streaming&&state.remaining>0&&validCode(state.code)&&tailnetIp(state.address)) {
  AlertDialog(onDismissRequest={qrOpen=false},title={Text("近距离扫码配对")},text={
   Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
    PairQrArt(state.address,state.code,Modifier.size(210.dp))
    Secondary("请在控制端主动点击扫码。剩余 ${state.remaining} 秒，到期后需重新配对。")
    Secondary(if(state.status=="等待控制端连接")"扫码后，在控制端点「请求连接」。" else state.status)
   }
  },confirmButton={TextButton(onClick={qrOpen=false}){Text("关闭")}},dismissButton={TextButton(onClick={qrOpen=false;onStop()}){Text("停止等待",color=Danger)}},properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn))
 }
}
@Composable internal fun PairQrArt(address:String,code:String,modifier:Modifier=Modifier.size(210.dp)){
 val matrix=remember(address,code){PairQr.matrix(address,code)}
 Canvas(modifier.semantics{contentDescription="一次性离线配对二维码"}){
  drawRect(Color.White)
  val m=matrix?:return@Canvas
  val cell=kotlin.math.floor(size.minDimension/m.width).coerceAtLeast(1f)
  val ox=kotlin.math.floor((size.width-cell*m.width)/2)
  val oy=kotlin.math.floor((size.height-cell*m.height)/2)
  for(y in 0 until m.height)for(x in 0 until m.width)if(m[x,y])drawRect(Color.Black,Offset(ox+x*cell,oy+y*cell),Size(cell,cell))
 }
}

@Composable fun SessionPage(controller:Controller,name:String,fullscreen:Boolean,expanded:Boolean,onExpand:()->Unit,onMore:()->Unit,onDisconnect:()->Unit,onCancel:()->Unit) {
 val connected=controller.connected.value
 val allowed=controller.allowed.value
 val status=controller.status.value
 val r=controller.rtc.value
 val fg=Color(0xFFE6EEFF)
 Surface(color=Night,contentColor=fg,modifier=Modifier.fillMaxSize()) {
  Box(Modifier.fillMaxSize()) {
   Column(Modifier.fillMaxSize().then(if(fullscreen)Modifier else Modifier.statusBarsPadding().navigationBarsPadding())){
    if(!fullscreen)Surface(color=Color(0xFF15243B),contentColor=fg){
     Row(Modifier.fillMaxWidth().heightIn(min=66.dp).padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
      PalmLogo(Modifier.size(28.dp));Column(Modifier.weight(1f)){Text(name,style=MaterialTheme.typography.titleMedium,maxLines=1);Text(if(connected)if(allowed)"可操作" else "仅查看" else "连接中",color=if(connected)Color(0xFF71D8B7)else Color(0xFFB9CEFF),fontSize=13.sp)}
      Button(onClick=onDisconnect,modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.buttonColors(containerColor=Danger,contentColor=Color.White)){Text("断开")}
     }
    }
    Box(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF080F1C)),contentAlignment=Alignment.Center) {
     if(r!=null)key(r){AndroidView(factory={r.createRenderer().apply{setOnTouchListener{v,e->controller.touch(v,e)}}},modifier=Modifier.fillMaxSize(),onReset=null,onRelease={r.removeRenderer(it)})}
     if(!connected) BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
      if(maxHeight<260.dp && maxWidth>400.dp) {
       Row(Modifier.widthIn(max=580.dp).padding(horizontal=22.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(22.dp)){
        RippleArt(Modifier.size(82.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
         Text("正在连接",style=MaterialTheme.typography.titleLarge,color=Color.White)
         Text(status,color=Color(0xFFB9C8E0),style=MaterialTheme.typography.bodyMedium)
         OutlinedButton(onClick=onCancel,modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=Color(0xFFE6EEFF))){Text("取消连接")}
        }
       }
      } else Column(Modifier.padding(22.dp).verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)){
       RippleArt(Modifier.size(110.dp));Text("正在连接",style=MaterialTheme.typography.headlineSmall,color=Color.White);Text(status,textAlign=TextAlign.Center,color=Color(0xFFB9C8E0));OutlinedButton(onClick=onCancel,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),colors=ButtonDefaults.outlinedButtonColors(contentColor=Color(0xFFE6EEFF))){Text("取消连接")}
      }
     }
    }
    if(!fullscreen){
     Surface(color=Color(0xFF15243B),contentColor=fg){
      Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=7.dp)){
       if(connected && controller.trustNotice.value.isNotBlank())Text(controller.trustNotice.value,color=Color(0xFF71D8B7),fontSize=13.sp,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center)
       if(!allowed)Text(if(connected)"仅查看中，请对方允许本次操作" else "操作权限默认关闭",color=Color(0xFFB9C8E0),fontSize=13.sp,modifier=Modifier.fillMaxWidth().padding(4.dp),textAlign=TextAlign.Center)
       if(connected)Text("黑屏时，请共享端本人打开普通应用；受保护界面不会显示。",color=Color(0xFFB9C8E0),fontSize=12.sp,modifier=Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=2.dp),textAlign=TextAlign.Center)
       SessionButtons(allowed,onMore){controller.action(it)}
      }
     }
    }
   }
   if(fullscreen){
    Surface(modifier=Modifier.align(Alignment.CenterEnd).padding(end=4.dp).heightIn(min=48.dp).widthIn(min=48.dp),color=Color(0xDD243652),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp),onClick=onExpand){
     Box(Modifier.size(48.dp).semantics{contentDescription="展开或收起全屏工具"},contentAlignment=Alignment.Center){Glyph("more",color=Color.White)}
    }
    if(expanded){
     Surface(modifier=Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),color=Color(0xF0223148),shape=androidx.compose.foundation.shape.RoundedCornerShape(20.dp)){
      Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally){
       Text(if(allowed)"可操作" else "仅查看",color=Color(0xFFACD9E9),style=MaterialTheme.typography.bodySmall)
       SessionButtons(allowed,onMore){controller.action(it)}
       TextButton(onClick=onDisconnect,modifier=Modifier.heightIn(min=48.dp)){Text("断开连接",color=Color(0xFFFFA6B1))}
      }
     }
    }
   }
  }
 }
}
@Composable private fun SessionButtons(allowed:Boolean,onMore:()->Unit,onAction:(String)->Unit) {
 Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
  listOf(Triple("返回","back","back"),Triple("主页","home","home"),Triple("任务","task","recents"),Triple("更多","more","more")).forEach{(label,icon,action)->
   val enabled=allowed||action=="more"
   TextButton(onClick={if(action=="more")onMore()else onAction(action)},enabled=enabled,modifier=Modifier.weight(1f).heightIn(min=52.dp),contentPadding=PaddingValues(4.dp)){
    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
     val col=if(enabled)Color(0xFFE6EEFF)else Color(0xFF738199)
     Glyph(icon,Modifier.size(22.dp),col);Text(label,color=col,style=MaterialTheme.typography.labelMedium)
    }
   }
  }
 }
}
