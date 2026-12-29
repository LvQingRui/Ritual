package cn.shibaba.diary

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import java.time.temporal.ChronoUnit

@Composable
fun Statistics(data: DiaryData, now: ZonedDateTime, export: () -> Unit, settings: () -> Unit, listState: LazyListState, saveReport: (LifeReport) -> Unit) {
    val today = now.toLocalDate()
    var category by rememberSaveable { mutableStateOf<Kind?>(null) }
    val kind = category?.takeIf { it in data.kinds }
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var ago by rememberSaveable { mutableIntStateOf(0) }
    var start by rememberSaveable { mutableStateOf(today.minusDays(6)) }
    var end by rememberSaveable { mutableStateOf(today) }
    var draft by rememberSaveable { mutableStateOf(start) }
    var dialog by rememberSaveable { mutableIntStateOf(0) }
    val dates = remember(data,kind) {
        data.rows.filter { kind == null || it.kind == kind }.map { it.day } +
            data.zero.filter { kind == null || it.kind == kind }.map { it.date }
    }
    val span = rangeFor(period,today,dates.minOrNull(),Span(start,end),ago,dates.maxOrNull(),ago)
    val week = period == Period.WEEK || period == Period.LAST
    val month = period == Period.MONTH || period == Period.LAST_MONTH
    val name = when {
        week && ago > 1 -> "所选周"
        month && ago > 1 -> "所选月"
        period == Period.CUSTOM -> "所选日期内"
        else -> period.title
    }
    val stats = remember(data,span) { Overview(data,span) }
    val r = kind?.let { stats.report(it) }
    fun shift(offset: Int) {
        ago = offset
        if (week) period = if (offset == 1) Period.LAST else Period.WEEK
        if (month) period = if (offset == 1) Period.LAST_MONTH else Period.MONTH
    }
    when (dialog) {
        1 -> DateDialog("选择开始日期", start,today,{ dialog = 0 }) { draft = it; dialog = 2 }
        2 -> DateDialog("选择结束日期", maxOf(draft,end),today,{ dialog = 0 }) {
            start = minOf(draft,it)
            end = maxOf(draft,it)
            period = Period.CUSTOM
            ago = 0
            dialog = 0
        }
        3 -> DateDialog(if (week) "选择一周中的任意一天" else "选择月内任意一天",
            span.start,today,{ dialog = 0 }) {
            shift(if (week) ChronoUnit.WEEKS.between(it.weekStart(),today.weekStart()).toInt()
                else ChronoUnit.MONTHS.between(it.withDayOfMonth(1),today.withDayOfMonth(1)).toInt())
            dialog = 0
        }
    }
    val scope = rememberCoroutineScope()
    val empty = if (r != null) r.observed == 0 else stats.visible.all { it.observed == 0 }
    val shower = kind == Kind.SHOWER
    val cards = buildList<Pair<String,@Composable () -> Unit>> {
        add("概览" to { Summary(stats,r,name,week,month,now) })
        if (r == null) add("生活报告" to {
            ReportCard(data,today,span,if (month) Cycle.MONTH else Cycle.WEEK,saveReport)
        })
        add("次数" to { Counts(stats,r,today,week,now) })
        if (shower) add("连续天数" to { ShowerFacts(data,stats.shower,now) })
        if (empty) {
            add("暂无记录" to { EmptyCard("这段时间还没有记录",
                if (r?.enabled != null && span.end < r.enabled)
                    "当时还未启用${r.kind.label}记录。需要时可以从日历补录。" else "换个范围看看，或到日历补录。",
                kind = kind) })
        } else {
            if (shower) add("洗澡频率" to { FrequencyCard(data,stats.shower) })
            else add("每日趋势" to {
                Paper {
                    Section(if (r == null) "每日次数对比" else "每日${r.kind.label}次数",
                        if (r == null) "点柱子查看当天各项次数，空白表示没有记录。"
                        else "虚线为日均 ${r.mean} 次。点按查看具体日期。")
                    DailyBars(if (r == null) stats.visible else listOf(r))
                }
            })
            if (r != null && !shower) add("周月趋势" to { Trends(stats,r,week,month) })
            if ((r?.total ?: stats.visible.sumOf { it.total }) > 0) {
                add("24 小时" to {
                    Paper {
                        Section(if (r == null) "24 小时分布对比" else "24 小时${r.kind.label}分布",
                            if (r == null) "每组代表一小时，点按查看各项次数。" else "颜色越深，次数越多。点按查看占比。")
                        HourBars(if (r == null) stats.visible else listOf(r))
                        if (r != null) PeakSummary(r)
                    }
                })
                if (r != null) add("时段" to { Parts(r) })
                add("散点图" to { Dots(stats,r) })
                if (r != null) add("时段热力" to {
                    Paper {
                        Section("${r.kind.label}时间热力图","按范围内每个星期几实际出现的天数折算，含未记录日。" +
                            if (r.enabled != null) "启用前只算有补录的日期。" else "")
                        HeatMap(r)
                    }
                })
            }
            if (r != null) add("间隔" to { Gaps(stats,r) })
            if (r == null) {
                if (Kind.URINE in data.kinds) add("首次与末次" to { FirstLast(stats.urine) })
                add("周末对比" to { RoutineCard(stats) })
            }
        }
        if (kind == Kind.URINE) add("夜间" to { NightCard(stats.nights,today,settings) })
        if (r != null) add("年度热力" to { YearHeat(data,r,today) })
        if (shower) add("月度对比" to { MonthComparison(data,stats.shower,today) })
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),state = listState,
        contentPadding = PaddingValues(bottom = 26.dp),verticalArrangement = Arrangement.spacedBy(13.dp)) {
        item("选择") {
            ScreenTitle("统计","看看每天的生活节奏") {
                IconCircle(Icons.Rounded.FileDownload,"导出 CSV",export)
                Spacer(Modifier.width(8.dp))
                IconCircle(Icons.Rounded.Settings,"设置与备份",settings)
            }
            CategoryPicker(data.kinds,"综合",kind) { category = it }
            Spacer(Modifier.height(11.dp))
            PeriodSelector(period,name,kind) { option ->
                if (option == Period.CUSTOM) dialog = 1
                else {
                    period = option
                    ago = if (option == Period.LAST || option == Period.LAST_MONTH) 1 else 0
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                if (week || month) IconButton(onClick = { shift(ago + 1) },enabled = span.start > LocalDate.of(1900,1,1)) {
                    Icon(Icons.Rounded.ChevronLeft, if (week) "前一周" else "上个月")
                }
                val label = if (span.days > 1 && span.start.year != today.year && span.start.year == span.end.year)
                    "${span.start.year}年${span.label()}" else span.label()
                Row(Modifier.weight(1f).clip(CircleShape)
                    .then(if (week || month || period == Period.CUSTOM)
                        Modifier.clickable { dialog = if (week || month) 3 else 1 } else Modifier)
                    .padding(vertical = 7.dp),horizontalArrangement = Arrangement.Center,verticalAlignment = Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f,fill = false),color = paint.ink,fontSize = 14.sp,fontWeight = FontWeight.Medium)
                    if (week || month || period == Period.CUSTOM) Icon(Icons.Rounded.ExpandMore,"选择日期",Modifier.size(18.dp))
                }
                if (week || month) IconButton(onClick = { shift(ago - 1) }, enabled = ago > 0) {
                    Icon(Icons.Rounded.ChevronRight,if (week) "后一周" else "下个月")
                }
            }
        }
        cards.forEachIndexed { index,(label,content) ->
            item(label) {
                key(kind,span,period) { content() }
                if (index == 0 && cards.size > 3) {
                    JumpLinks(cards.map { it.first },kind) { target ->
                        scope.launch {
                            if (data.options.animations) listState.animateScrollToItem(target+1)
                            else listState.scrollToItem(target+1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpLinks(sections: List<String>,kind: Kind?,go: (Int) -> Unit) {
    val primary = when (kind) {
        Kind.URINE -> listOf("夜间","间隔","散点图","年度热力")
        Kind.SHOWER -> listOf("洗澡频率","间隔","年度热力","月度对比")
        Kind.STOOL -> listOf("每日趋势","24 小时","散点图","年度热力")
        null -> listOf("生活报告","每日趋势","24 小时","散点图")
    }.filter { it in sections }
    val color = kind?.let { paint.tone(it) } ?: paint.accent
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp),verticalAlignment = Alignment.CenterVertically) {
        primary.forEach { title ->
            Box(Modifier.weight(1f).clip(CircleShape).clickable { go(sections.indexOf(title)) }
                .heightIn(min = 40.dp),contentAlignment = Alignment.Center) {
                Text(title,color = color,fontSize = 13.sp,fontWeight = FontWeight.SemiBold)
            }
        }
        Box {
            Row(Modifier.clip(CircleShape).clickable { open = true }.padding(horizontal = 8.dp)
                .heightIn(min = 40.dp),verticalAlignment = Alignment.CenterVertically) {
                Text("目录",fontSize = 13.sp,color = color,fontWeight = FontWeight.Bold)
                Icon(Icons.Rounded.ExpandMore,null,Modifier.size(18.dp),tint = color)
            }
            DropdownMenu(expanded = open,onDismissRequest = { open = false },containerColor = paint.card) {
                sections.forEachIndexed { index,title ->
                    DropdownMenuItem(text = { Text(title) },onClick = { open = false; go(index) })
                }
            }
        }
    }
}

@Composable
private fun PeakSummary(r: Report) {
    if (!r.enough) {
        Note("目前只有 ${r.total} 次记录，满3次后再计算高峰。")
        return
    }
    val hours = r.bestHours
    val windows = r.bestWindows
    val score = r.hours.max()
    HorizontalDivider(Modifier.padding(bottom = 14.dp), color = paint.line)
    Note(if (hours.size > 1) "次数最多的小时 · ${hours.size} 个并列" else "次数最多的小时")
    Spacer(Modifier.height(4.dp))
    Text(if (hours.size == 24) "每个小时都是 $score 次"
        else hours.joinToString("、") { "${it.two()}点" } + "  ·  " + (if (hours.size > 1) "各" else "") + "$score 次",
        fontWeight = FontWeight.Bold, fontSize = 16.sp)
    Spacer(Modifier.height(14.dp))
    Note(if (windows.size > 1) "连续两小时高峰 · ${windows.size} 个并列" else "连续两小时高峰")
    Spacer(Modifier.height(4.dp))
    if (windows.size != 24) Text(windows.joinToString("、") { windowName(it) },
        color = paint.tone(r.kind), fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
    Text((if (windows.size > 1) "每段 " else "") + "${r.windowCount} 次，占 ${share(r.windowCount, r.total)}",
        color = paint.tone(r.kind), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
}

@Composable
private fun Summary(stats: Overview,r: Report?,name: String,week: Boolean,month: Boolean,now: ZonedDateTime) {
    val lines = when {
        r == null -> stats.combinedSummary(name)
        r.total == 0 && r.observed > 0 -> listOf("${r.observed} 天已确认${r.kind.label} 0 次。未记录的日期不算入日均。")
        r.observed == 0 && r.enabled != null && r.span.end < r.enabled ->
            listOf("这段时间还未启用${r.kind.label}记录，空白日不会算作 0 次。")
        else -> r.summary(name,week,stats.data.options.playful,month).toMutableList().apply {
            if (r.total > 0 && r.span.days == 1 && r.span.end == now.toLocalDate()) {
                val elapsed = now.toInstant().toEpochMilli() - r.rows.last().millis
                if (elapsed >= 0) this[0] = first().removeSuffix("。") + "，距离上次${r.kind.gapText(elapsed)}。"
            } else if (r.observed >= 2) this[0] = first().removeSuffix("。") + "，日均${r.mean}次（${r.observed}天有数据）。"
        }
    }
    val tone = r?.kind?.let { paint.tone(it) } ?: paint.accent
    Paper(color = r?.kind?.let { paint.soft(it) } ?: paint.tint,padding = 16) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome,null,Modifier.size(19.dp),tint = tone)
            Spacer(Modifier.width(7.dp))
            Text((r?.kind?.label ?: "记录") + "小结",fontWeight = FontWeight.Bold,color = tone,fontSize = 16.sp)
        }
        lines.forEach {
            Spacer(Modifier.height(5.dp))
            Text(it,color = paint.ink,fontSize = 14.sp,lineHeight = 21.sp)
        }
        if (week && r != null && r.span.days < 7 && r.previousKnown && r.total > 0) {
            Note("本周统计到今天，比较的是完整的上周。",Modifier.padding(top = 5.dp))
        }
        if (month && r != null && r.span.days < r.span.start.lengthOfMonth() && r.previousMonthKnown && r.total > 0) {
            Note("本月统计到今天，比较的是完整的上月。",Modifier.padding(top = 5.dp))
        }
    }
}

@Composable
internal fun DataRow(label: String, value: String, kind: Kind? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),color = paint.muted,fontSize = 14.sp)
        Text(value,Modifier.weight(1.72f),textAlign = TextAlign.End,color = kind?.let { paint.tone(it) } ?: paint.ink,
            fontWeight = FontWeight.SemiBold,fontSize = 15.sp)
    }
}

