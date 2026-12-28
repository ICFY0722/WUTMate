package cn.wutmate.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import cn.wutmate.R
import cn.wutmate.domain.*
import kotlinx.coroutines.*

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.text.KeyboardOptions
import java.time.LocalDate

val Blue=Color(0xFF1A64DF)
private val DayPalette=lightColorScheme(
    primary=Blue, onPrimary=Color.White, primaryContainer=Color(0xFFE6F0FF), onPrimaryContainer=Color(0xFF174FA9),
    secondary=Color(0xFF126E69), secondaryContainer=Color(0xFFDBF5EF), onSecondaryContainer=Color(0xFF11635B),
    tertiary=Color(0xFFA04F12), tertiaryContainer=Color(0xFFFFEDD7), onTertiaryContainer=Color(0xFF8E440F),
    background=Color(0xFFF3F7FD), onBackground=Color(0xFF152743), surface=Color.White, onSurface=Color(0xFF152743),
    surfaceVariant=Color(0xFFECF2F9), onSurfaceVariant=Color(0xFF51667F), outline=Color(0xFF798BA2),
    outlineVariant=Color(0xFFDFE8F4), error=Color(0xFFB6333D), errorContainer=Color(0xFFFFE6E5),
    surfaceContainer=Color(0xFFF2F6FC),surfaceContainerHigh=Color.White,surfaceContainerHighest=Color(0xFFDFE9F5))
private val NightPalette=darkColorScheme(
    primary=Color(0xFF94C0FF), onPrimary=Color(0xFF052B5B), primaryContainer=Color(0xFF173964), onPrimaryContainer=Color(0xFFBBD8FF),
    secondary=Color(0xFF80DED1), secondaryContainer=Color(0xFF103F42), onSecondaryContainer=Color(0xFFAEF2E4),
    tertiary=Color(0xFFFFBC80), tertiaryContainer=Color(0xFF533620), onTertiaryContainer=Color(0xFFFFD4AD),
    background=Color(0xFF0B1727), onBackground=Color(0xFFE5EEF9), surface=Color(0xFF15263B), onSurface=Color(0xFFE5EEF9),
    surfaceVariant=Color(0xFF20354D), onSurfaceVariant=Color(0xFFA9BBD3), outline=Color(0xFF8A9FB9),
    outlineVariant=Color(0xFF31455D), error=Color(0xFFFFA8A7), errorContainer=Color(0xFF53232C),
    surfaceContainer=Color(0xFF192C43),surfaceContainerHigh=Color(0xFF1D3149),surfaceContainerHighest=Color(0xFF34485F))
val colors:ColorScheme @Composable get() = MaterialTheme.colorScheme
val muted:Color @Composable get() = colors.onSurfaceVariant
val dark:Boolean @Composable get()=colors.background.luminance()<.3f
val largeText:Boolean @Composable get()=LocalDensity.current.fontScale>1.25f
val gap=Arrangement.spacedBy(12.dp)
val round=RoundedCornerShape(20.dp)
private val font=Typography()
@Composable fun MateStyle(night:Boolean, content:@Composable ()->Unit) {
    MaterialTheme(colorScheme=if(night) NightPalette else DayPalette, typography=font.copy(
        titleLarge=TextStyle(fontSize=24.sp,lineHeight=32.sp,fontWeight=FontWeight.Bold),
        titleMedium=TextStyle(fontSize=18.sp,lineHeight=26.sp,fontWeight=FontWeight.SemiBold),
        titleSmall=TextStyle(fontSize=16.sp,lineHeight=23.sp,fontWeight=FontWeight.Medium),
        bodyLarge=TextStyle(fontSize=16.sp,lineHeight=25.sp),
        bodyMedium=TextStyle(fontSize=14.sp,lineHeight=22.sp),
        bodySmall=TextStyle(fontSize=13.sp,lineHeight=20.sp),
        labelLarge=TextStyle(fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium)
    ),content=content)
}
@Composable fun Glyph(id:Int, size:Int=22,tint:Color=LocalContentColor.current,description:String?=null) =
    Icon(painterResource(id),contentDescription=description,tint=tint,modifier=Modifier.size(size.dp))
