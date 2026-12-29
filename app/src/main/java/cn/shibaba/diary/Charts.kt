package cn.shibaba.diary

import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.abs
import kotlin.math.ceil

private val axisWidth = 29.dp
private val topGap = 16.dp
private val bottomGap = 30.dp
private val chartHeight = 148.dp
private val dotHeight = 234.dp

private fun niceMax(n: Int) = if (n <= 4) n.coerceAtLeast(1) else ceil(n / 4.0).toInt() * 4

@Composable
private fun ChartFrame(maxY: Int, height: Dp, content: @Composable () -> Unit) {
    val c = paint
    val ticks = minOf(4, maxY)
    Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(height + topGap + bottomGap)) {
            val font = axisFont(c.muted)
            for (i in 0..ticks) {
                val y = topGap.toPx() + height.toPx() * (1 - i.toFloat() / ticks)
                drawLine(c.line, Offset(axisWidth.toPx(), y), Offset(size.width, y), 1.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(
                    (i * maxY / ticks).toString(), 11.dp.toPx(), y + 4.dp.toPx(), font
                )
            }
        }
        Box(Modifier.padding(start = axisWidth).fillMaxWidth().height(height + topGap + bottomGap)) { content() }
    }
}

private fun Density.axisFont(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color.toArgb()
    textSize = 10.5.dp.toPx()
    textAlign = Paint.Align.CENTER
}

@Composable
fun Legend(sets: List<Report>) {
    Row(Modifier.fillMaxWidth().padding(top = 9.dp),horizontalArrangement = Arrangement.spacedBy(15.dp)) {
        sets.map { it.kind }.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(paint.bar(it),CircleShape))
                Text("  ${it.label}",fontSize = 13.sp,color = paint.tone(it))
            }
        }
    }
}

@Composable
private fun Detail(text: String,kind: Kind) {
    Text(text,Modifier.padding(vertical = 5.dp).clip(RoundedCornerShape(12.dp))
        .background(paint.soft(kind)).padding(horizontal = 10.dp,vertical = 7.dp),
        color = paint.tone(kind),fontSize = 13.sp,fontWeight = FontWeight.Medium)
}

@Composable
fun HourBars(sets: List<Report>) {
    val report = sets.first()
    val c = paint
    val max = niceMax(sets.maxOf { it.hours.max() })
    var selected by remember { mutableIntStateOf(-1) }
    if (sets.size > 1) Legend(sets)
    ChartFrame(max, chartHeight) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { point -> selected = (point.x * 24 / size.width).toInt().coerceIn(0,23) }
        }.semantics {
            contentDescription = sets.joinToString { r -> r.kind.label +
                r.hours.mapIndexed { i,n -> "${i}点${n}次" }.joinToString("，") }
        }) {
            val w = size.width / 24
            val base = topGap.toPx() + chartHeight.toPx()
            val font = axisFont(c.muted)
            for (i in 0..23) {
                if (selected == i) drawRoundRect(c.soft(report.kind), Offset(w*i,topGap.toPx()),
                    Size(w,chartHeight.toPx()),CornerRadius(w/3))
                val bar = .80f * w / sets.size
                sets.forEachIndexed { j,r ->
                    val n = r.hours[i]
                    if (n > 0) {
                        val height = (chartHeight.toPx() * n / max).coerceAtLeast(1.dp.toPx())
                        val intensity = n.toFloat() / r.hours.max()
                        val color = if (selected == i) c.tone(r.kind) else if (sets.size > 1) c.bar(r.kind)
                            else lerp(c.soft(r.kind),c.tone(r.kind),.30f + intensity * .70f)
                        drawRoundRect(color,Offset((i+.1f)*w + j*bar,base - height),
                            Size(.92f*bar,height),CornerRadius(bar*.33f))
                    }
                }
            }
            for (i in 0..24 step 4) {
                drawContext.canvas.nativeCanvas.drawText(i.two(),
                    (i * w).coerceIn(6.dp.toPx(), size.width - 7.dp.toPx()), base + 20.dp.toPx(), font)
            }
        }
    }
    if (selected >= 0) {
        val name = "${selected.two()}:00–${(selected+1).two()}:00"
        Detail(name + "   " + sets.joinToString("  ·  ") { r ->
            val n = r.hours[selected]
            if (sets.size > 1) r.kind.label + if (r.observed == 0) "未记录" else " $n 次"
            else "$n 次  ·  ${share(n,r.total)}"
        },report.kind)
    }
}

