package cn.shibaba.diary

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.io.Writer
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToLong

private fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.SIMPLIFIED_CHINESE)
val shortDate = format("M月d日")
val isoTime = format("HH:mm")
val fullDate = format("yyyy年M月d日")
val monthLabel = format("yyyy年M月")
val tickDate = format("M/d")
val weekNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
fun LocalDate.weekStart(): LocalDate = with(DayOfWeek.MONDAY)
fun LocalDate.weekName() = weekNames[dayOfWeek.value - 1]
fun Int.two() = toString().padStart(2, '0')

/** Preserve the wall clock at the place of entry, retaining the instant for elapsed times. */
@Entity(tableName = "entries", indices = [Index("millis"), Index("uid", unique = true), Index("pairId")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val millis: Long,
    val offsetSeconds: Int,
    @ColumnInfo(defaultValue = "'STOOL'") val kind: Kind = Kind.STOOL,
    val pairId: String? = null,
    @ColumnInfo(defaultValue = "''") val uid: String = java.util.UUID.randomUUID().toString()
) {
    @field:androidx.room.Ignore
    val local: LocalDateTime = LocalDateTime.ofInstant(
        Instant.ofEpochMilli(millis), ZoneOffset.ofTotalSeconds(offsetSeconds)
    )
    val day: LocalDate get() = local.toLocalDate()
    val clock: String get() = local.format(isoTime)
    companion object {
        fun at(time: ZonedDateTime, id: Long = 0, kind: Kind = Kind.STOOL, pairId: String? = null) =
            Entry(id, time.toInstant().toEpochMilli(), time.offset.totalSeconds, kind, pairId)
    }
}

/** Keep the original offset when travelling. When editing in the same zone, use its DST rules. */
fun editedTime(local: LocalDateTime, existing: Entry?, zone: ZoneId): ZonedDateTime? {
    val original = existing?.let { ZoneOffset.ofTotalSeconds(it.offsetSeconds) }
    if (existing != null && existing.day == local.toLocalDate() &&
        zone.rules.getOffset(Instant.ofEpochMilli(existing.millis)) != original) {
        return local.atOffset(original!!).toZonedDateTime()
    }
    val offsets = zone.rules.getValidOffsets(local)
    if (offsets.isEmpty()) return null
    return ZonedDateTime.ofLocal(local, zone, original)
}

data class Span(val start: LocalDate, val end: LocalDate) {
    init { require(!end.isBefore(start)) }
    val days = ChronoUnit.DAYS.between(start, end).toInt() + 1
    operator fun contains(date: LocalDate) = date >= start && date <= end
    fun label(): String {
        val left = if (start.year == end.year) shortDate else fullDate
        return if (start == end) start.format(fullDate)
            else start.format(left) + " – " + end.format(if (left == fullDate) fullDate else shortDate)
    }
}

enum class Period(val title: String) {
    TODAY("今天"), YESTERDAY("昨天"), WEEK("本周"), LAST("上周"), MONTH("本月"),
    LAST_MONTH("上月"), YEAR("今年"), ALL("全部记录"),
    SEVEN("最近7天"), RECENT("最近30天"), NINETY("最近90天"), CUSTOM("自定义")
}

fun rangeFor(
    period: Period, today: LocalDate, firstDay: LocalDate?, custom: Span, weeksAgo: Int = 0,
    lastDay: LocalDate? = null, monthsAgo: Int = 0
): Span {
    val monday = today.weekStart()
    return when (period) {
        Period.TODAY -> Span(today,today)
        Period.YESTERDAY -> Span(today.minusDays(1), today.minusDays(1))
        Period.WEEK, Period.LAST -> {
            val from = monday.minusWeeks(if (period == Period.LAST) 1L else weeksAgo.toLong())
            Span(from, minOf(today, from.plusDays(6)))
        }
        Period.MONTH, Period.LAST_MONTH -> {
            val first = today.withDayOfMonth(1).minusMonths(if (period == Period.LAST_MONTH) 1L else monthsAgo.toLong())
            Span(first, minOf(today, first.plusMonths(1).minusDays(1)))
        }
        Period.YEAR -> Span(today.withDayOfYear(1),today)
        Period.SEVEN -> Span(today.minusDays(6), today)
        Period.NINETY -> Span(today.minusDays(89), today)
        Period.RECENT -> Span(today.minusDays(29), today)
        Period.ALL -> Span(minOf(firstDay ?: today, today), maxOf(lastDay ?: today, today))
        Period.CUSTOM -> custom
    }
}

enum class DayPart(val label: String, val start: Int, val end: Int) {
    DAWN("凌晨", 0, 6), EARLY("早晨", 6, 9), MORNING("上午", 9, 12),
    NOON("中午", 12, 14), AFTERNOON("下午", 14, 18), NIGHT("晚上", 18, 22), LATE("深夜", 22, 24)
}

fun share(n: Int, total: Int): String {
    if (total == 0) return "—"
    if (n == 0) return "0%"
    if (n == total) return "100%"
    val value = 100.0 * n / total
    if (value < 0.1) return "<0.1%"
    if (value > 99.9) return ">99.9%"
    return String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0") + "%"
}

fun durationText(ms: Long): String {
    val minutes = ms / 60_000
    val hours = minutes / 60
    return when {
        ms < 0 -> "设备时间早于上次记录"
        minutes < 1 -> "不到1分钟"
        minutes < 60 -> "${minutes}分钟"
        minutes % 60 == 0L -> "${hours}小时"
        else -> "${hours}小时${minutes % 60}分钟"
    }
}

fun elapsedText(ms: Long): String {
    if (ms < 86_400_000L) return durationText(ms)
    val hours = ms / 3_600_000L
    return buildString {
        append("${hours/24}天")
        if (hours % 24 > 0) append("${hours%24}小时")
        if (ms / 60_000 % 60 > 0) append("${ms/60_000%60}分钟")
    }
}

fun Kind.gapText(ms: Long) = if (this == Kind.SHOWER) elapsedText(ms) else durationText(ms)

fun windowName(hour: Int): String =
    "${hour.two()}:00–${if (hour == 23) "次日01" else (hour + 2).two()}:00"

fun peaks(values: List<Int>): List<Int> {
    val max = values.maxOrNull() ?: 0
    return values.indices.filter { max > 0 && values[it] == max }
}

data class WeekTotal(val monday: LocalDate, val count: Int, val observed: Boolean = true)

/** A blank date is unknown. Only a positive record or a confirmed zero makes it observed. */
class Report(
    all: List<Entry>, val span: Span, val kind: Kind = Kind.STOOL,
    zero: List<ZeroDay> = emptyList(), val enabled: LocalDate? = null
) {
    private val typed = all.filter { it.kind == kind }
    val rows = typed.filter { it.day in span }.sortedBy { it.millis }
    val total = rows.size
    val daily = buildMap {
        zero.filter { it.kind == kind && it.date in span }.forEach { put(it.date,0) }
        putAll(rows.groupingBy { it.day }.eachCount())
    }.toSortedMap()
    val observed = daily.size
    val activeDays = daily.values.count { it > 0 }
    val weeksObserved = daily.keys.map { it.weekStart() }.distinct().size
    val weekMean = if (weeksObserved == 0) null else total.toDouble() / weeksObserved
    val streaks = streaks(daily,span.end)
    val averageCount = if (observed == 0) null else total.toDouble() / observed
    val mean = decimal(averageCount)
    val firstLast = rows.groupBy { it.day }.mapValues { (_, list) ->
        list.minBy { it.local } to list.maxBy { it.local }
    }.toSortedMap(reverseOrder())
    fun eligible(date: LocalDate) = enabled == null || date >= enabled || date in daily
    fun label(date: LocalDate) = daily[date]?.let { "$it 次" } ?: if (eligible(date)) "未记录" else "未启用"
    val hours = IntArray(24).apply { rows.forEach { this[it.local.hour]++ } }.toList()
    val parts = DayPart.entries.associateWith { hours.subList(it.start, it.end).sum() }
    val bestHours = peaks(hours)
    // An occurrence at 00:xx belongs to both 23–01 and 00–02, exactly once per window.
    val windows = List(24) { hours[it] + hours[(it + 1) % 24] }
    val bestWindows = peaks(windows)
    val windowCount = windows.max()
    val bestWeekdays = peaks(IntArray(7).apply {
        daily.forEach { (day, n) -> this[day.dayOfWeek.value - 1] += n }
    }.toList())
    val intervals = Intervals(rows)
    val longest = intervals.longest
    val average = intervals.average
    private val prior = Span(span.start.minusWeeks(1), span.start.minusDays(1))
    val previous = typed.count { it.day in prior }
    val previousKnown = previous > 0 || zero.any { it.kind == kind && it.date in prior }
    val delta = total - previous
    private val priorMonth = Span(span.start.withDayOfMonth(1).minusMonths(1),span.start.withDayOfMonth(1).minusDays(1))
    private val previousMonth = typed.count { it.day in priorMonth }
    val previousMonthKnown = previousMonth > 0 || zero.any { it.kind == kind && it.date in priorMonth }
    val enough = total >= 3

    fun summary(name: String, week: Boolean, playful: Boolean = true, month: Boolean = false): List<String> = buildList {
        if (total == 0) {
            add("这段时间还没有记录，换个日期看看吧。")
            return@buildList
        }
        val change = if (month) total - previousMonth else delta
        val unit = if (month) "月" else "周"
        val compare = when {
            !(month && previousMonthKnown || week && previousKnown) -> ""
            change > 0 -> "，比前一${unit}多${change}次"
            change < 0 -> "，比前一${unit}少${-change}次"
            else -> "，和前一${unit}一样多"
        }
        val subject = when (name) {
            "全部记录" -> "从第一条记录到现在"
            "自定义" -> "所选日期内"
            else -> name
        }
        val verb = kind.verb.first()
        val text = if (playful) "${verb}了${total}次" + (if (kind == Kind.SHOWER) "澡" else "")
            else "记录${kind.label} ${total} 次"
        add("${subject}一共${text}$compare。")
        if (!enough) {
            add(if (playful) "记录还少，满3次再看看高峰时段吧。" else "满 3 次后显示高峰时段。")
            return@buildList
        }
        if (bestWindows.size == 1) {
            add("${windowName(bestWindows.first())} 最集中，共${windowCount}次，占${share(windowCount, total)}。")
        } else if (bestHours.size == 1) {
            add("记录最多的是${bestHours.first().two()}点这一小时，有${hours[bestHours.first()]}次。")
        }
        average?.let {
            val gap = kind.gapText(it)
            add(if (!playful) "平均记录间隔为$gap。" else if (kind == Kind.SHOWER)
                "平均每隔${gap}洗一次澡。" else "平均每隔${gap}${verb}一次。")
        }
        if (kind == Kind.SHOWER) {
            val high = parts.maxBy { it.value }
            if (high.value > total / 2 && activeDays >= 2)
                add("${share(high.value,total)} 的洗澡记录在${high.key.label}。")
            if (streaks.current >= 3 && playful)
                add("连续 ${streaks.current} 天都有洗澡记录，泡泡排成一串啦！")
        }
        if (bestWeekdays.size == 1 && daily.size > 1 && span.days >= 7)
            add("${weekNames[bestWeekdays.first()]}是这段时间记录最多的一天。")
    }
}

fun weekTrend(all: List<Entry>, span: Span, week: Boolean, zeros: Set<LocalDate> = emptySet()): List<WeekTotal> {
    val first = if (week) span.start.minusWeeks(5) else span.start.weekStart()
    val counts = all.filter { it.day >= (if (week) first else span.start) && it.day <= span.end }
        .groupingBy { it.day.weekStart() }.eachCount()
    return generateSequence(first) { it.plusWeeks(1) }.takeWhile { it <= span.end }
        .map { monday -> WeekTotal(monday, counts[monday] ?: 0,
            monday in counts || zeros.any { it.weekStart() == monday && it <= span.end && (week || it >= span.start) }) }.toList()
}

const val OLD_HEADER = "记录编号,日期,时间,时区偏移,时间戳(毫秒)"
const val CSV_HEADER = "$OLD_HEADER,记录类型,关联编号,唯一编号"
val csvTime = format("HH:mm:ss")
fun writeCsv(writer: Writer, entries: List<Entry>) {
    writer.write("\uFEFF$CSV_HEADER\r\n")
    entries.sortedBy { it.millis }.forEach {
        writer.write("${it.id},${it.day},${it.local.format(csvTime)},${ZoneOffset.ofTotalSeconds(it.offsetSeconds)},${it.millis}," +
            "${it.kind.label},${it.pairId.orEmpty()},${it.uid}\r\n")
    }
}