@Composable fun IconTap(id:Int, label:String, tint:Color=colors.onSurface, enabled:Boolean=true, click:()->Unit) {
    IconButton(onClick=click,enabled=enabled,modifier=Modifier.size(48.dp)) {
        Glyph(id,22,if(enabled)tint else muted.copy(alpha=.5f),label)
    }
}
@Composable fun Symbol(id:Int,tint:Color=colors.primary,size:Int=42) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size*.32f).dp)).background(tint.copy(alpha=if(dark).16f else .095f)),contentAlignment=Alignment.Center){
        Glyph(id,(size*.53).toInt(),tint)
    }
}
@Composable fun Fish(size:Int=62) = Image(painterResource(R.drawable.mate),null,Modifier.size(size.dp),contentScale=ContentScale.Fit)
@Composable fun Title(text:String,modifier:Modifier=Modifier,color:Color=colors.onSurface) =
    Text(text,modifier,style=MaterialTheme.typography.titleMedium,color=color)
@Composable fun Lead(text:String,modifier:Modifier=Modifier,color:Color=colors.onSurface) =
    Text(text,modifier,style=MaterialTheme.typography.titleSmall,color=color)
@Composable fun Body(text:String,modifier:Modifier=Modifier,color:Color=colors.onSurface) =
    Text(text,modifier,style=MaterialTheme.typography.bodyMedium,color=color)
@Composable fun Note(text:String,modifier:Modifier=Modifier,color:Color=muted) =
    Text(text,modifier,style=MaterialTheme.typography.bodySmall,color=color)
@Composable fun Div() = HorizontalDivider(color=colors.outlineVariant, thickness=0.75.dp)
@Composable fun Sheet(modifier:Modifier=Modifier,pad:Int=17, bg:Color=colors.surface, onTap:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit) {
    Surface(modifier=modifier.fillMaxWidth().then(if(onTap!=null)Modifier.clip(round).clickable(role=Role.Button,onClick=onTap)else Modifier),
        shape=round,color=bg,contentColor=colors.onSurface,shadowElevation=if(bg==colors.surface&&!dark)0.65.dp else 0.dp) {
        Column(Modifier.padding(pad.dp),content=content)
    }
}
@Composable fun Pill(label:String,tint:Color=colors.primary) {
    Text(label,Modifier.clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha=if(dark).18f else .09f)).padding(horizontal=9.dp,vertical=4.dp),
        color=tint,style=MaterialTheme.typography.bodySmall,fontWeight=FontWeight.Medium)
}
@Composable fun Heading(title:String, action:String="", onClick:()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically) {
        Title(title,Modifier.weight(1f).semantics { heading() })
        if(action.isNotBlank()) LinkButton(action,onClick=onClick)
    }
}
@Composable fun LinkButton(text:String, color:Color=colors.primary, onClick:()->Unit) {
    TextButton(onClick=onClick,contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),modifier=Modifier.heightIn(min=48.dp)) {
        Text(text,color=color,fontSize=14.sp)
    }
}
@Composable fun Action(label:String,modifier:Modifier=Modifier,secondary:Boolean=false,enabled:Boolean=true,danger:Boolean=false,click:()->Unit) =
    Action(label,0,modifier,secondary,enabled,danger,click)