@Composable
private fun DatePlot(
    count: Int, maxY: Int, height: Dp, label: (Int) -> String, description: (Int) -> String,
    onTap: (Int, Float, Float) -> Unit, draw: DrawScope.(Int, Float, Float) -> Unit
) {
    val c = paint
    var compact by rememberSaveable(count) { mutableStateOf(count > 7) }
    if (count > 7) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Note(if (compact) "日期概览" else "日期详情", Modifier.weight(1f))
            TextButton(onClick = { compact = !compact }) {
                Text(if (compact) "放大查看" else "返回概览")
            }
        }
    }
    val scroll = key(compact) { rememberLazyListState(initialFirstVisibleItemIndex = count - 1) }
    val currentTap by rememberUpdatedState(onTap)
    ChartFrame(maxY, height) {
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val slots = minOf(if (compact) 31 else 7, count)
            val availablePixels = constraints.maxWidth
            val base = with(density) { (if (compact) 7.dp else 42.dp).roundToPx() }
            val widthPx = maxOf(base, availablePixels / slots)
            val extra = (availablePixels - widthPx * slots).coerceAtLeast(0)
            val labelStep = if (compact) ceil(44.dp.value * density.density / widthPx).toInt() else 1
            LazyRow(Modifier.fillMaxSize(), state = scroll) {
                items(count) { index ->
                    // Distribute leftover pixels so a 30-day month fits without a clipped final day.
                    val width = with(density) { (widthPx + if (index % slots < extra) 1 else 0).toDp() }
                    Canvas(Modifier.width(width).fillMaxHeight()
                        .semantics { contentDescription = description(index) }
                        .pointerInput(index) {
                            detectTapGestures { p ->
                                currentTap(index, 1f - (p.y - topGap.toPx()) / height.toPx(), p.x / size.width)
                            }
                        }) {
                        val bottom = topGap.toPx() + height.toPx()
                        draw(index, bottom, height.toPx())
                        if (index % labelStep == labelStep / 2) {
                            drawContext.canvas.nativeCanvas.drawText(
                                label(index), size.width / 2, bottom + 21.dp.toPx(), axisFont(c.muted)
                            )
                        }
                    }
                }
            }
        }
    }
    if (scroll.canScrollBackward || scroll.canScrollForward) {
        Note("左右滑动查看更多日期", Modifier.padding(vertical = 4.dp))
    }
}

@Composable
fun DailyBars(sets: List<Report>) {
    val report = sets.first()
    val c = paint
    val span = report.span
    val maxY = niceMax(sets.maxOf { it.daily.values.maxOrNull() ?: 0 })
    var selected by remember { mutableIntStateOf(-1) }
    fun date(index: Int) = span.start.plusDays(index.toLong())
    fun detail(index: Int) = date(index).format(fullDate) + "   " + sets.joinToString("  ·  ") {
        (if (sets.size == 1) "" else it.kind.label + " ") + it.label(date(index))
    }
    if (sets.size > 1) Legend(sets)
    DatePlot(span.days, maxY, chartHeight, { date(it).format(tickDate) }, ::detail,
        { i,_,_ -> selected = i }) { i, base, h ->
        val countWidth = if (size.width < 24.dp.toPx()) .85f else .68f
        val slot = minOf(size.width * countWidth / sets.size, 32.dp.toPx())
        if (selected == i) drawRoundRect(c.soft(report.kind).copy(alpha = .6f),Offset(0f,base-h),
            Size(size.width,h),CornerRadius(5.dp.toPx()))
        sets.forEachIndexed { j,r ->
            val n = r.daily[date(i)]
            val x = size.width / 2 + (j - (sets.size - 1)*.5f)*slot
            val w = slot * .89f
            if (n != null) {
                val rise = (h * n / maxY).coerceAtLeast(2.dp.toPx())
                drawRoundRect(if (i == selected) c.tone(r.kind) else c.bar(r.kind),
                    Offset(x - w/2, base - rise), Size(w,rise), CornerRadius(minOf(5.dp.toPx(),w/2)))
                if (slot >= 13.dp.toPx() && (n < 10 || slot >= 18.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(n.toString(), x, base - rise - 4.dp.toPx(),axisFont(c.tone(r.kind)))
            }
            if (sets.size == 1) r.averageCount?.let { average ->
                val y = base - h * average.toFloat() / maxY
                drawLine(c.tone(r.kind), Offset(0f,y),Offset(size.width,y),1.3.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx())))
            }
        }
    }
    if (selected in 0 until span.days) Detail(detail(selected),report.kind)
}