@Composable
private fun CompareRow(label: String,kinds: List<Kind>,header: Boolean = false,value: (Kind) -> String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),verticalAlignment = Alignment.CenterVertically) {
        Note(label,Modifier.weight(1.1f))
        kinds.forEach { kind ->
            Row(Modifier.weight(1f),horizontalArrangement = Arrangement.End,verticalAlignment = Alignment.CenterVertically) {
                if (header) Mascot(kind,Modifier.size(21.dp))
                Text(value(kind),fontWeight = FontWeight.SemiBold,fontSize = if (header) 14.sp else 15.sp,
                    color = if (header) paint.muted else paint.tone(kind))
            }
        }
    }
}

@Composable
private fun Counts(stats: Overview,r: Report?,today: LocalDate,week: Boolean,now: ZonedDateTime) {
    val end = stats.span.end
    val live = end == today
    val monday = end.weekStart()
    val yesterday = end.minusDays(1)
    val areas = buildList {
        add((if (live) "今日" else "当日") to Span(end,end))
        if (r != null) add((if (live) "昨日" else "前一天") to Span(yesterday,yesterday))
        add((if (live) "本周" else "当周") to Span(monday,end))
        if (r != null) add((if (live) "上周" else "前一周") to Span(monday.minusWeeks(1),monday.minusDays(1)))
        add((if (live) "本月" else "当月") to Span(end.withDayOfMonth(1),end))
    }
    Paper {
        Section(if (r == null) "各项记录次数" else "${r.kind.label}次数",
            "日、周、月统计截至${if (live) "今天" else end.format(fullDate)}，每周一开始。")
        Spacer(Modifier.height(8.dp))
        if (r == null) {
            CompareRow("时间",stats.data.kinds,true) { it.label }
            val ranges = if (areas.any { it.second == stats.span }) areas else listOf("所选范围" to stats.span) + areas
            ranges.forEach { (name,range) ->
                CompareRow(name,stats.data.kinds) { stats.total(it,range) }
            }
            HorizontalDivider(Modifier.padding(vertical = 7.dp),color = paint.line)
            CompareRow("日均次数",stats.data.kinds) { stats.report(it).mean }
            Note("各自按有记录或确认 0 次的日期计算。")
        } else {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                listOf("所选范围" to (if (r.observed == 0) "—" else "${r.total}"),
                    "日均次数" to r.mean, "统计天数" to "${r.observed}").forEach { (label,number) ->
                    Column(Modifier.weight(1f),horizontalAlignment = Alignment.CenterHorizontally) {
                        Note(label)
                        Text(number,fontWeight = FontWeight.Bold,fontSize = 23.sp,color = paint.tone(r.kind))
                    }
                }
            }
            Note("日均只计算有记录或确认 0 次的日期。未记录的日期不参与极值和日均。")
            if (r.enabled != null) Note("${r.kind.label}启用于 ${r.enabled.format(fullDate)}，之前仅计补录。")
            HorizontalDivider(Modifier.padding(vertical = 8.dp),color = paint.line)
            areas.forEach { (label,range) -> DataRow(label,stats.total(r.kind,range),r.kind) }
            if (week && r.observed > 0 && r.previousKnown) {
                DataRow("与完整前周相比", when {
                    r.delta == 0 -> "持平"
                    r.delta > 0 -> "增加 ${r.delta} 次"
                    else -> "减少 ${-r.delta} 次"
                },r.kind)
            }
            if (r.observed > 0) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp),color = paint.line)
                fun extreme(n: Int): String {
                    val days = r.daily.filterValues { it == n }.keys
                    val first = days.first().format(if (r.span.start.year == today.year) shortDate else fullDate)
                    return "$n 次 · $first" + if (days.size > 1) " 等 ${days.size} 天" else ""
                }
                DataRow("单日最多",extreme(r.daily.values.max()),r.kind)
                DataRow("单日最少",extreme(r.daily.values.min()),r.kind)
                r.rows.lastOrNull()?.let { last ->
                    DataRow(if (live) "距上次${r.kind.label}" else "范围内末次距今",
                        durationText(now.toInstant().toEpochMilli() - last.millis),r.kind)
                }
            }
        }
    }
}

