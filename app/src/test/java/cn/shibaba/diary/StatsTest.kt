package cn.shibaba.diary

import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter
import java.time.*

class StatsTest {
    private val today = LocalDate.of(2025, 1, 1)
    private val monday = LocalDate.of(2024, 12, 30)
    private val span = Span(monday, today)
    private fun row(hour: Int, days: Long = 0, minute: Int = 0) =
        Entry.at(today.plusDays(days).atTime(hour, minute).atZone(ZoneId.of("Asia/Shanghai")))
    private fun range(p: Period) = rangeFor(p, today, monday, span)

    @Test fun calendarBoundaries() {
        assertEquals(span, range(Period.WEEK))
        assertEquals(Span(monday.minusWeeks(1), monday.minusDays(1)), range(Period.LAST))
        assertEquals(Span(today, today), range(Period.MONTH))
        assertEquals(30, range(Period.RECENT).days)
        assertEquals(span, range(Period.ALL))
        assertEquals(span, range(Period.CUSTOM))
        assertEquals(monday.minusWeeks(3), rangeFor(Period.WEEK, today, null, span, 3).start)
        assertEquals(monday, monday.plusDays(6).weekStart())
        assertEquals(1, rangeFor(Period.WEEK, monday, null, span).days)
    }

    @Test fun leapMonth() {
        val leap = LocalDate.of(2024, 2, 29)
        assertEquals(29, rangeFor(Period.MONTH, leap, null, span).days)
        assertEquals(1, rangeFor(Period.ALL, leap, null, span).days)
    }

    @Test fun filtersBothEndsAndSkipsUnobservedDays() {
        val report = Report(listOf(row(0, -2), row(23, 0, 59), row(0, 1), row(23, -3)), span)
        assertEquals(2, report.total)
        assertEquals(1, report.previous)
        assertEquals(1, report.delta)
        assertEquals("1", report.mean)
        assertEquals(1, report.daily[monday])
    }

    @Test fun wraparoundPeak() {
        val report = Report(listOf(row(23,-1,58), row(0), row(0, 0, 2), row(12)), span)
        assertEquals(listOf(23), report.bestWindows)
        assertEquals(3, report.windowCount)
        assertEquals("75%", share(report.windowCount,report.total))
        assertEquals(listOf(0), report.bestHours)
        assertEquals(4, report.parts.values.sum())
        assertEquals(2, report.parts[DayPart.DAWN])
        assertEquals(1, report.parts[DayPart.NOON])
        assertEquals(1, report.parts[DayPart.LATE])
    }

    @Test fun boundariesAndTies() {
        val r = Report((0..23).map { row(it) }, span)
        assertEquals(listOf(6,3,3,2,4,4,2), r.parts.values.toList())
        assertEquals(24, r.bestHours.size)
        assertEquals(24, r.bestWindows.size)
        assertFalse(r.summary("本周", true).joinToString().contains("最集中"))
        assertEquals("33.3%", share(1, 3))
    }

    @Test fun gapsAreSortedAndExcludeOutside() {
        val r = Report(listOf(row(21),row(9), row(23, -1), row(12,-5)),span)
        assertEquals(12L * 3600000, r.longest)
        assertEquals(11L * 3600000, r.average)
        assertEquals("11小时", durationText(r.average!!))
        assertEquals("1小时5分钟", durationText(65*60000L))
    }

    @Test fun dstAndLocalTime() {
        val ny = ZoneId.of("America/New_York")
        val first = Entry.at(ZonedDateTime.of(2024,3,10,1,30,0,0,ny))
        val second = Entry.at(ZonedDateTime.of(2024,3,10,3,30,0,0,ny))
        assertEquals("01:30",first.clock)
        assertEquals("03:30",second.clock)
        assertEquals(3600000L, Report(listOf(first,second),Span(first.day,second.day)).average)
    }