@Composable
fun Scatter(sets: List<Report>) {
    val report = sets.first()
    val c = paint
    var selected by remember(sets) { mutableStateOf<Entry?>(null) }
    val groups = remember(sets) { sets.flatMap { it.rows }.groupBy { it.day } }
    fun date(index: Int) = report.span.start.plusDays(index.toLong())
    fun positions(index: Int) = groups[date(index)].orEmpty()
    fun ratio(row: Entry) = row.local.toLocalTime().toSecondOfDay() / 86400f
    fun x(row: Entry) = (sets.indexOfFirst { it.kind == row.kind } + .5f) / sets.size
    if (sets.size > 1) Legend(sets)
    DatePlot(report.span.days, 24, dotHeight, { date(it).format(tickDate) },
        { "${date(it).format(fullDate)} " + positions(it).joinToString { r -> r.kind.label + r.clock } },
        { i,y,touchX ->
            // Resolve a pair at the same minute by horizontal position. Repeat taps cycle overlaps.
            val close = positions(i).filter { abs(ratio(it) - y) < .065f }.sortedBy {
                abs(ratio(it) - y) + abs(x(it) - touchX)*.07f
            }
            if (close.isNotEmpty()) {
                val target = close.first()
                val same = close.filter { it.kind == target.kind && abs(ratio(it) - ratio(target)) < .028f }
                selected = same[(same.indexOf(selected) + 1) % same.size]
            }
        }) { i,base,height ->
        val center = size.width / 2
        drawLine(c.line.copy(alpha = .6f), Offset(center,base),Offset(center,base-height),.7.dp.toPx())
        positions(i).forEach { row ->
            val point = Offset(size.width*x(row),base-height*ratio(row))
            val radius = minOf(size.width * .43f / sets.size,5.dp.toPx())
            if (row == selected) drawCircle(c.bar(row.kind).copy(alpha = .30f),radius*1.8f,point)
            drawCircle(if (row == selected) c.tone(row.kind) else c.bar(row.kind), radius, point)
        }
    }
    selected?.let { Detail("${it.day.format(fullDate)}  ${it.day.weekName()}   ${it.clock}  ${it.kind.label}",it.kind) }
}

