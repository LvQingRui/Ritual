package cn.shibaba.diary

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Composable
fun FrequencyCard(data: DiaryData, r: Report) {
    var unit by rememberSaveable { mutableStateOf(Frequency.DAY) }
    var history by rememberSaveable { mutableStateOf(false) }
    val first = remember(data,r.kind) {
        val observation = data.rows.filter { it.kind == r.kind }.minOfOrNull { it.day }
        val confirmed = data.zero.filter { it.kind == r.kind }.minOfOrNull { it.date }
        listOfNotNull(observation,confirmed).minOrNull()
    }
    val canExtend = first != null && first < r.span.start
    val range = if (history && canExtend) Span(first!!,r.span.end) else r.span
    val series = remember(data,unit,range) {
        FrequencySeries(if (range == r.span) r else data.report(r.kind,range),unit)
    }
    Paper {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section("洗澡频率")
            Spacer(Modifier.weight(1f))
            if (canExtend) TextButton(onClick = { history = !history }) {
                Text(if (history) "仅看所选范围" else "展开历史")
            }
        }
        Choices(Frequency.entries.map { it.title },unit.ordinal) { unit = Frequency.entries[it] }
        Note(if (range == r.span) "只计所选范围。点柱子查看次数，空白表示暂无数据。"
            else "从 ${range.start.format(fullDate)} 到所选末日。")
        Note("虚线为有数据的${unit.title.last()}均值 ${decimal(series.mean)} 次，含未结束的周期。")
        key(range) { FrequencyBars(series) }
    }
}

@Composable
private fun YearHeader(title: String,year: Int,today: LocalDate,onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),fontSize = 17.sp,fontWeight = FontWeight.Bold)
        IconButton(onClick = { onChange(year-1) },enabled = year > 1900,modifier = Modifier.size(41.dp)) {
            Icon(Icons.Rounded.ChevronLeft,"上一年")
        }
        Text("${year}年",fontSize = 15.sp,fontWeight = FontWeight.Bold)
        IconButton(onClick = { onChange(year+1) },enabled = year < today.year,modifier = Modifier.size(41.dp)) {
            Icon(Icons.Rounded.ChevronRight,"下一年")
        }
    }
}

private fun yearToDate(year: Int,today: LocalDate) =
    Span(LocalDate.of(year,1,1),minOf(today,LocalDate.of(year,12,31)))