@Composable fun Action(label:String,icon:Int,modifier:Modifier=Modifier,secondary:Boolean=false,enabled:Boolean=true,danger:Boolean=false,click:()->Unit) {
    val pair=when {danger->colors.errorContainer to colors.error; secondary->colors.primaryContainer to colors.onPrimaryContainer;else->colors.primary to colors.onPrimary }
    Button(onClick=click,enabled=enabled,shape=RoundedCornerShape(15.dp),
        colors=ButtonDefaults.buttonColors(containerColor=pair.first,contentColor=pair.second),
        contentPadding=PaddingValues(horizontal=15.dp,vertical=12.dp),modifier=modifier.heightIn(min=48.dp)) {
        if(icon!=0) { Glyph(icon,19); Spacer(Modifier.width(7.dp)) }
        Text(label,textAlign=TextAlign.Center)
    }
}
@Composable fun MenuItem(icon:Int,title:String,detail:String="",color:Color=colors.primary, trailing:String="",click:()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=click).padding(horizontal=15.dp,vertical=13.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
        if(icon!=0) Symbol(icon,color,38)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
            Lead(title)
            if(detail.isNotEmpty()) Note(detail)
        }
        if(trailing.isNotBlank()) Note(trailing,Modifier.widthIn(max=108.dp),colors.primary)
        Glyph(R.drawable.ic_chevron_right,17,muted)
    }
}
@Composable fun Toggle(label:String,checked:Boolean,detail:String="",enabled:Boolean=true,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight=54.dp).toggleable(checked,enabled=enabled,role=Role.Switch,onValueChange=change)
        .semantics { stateDescription=if(checked)"已开启" else "已关闭" }.padding(vertical=5.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Lead(label);if(detail.isNotEmpty())Note(detail) }
        Switch(checked,null,enabled=enabled)
    }
}
@Composable fun Field(label:String,value:String,modifier:Modifier=Modifier,lines:Int=1,hint:String="",number:Boolean=false,secret:Boolean=false,
                     error:String="",max:Int=500, change:(String)->Unit) {
    OutlinedTextField(value=value,onValueChange={if(it.length<=max)change(it)},label={ Text(label) },
        modifier=modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),
        singleLine=lines==1,minLines=lines, maxLines=if(lines==1)1 else 14,
        textStyle=MaterialTheme.typography.bodyLarge, isError=error.isNotEmpty(),
        supportingText=if(error.isNotBlank()||hint.isNotBlank()) {{Text(error.ifBlank{hint},fontSize=12.sp)}} else null,
        keyboardOptions=KeyboardOptions(keyboardType=when{secret->KeyboardType.Password;number->KeyboardType.Decimal;else->KeyboardType.Text},autoCorrectEnabled=!secret),
        visualTransformation=if(secret)PasswordVisualTransformation()else VisualTransformation.None)
}
@Composable fun Wrap(modifier:Modifier=Modifier,content:@Composable FlowRowScope.()->Unit) {
    FlowRow(modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(3.dp),content=content)
}
@Composable fun Choice(label:String,active:Boolean,click:()->Unit) {
    Box(Modifier.heightIn(min=48.dp).widthIn(min=48.dp).clip(RoundedCornerShape(13.dp)).clickable(role=Role.RadioButton,onClick=click)
        .semantics { selected=active },contentAlignment=Alignment.Center) {
        Text(label,Modifier.clip(RoundedCornerShape(12.dp)).background(if(active)colors.primaryContainer else colors.surfaceVariant)
            .padding(horizontal=13.dp,vertical=9.dp),style=MaterialTheme.typography.bodyMedium,
            color=if(active)colors.onPrimaryContainer else muted,fontWeight=if(active)FontWeight.Bold else FontWeight.Normal)
    }
}
@Composable fun Choices(labels:List<String>,selected:Int,click:(Int)->Unit) {
    Wrap { labels.forEachIndexed { i,s -> Choice(s,i==selected){click(i)} } }
}
/** Keep all filters visible, with a consistent target size even at 200% font scale. */
@Composable fun FilterBar(labels:List<String>,selected:Int,click:(Int)->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth=with(LocalDensity.current) { 14.sp.toDp()*4+12.dp }
        val cols=when {
            maxWidth>=labelWidth*6+30.dp -> 6
            maxWidth>=labelWidth*3+12.dp -> 3
            else -> 2
        }
        Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
            labels.indices.chunked(cols).forEach { row->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    row.forEach { i->
                        val on=selected==i
                        val bg by animateColorAsState(if(on)colors.primary else colors.surfaceVariant,tween(160),label="筛选状态")
                        Box(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(13.dp))
                            .clickable(role=Role.RadioButton){click(i)}.semantics{this.selected=on},contentAlignment=Alignment.Center) {
                            Text(labels[i],Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(bg)
                                .padding(horizontal=4.dp,vertical=9.dp),style=MaterialTheme.typography.bodyMedium,
                                color=if(on)colors.onPrimary else muted,textAlign=TextAlign.Center,
                                fontWeight=if(on)FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}
@Composable fun Tabs(labels:List<String>, selected:Int, click:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant).padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
        labels.forEachIndexed { i,label ->
            val active=selected==i
            val bg by animateColorAsState(if(active)colors.surface else Color.Transparent,tween(160),label="切换视图")
            Box(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(13.dp)).background(bg).clickable(role=Role.Tab){click(i)}
                .semantics { this.selected=active }.padding(horizontal=3.dp,vertical=6.dp),contentAlignment=Alignment.Center) {
                Text(label,fontSize=14.sp,fontWeight=if(active)FontWeight.Bold else FontWeight.Medium,color=if(active)colors.primary else muted,textAlign=TextAlign.Center)
            }
        }
    }
}
@Composable fun CalendarButton(label:String,day:Long,modifier:Modifier=Modifier, onPick:(Long)->Unit) {
    val ctx=LocalContext.current
    val current=date(if(day>0)day else today())
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant).clickable(role=Role.Button) {
        DatePickerDialog(ctx,{_,y,m,d->onPick(LocalDate.of(y,m+1,d).toEpochDay())},current.year,current.monthValue-1,current.dayOfMonth).apply {
            datePicker.firstDayOfWeek=java.util.Calendar.MONDAY
            datePicker.minDate=time(date(366).toEpochDay(),0)
            datePicker.maxDate=time(47845,0)
        }.show()
    }.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Glyph(R.drawable.ic_calendar_days,20,colors.primary)
        Column(Modifier.weight(1f)) {
            Note(if(largeText&&day>0)"$label · ${weekName(day)}" else label)
            Lead(when {day<=0L->"选择日期";largeText->date(day).toString();else->"${date(day)}  ${weekName(day)}"})
        }
        Glyph(R.drawable.ic_chevron_down,16,muted)
    }
}
@Composable fun TimeButton(label:String,min:Int,modifier:Modifier=Modifier,onPick:(Int)->Unit) {
    val ctx=LocalContext.current
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant).clickable(role=Role.Button) {
        TimePickerDialog(ctx,{_,h,m->onPick(h*60+m)},min/60,min%60,true).show()
    }.padding(horizontal=12.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!largeText)Glyph(R.drawable.ic_clock_3,19,colors.primary)
        Column(Modifier.weight(1f)) { Note(label);Lead(clock(min)) }
    }
}
@Composable fun FormBlock(title:String="",content:@Composable ColumnScope.()->Unit) {
    Sheet { Column(Modifier.fillMaxWidth(),verticalArrangement=gap) { if(title.isNotEmpty())Title(title);content() } }
}
@Composable fun Blank(icon:Int,title:String,detail:String,action:String="",click:(()->Unit)?=null) {
    Column(Modifier.fillMaxWidth().padding(vertical=18.dp,horizontal=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Symbol(icon,colors.primary,52)
        Lead(title)
        Text(detail,style=MaterialTheme.typography.bodyMedium,color=muted,textAlign=TextAlign.Center)
        if(click!=null && action.isNotBlank()) Action(action,secondary=true,click=click)
    }
}
@Composable fun Top(title:String,back:(()->Unit)?=null, actions:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().padding(start=if(back==null)20.dp else 5.dp,end=8.dp).heightIn(min=64.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(back!=null) IconTap(R.drawable.ic_arrow_left,"返回",click=back)
        val typography=MaterialTheme.typography
        val style=when {
            back==null->typography.titleLarge
            largeText && title.length>=7->typography.titleSmall
            else->typography.titleMedium
        }
        Text(title,Modifier.weight(1f).semantics { heading() },style=style.copy(lineBreak=androidx.compose.ui.text.style.LineBreak.Heading),
            color=colors.onBackground)
        actions()
    }
}
@Composable fun PageList(title:String,back:(()->Unit)?=null,actions:@Composable RowScope.()->Unit={},
                         state:LazyListState=rememberLazyListState(),content:LazyListScope.()->Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Top(title,back,actions)
        LazyColumn(Modifier.fillMaxSize(),state=state,contentPadding=PaddingValues(start=17.dp,end=17.dp,top=4.dp,bottom=36.dp),verticalArrangement=gap,content=content)
    }
}
// On short wide screens keep the date controls and that day's list visible together.
@Composable fun CalendarPage(title:String,actions:@Composable RowScope.()->Unit,
                             controls:LazyListScope.()->Unit,content:LazyListScope.()->Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if(maxWidth<700.dp || maxHeight>=580.dp || largeText) {
            PageList(title,actions=actions) { controls();content() }
        } else Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Top(title,actions=actions)
            Row(Modifier.fillMaxSize().padding(horizontal=17.dp),horizontalArrangement=gap) {
                val inset=PaddingValues(top=4.dp,bottom=20.dp)
                LazyColumn(Modifier.weight(.46f),contentPadding=inset,verticalArrangement=gap,content=controls)
                LazyColumn(Modifier.weight(.54f),contentPadding=inset,verticalArrangement=gap,content=content)
            }
        }
    }
}
@Composable fun Form(title:String,back:()->Unit,actions:@Composable RowScope.()->Unit={},content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Top(title,back,actions)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(start=17.dp,end=17.dp,top=4.dp,bottom=40.dp),verticalArrangement=gap,content=content)
    }
}
@Composable fun Confirm(title:String,text:String,action:String="确认",dismiss:()->Unit,confirm:()->Unit) {
    AlertDialog(onDismissRequest=dismiss,title={Title(title)},text={Column(Modifier.verticalScroll(rememberScrollState())){Body(text)}},
        confirmButton={LinkButton(action){dismiss();confirm()}},dismissButton={LinkButton("取消",onClick=dismiss)})
}