@Composable
private fun Trends(stats: Overview,r: Report,week: Boolean,month: Boolean) {
    var monthly by rememberSaveable { mutableStateOf(month) }
    val extended = if (monthly) month else week
    val series = remember(stats,r,monthly,extended) {
        val span = if (!extended) stats.span else Span(if (monthly)
            r.span.end.withDayOfMonth(1).minusMonths(5) else r.span.end.weekStart().minusWeeks(5),r.span.end)
        if (monthly) monthTrend(Report(stats.data.rows,span,r.kind,stats.data.zero,r.enabled))
        else weekTrend(stats.data.rows.filter { it.kind == r.kind },span,false,
            stats.data.zero.filter { it.kind == r.kind }.map { it.date }.toSet())
    }
    Paper {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section("次数变化")
            Spacer(Modifier.weight(1f))
            Choices(listOf("每周","每月"),if (monthly) 1 else 0,Modifier.width(132.dp),
                listOf(null,null)) { monthly = it == 1 }
        }
        val label = if (monthly) "月" else "周"
        Note(if (extended) "截至所选末日的近 6 个自然$label，末期可能未结束。"
            else "按自然${label}分组，只计入选择范围内的日期。")
        Note("空白表示未记录。点按数据点可查看次数。")
        key(monthly) { TrendLine(series,r.kind,monthly = monthly) }
    }
}


