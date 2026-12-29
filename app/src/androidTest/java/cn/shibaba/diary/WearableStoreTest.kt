package cn.shibaba.diary

import androidx.test.platform.app.InstrumentationRegistry
import java.io.StringWriter
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

/** Simulated deliveries against Android's actual SQLite and the app's production Room schema. */
class WearableStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val time = ZonedDateTime.of(2025, 12, 31, 23, 59, 12, 345_000_000, ZoneOffset.ofHoursMinutes(5, 45))
    private val day = time.toLocalDate()
    private val stamp = time.toInstant().toEpochMilli()
    private fun event(kind: Kind = Kind.URINE, offset: Long = 0) =
        WearableEvent("band_${stamp + offset}_a8f${kind.ordinal}", kind, stamp + offset, time.offset.totalSeconds)

    private suspend fun trial(block: suspend (DiaryDb, DiaryStore) -> Unit) {
        val name = "band-${UUID.randomUUID()}.db"
        val db = openDiary(context, name)
        try { block(db, DiaryStore(context, db) {}) }
        finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun threeKindsRefreshDiaryTimelineStatisticsAndWidgetAfterCommit() = runBlocking {
        trial { db, initial ->
            Kind.entries.forEach { initial.zero(day, it, true) }
            val seen = mutableListOf<Int>()
            val store = DiaryStore(context, db) { dao ->
                assertFalse(db.inTransaction())
                seen += dao.all().size
            }
            val updated = async { withTimeout(5000) { store.data.first { it.rows.size == 3 && it.zero.isEmpty() } } }
            for (kind in listOf(Kind.URINE, Kind.STOOL, Kind.SHOWER)) {
                val reply = store.receiveWearable(event(kind), stamp + 500)
                assertEquals(WearableReceipt(true, 1, inserted = true), reply)
            }
            assertEquals(listOf(1, 2, 3), seen)
            val data = updated.await().forDisplay()
            assertEquals(3, visits(data.byDate.getValue(day)).size)
            for (kind in Kind.entries) {
                assertEquals(1, data.count(day, kind))
                assertEquals(1, Report(data.rows, Span(day, day), kind, data.zero).total)
                val row = data.rows.single { it.kind == kind }
                assertEquals(event(kind).eventId, row.uid)
                assertEquals(stamp, row.millis)
                assertEquals(time.offset.totalSeconds, row.offsetSeconds)
            }
            assertEquals(WearableStats(stamp + 500, 3), store.wearableStats(day, time.zone).first())
        }
    }

    @Test fun tenConcurrentCopiesReopenEditDeleteAndReplayRemainIdempotent() = runBlocking {
        val name = "replay-${UUID.randomUUID()}.db"
        val msg = event()
        var db = openDiary(context, name)
        try {
            var refreshes = 0
            val first = DiaryStore(context, db) { refreshes++ }
            val replies = (1..10).map {
                async(Dispatchers.Default) { first.receiveWearable(msg, stamp) }
            }.awaitAll()
            assertEquals(1, replies.count { it.inserted })
            assertTrue(replies.all { it.success && it.todayCount == 1 })
            assertEquals(1, refreshes)
            assertEquals(1, db.entries().all().size)
            db.close()
            db = openDiary(context, name)
            val second = DiaryStore(context, db) {}
            assertEquals(WearableReceipt(true, 1), second.receiveWearable(msg, stamp + 1000))
            val altered = msg.copy(kind = Kind.STOOL)
            assertEquals(WearableReceipt(false, error = "CONFLICT"), second.receiveWearable(altered, stamp))
            second.edit(db.entries().all(), time.minusDays(1))
            assertEquals(WearableReceipt(true), second.receiveWearable(msg, stamp + 2000))
            assertEquals(day.minusDays(1), db.entries().all().single().day)
            second.remove(db.entries().all())
            db.close()
            db = openDiary(context, name)
            val third = DiaryStore(context, db) {}
            assertEquals(WearableReceipt(true, deleted = true), third.receiveWearable(msg, stamp + 3000))
            assertTrue(db.entries().all().isEmpty())
            assertEquals(WearableStats(stamp, 1), third.wearableStats(day, time.zone).first())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun midnightCatchUpKeepsEventDayAndSeparatesSyncDay() = runBlocking {
        trial { _, store ->
            val after = time.plusMinutes(6).toInstant().toEpochMilli()
            store.zero(day, Kind.URINE, true)
            store.zero(day.plusDays(1), Kind.URINE, true)
            val reply = store.receiveWearable(event(), after)
            assertEquals(WearableReceipt(true, inserted = true), reply)
            val data = store.data.first()
            assertEquals("23:59", data.rows.single().clock)
            assertEquals(1, data.count(day, Kind.URINE))
            assertFalse(data.confirmed(day, Kind.URINE))
            assertTrue(data.confirmed(day.plusDays(1), Kind.URINE))
            assertEquals(WearableStats(after, 0), store.wearableStats(day, time.zone).first())
            assertEquals(WearableStats(after, 1), store.wearableStats(day.plusDays(1), time.zone).first())
        }
    }

    @Test fun hiddenEventsCanBeRetriedAndNearbyDistinctIdsRemainIndependent() = runBlocking {
        trial { db, store ->
            store.update { it.toggle(Kind.URINE, false) }
            assertEquals(WearableReceipt(false, error = "HIDDEN"), store.receiveWearable(event(), stamp))
            assertTrue(db.entries().all().isEmpty())
            assertEquals(WearableStats(), store.wearableStats(day, time.zone).first())
            store.update { it.toggle(Kind.URINE, true) }
            store.add(time, Action.URINE)
            assertEquals(2, store.receiveWearable(event(), stamp).todayCount)
            assertEquals(3, store.receiveWearable(event(offset = 500), stamp + 500).todayCount)
            store.update { it.toggle(Kind.URINE, false) }
            assertEquals(WearableReceipt(true), store.receiveWearable(event(), stamp + 1000))
            assertTrue(store.data.first().forDisplay().rows.isEmpty())
            assertEquals(3, store.snapshot().entries.size)
        }
    }

    @Test fun failedLedgerInsertRollsBackEntryAndZeroCorrection() = runBlocking {
        trial { db, store ->
            store.zero(day, Kind.URINE, true)
            val sql = db.openHelper.writableDatabase
            sql.execSQL("""CREATE TRIGGER fail_ledger BEFORE INSERT ON wearable_ledger
                BEGIN SELECT RAISE(ABORT, 'simulated storage failure'); END""")
            assertTrue(runCatching { store.receiveWearable(event(), stamp) }.isFailure)
            assertTrue(db.entries().all().isEmpty())
            assertTrue(store.data.first().confirmed(day, Kind.URINE))
            assertEquals(WearableStats(), store.wearableStats(day, time.zone).first())
            sql.execSQL("DROP TRIGGER fail_ledger")
            assertTrue(store.receiveWearable(event(), stamp).inserted)
        }
    }

    @Test fun importedBandUidsAreRecognizedEvenWhenDeletedBeforeFirstReplay() = runBlocking {
        trial { _, source ->
            source.receiveWearable(event(), stamp)
            val snapshot = source.snapshot()
            val json = snapshot.encode()
            val csv = StringWriter().also { writeCsv(it, snapshot.entries) }.toString()
            for (file in listOf(json, csv)) trial { db, dest ->
                assertEquals(1, dest.restore(Snapshot.read(file.byteInputStream())))
                if (file == json) assertEquals(WearableReceipt(true, 1), dest.receiveWearable(event(), stamp))
                dest.remove(db.entries().all())
                assertEquals(WearableReceipt(true, deleted = true), dest.receiveWearable(event(), stamp))
                assertEquals(WearableStats(), dest.wearableStats(day, time.zone).first())
                assertTrue(db.entries().all().isEmpty())
            }
        }
    }
}
