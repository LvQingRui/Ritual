package cn.shibaba.diary

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DiaryStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val midnight = ZonedDateTime.of(2025,1,1,0,0,0,0,ZoneId.of("Asia/Shanghai"))
    private fun memoryDb() = Room.inMemoryDatabaseBuilder(context, DiaryDb::class.java).build()

    @Test fun concurrentQuickEntriesAllowOnlyOneAndUndoRemovesIt() = runBlocking {
        val db = memoryDb()
        try {
            val seen = mutableListOf<Int>()
            val store = DiaryStore(context, db) { seen += it.all().size }
            val saved = (1..12).map {
                async(Dispatchers.Default) { store.quick(midnight,Action.STOOL) }
            }.awaitAll().flatten()
            assertEquals(1, saved.size)
            assertTrue(store.quick(midnight.plusNanos(4_999_000_000),Action.STOOL).isEmpty())
            assertEquals(1,store.quick(midnight.plusSeconds(5),Action.STOOL).size)
            assertEquals(2, seen.last())
            store.remove(saved)
            assertEquals(1, seen.last())
            assertEquals(midnight.plusSeconds(5).toInstant().toEpochMilli(), db.entries().all().single().millis)
        } finally { db.close() }
    }

    @Test fun originalLocalDateCountsAcrossOffsetsAndYearEnd() = runBlocking {
        val db = memoryDb()
        try {
            val dao = db.entries()
            val start = midnight.toLocalDate().toEpochDay() * 86_400_000L
            listOf(midnight.minusNanos(1_000_000), midnight, midnight.plusDays(1).minusSeconds(1),
                midnight.plusDays(1), midnight.withZoneSameInstant(ZoneOffset.UTC),
                midnight.withZoneSameInstant(ZoneOffset.ofHours(9))).forEach { dao.insert(Entry.at(it)) }
            assertEquals(3,dao.countLocal(start, start + 86_400_000L))
            assertEquals(2,dao.countLocal(start - 86_400_000L, start))
        } finally { db.close() }
    }

    @Test fun editSurvivesCloseAndStaleUndoCannotEraseIt() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, DiaryDb::class.java, name).build()
        var db = open()
        try {
            val store = DiaryStore(context, db) {}
            val original = store.quick(midnight,Action.STOOL).single()
            val edited = Entry.at(midnight.minusHours(3), original.id).copy(uid = original.uid)
            store.edit(listOf(original),midnight.minusHours(3))
            assertEquals(0, db.entries().deleteExact(original.id,original.millis))
            db.close()
            db = open()
            assertEquals(edited, db.entries().all().single())
            DiaryStore(context,db) {}.remove(listOf(edited))
            assertTrue(db.entries().all().isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