@Composable
private fun Distribution(label: String, count: Int,total: Int, kind: Kind) {
    Row(Modifier.fillMaxWidth().padding(top = 13.dp,bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),fontSize = 14.sp,fontWeight = FontWeight.Medium)
        Text("$count 次  ·  ${share(count,total)}",fontSize = 14.sp,color = paint.tone(kind),fontWeight = FontWeight.SemiBold)
    }
    LinearProgressIndicator(progress = { if (total == 0) 0f else count.toFloat()/total },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),color = paint.bar(kind),
        trackColor = paint.soft(kind),drawStopIndicator = {},gapSize = 0.dp)
}

@Composable
private fun Parts(r: Report) {
    Paper {
        Section("各时段占比")
        r.parts.forEach { (part,count) ->
            Distribution("${part.label}  ${part.start.two()}:00–${part.end.two()}:00",count,r.total,r.kind)
        }
    }
}

@Composable
private fun Dots(stats: Overview,r: Report?) {
    var overlay by rememberSaveable { mutableStateOf(r == null) }
    Paper {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Section("时间散点图")
            Spacer(Modifier.weight(1f))
            if (r != null && stats.visible.size > 1) {
                Note("叠加显示 ")
                Switch(checked = overlay,onCheckedChange = { overlay = it })
            }
        }
        Note("纵轴为 24 小时。轻点圆点看时间，重复点按可切换重叠记录。")
        Scatter(if (r == null || overlay) stats.visible else listOf(r))
    }
}

