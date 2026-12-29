package cn.shibaba.diary

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class HabitsTest {
    private val day = LocalDate.of(2024,12,31)
    private val today = day.plusDays(1)
    private val config = Options(day.minusMonths(2).toEpochDay(),showerEnabled = day.toEpochDay())
    private val span = Span(day.minusDays(14),today)
    private val whenMade = day.atTime(22,15).atZone(ZoneId.of("Asia/Shanghai"))
    private fun bath(date: LocalDate = day,h: Int = 22,m: Int = 0) =
        Entry.at(date.atTime(h,m).atZone(whenMade.zone),kind = Kind.SHOWER)
    private fun data(vararg rows: Entry) = DiaryData(rows.toList(),emptyList(),config)
    private fun zeros(vararg dates: LocalDate) = dates.map { ZeroDay(it.toEpochDay(),Kind.SHOWER) }

    @Test fun showerHistoryCountsVisitsAndUniqueDaysSeparately() {
        val rows = Action.BOTH.at(whenMade) + bath(h=6) + bath(h=7) + bath(today,19)
        val r = Overview(DiaryData(rows,emptyList(),config),span)
        assertEquals(1,r.stool.total)
        assertEquals(1,r.urine.total)
        assertEquals(3,r.shower.total)
        assertEquals(2,r.shower.activeDays)
        assertEquals(2,r.shower.observed)
        assertEquals(2,r.shower.daily[day])
        assertEquals(1,r.shower.daily[today])
        assertEquals("1.5",r.shower.mean)
        assertEquals(3.0,r.shower.weekMean!!,0.0)
        assertEquals(0,r.shower.hours[22])
        assertEquals(1,visits(rows).count { it.paired })
        assertEquals(4,visits(rows).size)
        assertEquals(0,r.nights.daysWithEntries)
        assertEquals(3,r.shower.hours.sum())
        assertEquals(0,r.daytime.size)
    }

    @Test fun allShowerGapEdgesAreHalfOpenAtTheMillisecond() {
        val hours = listOf(12,24,36,48,72,120)
        hours.forEachIndexed { i,h ->
            val edge = h*3_600_000L
            assertEquals(i,showerGapBucket(edge-1))
            assertEquals(i+1,showerGapBucket(edge))
            assertEquals(i+1,showerGapBucket(edge+1))
        }
        val events = (listOf(0) + hours).runningFold(0L) { n,h -> n+h }.map {
            Entry.at(whenMade.plusHours(it),kind = Kind.SHOWER)
        }
        val gaps = Intervals(events.reversed())
        assertEquals(List(7){1},gaps.showerDistribution)
        assertEquals(0L,gaps.shortest)
        assertEquals(120*3_600_000L,gaps.longest)
        assertEquals(36*3_600_000L,gaps.median)
        assertEquals(7,gaps.size)
        assertEquals(6,showerGapBucket(Long.MAX_VALUE))
        assertEquals("3天8小时2分钟",elapsedText((80*60+2)*60_000L))
    }

    @Test fun utcDifferencesAreUsedForShowerGapsDuringDst() {
        val ny = ZoneId.of("America/New_York")
        val start = ZonedDateTime.of(2024,3,9,19,0,0,0,ny)
        val r = Report(listOf(start,start.plusDays(1)).map { Entry.at(it,kind=Kind.SHOWER) },
            Span(start.toLocalDate(),start.toLocalDate().plusDays(1)),Kind.SHOWER)
        assertEquals(23*3_600_000L,r.intervals.median)
        assertEquals(1,r.intervals.showerDistribution[1])
        assertEquals(2,r.hours[19])
    }

    @Test fun streaksCrossCalendarBoundariesResetOnBlankOrZeroAndDeduplicateEachDay() {
        val rows = listOf(-9,-8,-7,-6,-4,-3,-2,0,0,1).map { bath(day.plusDays(it.toLong())) }
        val r = Report(rows,span,Kind.SHOWER,zeros(day.minusDays(1)))
        assertEquals(10,r.total)
        assertEquals(9,r.activeDays)
        assertEquals(10,r.observed)
        assertEquals(Streaks(2,4),r.streaks)
        assertEquals(0,streaks(r.daily,today.plusDays(1)).current)
        assertEquals(4,streaks(r.daily,today.plusDays(1)).longest)
        val leap = LocalDate.of(2024,2,29)
        assertEquals(Streaks(3,3),streaks(mapOf(leap.plusDays(1) to 1,leap.minusDays(1) to 1,leap to 4),leap.plusDays(1)))
        assertEquals(Streaks(0,0),streaks(emptyMap(),day))
    }

    @Test fun unknownDatesAreNotZerosAndExplicitBackfillIsLocal() {
        val history = data(bath(),bath(h=10)).copy(zero=zeros(today))
        val r = history.report(Kind.SHOWER,span)
        val earlier = day.minusDays(3)
        assertEquals("未启用",history.countLabel(earlier,Kind.SHOWER))
        assertEquals("未启用",r.label(earlier))
        assertEquals("0 次",r.label(today))
        assertEquals("1",r.mean)
        assertEquals(1,r.activeDays)
        assertEquals(2,r.observed)
        assertEquals(1,HeatGrid(r).days[day.dayOfWeek.value-1])
        assertEquals(1,HeatGrid(r).days[today.dayOfWeek.value-1])
        val after = history.copy(rows=history.rows+bath(earlier)).report(Kind.SHOWER,span)
        assertEquals("1 次",after.label(earlier))
        assertEquals("未启用",after.label(earlier.plusDays(1)))
        assertEquals(3,after.observed)
        assertEquals(2,after.weeksObserved)
        assertEquals(1.5,after.weekMean!!,0.0)
        assertEquals("未记录",history.countLabel(today,Kind.URINE))
    }

    @Test fun showerDistributionAndWrappedPeakRespectEveryBoundary() {
        val eachHour = (0..23).map { bath(h=it) }
        val all = Report(eachHour,span,Kind.SHOWER)
        assertEquals(listOf(6,3,3,2,4,4,2),all.parts.values.toList())
        assertEquals(List(24){1},all.hours)
        val r = data(bath(h=23,m=59),bath(today,0),bath(today,0,1),bath(h=18)).report(Kind.SHOWER,span)
        assertEquals(listOf(0),r.bestHours)
        assertEquals(listOf(23),r.bestWindows)
        assertEquals(3,r.windowCount)
        assertTrue(r.summary("本周",true).joinToString().contains("75%"))
        val lines = data(bath(h=20),bath(h=20,m=35),bath(today,21)).report(Kind.SHOWER,span)
        assertTrue(lines.summary("本月",false).joinToString().contains("100% 的洗澡记录在晚上"))
        assertFalse(lines.summary("本月",false,false).joinToString().contains("洗了"))
    }

    @Test fun allFrequenciesPreserveMassAndIndicateMissingAndConfirmedPeriods() {
        val rows = listOf(bath(day.minusWeeks(2)),bath(),bath(today),bath(today,0))
        val r = Report(rows,span,Kind.SHOWER,zeros(day.minusWeeks(1)))
        Frequency.entries.forEach { unit ->
            val series = FrequencySeries(r,unit)
            assertEquals(4,(0 until series.size).sumOf { series[it].total ?: 0 })
            assertEquals(3,(0 until series.size).sumOf { series[it].active })
            assertEquals(4,(0 until series.size).sumOf { series[it].observed })
            assertEquals(span.start,series[0].range.start)
            assertEquals(today,series[series.size-1].range.end)
        }
        val daySeries = FrequencySeries(r,Frequency.DAY)
        assertNull(daySeries[1].total)
        assertEquals(0,daySeries[7].total)
        assertEquals(1.0,daySeries.mean!!,0.0)
        val weeks = FrequencySeries(r,Frequency.WEEK)
        assertEquals(3,weeks.size)
        assertEquals(3,weeks[2].total)
        assertEquals(4.0/3,weeks.mean!!,.0001)
        val years = FrequencySeries(r,Frequency.YEAR)
        assertEquals(2,years[0].total)
        assertEquals(2,years[1].total)
    }

    @Test fun monthlyStatsExcludeGapsAcrossMidnightAtMonthEnd() {
        val r = data(bath(h=10),bath(h=21),bath(today,3)).report(Kind.SHOWER,Span(day.minusMonths(2),today))
        val months = monthlyStats(r)
        assertEquals(4,months.size)
        assertNull(months.first().total)
        assertEquals(2,months[2].total)
        assertEquals(1,months[2].activeDays)
        assertEquals(11*3_600_000L,months[2].gap)
        assertEquals(2.0,months[2].weekly!!,0.0)
        assertNull(months.last().gap)
        assertEquals(1,months.last().total)
        assertEquals(1.0,months.last().weekly!!,0.0)
        assertEquals(1,rangeFor(Period.YEAR,today,null,span).days)
        assertEquals(366,rangeFor(Period.YEAR,day,null,span).days)
        assertEquals(Span(day.withDayOfMonth(1),day),rangeFor(Period.LAST_MONTH,today,null,span))
    }

    @Test fun reportsCompareNaturalPeriodsIncludingLeapMonthAndRespectMissingData() {
        val history = data(bath(day.minusWeeks(1)),bath(),bath(today,10),bath(today,19))
        val w = LifeReport(history,Cycle.WEEK,today,today)
        assertTrue(w.partial)
        assertEquals(day.minusDays(1),w.span.start)
        assertEquals(7,w.previous.days)
        assertEquals(2,w.difference(w.items.last()))
        assertNull(w.difference(w.items.first()))
        assertTrue(w.summary.contains("2 天"))
        assertTrue(w.summary.contains("1 天不止一次"))
        val m = LifeReport(history,Cycle.MONTH,today,today)
        assertEquals(1,m.span.days)
        assertEquals(31,m.previous.days)
        assertEquals(0,m.difference(m.items.last()))
        assertEquals("需 3 条记录",m.insights.first { it.title.contains("最常") }.text)
        val legacy = LifeReport(history,Cycle.MONTH,LocalDate.of(2024,3,8),today)
        assertEquals(29,legacy.previous.days)
        assertFalse(legacy.partial)
        assertFalse(legacy.recorded)
        assertTrue(legacy.insights.isEmpty())
        val noPrior = LifeReport(data(bath()),Cycle.WEEK,today,today)
        assertNull(noPrior.difference(noPrior.items.last()))
        assertTrue(noPrior.comparison(noPrior.items.last()).contains("无数据"))
        val zero = LifeReport(data(bath()).copy(zero=zeros(day.minusWeeks(1))),Cycle.WEEK,day,today)
        assertEquals(1,zero.difference(zero.items.last()))
    }

    @Test fun hiddenKindsDoNotLeakAndCardOrderCannotChangeEventIdentity() {
        val both = Action.BOTH.at(whenMade)
        val changed = config.move(Kind.SHOWER,-1).move(Kind.SHOWER,-1).toggle(Kind.STOOL,false)
        val original = DiaryData(both + bath(),zeros(day.minusDays(1)),changed)
        val visible = original.forDisplay()
        assertEquals(listOf(Kind.SHOWER,Kind.URINE),visible.options.homeOrder)
        assertFalse(Action.BOTH in changed.actions)
        assertEquals(2,visible.rows.size)
        assertFalse(visits(visible.rows).any { it.paired })
        assertTrue(visits(original.rows).any { it.paired })
        val report = LifeReport(visible,Cycle.WEEK,today,today)
        assertEquals(2,report.items.size)
        assertFalse(report.insights.any { it.kind == Kind.STOOL })
        val none = Kind.entries.fold(changed) { options,kind -> options.toggle(kind,false) }
        assertTrue(original.copy(options=none).forDisplay().rows.isEmpty())
        assertEquals(3,original.copy(options=changed.toggle(Kind.STOOL,true)).forDisplay().rows.size)
        val backup = Snapshot(original.rows,original.zero,changed)
        assertEquals(3,backup.csvRows(null).size)
        assertNull(backup.csvRows(Kind.URINE).single().pairId)
        assertEquals(both[1].uid,backup.csvRows(Kind.URINE).single().uid)
    }

    @Test fun monthSummaryOnlyComparesAgainstKnownPriorMonth() {
        val january = Span(today,today)
        fun summary(d: DiaryData) = d.report(Kind.SHOWER,january).summary("本月",false,month=true).first()
        val current = data(bath(today,7),bath(today,14))
        assertFalse(summary(current).contains("比前一月"))
        assertTrue(summary(current.copy(zero = zeros(day))).contains("比前一月多2次"))
        val previous = current.copy(rows = current.rows + bath() + bath(day.minusDays(1)) + bath(day.minusDays(2)))
        assertTrue(summary(previous).contains("比前一月少1次"))
        assertTrue(summary(previous.copy(rows=previous.rows + bath(today,20))).contains("一样多"))
    }

    @Test fun pickingHistoricalPeriodsClampsOnlyCurrentPeriodAndKeepsAFullPreviousCycle() {
        val range = Cycle.WEEK.range(day,today)
        assertEquals(Span(day.minusDays(1),today),range)
        val week = LifeReport(data(bath(day.minusWeeks(1))),Cycle.WEEK,day.minusWeeks(1),today)
        assertEquals(7,week.span.days)
        assertFalse(week.partial)
        assertEquals(DayOfWeek.MONDAY,week.span.start.dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY,week.span.end.dayOfWeek)
        assertEquals(week.span.start.minusDays(1),week.previous.end)
        assertEquals(7,week.previous.days)
        assertEquals(Span(today,today),Cycle.MONTH.range(today.plusYears(5),today))
        assertEquals("未启用",week.total(week.items.last().let { week.prior.getValue(it.kind) }))
    }
}
