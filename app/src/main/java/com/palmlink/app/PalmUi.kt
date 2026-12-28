package com.palmlink.app

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

val Ink=Color(0xFF101E33); val Blue=Color(0xFF2155E6); val Mint=Color(0xFF00785E)
val Danger=Color(0xFFB3283E); val Night=Color(0xFF0D1829)
private val Light=lightColorScheme(primary=Blue,onPrimary=Color.White,background=Color(0xFFF4F7FC),onBackground=Ink,surface=Color.White,onSurface=Ink,onSurfaceVariant=Color(0xFF52647B),surfaceVariant=Color(0xFFEDF2FA),outline=Color(0xFFDCE4EF),error=Danger,secondary=Mint,primaryContainer=Color(0xFFE6EDFF),onPrimaryContainer=Blue)
private val Dark=darkColorScheme(primary=Color(0xFF9CB5FF),onPrimary=Color(0xFF10244F),background=Color(0xFF101A2C),onBackground=Color(0xFFEDF3FF),surface=Color(0xFF19263B),onSurface=Color(0xFFEDF3FF),onSurfaceVariant=Color(0xFFAFBED2),surfaceVariant=Color(0xFF22344F),outline=Color(0xFF384C68),error=Color(0xFFFF9BAA),secondary=Color(0xFF74D6B6),primaryContainer=Color(0xFF253C72),onPrimaryContainer=Color(0xFFDFE8FF))
@Composable fun PalmTheme(mode:String,content:@Composable ()->Unit) {
 val dark=mode=="dark"||(mode=="system"&&isSystemInDarkTheme())
 MaterialTheme(colorScheme=if(dark)Dark else Light,typography=Typography(
  headlineMedium=TextStyle(fontSize=26.sp,lineHeight=34.sp,fontWeight=FontWeight.Bold),
  headlineSmall=TextStyle(fontSize=24.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold),
  titleLarge=TextStyle(fontSize=20.sp,lineHeight=28.sp,fontWeight=FontWeight.SemiBold),
  titleMedium=TextStyle(fontSize=16.sp,lineHeight=23.sp,fontWeight=FontWeight.SemiBold),
  bodyLarge=TextStyle(fontSize=16.sp,lineHeight=24.sp),
  bodyMedium=TextStyle(fontSize=15.sp,lineHeight=22.sp),
  bodySmall=TextStyle(fontSize=13.sp,lineHeight=19.sp),
  labelLarge=TextStyle(fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold),
  labelMedium=TextStyle(fontSize=13.sp,lineHeight=18.sp)
 ),content=content)
}
@Composable fun Glyph(name:String,modifier:Modifier=Modifier.size(24.dp),color:Color=MaterialTheme.colorScheme.onSurfaceVariant) {
 Canvas(modifier) {
  scale(size.width/24f,size.height/24f,pivot=Offset.Zero){
   val w=1.7f
   fun l(x:Float,y:Float,a:Float,b:Float)=drawLine(color,Offset(x,y),Offset(a,b),w,StrokeCap.Round)
   fun box(x:Float,y:Float,wid:Float,h:Float,r:Float=2f)=drawRoundRect(color,Offset(x,y),Size(wid,h),CornerRadius(r),style=Stroke(w))
   fun c(x:Float,y:Float,r:Float)=drawCircle(color,r,Offset(x,y),style=Stroke(w))
   when(name){
    "devices"->{box(3f,4f,10f,16f,2f);box(15f,8f,6f,12f,1.5f);l(6f,17f,10f,17f)}
    "share"->{c(12f,16f,1.2f);drawArc(color,225f,90f,false,Offset(7f,11f),Size(10f,10f),style=Stroke(w,cap=StrokeCap.Round));drawArc(color,220f,100f,false,Offset(3f,7f),Size(18f,18f),style=Stroke(w,cap=StrokeCap.Round));drawArc(color,218f,104f,false,Offset(0f,3f),Size(24f,24f),style=Stroke(w,cap=StrokeCap.Round))}
    "settings"->{c(12f,12f,3f);c(12f,12f,7.5f);for(i in 0..7)rotate(i*45f,Offset(12f,12f)){l(12f,2.5f,12f,5f)}}
    "plus"->{l(12f,5f,12f,19f);l(5f,12f,19f,12f)}
    "pin"->{l(9f,3f,15f,3f);l(10f,3f,10f,9f);l(14f,3f,14f,9f);l(10f,9f,6f,14f);l(14f,9f,18f,14f);l(6f,14f,18f,14f);l(12f,14f,12f,21f)}
    "clock"->{c(12f,12f,8.5f);l(12f,7f,12f,12f);l(12f,12f,15.5f,14f)}
    "network"->{c(12f,12f,8.5f);l(3.5f,12f,20.5f,12f);drawOval(color,Offset(8f,3.5f),Size(8f,17f),style=Stroke(w))}
    "next"->{l(9f,6f,15f,12f);l(15f,12f,9f,18f)}
    "back"->{l(14f,5f,7f,12f);l(7f,12f,14f,19f);l(7f,12f,21f,12f)}
    "home"->{l(3f,11f,12f,4f);l(12f,4f,21f,11f);l(5f,10f,5f,20f);l(19f,10f,19f,20f);l(5f,20f,19f,20f);box(10f,14f,4f,6f,0f)}
    "task"->{box(3f,7f,15f,14f,2f);l(7f,3f,19f,3f);l(19f,3f,21f,5f);l(21f,5f,21f,18f)}
    "more"->{for(x in listOf(5f,12f,19f))drawCircle(color,1.6f,Offset(x,12f))}
    "stop"->{box(5f,5f,14f,14f,3f)}
    "shield"->{val p=Path().apply{moveTo(12f,3f);lineTo(20f,6f);lineTo(19f,15f);quadraticTo(17f,19f,12f,21f);quadraticTo(7f,19f,5f,15f);lineTo(4f,6f);close()};drawPath(p,color,style=Stroke(w));l(8f,12f,11f,15f);l(11f,15f,16f,9f)}
    "copy"->{box(8f,7f,12f,14f);l(4f,16f,4f,3f);l(4f,3f,15f,3f)}
    "full"->{l(4f,9f,4f,4f);l(4f,4f,9f,4f);l(15f,4f,20f,4f);l(20f,4f,20f,9f);l(4f,15f,4f,20f);l(4f,20f,9f,20f);l(15f,20f,20f,20f);l(20f,20f,20f,15f)}
    "close"->{l(6f,6f,18f,18f);l(18f,6f,6f,18f)}
    else->{c(12f,12f,8f)}
   }
  }
 }
}
@Composable fun PalmLogo(modifier:Modifier=Modifier.size(28.dp)) {
 Canvas(modifier){
  scale(size.width/28f,size.height/28f,pivot=Offset.Zero){
   rotate(-36f,Offset(14f,14f)){
    drawRoundRect(Blue,Offset(2f,5f),Size(15.5f,13f),CornerRadius(6.5f),style=Stroke(3f))
    drawRoundRect(Color(0xFF15A88C),Offset(10.5f,10f),Size(15.5f,13f),CornerRadius(6.5f),style=Stroke(3f))
    drawArc(Blue,195f,95f,false,Offset(2f,5f),Size(15.5f,13f),style=Stroke(3f,cap=StrokeCap.Round))
   }
  }
 }
}
@Composable fun PhoneArt(modifier:Modifier=Modifier) {
 Canvas(modifier.semantics{contentDescription="两部交叠的手机插画"}){
  val sx=size.width/160f; val sy=size.height/160f
  scale(sx,sy,pivot=Offset.Zero) {
   drawCircle(Color(0xFFB8D4FF).copy(alpha=.30f),67f,Offset(79f,78f))
   rotate(-12f,Offset(59f,79f)){
    drawRoundRect(Color(0xFF0B172B).copy(alpha=.15f),Offset(28f,21f),Size(61f,124f),CornerRadius(15f))
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF273E63),Color(0xFF10213D)),Offset(25f,20f),Offset(91f,141f)),Offset(23f,14f),Size(63f,124f),CornerRadius(13f))
    drawRoundRect(Color(0xFF4B6485),Offset(25f,16f),Size(59f,120f),CornerRadius(11f),style=Stroke(1f))
    drawCircle(Color(0xFF0C192E),19f,Offset(54f,41f));drawCircle(Color(0xFF536A88),18f,Offset(54f,41f),style=Stroke(1.2f))
    for(o in listOf(Offset(46f,35f),Offset(62f,35f),Offset(54f,49f))){drawCircle(Color(0xFF637A9B),6.2f,o);drawCircle(Color(0xFF0A1124),4.6f,o);drawCircle(Color(0xFF6DA2D9),1.5f,o-Offset(1f,1f))}
   }
   rotate(10f,Offset(103f,82f)){
    drawRoundRect(Color(0xFF10213D),Offset(74f,19f),Size(65f,126f),CornerRadius(13f))
    drawRoundRect(Color(0xFF637F9F),Offset(76f,21f),Size(61f,122f),CornerRadius(12f),style=Stroke(1.2f))
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFA5D2EE),Color(0xFFE1ECF5),Color(0xFFB9D1EA)),24f,139f),Offset(79f,24f),Size(55f,116f),CornerRadius(10f))
    drawCircle(Color(0xFFFFE2A4),16f,Offset(106f,57f))
    val far=Path().apply{moveTo(80f,105f);lineTo(80f,91f);lineTo(97f,70f);lineTo(112f,89f);lineTo(124f,80f);lineTo(133f,94f);lineTo(133f,119f);lineTo(80f,119f);close()};drawPath(far,Color(0xFF8EAFD3))
    val mid=Path().apply{moveTo(80f,112f);lineTo(100f,86f);lineTo(111f,102f);lineTo(125f,92f);lineTo(133f,101f);lineTo(133f,129f);lineTo(80f,129f);close()};drawPath(mid,Color(0xFF577FB1))
    val near=Path().apply{moveTo(80f,121f);lineTo(95f,108f);lineTo(111f,117f);lineTo(133f,103f);lineTo(133f,130f);quadraticTo(133f,139f,125f,139f);lineTo(88f,139f);quadraticTo(79f,139f,79f,131f);close()};drawPath(near,Color(0xFF29496D))
    drawRoundRect(Color(0xFF15233A),Offset(99f,27f),Size(15f,3.5f),CornerRadius(2f));drawLine(Color.White,Offset(100f,135f),Offset(113f,135f),2f,StrokeCap.Round)
   }
  }
 }
}
@Composable fun RippleArt(modifier:Modifier=Modifier.size(134.dp)) {
 Box(modifier,contentAlignment=Alignment.Center){
  Canvas(Modifier.fillMaxSize()){val r=size.minDimension/2; for(i in 1..3)drawCircle(Blue.copy(alpha=.10f+(3-i)*.04f),r*i/3,style=Stroke(2.dp.toPx()));drawCircle(Blue.copy(alpha=.10f),r*.48f)}
  Surface(shape=RoundedCornerShape(24.dp),color=Blue){Box(Modifier.size(57.dp),contentAlignment=Alignment.Center){Glyph("share",Modifier.size(32.dp),Color.White)}}
 }
}
@Composable fun PalmCard(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit) {
 Surface(modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surface, border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.72f))) {
  Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
 }
}
@Composable fun PalmButton(text:String,onClick:()->Unit,enabled:Boolean=true,destructive:Boolean=false,modifier:Modifier=Modifier) {
 Button(onClick=onClick,enabled=enabled,modifier=modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(15.dp),
 colors=ButtonDefaults.buttonColors(containerColor=if(destructive)Danger else Blue,contentColor=Color.White)) {Text(text,style=MaterialTheme.typography.labelLarge)}
}
@Composable fun PalmOutline(text:String,onClick:()->Unit,enabled:Boolean=true,modifier:Modifier=Modifier) {
 OutlinedButton(onClick=onClick,enabled=enabled,modifier=modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(15.dp)) {Text(text)}
}
@Composable fun Secondary(text:String,modifier:Modifier=Modifier) {Text(text,modifier=modifier,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)}
@Composable fun StatePill(text:String,connected:Boolean=false) {
 val c=if(connected)MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
 Surface(color=c.copy(alpha=.10f),shape=RoundedCornerShape(50)){Row(Modifier.padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){Canvas(Modifier.size(7.dp)){drawCircle(c)};Text(text,color=c,style=MaterialTheme.typography.labelMedium)}}
}
@Composable fun PalmHeader(settingsEnabled:Boolean=true,onSettings:()->Unit) {
 Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start=18.dp,end=12.dp).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically) {
  PalmLogo();Spacer(Modifier.width(9.dp));Text("PalmLink",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
  IconButton(onClick=onSettings,enabled=settingsEnabled,modifier=Modifier.size(48.dp).semantics{contentDescription="设置"}){Glyph("settings")}
 }
}
@Composable fun PalmBottom(tab:Int,locked:Boolean,onTab:(Int)->Unit) {
 Surface(color=MaterialTheme.colorScheme.surface,tonalElevation=2.dp){
  Row(Modifier.fillMaxWidth().testTag("bottom-navigation").navigationBarsPadding().padding(horizontal=18.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
   listOf("我的设备" to "devices","共享本机" to "share").forEachIndexed{i,p->
    Column(Modifier.weight(1f).heightIn(min=58.dp).clickable(enabled=!locked||i==tab){onTab(i)}
     .padding(3.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
     Surface(color=if(tab==i)MaterialTheme.colorScheme.primaryContainer else Color.Transparent,shape=RoundedCornerShape(16.dp)){
      Box(Modifier.width(68.dp).height(31.dp),contentAlignment=Alignment.Center){Glyph(p.second,color=if(tab==i)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)}
     }
     Text(p.first,color=if(tab==i)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium,fontWeight=if(tab==i)FontWeight.Bold else FontWeight.Normal)
    }
   }
  }
 }
}
fun timeText(time:Long):String=if(time==0L)"尚未连接" else DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(time))
@Composable fun DevicePage(book:DeviceBook,onAdd:()->Unit,onConnect:(DeviceEntry?)->Unit,onManage:(DeviceEntry)->Unit,onHistory:()->Unit,onNetwork:()->Unit,notice:String,networkHint:String="",trusted:Set<String> = emptySet(),onPair:()->Unit=onAdd) {
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
  Row(verticalAlignment=Alignment.CenterVertically){Text("我的设备",style=MaterialTheme.typography.headlineMedium,modifier=Modifier.weight(1f));TextButton(onClick=onAdd,modifier=Modifier.heightIn(min=48.dp)){Glyph("plus",Modifier.size(18.dp),MaterialTheme.colorScheme.primary);Text("添加设备")}}
  if(networkHint.isNotBlank())PalmCard {
   Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Glyph("network",color=MaterialTheme.colorScheme.primary);Text("连接准备",style=MaterialTheme.typography.titleMedium)}
   Secondary(networkHint)
   TextButton(onClick=onNetwork,modifier=Modifier.heightIn(min=48.dp)){Text("检查网络")}
  }
  if(book.devices.isEmpty()){
   PalmCard {Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){PhoneArt(Modifier.size(162.dp))};Text("连接你的另一台手机",style=MaterialTheme.typography.titleLarge);Secondary("首次配对后保存设备，信任后可直接查看。");PalmButton("配对并保存",onPair);PalmOutline("连接临时设备",{onConnect(null)})}
  } else {
   val featured=book.devices.first()
   Surface(shape=RoundedCornerShape(24.dp),border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outline),color=MaterialTheme.colorScheme.surface){
    Column(Modifier.background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surface,MaterialTheme.colorScheme.primaryContainer.copy(alpha=.52f)))).padding(17.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){Glyph("pin",Modifier.size(19.dp),MaterialTheme.colorScheme.primary);Spacer(Modifier.width(6.dp));Text("常用设备",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge,modifier=Modifier.weight(1f));IconButton(onClick={onManage(featured)},modifier=Modifier.size(48.dp).semantics{contentDescription="管理常用设备"}){Glyph("more")}}
     Row(Modifier.fillMaxWidth().clickable{onConnect(featured)},verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
       Text(featured.alias,style=MaterialTheme.typography.headlineSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
       if(featured.model.isNotBlank())Secondary(featured.model)
       Secondary(featured.address)
       Text("上次连接 · ${timeText(featured.lastConnected)}",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
      };PhoneArt(Modifier.width(112.dp).height(132.dp))
     }
     if(featured.address in trusted)Secondary("已信任 · 对方开启共享后免扫码查看")
     PalmButton(if(featured.address in trusted)"直接连接" else "连接设备",{onConnect(featured)})
    }
   }
   if(book.devices.size>1) PalmCard {
    Text("其他设备",style=MaterialTheme.typography.titleMedium)
    book.devices.drop(1).forEachIndexed { index,d->
     if(index>0) HorizontalDivider(color=MaterialTheme.colorScheme.outline)
     Row(verticalAlignment=Alignment.CenterVertically){
      Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(13.dp)){Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){Glyph("devices")}}
      Column(Modifier.weight(1f).clickable{onConnect(d)}.padding(start=11.dp,top=10.dp,bottom=10.dp)){Text(d.alias,style=MaterialTheme.typography.titleMedium);Secondary(if(d.address in trusted)"已信任 · "+d.address else d.model.ifBlank{d.address})}
      IconButton(onClick={onManage(d)},modifier=Modifier.semantics{contentDescription="管理 ${d.alias}"}){Glyph("more")}
     }
    }
   }
   PalmOutline("配对并保存",onPair)
   TextButton(onClick={onConnect(null)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text("连接临时设备")}
  }
  if(notice!="未连接"&&notice.isNotBlank()) PalmCard {Text("上次会话",fontWeight=FontWeight.SemiBold);Secondary(notice)}
  PalmCard {GroupRow("clock","连接记录",if(book.history.isEmpty())"没有连接记录" else "${book.history.size} 条已保存设备的记录",onHistory);HorizontalDivider(color=MaterialTheme.colorScheme.outline);GroupRow("network","网络与连接","Tailscale 地址与连接诊断",onNetwork)}
  Secondary("仅在本机保存你主动添加的设备。不保存配对码，不上传地址簿。")
  Spacer(Modifier.height(10.dp))
 }
}
@Composable fun GroupRow(icon:String,title:String,detail:String,onClick:()->Unit) {
 Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(onClick=onClick),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
  Glyph(icon,Modifier.size(24.dp),MaterialTheme.colorScheme.primary)
  Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleMedium);Text(detail,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}
  Glyph("next")
 }
}