@Composable
private fun Gaps(stats: Overview,r: Report) {
    var day by rememberSaveable { mutableStateOf(false) }
    val gaps = if (day && r.kind == Kind.URINE) stats.daytime else r.intervals
    Paper {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section("${r.kind.label}间隔")
            Spacer(Modifier.weight(1f))
            if (r.kind == Kind.URINE) Choices(listOf("全天","日间"),if (day) 1 else 0,Modifier.width(135.dp)) { day = it == 1 }
        }
        Note(if (day) "只算同一日间内的相邻记录，排除夜间 ${stats.data.options.night.label}。"
            else "范围内相邻记录的实际时间差，包含跨夜间隔。")
        if (gaps.size == 0) {
            Spacer(Modifier.height(12.dp))
            Note(if (day) "暂时还没有同一日间内相邻的两条排尿记录。" else "至少记录两次，才能计算时间间隔。")
        } else {
            Spacer(Modifier.height(10.dp))
            DataRow("平均间隔",r.kind.gapText(gaps.average!!),r.kind)
            DataRow("间隔中位数",r.kind.gapText(gaps.median!!),r.kind)
            DataRow("最长间隔",r.kind.gapText(gaps.longest!!),r.kind)
            DataRow("最短间隔",r.kind.gapText(gaps.shortest!!),r.kind)
            if (r.kind == Kind.URINE || r.kind == Kind.SHOWER) {
                HorizontalDivider(Modifier.padding(vertical = 13.dp),color = paint.line)
                Section("间隔分布","共 ${gaps.size} 段。刚好在分界点的间隔归入后一档。")
                val shower = r.kind == Kind.SHOWER
                val counts = if (shower) gaps.showerDistribution else gaps.distribution
                (if (shower) showerGapNames else gapNames).forEachIndexed { index,label ->
                    Distribution(label,counts[index],gaps.size,r.kind)
                }
            }
        }
    }
}

