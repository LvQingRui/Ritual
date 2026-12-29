package cn.shibaba.diary

import java.io.StringWriter
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AnalysisTest {
    private val tuesday = LocalDate.of(2024,12,31)
    private val today = tuesday.plusDays(1)
    private val settings = Options(tuesday.minusMonths(1).toEpochDay())
    private val span = Span(tuesday.minusDays(1), today)
    private fun time(h: Int, m: Int = 0, offset: Long = 0) =
        tuesday.plusDays(offset).atTime(h,m).atZone(ZoneId.of("Asia/Shanghai"))
    private fun row(h: Int,m: Int = 0,offset: Long = 0) = Entry.at(time(h,m,offset),kind = Kind.URINE)
    private fun stats(vararg rows: Entry) = Overview(DiaryData(rows.toList(),emptyList(),settings),span)

    @Test fun relativePeriodsAndHistoricalNaturalMonth() {
        fun period(p: Period) = rangeFor(p,today,tuesday,span)
        assertEquals(Span(today,today),period(Period.TODAY))
        assertEquals(Span(tuesday,tuesday),period(Period.YESTERDAY))
        assertEquals(today.minusDays(6),period(Period.SEVEN).start)
        assertEquals(90,period(Period.NINETY).days)
        assertEquals(Span(tuesday.withDayOfMonth(1),tuesday),rangeFor(Period.MONTH,today,null,span,monthsAgo=1))
        assertEquals(29,rangeFor(Period.MONTH,today,null,span,monthsAgo=11).days)
        assertEquals(7,rangeFor(Period.WEEK,today,null,span,weeksAgo=1).days)
    }

    @Test fun pairAndIndependentRowsDoNotInterfere() {
        val pair = Action.BOTH.at(time(8,15))
        val independent = Action.URINE.at(time(8,15)) + Action.STOOL.at(time(8,15))
        val rows = pair + independent + row(9)
        assertEquals(4,visits(rows).size)
        assertEquals(1,visits(rows).count { it.paired })
        assertEquals("09:00",visits(rows).first().first.clock)
        assertEquals(2,pair.distinctBy { it.uid }.size)
        assertNotNull(pair.first().pairId)
        assertEquals(pair.first().pairId,pair.last().pairId)
        assertEquals(pair.first().millis,pair.last().millis)
        val report = stats(*rows.toTypedArray())
        assertEquals(2,report.stool.total)
        assertEquals(3,report.urine.total)
        assertEquals(1,report.urine.hours[9])
        assertEquals(0,report.stool.hours[9])
        assertEquals(3,report.urine.daily[tuesday])
        assertEquals("08:15",report.urine.firstLast.getValue(tuesday).first.clock)
        assertEquals("09:00",report.urine.firstLast.getValue(tuesday).second.clock)
    }

    @Test fun intervalBucketsAreHalfOpen() {
        listOf(30,60,120,180,240).forEachIndexed { i,minutes ->
            val ms = minutes * 60_000L
            assertEquals(i,gapBucket(ms-1))
            assertEquals(i+1,gapBucket(ms))
            assertEquals(i+1,gapBucket(ms+1))
        }
        val times = listOf(0,12,42,102,222,402,642)
        val stats = Intervals(times.reversed().map { Entry.at(time(8).plusMinutes(it.toLong()),kind=Kind.URINE) })
        assertEquals(listOf(1,1,1,1,1,1),stats.distribution)
        assertEquals(90*60_000L,stats.median)
        assertEquals(107*60_000L,stats.average)
        assertEquals(12*60_000L,stats.shortest)
        assertEquals(240*60_000L,stats.longest)
        assertEquals(0,gapBucket(0))
        assertEquals(5,gapBucket(Long.MAX_VALUE))
        assertNull(Intervals(listOf(row(1))).median)
        assertEquals(60*60_000L,Intervals(listOf(row(9),row(10),row(10,15),row(15))).median)
    }

    @Test fun daytimeExcludesNightsAndNeverBridgesSleep() {
        val r = stats(row(6,59),row(7),row(8),row(22,59),row(7,0,1),row(7,20,1))
        assertEquals(5,r.urine.intervals.size)
        assertEquals(listOf(20L,60L,899L).map { it*60_000L },r.daytime.gaps)
        assertEquals(0,Intervals(listOf(row(20),row(23),row(11,0,1)),NightWindow()).size)
        val custom = NightWindow(60,360)
        assertTrue(custom.sameDaylight(row(22),row(0,30,1)))
        assertFalse(custom.sameDaylight(row(0),row(6)))
        assertEquals(tuesday,custom.owner(row(1)))
        assertNull(custom.owner(row(6)))
    }

    @Test fun midnightIsAttributedToPreviousNightAcrossYear() {
        val n = stats(row(22,59),row(23),row(23,30),row(3,0,1),row(6,59,1),row(7,0,1)).nights
        assertEquals(4,n.count(tuesday))
        assertEquals(4,n.seven.sum())
        assertEquals(listOf(4),n.thirty)
        assertEquals(1,n.daysWithEntries)
        assertEquals(listOf(23),n.peak)
        assertEquals(4,n.series.sumOf { it.count })
        assertEquals(1,n.series.count { it.observed })
        assertNull(n.count(today))
        assertEquals(tuesday,n.last)
        val window = NightWindow(22*60+45,6*60+30)
        assertNull(window.owner(row(22,44)))
        assertEquals(tuesday,window.owner(row(22,45)))
        assertEquals(tuesday,window.owner(row(6,29,1)))
        assertNull(window.owner(row(6,30,1)))
    }

    @Test fun completeNightCanExtendAfterSelectedEndAndRollingStatsExcludeTonight() {
        // Reference is Jan 1. 02:00 at offset -28 belongs to night 30, -29 to night 31.
        val data = DiaryData(listOf(row(3,0,1),row(23,0,1),row(23,30,-7),row(2,0,-28),row(1,0,-29)),
            emptyList(),settings)
        val night = Nights(data,Span(tuesday,tuesday),today)
        assertEquals(1,night.series.single().count)
        assertEquals(1,night.seven.sum())
        assertEquals(3,night.thirty.sum())
        assertEquals(1,night.daysWithEntries)
        assertEquals(1,night.hours[3])
    }

    @Test fun zerosAreExplicitAndActivationNeverTurnsUnknownIntoZero() {
        val config = settings.copy(urineEnabled = tuesday.toEpochDay())
        val zero = ZeroDay(tuesday.toEpochDay(),Kind.URINE)
        val data = DiaryData(listOf(row(8,0,1),row(9,0,1)),listOf(zero),config)
        val r = Overview(data,span).urine
        assertEquals("未启用",r.label(tuesday.minusDays(1)))
        assertEquals("0 次",r.label(tuesday))
        assertEquals("未记录",r.label(today.plusDays(1)))
        assertEquals("1",r.mean)
        assertEquals(2,r.observed)
        assertFalse(r.daily.containsKey(tuesday.minusDays(1)))
        assertEquals("未记录",data.countLabel(tuesday,Kind.STOOL))
        assertEquals("2",data.countLabel(today,Kind.URINE))
        assertEquals("0",data.countLabel(tuesday,Kind.URINE))
        assertEquals("—",Overview(data,span).stool.mean)
        val backfilled = Overview(data.copy(rows = data.rows + row(21,0,-1)),span)
        assertTrue(backfilled.urine.eligible(tuesday.minusDays(1)))
        assertEquals(3,backfilled.urine.observed)
        assertNull(Nights(data,span,today).count(tuesday))
        val bothZero = data.copy(rows = emptyList(),zero = data.zero + zero.copy(day=today.toEpochDay()))
        assertEquals(0,Nights(bothZero,span,today).count(tuesday))
        assertEquals("0",Overview(bothZero,span).urine.mean)
    }

    @Test fun heatDividesByWeekdayOccurrencesNotOnlyRecordedDays() {
        val range = Span(tuesday.minusWeeks(2),today)
        val r = Report(listOf(row(8),row(8,15),row(8,0,-7),row(8,0,1)),range,Kind.URINE)
        val heat = HeatGrid(r)
        assertEquals(3,heat.days[1])
        assertEquals(3,heat.days[2])
        assertEquals(2,heat.days[0])
        assertEquals(1.0,heat.rate(1,8)!!,0.0)
        assertEquals(1.0/3,heat.rate(2,8)!!,0.0001)
        assertEquals(0.0,heat.rate(2,9)!!,0.0)
        val recent = HeatGrid(Report(r.rows,range,Kind.URINE,enabled = tuesday))
        assertEquals(2,recent.days[1])
        assertEquals(1,recent.days[2])
        assertNull(recent.rate(0,8))
    }

    @Test fun summaryAndMonthlyComparisonUseOnlyTheirKind() {
        val r = stats(row(7,15),row(7,40),row(8,9,1),row(15,5,1),Entry.at(time(7)))
        assertEquals(listOf(7),r.urine.bestHours)
        assertEquals(listOf(7),r.urine.bestWindows)
        assertEquals(listOf(2,2),monthTrend(r.urine).map { it.count })
        assertEquals(listOf(1,0),monthTrend(r.stool).map { it.count })
        assertFalse(monthTrend(r.stool).last().observed)
        assertTrue(r.combinedSummary("所选日期内").joinToString().contains("75%"))
        assertFalse(r.stool.summary("本周",true).joinToString().contains("最集中"))
        assertNull(r.routine.comparison())
        val data = DiaryData(listOf(row(8),row(8,0,-1),row(9,20,-2),row(9,20,-3)),emptyList(),settings)
        assertTrue(Overview(data,Span(tuesday.minusDays(4),today)).routine.comparison()!!.contains("晚了1小时20分钟"))
    }

    @Test fun csvIncludesTypeAndStablePairIdentity() {
        val rows = Action.BOTH.at(time(8))
        val csv = StringWriter().also { writeCsv(it,rows) }.toString()
        assertTrue(csv.contains("记录类型,关联编号,唯一编号"))
        rows.forEach { assertTrue(csv.contains("${it.kind.label},${it.pairId},${it.uid}")) }
        val file = Snapshot(rows,emptyList(),settings)
        assertTrue(file.additions(rows).isEmpty())
        assertNull(file.additions(listOf(rows.first())).single().pairId)
        assertEquals(1,file.additions(listOf(rows.first().copy(uid="different"))).size)
    }
}
