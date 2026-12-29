package cn.shibaba.diary

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.font.FontWeight.Companion.ExtraBold
import androidx.compose.ui.text.font.FontWeight.Companion.Medium
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.sin

@Composable
fun Home(data: DiaryData, now: ZonedDateTime, pulse: Notice?, model: DiaryModel, export: () -> Unit, settings: () -> Unit) {
    val today = now.toLocalDate()
    val daily = remember(today, data) { visits(data.byDate[today].orEmpty()) }
    val editor = rememberEditor(data)
    val config = data.options
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val largeText = LocalDensity.current.fontScale > 1.12f
        val small = maxWidth < 365.dp || largeText
        val compact = maxHeight < 570.dp || small
        val gap = if (compact) 9.dp else 14.dp
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = if (small) 12.dp else 18.dp),
            contentPadding = PaddingValues(bottom = 22.dp),horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 17.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(if (paint.night) R.drawable.brand_dark else R.drawable.brand_mark),null, Modifier.size(35.dp))
                    Text("仪式感",Modifier.padding(start = 6.dp),fontWeight = ExtraBold, fontSize = 26.sp,letterSpacing = 1.sp)
                    if (!small) Text("Ritual", Modifier.padding(start = 8.dp,top = 6.dp),
                        color = paint.accent, fontWeight = Medium, fontSize = 15.sp,letterSpacing = .4.sp)
                    Spacer(Modifier.weight(1f))
                    IconCircle(Icons.Rounded.FileDownload, "导出全部 CSV", export)
                    Spacer(Modifier.width(9.dp))
                    IconCircle(Icons.Rounded.Settings, "设置与备份", settings)
                }
                val hello = when (now.hour) {
                    in 5..10 -> "早安，慢慢醒来。"
                    in 11..13 -> "午好，给自己留点空。"
                    in 14..17 -> "下午好，歇一小会儿。"
                    in 18..22 -> "晚上好，今天辛苦啦。"
                    else -> "夜深了，做个好梦。"
                }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp,top = if (compact) 2.dp else 7.dp,
                    bottom = if (compact) 10.dp else 20.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text("${today.format(shortDate)} · 星期${today.weekName().last()}",fontSize = 14.sp,
                        fontWeight = Medium,color = paint.muted)
                    if (config.playful) {
                        val greeting = if (small && largeText) hello.substringBefore('，') + "呀。" else hello
                        Text(greeting,Modifier.weight(1f),textAlign = TextAlign.End,color = paint.muted,fontSize = 13.sp)
                    }
                }
            }
            items(config.homeOrder,key = { it.name }) { kind ->
                val event = pulse?.takeIf { n -> n.undo.any { it.kind == kind } }?.key ?: 0L
                RecordCard(data,now,kind,compact,small,event) { model.record(kind.action) }
                Spacer(Modifier.height(gap))
            }
            if (data.kinds.isEmpty()) item { DisabledCard(settings) }
            if (Action.BOTH in config.actions) item {
                Surface(onClick = { model.record(Action.BOTH) },shape = CircleShape,color = paint.card,
                    contentColor = paint.ink,shadowElevation = if (paint.night) 0.dp else 1.dp) {
                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 20.dp,vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Mascot(Kind.STOOL,Modifier.size(26.dp))
                        Icon(Icons.Rounded.Add,null,Modifier.size(16.dp),tint = paint.muted)
                        Mascot(Kind.URINE,Modifier.size(26.dp))
                        Text("大小便一起记", Modifier.padding(start = 9.dp),fontSize = 15.sp,fontWeight = Bold)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (data.kinds.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(start = 3.dp),verticalAlignment = Alignment.CenterVertically) {
                    Section("今日动态")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { editor.add(today,config.homeOrder.first().action) }) {
                        Icon(Icons.Rounded.Add,null,Modifier.size(17.dp))
                        Text("补录")
                    }
                }
                if (daily.isEmpty()) Paper(padding = 16) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Schedule,null,tint = paint.muted,modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Note(if (data.kinds.all { data.confirmed(today,it) }) "今天显示的项目都已确认 0 次。"
                             else "今天暂无时间记录，轻点上方按钮就能记下。")
                    }
                }
            }
            items(daily, key = { it.first.id }) { VisitLine(it,editor) }
        }
    }
    EditorDialogs(editor,today,model,config.actions)
}

@Composable
fun DisabledCard(settings: () -> Unit) {
    EmptyCard("记录类型都已关闭","历史记录仍在本机。到设置开启想看的项目即可。","管理记录类型",settings,
        icon = Icons.Rounded.Settings)
}

private fun lastTime(day: LocalDate, today: LocalDate) = when (day) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> day.format(if (day.year == today.year) shortDate else fullDate)
}