@Composable
private fun NightCard(nights: Nights,today: LocalDate,settings: () -> Unit) {
    val live = nights.reference == today
    Paper {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Section("夜间排尿")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = settings) { Text("调整时段") }
        }
        Text(nights.window.label,fontSize = 17.sp,color = paint.blue,fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Note("以开始日归属。这里只统计时段内的记录，不代表夜里被尿意唤醒。")
        Spacer(Modifier.height(9.dp))
        Note("以${if (live) "今天" else nights.reference.format(fullDate)}为准，向前统计，不含当晚。")
        DataRow(if (live) "昨晚" else "前一晚",nights.label(nights.last),Kind.URINE)
        DataRow("近 7 晚合计", if (nights.seven.isEmpty()) "未记录"
            else "${nights.seven.sum()} 次（${nights.seven.size} 晚有数据）",Kind.URINE)
        DataRow("近 30 晚平均",if (nights.thirty.isEmpty()) "未记录"
            else "${decimal(nights.thirty.average())} 次（${nights.thirty.size} 晚有数据）",Kind.URINE)
        Note("只计有夜间记录或已确认整晚 0 次的夜晚。尚未结束的昨晚统计到现在。")
        HorizontalDivider(Modifier.padding(vertical = 13.dp),color = paint.line)
        Section("每晚次数变化","按夜晚开始日统计（${nights.span.label()}），跨夜时包括次日凌晨。")
        DataRow("有记录的夜晚","${nights.daysWithEntries} 晚",Kind.URINE)
        val peak = when {
            nights.hours.sum() < 3 -> "满 3 条后再看"
            nights.peak.size > 3 -> "${nights.peak.size} 个小时并列"
            else -> nights.peak.joinToString("、") { "${it.two()}:00–${(it+1).two()}:00" } +
                " · " + if (nights.peak.size == 1) "${nights.hours.max()} 次" else "各 ${nights.hours.max()} 次"
        }
        DataRow("高峰小时",peak,Kind.URINE)
        if (nights.series.any { it.observed }) TrendLine(nights.series,Kind.URINE,night = true)
        else Note("所选范围内还没有可展示的夜间记录。")
    }
}