    @Test fun emptyAndSparse() {
        val r = Report(emptyList(),span)
        assertTrue(r.bestHours.isEmpty())
        assertTrue(r.bestWindows.isEmpty())
        assertNull(r.average)
        assertEquals("—", share(0,0))
        val single = Report(listOf(row(3)),span)
        assertNull(single.longest)
        assertFalse(single.enough)
        assertTrue(single.summary("本周",true).last().contains("还少"))
    }

    @Test fun trendIncludesEmptyWeeks() {
        val rows = listOf(row(12,-16),row(10),row(9,-2),row(3,1))
        assertEquals(listOf(0,0,0,1,0,2),weekTrend(rows,span,true).map { it.count })
        assertEquals(listOf(2), weekTrend(rows,span,false).map { it.count })
    }

    @Test fun csvPreservesLocalAndInstant() {
        val out = StringWriter()
        writeCsv(out,listOf(row(13),row(8,-1,5)))
        assertTrue(out.toString().startsWith("\uFEFF"))
        assertTrue(out.toString().lines()[1].contains("2024-12-31,08:05:00,+08:00"))
    }

    @Test fun allIncludesAnEntryMadeAcrossDateLine() {
        val east = Entry.at(today.plusDays(1).atTime(0, 13).atOffset(ZoneOffset.ofHours(9)).toZonedDateTime())
        val west = Instant.ofEpochMilli(east.millis).atOffset(ZoneOffset.ofHours(8))
        assertEquals(today, west.toLocalDate())
        val range = rangeFor(Period.ALL, today, monday, span, lastDay = east.day)
        assertEquals(1, Report(listOf(east),range).total)
        assertEquals("00:13",east.clock)
    }

    @Test fun editPreservesTravelOffsetAndRejectsSkippedHour() {
        val newYork = ZoneId.of("America/New_York")
        val early = LocalDateTime.of(2024, 3, 10, 1, 30)
        val before = Entry.at(early.atZone(newYork))
        assertNull(editedTime(early.plusHours(1),before,newYork))
        assertEquals(ZoneOffset.ofHours(-4),editedTime(early.plusHours(2),before,newYork)?.offset)
        assertEquals(ZoneOffset.ofHours(-5),editedTime(early.plusMinutes(10),before,ZoneId.of("Asia/Shanghai"))?.offset)
        val fall = ZonedDateTime.of(2024,11,3,1,30,0,0,newYork).withLaterOffsetAtOverlap()
        assertEquals(fall, editedTime(fall.toLocalDateTime(), Entry.at(fall), newYork))
    }

    @Test fun completeRealisticExample() {
        val history = listOf(row(7,-2),row(7,-1),row(8,-2),row(8,-1),row(8),row(22),row(12,-3))
        val r = Report(history,span)
        assertEquals(6,r.total)
        assertEquals(1,r.previous)
        assertEquals(listOf(8),r.bestHours)
        assertEquals(listOf(7),r.bestWindows)
        assertEquals(5,r.windowCount)
        val summary = r.summary("本周", true).joinToString()
        assertTrue(summary.contains("比前一周多5次"))
        assertTrue(summary.contains("07:00–09:00"))
        assertTrue(summary.contains("83.3%"))
    }

    @Test fun customSpanLongerThanOneYear() {
        val r = Report(listOf(row(0)),Span(today.minusYears(3), today))
        assertEquals("1",r.mean)
        val zero = (1L..300L).map { ZeroDay(today.minusDays(it).toEpochDay(),Kind.STOOL) }
        assertEquals("<0.01",Report(listOf(row(0)),r.span,zero = zero).mean)
        assertEquals("100%",share(1,1))
        assertEquals("<0.1%",share(1,3000))
        assertEquals(">99.9%",share(2999,3000))
    }

    @Test fun sameMinuteIsNotDiscardedByAnalytics() {
        val first = row(8,0,15)
        val report = Report(listOf(first, first.copy(millis=first.millis+3000)), span)
        assertEquals(2,report.hours[8])
        assertEquals(3000L,report.average)
        assertEquals("不到1分钟",durationText(report.longest!!))
    }
}
