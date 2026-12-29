package cn.shibaba.diary

import java.time.LocalDate
import java.time.YearMonth

fun DiaryData.report(kind: Kind, span: Span) =
    Report(rows, span, kind, zero, options.activation(kind))

/** A missing date breaks a run of recorded days, without asserting what happened that day. */
data class Streaks(val current: Int, val longest: Int)
fun streaks(byDay: Map<LocalDate, Int>, through: LocalDate): Streaks {
    var last: LocalDate? = null
    var run = 0
    var best = 0
    for (day in byDay.filterValues { it > 0 }.keys.sorted()) {
        if (day > through) break
        run = if (last?.plusDays(1) == day) run + 1 else 1
        best = maxOf(run, best)
        last = day
    }
    return Streaks(if (last == through) run else 0, best)
}

enum class Frequency(val title: String) {
    DAY("每日"), WEEK("每周"), MONTH("每月"), YEAR("每年");

    fun start(date: LocalDate) = when (this) {
        DAY -> date
        WEEK -> date.weekStart()
        MONTH -> date.withDayOfMonth(1)
        YEAR -> date.withDayOfYear(1)
    }
    fun shift(first: LocalDate, by: Long): LocalDate = when (this) {
        DAY -> first.plusDays(by)
        WEEK -> first.plusWeeks(by)
        MONTH -> first.plusMonths(by)
        YEAR -> first.plusYears(by)
    }
    fun tick(first: LocalDate): String = when (this) {
        DAY, WEEK -> first.format(tickDate)
        MONTH -> "${first.monthValue}月"
        YEAR -> first.year.toString()
    }
}

data class FrequencyBucket(val first: LocalDate, val range: Span, val total: Int?, val active: Int, val observed: Int)

/** Only group observed dates. Rendering is lazy even for decades of imported records. */
class FrequencySeries(val report: Report, val unit: Frequency) {
    private val start = unit.start(report.span.start)
    private val end = unit.start(report.span.end)
    val size = when (unit) {
        Frequency.DAY -> report.span.days
        Frequency.WEEK -> java.time.temporal.ChronoUnit.WEEKS.between(start,end).toInt() + 1
        Frequency.MONTH -> java.time.temporal.ChronoUnit.MONTHS.between(start,end).toInt() + 1
        Frequency.YEAR -> end.year - start.year + 1
    }
    private val buckets = report.daily.entries.groupBy({ unit.start(it.key) }, { it.value })
    val mean = if (buckets.isEmpty()) null else report.total.toDouble() / buckets.size
    val max = buckets.values.maxOfOrNull { it.sum() } ?: 0
    operator fun get(index: Int): FrequencyBucket {
        require(index in 0 until size)
        val first = unit.shift(start,index.toLong())
        val range = Span(maxOf(first,report.span.start),minOf(unit.shift(first,1).minusDays(1),report.span.end))
        val data = buckets[first]
        return FrequencyBucket(first,range,data?.sum(),data.orEmpty().count { it > 0 },data.orEmpty().size)
    }
}

/** Month totals do not borrow intervals or week fragments from adjacent months. */
data class MonthStats(val month: YearMonth, val total: Int?, val activeDays: Int,
                      val weekly: Double?, val gap: Long?)

fun monthlyStats(report: Report): List<MonthStats> {
    val days = report.daily.entries.groupBy({ YearMonth.from(it.key) },{ it.key })
    val events = report.rows.groupBy { YearMonth.from(it.day) }
    return generateSequence(YearMonth.from(report.span.start)) { it.plusMonths(1) }
        .takeWhile { it <= YearMonth.from(report.span.end) }.map { month ->
            val weeks = days[month].orEmpty().map { it.weekStart() }.distinct().size
            val rows = events[month].orEmpty()
            MonthStats(month,rows.size.takeIf { weeks > 0 },rows.distinctBy { it.day }.size,
                if (weeks == 0) null else rows.size.toDouble() / weeks,Intervals(rows).average)
        }.toList()
}

