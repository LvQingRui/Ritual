package cn.shibaba.diary

import java.time.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

fun decimal(value: Double?): String = when {
    value == null -> "—"
    value in 0.0..0.009999999 && value > 0 -> "<0.01"
    else -> String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
}

fun minutesText(minute: Int) = "${(minute / 60).two()}:${(minute % 60).two()}"
private fun Entry.minute() = local.hour * 60 + local.minute

/** Intervals are half-open. A night belongs to its start date. */
data class NightWindow(val start: Int = 1380, val end: Int = 420) {
    init { require(start in 0..1439 && end in 0..1439 && start != end) }
    val crosses = start > end
    val label = minutesText(start) + " – " + (if (crosses) "次日 " else "") + minutesText(end)
    fun owner(row: Entry): LocalDate? {
        val minute = row.minute()
        return when {
            !crosses -> row.day.takeIf { minute in start until end }
            minute >= start -> row.day
            minute < end -> row.day.minusDays(1)
            else -> null
        }
    }

    private fun daylight(row: Entry): LocalDate? = when {
        owner(row) != null -> null
        !crosses && row.minute() < start -> row.day.minusDays(1)
        else -> row.day
    }

    fun sameDaylight(a: Entry, b: Entry): Boolean {
        val group = daylight(a) ?: return false
        return daylight(b) == group && !b.local.isBefore(a.local)
    }
}

val gapNames = listOf("不足30分钟","30分钟至1小时","1至2小时","2至3小时","3至4小时","4小时及以上")
private val limits = listOf(30,60,120,180,240).map { it * 60_000L }
fun gapBucket(millis: Long) = limits.count { millis >= it }
val showerGapNames = listOf("不足 12 小时","12 至 24 小时","24 至 36 小时","36 至 48 小时","2 至 3 天","3 至 5 天","5 天及以上")
private val showerLimits = listOf(12,24,36,48,72,120).map { it * 3_600_000L }
fun showerGapBucket(millis: Long) = showerLimits.count { millis >= it }

class Intervals(entries: List<Entry>, window: NightWindow? = null) {
    // Filter adjacent pairs, never join two daytime entries across a discarded night.
    val gaps = entries.sortedBy { it.millis }.zipWithNext().mapNotNull { (a,b) ->
        if (window == null || window.sameDaylight(a,b)) b.millis - a.millis else null
    }.sorted()
    val size = gaps.size
    val shortest = gaps.firstOrNull()
    val longest = gaps.lastOrNull()
    val average = if (size == 0) null else gaps.average().roundToLong()
    val median = if (size == 0) null else (gaps[(size - 1)/2] + gaps[size/2]) / 2
    val distribution = IntArray(6).apply { gaps.forEach { this[gapBucket(it)]++ } }.toList()
    val showerDistribution by lazy {
        IntArray(showerGapNames.size).apply { gaps.forEach { this[showerGapBucket(it)]++ } }.toList()
    }
}

class HeatGrid(report: Report) {
    // Frequency is per eligible occurrence of that weekday, including dates with no entry.
    val days = IntArray(7)
    val hits = Array(7) { IntArray(24) }
    init {
        repeat(report.span.days) {
            val date = report.span.start.plusDays(it.toLong())
            if (report.eligible(date)) days[date.dayOfWeek.value-1]++
        }
        report.rows.forEach { hits[it.day.dayOfWeek.value-1][it.local.hour]++ }
    }
    fun rate(day: Int, hour: Int) = if (days[day] == 0) null else hits[day][hour].toDouble() / days[day]
    val high = (0..6).maxOf { d -> (0..23).maxOf { h -> rate(d,h) ?: 0.0 } }
}

class Nights(private val data: DiaryData, val span: Span, val reference: LocalDate) {
    val window = data.options.night
    private val grouped = data.rows.asSequence().filter { it.kind == Kind.URINE }
        .mapNotNull { row -> window.owner(row)?.let { it to row } }.groupBy({ it.first },{ it.second })
    private val start = data.options.enabledDay
    private fun knownZero(date: LocalDate) = data.confirmed(date,Kind.URINE) &&
        (!window.crosses || window.end == 0 || data.confirmed(date.plusDays(1),Kind.URINE))
    fun count(date: LocalDate): Int? = grouped[date]?.size ?: if (knownZero(date)) 0 else null
    fun label(date: LocalDate) = count(date)?.let { "$it 次" } ?: if (date < start) "未启用" else "未记录"
    val last = reference.minusDays(1)
    val seven = (1L..7L).mapNotNull { count(reference.minusDays(it)) }
    val thirty = (1L..30L).mapNotNull { count(reference.minusDays(it)) }
    val daysWithEntries = grouped.keys.count { it in span }
    val hours = IntArray(24).apply {
        grouped.forEach { (day,rows) -> if (day in span) rows.forEach { this[it.local.hour]++ } }
    }.toList()
    val peak = peaks(hours)
    val series = List(span.days) {
        val day = span.start.plusDays(it.toLong())
        val value = count(day)
        WeekTotal(day,value ?: 0,value != null)
    }
}