@Composable
fun TrendLine(series: List<WeekTotal>,kind: Kind,night: Boolean = false,monthly: Boolean = false) {
    val c = paint
    var selected by remember(series) { mutableIntStateOf(-1) }
    val maxY = niceMax(series.maxOf { it.count })
    fun label(i: Int): String {
        val item = series[i]
        val date = if (monthly) item.monday.format(monthLabel) else
            item.monday.format(fullDate) + if (night) " 夜间" else " 起"
        return date + if (item.observed) "  ${item.count} 次" else "  未记录"
    }
    DatePlot(series.size,maxY,chartHeight,{
        val date = series[it].monday
        if (monthly) "${date.monthValue}月" else date.format(tickDate)
    },::label, { i,_,_ -> selected = i }) { i,base,h ->
        if (!series[i].observed) return@DatePlot
        fun y(index: Int) = base - h * series[index].count / maxY
        val point = Offset(size.width/2,y(i))
        if (i > 0 && series[i-1].observed)
            drawLine(c.bar(kind),point,Offset(0f,(y(i-1)+y(i))/2),2.3.dp.toPx(),StrokeCap.Round)
        if (i < series.lastIndex && series[i+1].observed)
            drawLine(c.bar(kind),point,Offset(size.width,(y(i+1)+y(i))/2),2.3.dp.toPx(),StrokeCap.Round)
        drawCircle(if (i == selected) c.tone(kind) else c.bar(kind),minOf(size.width*.35f,5.dp.toPx()),point)
        if (size.width >= 24.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(series[i].count.toString(),size.width/2,
            point.y - 7.dp.toPx(),axisFont(c.ink))
    }
    if (selected in series.indices) Detail(label(selected),kind)
}

@Composable
fun HeatMap(report: Report) {
    val grid = remember(report) { HeatGrid(report) }
    val c = paint
    var selected by remember { mutableIntStateOf(-1) }
    val kind = report.kind
    fun description(d: Int,h: Int): String {
        val prefix = "${weekNames[d]} ${h.two()}:00–${(h+1).two()}:00"
        val rate = grid.rate(d,h) ?: return "$prefix   范围内没有可统计的${weekNames[d]}"
        return "$prefix   共 ${grid.hits[d][h]} 次\n${grid.days[d]} 个${weekNames[d]}，平均 ${decimal(rate)} 次 / 天"
    }
    var zoom by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        Note(if (zoom) "左右滑动看其他小时" else "全天概览 · 轻点格子",Modifier.weight(1f))
        TextButton(onClick = { zoom = !zoom }) {
            Text(if (zoom) "返回概览" else "放大查看",color = c.tone(kind))
        }
    }
    val scroll = rememberScrollState()
    val unit = if (zoom) 30.dp else 21.dp
    Row(Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
        Column(Modifier.padding(end = 5.dp,top = 23.dp)) {
            weekNames.forEach { label ->
                Box(Modifier.height(unit),contentAlignment = Alignment.CenterStart) {
                    Text(label,fontSize = 12.sp,color = c.muted)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = if (zoom) maxOf(maxWidth,30.dp * 24) else maxWidth
            val matrix = if (zoom) Modifier.horizontalScroll(scroll) else Modifier
            Column(matrix.requiredWidth(width)) {
                Row(Modifier.fillMaxWidth().height(23.dp)) {
                    val step = if (zoom) 1 else 3
                    for (h in 0..23 step step) {
                        Box(Modifier.weight(1f),contentAlignment = if (zoom) Alignment.Center else Alignment.CenterStart) {
                            Text(h.two(),color = c.muted,fontSize = 11.sp)
                        }
                    }
                }
                repeat(7) { d ->
                    Row(Modifier.fillMaxWidth().height(unit)) {
                        repeat(24) { h ->
                            val rate = grid.rate(d,h)
                            val intensity = if (rate != null && grid.high > 0) (rate / grid.high).toFloat() else 0f
                            val color = when {
                                rate == null -> c.line.copy(alpha = .25f)
                                intensity == 0f -> c.line.copy(alpha = .68f)
                                else -> lerp(c.soft(kind),c.tone(kind), .18f + .82f*intensity)
                            }
                            val index = d*24 + h
                            val shape = RoundedCornerShape(if (zoom) 6.dp else 3.dp)
                            Box(Modifier.weight(1f).fillMaxHeight().padding(if (zoom) 1.5.dp else 1.dp)
                                .clip(shape).background(color)
                                .then(if (selected == index) Modifier.border(2.dp,c.ink,shape) else Modifier)
                                .semantics { contentDescription = description(d,h) }
                                .clickable { selected = index })
                        }
                    }
                }
            }
        }
    }
    if (selected >= 0) Detail(description(selected/24,selected%24),kind)
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        Note("颜色按日均频率显示",Modifier.weight(1f))
        Note("低 ")
        repeat(5) { i ->
            Box(Modifier.size(13.dp).padding(1.dp).background(lerp(c.soft(kind),c.tone(kind),i/4f),RoundedCornerShape(3.dp)))
        }
        Note(" 高")
    }
}
@Composable
internal fun FrequencyBars(series: FrequencySeries,selected: Int? = null,choose: ((Int) -> Unit)? = null) {
    val c = paint
    val r = series.report
    val unit = series.unit
    val kind = r.kind
    val max = niceMax(series.max)
    var local by remember(series) { mutableIntStateOf(-1) }
    val pick = selected ?: local
    fun info(i: Int): String {
        val bucket = series[i]
        val dates = bucket.range
        val year = if (dates.days > 1 && dates.start.year == dates.end.year) "${dates.start.year}年" else ""
        return year + dates.label() + "   " + when {
            bucket.total == null && r.enabled != null && dates.end < r.enabled -> "未启用"
            bucket.total == null -> "未记录"
            unit == Frequency.DAY -> "${bucket.total} 次"
            else -> "${bucket.total} 次 · ${bucket.active} 天有记录"
        }
    }
    key(unit,series.size) {
        DatePlot(series.size,max,chartHeight,{ unit.tick(series[it].first) },::info,
            { i,_,_ -> if (choose != null) choose(i) else local = i }) { i,base,h ->
            val n = series[i].total
            val width = minOf(size.width * .63f,34.dp.toPx())
            val x = size.width / 2
            if (pick == i) drawRoundRect(c.soft(kind),Offset(0f,base-h),Size(size.width,h),CornerRadius(6.dp.toPx()))
            if (n != null) {
                val rise = (h*n/max).coerceAtLeast(2.dp.toPx())
                drawRoundRect(if (pick == i) c.tone(kind) else c.bar(kind),Offset(x-width/2,base-rise),
                    Size(width,rise),CornerRadius(minOf(5.dp.toPx(),width/2)))
                if (size.width >= 20.dp.toPx()) drawContext.canvas.nativeCanvas.drawText(
                    n.toString(),x,base-rise-5.dp.toPx(),axisFont(c.tone(kind)))
            }
            series.mean?.let { mean ->
                val y = base - h * mean.toFloat() / max
                drawLine(c.tone(kind),Offset(0f,y),Offset(size.width,y),1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx())))
            }
        }
    }
    if (pick in 0 until series.size) Detail(info(pick),kind)
}