@Composable
private fun FirstLast(r: Report) {
    val rows = remember(r) { r.firstLast.toList() }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val last = ((rows.size - 1) / 7).coerceAtLeast(0)
    val current = page.coerceIn(0,last)
    Paper {
        Section("每日首次与末次排尿","按记录时当地的时间排序，只列出有排尿记录的日期。")
        if (rows.isEmpty()) Note("有了排尿记录，就能看到每天的首尾时间。")
        else {
            Row(Modifier.padding(top = 13.dp,bottom = 4.dp)) {
                Note("日期",Modifier.weight(1f))
                Note("首次",Modifier.width(70.dp))
                Note("末次",Modifier.width(55.dp))
            }
            rows.drop(current*7).take(7).forEach { (day,times) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                    Text(day.format(if (r.span.start.year != r.span.end.year) fullDate else shortDate) + " " + day.weekName(),
                        Modifier.weight(1f),fontSize = 14.sp)
                    listOf(times.first,times.second).forEachIndexed { i,entry ->
                        Text(entry.clock,Modifier.width(if (i==0) 70.dp else 55.dp),fontSize = 15.sp,
                            color = paint.blue,fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (last > 0) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { page = current-1 },enabled = current>0) { Icon(Icons.Rounded.ChevronLeft,"上一页") }
                Note("${current+1} / ${last+1}")
                IconButton(onClick = { page = current+1 },enabled = current<last) { Icon(Icons.Rounded.ChevronRight,"下一页") }
            }
        }
    }
}

@Composable
private fun RoutineCard(stats: Overview) {
    val routine = stats.routine
    Paper {
        Section("工作日与周末","周一至周五为工作日，周六、周日为周末。日均按各自有记录或确认 0 次的天数计算。")
        Spacer(Modifier.height(9.dp))
        fun average(r: Report,weekend: Boolean): String {
            val sample = routine.daily(r,weekend)
            return if (sample.isEmpty()) "—" else decimal(sample.average()) + " 次"
        }
        fun first(weekend: Boolean): String {
            val sample = routine.first(weekend)
            return if (sample.isEmpty()) "—" else minutesText(sample.average().roundToInt())
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Spacer(Modifier.weight(1.2f))
            listOf("工作日","周末").forEach { label ->
                Box(Modifier.weight(1f),contentAlignment = Alignment.CenterEnd) { Note(label) }
            }
        }
        val metrics = stats.visible.map { it.kind } + if (Kind.URINE in stats.data.kinds) listOf(null) else emptyList()
        metrics.forEach { k ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Note(if (k == null) "平均首次排尿" else "日均${k.label}",Modifier.weight(1.2f))
                listOf(false,true).forEach { weekend ->
                    Box(Modifier.weight(1f),contentAlignment = Alignment.CenterEnd) {
                        Text(if (k == null) first(weekend) else average(stats.report(k),weekend),
                            fontWeight = FontWeight.SemiBold,fontSize = 15.sp,color = paint.tone(k ?: Kind.URINE))
                    }
                }
            }
        }
        if (Kind.URINE in stats.data.kinds) {
            Spacer(Modifier.height(8.dp))
            Note(routine.comparison() ?: "工作日和周末各有至少 2 天的排尿记录后，再比较首次时间。")
        }
    }
}
@Composable
private fun PeriodSelector(period: Period,name: String,kind: Kind?,choose: (Period) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val shortcuts = listOf(Period.TODAY,Period.WEEK,Period.MONTH,Period.RECENT)
    val accent = kind?.let { paint.tone(it) } ?: paint.accent
    val extra = period !in shortcuts || name != period.title
    @Composable fun RowScope.pill(item: Period?,label: String,picked: Boolean) {
        Row(Modifier.weight(if (item == null) 1.4f else if (item == Period.RECENT || item == Period.NINETY) 1.25f else 1f)
            .heightIn(min = 40.dp).clip(CircleShape).background(if (picked) accent else paint.card)
            .semantics { selected = picked; role = Role.RadioButton }
            .clickable { if (item == null) open = true else { open = false; choose(item) } }
            .padding(vertical = 6.dp),horizontalArrangement = Arrangement.Center,verticalAlignment = Alignment.CenterVertically) {
            val color = if (picked) paint.paper else paint.ink
            Text(label,fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,fontSize = 13.sp,
                color = color,textAlign = TextAlign.Center)
            if (item == null) Icon(Icons.Rounded.ExpandMore,"全部统计范围",tint = color,modifier = Modifier.size(15.dp))
        }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        shortcuts.forEach { pill(it,if (it == Period.RECENT) "近30天" else it.title,period == it && !extra) }
        val more = if (!extra) "更多" else if (period == Period.CUSTOM) "自定义" else name.removePrefix("最")
        pill(null,more,extra)
    }
    if (open) Dialog(onDismissRequest = { open = false }) {
        Paper(Modifier.verticalScroll(rememberScrollState()),padding = 16) {
            Section("统计范围","本周从周一开始，最近天数包含今天。")
            Period.entries.chunked(3).forEach { group ->
                Row(Modifier.fillMaxWidth().padding(top = 12.dp),horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { pill(it,it.title,period == it && (name == it.title || it == Period.CUSTOM)) }
                }
            }
            TextButton(onClick = { open = false },modifier = Modifier.align(Alignment.End)) { Text("取消") }
        }
    }
}