@Composable
private fun RecordCard(data: DiaryData, now: ZonedDateTime,kind: Kind,compact: Boolean,small: Boolean,
                       pulse: Long, onClick: () -> Unit) {
    val today = now.toLocalDate()
    val last = remember(data,kind) { data.rows.firstOrNull { it.kind == kind } }
    val week = remember(today,data,kind) {
        data.rows.count { it.kind == kind && it.day >= today.weekStart() && it.day <= today }
    }
    val count = data.count(today,kind)
    val c = paint
    val opts = data.options
    val anim = remember { Animatable(1f) }
    LaunchedEffect(pulse,opts.animations) {
        if (pulse != 0L && opts.animations) {
            anim.snapTo(0f)
            anim.animateTo(1f,tween(780,easing = LinearEasing))
        } else anim.snapTo(1f)
    }
    val tight = small && LocalDensity.current.fontScale > 1.12f
    Paper(padding = if (tight) 9 else if (compact) 12 else 17) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            val size = if (tight) 38.dp else if (small) 44.dp else if (compact) 50.dp else 61.dp
            Box(Modifier.size(size).background(c.soft(kind),CircleShape),contentAlignment = Alignment.Center) {
                Mascot(kind,Modifier.size(size * .82f).graphicsLayer {
                    val v = sin((anim.value * 1.7f).coerceAtMost(1f) * Math.PI).toFloat()
                    translationY = -v * 9.dp.toPx()
                    rotationZ = -v * 9f
                    scaleX = 1f + v * .07f
                    scaleY = scaleX
                })
                Particles(kind,anim)
            }
            Column(Modifier.padding(horizontal = if (small) 8.dp else 13.dp).weight(1f)) {
                Text(if (opts.playful) kind.nickname else kind.label, fontWeight = Bold,
                    fontSize = if (compact) 17.sp else 19.sp,lineHeight = if (compact) 20.sp else 24.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val text = if (small) 12.sp else 13.sp
                    Text("今日 ",color = c.muted,fontSize = text,lineHeight = 17.sp)
                    Text("$count",color = c.tone(kind),fontSize = if (tight) 17.sp else if (compact) 20.sp else 24.sp,
                        lineHeight = if (tight) 19.sp else 26.sp,fontWeight = ExtraBold)
                    Text(if (tight) " · 本周 $week" else " 次 · 本周 $week 次",color = c.muted,fontSize = text,lineHeight = 17.sp)
                }
            }
            val source = remember { MutableInteractionSource() }
            val down by source.collectIsPressedAsState()
            val scale by animateFloatAsState(if (down) .95f else 1f,label = "轻按")
            Box(Modifier.widthIn(min = if (small) 76.dp else 94.dp).heightIn(min = if (compact) 48.dp else 52.dp)
                .scale(if (opts.animations) scale else 1f).clip(RoundedCornerShape(19.dp))
                .background(c.soft(kind)).clickable(source,ripple(),role=Role.Button,
                    onClickLabel = "记录${kind.label}",onClick = onClick)
                .padding(horizontal = if (tight) 4.dp else if (small) 9.dp else 14.dp,vertical = 6.dp),contentAlignment = Alignment.Center) {
                Text(kind.verb,Modifier.padding(start = 6.dp),fontWeight = ExtraBold,fontSize = if (tight) 15.sp else if (small) 16.sp else 18.sp,
                    color = c.tone(kind),letterSpacing = 1.sp)
            }
        }
        if (!compact) HorizontalDivider(Modifier.padding(vertical = 11.dp),color = c.line)
        else Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Schedule,null,tint = c.muted,modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            if (last == null) Note("还没有${kind.label}记录")
            else {
                val gap = now.toInstant().toEpochMilli() - last.millis
                val ago = when {
                    gap < -15_000 -> "请检查设备时间"
                    gap < 60_000 -> "刚刚"
                    tight && gap >= 86_400_000L -> "${gap/86_400_000L}天${gap/3_600_000L%24}小时前"
                    tight -> elapsedText(gap) + "前"
                    else -> "距今 " + elapsedText(gap)
                }
                val date = if (tight && last.day == today) "" else lastTime(last.day,today) + " "
                val caption = if (tight) 12.sp else 13.sp
                Text("上次  $date${last.clock}",Modifier.weight(1f),color=c.muted,fontSize = caption,lineHeight = 17.sp)
                Text(ago,Modifier.weight(1f),textAlign = TextAlign.End,fontSize = caption,lineHeight = 17.sp,
                    color = c.tone(kind),fontWeight = Medium)
            }
        }
    }
}

@Composable
private fun Particles(kind: Kind, progress: Animatable<Float, AnimationVector1D>) {
    val tint = paint.bar(kind)
    Canvas(Modifier.fillMaxSize()) {
        val f = progress.value
        if (f >= 1f) return@Canvas
        for (i in 0 until 6) {
            val side = if (i % 2 == 0) 1 else -1
            val pt = Offset(center.x + side*(.24f+f*.3f+.07f*(i%3))*size.width,
                center.y - (.04f + .22f*(i%3) + f*.48f)*size.height)
            val r = (2 + (i%3)).dp.toPx() * (.8f + .5f*f)
            val color = tint.copy(alpha = 1f-f*f)
            when (kind) {
                Kind.SHOWER -> {
                    drawCircle(color,r,pt,style = Stroke(1.5.dp.toPx()))
                    drawCircle(color,r*.20f,pt-Offset(.35f*r,.3f*r))
                }
                Kind.URINE -> drawPath(Path().apply {
                    moveTo(pt.x,pt.y-1.6f*r)
                    cubicTo(pt.x+3*r,pt.y+2*r,pt.x-3*r,pt.y+2*r,pt.x,pt.y-1.6f*r)
                },color)
                Kind.STOOL -> {
                    drawLine(color,pt-Offset(r,0f),pt+Offset(r,0f),1.8.dp.toPx(),StrokeCap.Round)
                    drawLine(color,pt-Offset(0f,r),pt+Offset(0f,r),1.8.dp.toPx(),StrokeCap.Round)
                }
            }
        }
    }
}