fun monthTrend(report: Report): List<WeekTotal> {
    val month = report.span.start.withDayOfMonth(1)
    val counts = report.daily.entries.groupBy { it.key.withDayOfMonth(1) }
    return generateSequence(month) { it.plusMonths(1) }.takeWhile { it <= report.span.end }
        .map { date -> WeekTotal(date,counts[date].orEmpty().sumOf { it.value }, date in counts) }.toList()
}

fun LocalDate.isWeekend() = dayOfWeek.value >= 6

class Routine(val stool: Report, val urine: Report) {
    fun daily(report: Report, weekend: Boolean) =
        report.daily.filterKeys { it.isWeekend() == weekend }.values
    fun first(weekend: Boolean) = urine.firstLast.filterKeys { it.isWeekend() == weekend }
        .values.map { it.first.minute() }

    fun comparison(): String? {
        val work = first(false)
        val rest = first(true)
        if (work.size < 2 || rest.size < 2) return null
        val diff = (rest.average() - work.average()).roundToLong()
        if (diff == 0L) return "工作日和周末的首次排尿平均时间相同。"
        return "周末第一次尿尿平均比工作日${if (diff > 0) "晚" else "早"}了${durationText(abs(diff)*60_000)}。"
    }
}

class Overview(val data: DiaryData, val span: Span) {
    private val reports = Kind.entries.associateWith { data.report(it,span) }
    fun report(kind: Kind) = reports.getValue(kind)
    val visible = data.kinds.map(::report)
    val stool = report(Kind.STOOL)
    val urine = report(Kind.URINE)
    val shower = report(Kind.SHOWER)
    val routine = Routine(stool,urine)
    val nights by lazy { Nights(data,span,span.end) }
    val daytime by lazy { Intervals(urine.rows,data.options.night) }

    fun total(kind: Kind, range: Span): String {
        val n = data.rows.count { it.kind == kind && it.day in range }
        return when {
            n > 0 || data.zero.any { it.kind == kind && it.date in range } -> "$n 次"
            data.options.activation(kind)?.let { range.end < it } == true -> "未启用"
            else -> "未记录"
        }
    }
    fun combinedSummary(name: String): List<String> = buildList {
        val phrases = visible.mapNotNull { r ->
            when {
                r.observed == 0 -> null
                r.total == 0 || !data.options.playful -> "${r.kind.label} ${r.total} 次"
                r.kind == Kind.SHOWER -> "洗了 ${r.total} 次澡"
                else -> "${r.kind.verb.first()}了 ${r.total} 次"
            }
        }
        if (phrases.isEmpty()) {
            add("这段时间还没有记录，换个日期看看吧。")
            return@buildList
        }
        val subject = if (name == "全部记录") "从第一次记录到现在，" else name
        add(subject + phrases.joinToString("，") + "。")
        if (Kind.URINE in data.kinds) routine.comparison()?.let { add(it) }
        if (Kind.URINE in data.kinds && urine.enough && urine.bestWindows.size == 1)
            add("排尿最集中的两小时是 ${windowName(urine.bestWindows.first())}，占 ${share(urine.windowCount,urine.total)}。")
        if (Kind.STOOL in data.kinds && stool.enough) {
            val high = stool.parts.maxBy { it.value }
            if (stool.parts.values.count { it == high.value } == 1)
                add("${share(high.value,stool.total)} 的排便记录在${high.key.label}。")
        }
        if (Kind.SHOWER in data.kinds && shower.enough && shower.activeDays > 1) {
            if (shower.bestHours.size == 1) add("洗澡记录最多的是 ${shower.bestHours.single().two()} 点这一小时。")
            else add("有 ${shower.activeDays} 天记录了洗澡，平均间隔 ${elapsedText(shower.average!!)}。")
        }
    }
}