@Composable
private fun ShowerFacts(data: DiaryData,r: Report,now: ZonedDateTime) {
    val today = now.toLocalDate()
    val all = remember(data,today) {
        val dates = data.rows.filter { it.kind == Kind.SHOWER }.map { it.day } + data.zero.filter { it.kind == Kind.SHOWER }.map { it.date }
        data.report(Kind.SHOWER,rangeFor(Period.ALL,today,dates.minOrNull(),Span(today,today),lastDay = dates.maxOrNull()))
    }
    val current = remember(all,today) { streaks(all.daily,today) }
    val kind = Kind.SHOWER
    Paper {
        Section("洗澡天数与频率","同一天洗多次，只算一个有记录的日子。")
        Metrics(listOf("范围内次数" to if (r.observed == 0) "—" else "${r.total} 次",
            "洗澡天数" to if (r.observed == 0) "—" else "${r.activeDays} 天",
            "平均每周" to (r.weekMean?.let { "${decimal(it)} 次" } ?: "—")),kind)
        Note("周均按所选范围内的 ${r.weeksObserved} 个有数据的自然周计算，包含不完整的周。")
        HorizontalDivider(Modifier.padding(vertical = 11.dp),color = paint.line)
        Section("从第一条记录到今天")
        Spacer(Modifier.height(8.dp))
        val year = Span(today.withDayOfYear(1),today)
        DataRow("今年洗澡",if (all.daily.keys.any { it in year }) "${all.rows.count { it.day in year }} 次" else "未记录",kind)
        DataRow("累计洗澡",if (all.observed > 0) "${all.total} 次 · ${all.activeDays} 天" else "未记录",kind)
        all.rows.lastOrNull()?.let { DataRow("距上次洗澡",elapsedText(now.toInstant().toEpochMilli()-it.millis),kind) }
        DataRow("当前连续",if (all.total == 0) "—" else "${current.current} 天",kind)
        DataRow("历史最长连续",if (all.total == 0) "—" else "${all.streaks.longest} 天",kind)
        Note("当前连续计算到今天。没有记录的日期会中断连续天数。")
    }
}