@Composable
fun YearHeat(data: DiaryData,r: Report,today: LocalDate) {
    var year by rememberSaveable { mutableIntStateOf(minOf(r.span.end.year,today.year)) }
    val y = minOf(year,today.year)
    val kind = r.kind
    val annual = remember(data,kind,y,today) { data.report(kind,yearToDate(y,today)) }
    val start = annual.span.start
    val first = start.weekStart()
    val end = annual.span.end
    val weeks = ChronoUnit.WEEKS.between(first,start.withMonth(12).withDayOfMonth(31).weekStart()).toInt()+1
    val c = paint
    val colors = listOf(c.line,lerp(c.card,c.bar(kind),.4f),c.bar(kind),if (c.night) c.tone(kind) else lerp(c.bar(kind),c.tone(kind),.94f))
    var zoom by rememberSaveable { mutableStateOf(false) }
    val cell = if (zoom) 38.dp else 18.dp
    val shape = RoundedCornerShape(if (zoom) 6.dp else 4.dp)
    Paper(padding = 15) {
        YearHeader("年度热力图",y,today) { year = it }
        Note("每格一天，按周排列。左右滑动，点日期看时间。")
        Spacer(Modifier.height(11.dp))
        Metrics(listOf("全年记录" to if (annual.observed > 0) "${annual.total} 次" else "—",
            "有记录" to "${annual.activeDays} 天","最长连续" to "${annual.streaks.longest} 天"),kind)
        key(y) {
            var selected by rememberSaveable { mutableStateOf(annual.rows.maxOfOrNull { it.day } ?: end) }
            val current = selected.coerceIn(start,end)
            val scroll = key(zoom) {
                val index = ChronoUnit.WEEKS.between(first,current.weekStart()).toInt()
                rememberLazyListState(initialFirstVisibleItemIndex = (index - if (zoom) 4 else 9).coerceAtLeast(0))
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                Note("未记录 ")
                colors.forEachIndexed { n,color ->
                    if (n != 0) Note(if (n == 3) "  3+ " else "  $n ")
                    Box(Modifier.size(12.dp).background(color,RoundedCornerShape(3.dp)))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { zoom = !zoom }) { Text(if (zoom) "缩小" else "放大") }
            }
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(top = 24.dp,end = 4.dp)) {
                    weekNames.forEach { day ->
                        Box(Modifier.height(cell),contentAlignment = Alignment.Center) {
                            Text(day.last().toString(),fontSize = 11.sp,color = c.muted,lineHeight = 14.sp)
                        }
                    }
                }
                LazyRow(state = scroll,modifier = Modifier.weight(1f)) {
                    items(weeks) { index ->
                        val monday = first.plusWeeks(index.toLong())
                        val sunday = monday.plusDays(6)
                        Column(Modifier.width(cell)) {
                            Box(Modifier.height(24.dp)) {
                                if (sunday.dayOfMonth <= 7 && sunday.year == y) {
                                    Text("${sunday.monthValue}月",Modifier.requiredWidth(35.dp).offset(x = 9.dp),
                                        fontSize = 11.sp,color = c.muted,maxLines = 1)
                                }
                            }
                            repeat(7) { offset ->
                                val date = monday.plusDays(offset.toLong())
                                if (date.year != y) Spacer(Modifier.size(cell))
                                else {
                                    val n = annual.daily[date]
                                    val color = when {
                                        date > end -> c.line.copy(alpha = .25f)
                                        n == null -> c.line
                                        else -> colors[n.coerceIn(0,3)]
                                    }
                                    Box(Modifier.size(cell).clickable(enabled = date <= end) { selected = date }
                                        .semantics { contentDescription = date.format(fullDate) + annual.label(date) }
                                        .padding(if (zoom) 2.dp else 1.2.dp).clip(shape).background(color)
                                        .then(if (current == date) Modifier.border(1.7.dp,c.ink,shape) else Modifier),
                                        contentAlignment = Alignment.Center) {
                                        if (zoom && date <= end) Text("${date.dayOfMonth}",fontSize = 12.sp,
                                            color = if (!c.night && (n ?: 0) >= 3) c.card else if (c.night && (n ?: 0) > 1) c.paper else c.ink)
                                        else if (n == 0) Box(Modifier.size(4.dp).background(c.muted,shape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val times = data.byDate[current].orEmpty().filter { it.kind == kind }.sortedBy { it.local }
            Column(Modifier.padding(top = 11.dp).fillMaxWidth().background(c.soft(kind),RoundedCornerShape(14.dp)).padding(12.dp)) {
                Text("${current.format(fullDate)}  ${current.weekName()}  ·  ${annual.label(current)}",
                    fontWeight = FontWeight.Bold,color = c.tone(kind),fontSize = 14.sp)
                if (times.isNotEmpty()) Text(times.joinToString("   ") { it.clock },fontSize = 14.sp,color = c.tone(kind))
            }
            Note("小点表示已确认 0 次。当前年统计到今天。",Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun Metrics(items: List<Pair<String,String>>,kind: Kind) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        items.forEach { (label,value) ->
            Column(Modifier.weight(1f),horizontalAlignment = Alignment.CenterHorizontally) {
                Note(label)
                Text(value,color = paint.tone(kind),fontSize = 19.sp,fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun MonthComparison(data: DiaryData,r: Report,today: LocalDate) {
    var year by rememberSaveable { mutableIntStateOf(minOf(r.span.end.year,today.year)) }
    val y = minOf(year,today.year)
    val annual = remember(data,y,today) { data.report(r.kind,yearToDate(y,today)) }
    val months = remember(annual) { monthlyStats(annual) }
    val series = remember(annual) { FrequencySeries(annual,Frequency.MONTH) }
    var selected by rememberSaveable(y) { mutableIntStateOf(-1) }
    Paper(padding = 15) {
        YearHeader("月度洗澡对比",y,today) { year = it }
        Note("柱高为当月记录次数，点柱子或表格行查看。虚线为月均 ${decimal(series.mean)} 次。")
        if (annual.observed == 0) {
            Note("这一年暂时还没有洗澡记录。",Modifier.padding(top = 12.dp))
            return@Paper
        }
        key(y) { FrequencyBars(series,selected) { selected = it } }
        val weights = listOf(.76f,.68f,.72f,.89f,1.95f)
        @Composable fun tableRow(values: List<String>,index: Int) {
            val on = index >= 0 && selected == index
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                .background(if (on) paint.mint else paint.card)
                .then(if (index >= 0) Modifier.clickable { selected = index } else Modifier)
                .heightIn(min = 39.dp),verticalAlignment = Alignment.CenterVertically) {
                values.forEachIndexed { i,v ->
                    Text(v,Modifier.weight(weights[i]),textAlign = TextAlign.Center,
                        color = if (on) paint.sage else if (index < 0) paint.muted else paint.ink,
                        fontWeight = if (on || index < 0) FontWeight.Bold else FontWeight.Medium,fontSize = 13.sp)
                }
            }
        }
        tableRow(listOf("月份","次数","天数","周均","平均间隔"),-1)
        months.forEachIndexed { i,m ->
            tableRow(listOf("${m.month.monthValue}月",m.total?.toString() ?: "—",
                if (m.total != null) m.activeDays.toString() else "—",decimal(m.weekly),
                m.gap?.let(::elapsedText) ?: "—"),i)
        }
        Note("周均按月内有数据的自然周计算。跨月的一周只取本月部分，间隔也只用月内记录。")
    }
}