enum class Cycle(val label: String, val unit: Frequency) {
    WEEK("周",Frequency.WEEK), MONTH("月",Frequency.MONTH);

    fun range(date: LocalDate, today: LocalDate): Span {
        val first = unit.start(minOf(date,today))
        return Span(first,minOf(today,unit.shift(first,1).minusDays(1)))
    }
}

data class Insight(val title: String, val text: String, val kind: Kind)

class LifeReport(data: DiaryData, val cycle: Cycle, date: LocalDate, val today: LocalDate) {
    val span = cycle.range(date,today)
    val previous = cycle.range(span.start.minusDays(1),today)
    val partial = span.end < cycle.unit.shift(span.start,1).minusDays(1)
    val title = "我的生活${cycle.label}报"
    val periodLabel = if (span.start.year == span.end.year && span.days > 1) "${span.start.year}年${span.label()}" else span.label()
    val items = data.kinds.map { data.report(it,span) }
    val prior = data.kinds.associateWith { data.report(it,previous) }
    val recorded = items.any { it.observed > 0 }
    fun difference(item: Report): Int? {
        val old = prior.getValue(item.kind)
        return if (item.observed == 0 || old.observed == 0) null else item.total - old.total
    }
    fun total(item: Report): String = when {
        item.observed > 0 -> "${item.total} 次"
        item.enabled != null && item.span.end < item.enabled -> "未启用"
        else -> "未记录"
    }
    fun comparison(item: Report): String {
        val n = difference(item) ?: return when {
            item.observed == 0 -> "—"
            else -> "上${cycle.label}无数据"
        }
        return "比上${cycle.label}" + when {
            n > 0 -> "多 $n 次"
            n < 0 -> "少 ${-n} 次"
            else -> "持平"
        }
    }

    private fun peak(item: Report, pair: Boolean): String {
        if (!item.enough) return "需 3 条记录"
        val choices = if (pair) item.bestWindows else item.bestHours
        if (choices.size > 1) return "${choices.size} 个时段并列"
        val h = choices.single()
        return if (pair) windowName(h) else "${h.two()}:00–${(h+1).two()}:00"
    }
    val insights = buildList {
        items.forEach { r ->
            val k = r.kind
            if (r.observed == 0) return@forEach
            val gap = r.average?.let(k::gapText) ?: "需 2 条记录"
            when (k) {
                Kind.STOOL -> add(Insight("排便最集中的两小时",peak(r,true),k))
                Kind.URINE -> add(Insight("平均排尿间隔",gap,k))
                Kind.SHOWER -> {
                    add(Insight("平均洗澡间隔",gap,k))
                    add(Insight("最常洗澡的时间",peak(r,false),k))
                    add(Insight("有洗澡记录的天数","${r.activeDays} 天",k))
                }
            }
        }
    }
    val summary = if (!recorded) "这段时间还没有记录，换个日期看看吧。" else buildString {
        val shower = items.firstOrNull { it.kind == Kind.SHOWER && it.total > 0 }
        val days = items.flatMap { it.rows }.distinctBy { it.day }.size
        if (days == 0) append("本期只有零次确认，暂时没有具体时间记录。")
        else if (shower != null && data.options.playful) {
            append("这${cycle.label}有 ${shower.activeDays} 天记下了洗澡，")
            if (shower.total > shower.activeDays) append("其中 ${shower.daily.values.count { it > 1 }} 天不止一次。")
            else append("收集到 ${shower.total} 次清爽时刻。")
        } else append("这${cycle.label}共有 $days 天留下了时间记录。")
    }
    val footnote = (if (partial) "本${cycle.label}截至今天，与完整的上一${cycle.label}比较。" else "按自然${cycle.label}与上期比较。") +
        "未记录的日期不代表没有发生。"
}
