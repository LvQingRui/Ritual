package cn.shibaba.diary

import androidx.test.platform.app.InstrumentationRegistry
import java.io.StringWriter
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpgradeTest {
    private val test get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = test.targetContext
    private val whenMade = ZonedDateTime.of(2024,12,31,23,30,15,123_000_000,ZoneOffset.ofHours(8))

    // Recreate the shipped v1 file from Room's checked-in schema, including the identity hash.
    private fun createV1(name: String, rows: List<Entry>) {
        val json = test.context.assets.open("cn.shibaba.diary.DiaryDb/1.json").bufferedReader().use { it.readText() }
        val schema = JSONObject(json).getJSONObject("database")
        val table = schema.getJSONArray("entities").getJSONObject(0)
        context.openOrCreateDatabase(name,0,null).use { old ->
            fun sql(value: JSONObject) = value.getString("createSql").replace("\${TABLE_NAME}",table.getString("tableName"))
            old.execSQL(sql(table))
            val indices = table.getJSONArray("indices")
            repeat(indices.length()) { old.execSQL(sql(indices.getJSONObject(it))) }
            val setup = schema.getJSONArray("setupQueries")
            repeat(setup.length()) { old.execSQL(setup.getString(it)) }
            rows.forEach { row ->
                old.execSQL("INSERT INTO entries(id,millis,offsetSeconds) VALUES(?,?,?)",arrayOf(row.id,row.millis,row.offsetSeconds))
            }
            old.version = 1
        }
    }

    private suspend fun withDb(block: suspend (DiaryDb,DiaryStore) -> Unit) {
        val name = "trial-${UUID.randomUUID()}.db"
        val db = openDiary(context,name)
        try { block(db,DiaryStore(context,db) {}) }
        finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun migrationPreservesEveryRowAndReopensWithNewData() = runBlocking {
        val name = "upgrade-${UUID.randomUUID()}.db"
        val source = listOf(Entry.at(whenMade,3),Entry.at(whenMade,8),
            Entry.at(whenMade.plusHours(3),15),Entry.at(whenMade.withZoneSameInstant(ZoneOffset.ofHours(-5)),27))
        createV1(name,source)
        var db = openDiary(context,name)
        try {
            val before = LocalDate.now()
            val store = DiaryStore(context,db) {}
            val data = store.data.first()
            assertEquals(4,db.openHelper.readableDatabase.version)
            assertEquals(source.map { Triple(it.id,it.millis,it.offsetSeconds) },
                data.rows.sortedBy { it.id }.map { Triple(it.id,it.millis,it.offsetSeconds) })
            assertTrue(data.rows.all { it.kind == Kind.STOOL && it.pairId == null && it.uid.isNotEmpty() })
            assertEquals(source.size,data.rows.distinctBy { it.uid }.size)
            assertTrue(data.options.enabledDay in before..LocalDate.now())
            assertEquals("未启用",data.countLabel(whenMade.toLocalDate(),Kind.URINE))
            assertEquals(NightWindow(),data.options.night)
            assertTrue(data.zero.isEmpty())
            val wrote = store.quick(whenMade,Action.URINE).single()
            assertTrue(wrote.id > 27)
            db.close()
            db = openDiary(context,name)
            val after = db.entries().all()
            assertEquals(source.size + 1,after.size)
            assertTrue(after.containsAll(data.rows + wrote))
            assertEquals(data.options,db.entries().options())
            val counts = Overview(DiaryData(after,emptyList(),data.options),Span(LocalDate.of(2024,12,31),LocalDate.of(2025,1,1)))
            assertEquals(4,counts.stool.total)
            assertEquals(1,counts.urine.total)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun combinedWritesAreAtomicAndSingleEditDetaches() = runBlocking {
        withDb { db,store ->
            val first = store.quick(whenMade,Action.BOTH)
            assertEquals(2,first.size)
            assertTrue(store.quick(whenMade.plusSeconds(4),Action.URINE).isEmpty())
            assertTrue(store.quick(whenMade.plusSeconds(4),Action.BOTH).isEmpty())
            assertEquals(2,db.entries().all().size)
            store.remove(first)
            assertTrue(db.entries().all().isEmpty())
            val next = store.quick(whenMade,Action.BOTH)
            store.edit(next,whenMade.plusHours(3))
            val updated = db.entries().all()
            assertTrue(visits(updated).single().paired)
            assertTrue(updated.all { it.day.year == 2025 })
            assertTrue(runCatching { store.remove(next) }.isFailure)
            assertEquals(updated,db.entries().all())
            store.edit(updated.filter { it.kind == Kind.URINE },whenMade)
            val separate = db.entries().all()
            assertTrue(separate.all { it.pairId == null })
            assertEquals(2,visits(separate).size)
            val third = store.add(whenMade.minusDays(1),Action.BOTH)
            store.remove(third.filter { it.kind == Kind.STOOL })
            val left = db.entries().find(third.last().id)!!
            assertNull(left.pairId)
            assertEquals(Kind.URINE,left.kind)
            assertEquals(3,db.entries().all().size)
        }
    }

    @Test fun independentQuickTapsAndExplicitZeros() = runBlocking {
        withDb { db,store ->
            val day = whenMade.toLocalDate()
            store.change(Options(day.toEpochDay()))
            store.zero(day,Kind.URINE,true)
            store.zero(day,Kind.STOOL,true)
            val first = store.quick(whenMade,Action.STOOL)
            assertEquals(listOf(ZeroDay(day.toEpochDay(),Kind.URINE)),db.entries().zeros())
            assertTrue(store.quick(whenMade,Action.BOTH).isEmpty())
            val second = store.quick(whenMade,Action.URINE)
            assertEquals(1,first.size)
            assertEquals(1,second.size)
            assertTrue(db.entries().zeros().isEmpty())
            assertTrue(runCatching { store.zero(day,Kind.URINE,true) }.isFailure)
            val start = day.toEpochDay() * 86_400_000L
            listOf(Kind.STOOL,Kind.URINE).forEach { assertEquals(1,db.entries().countKind(it,start,start+86_400_000L)) }
            assertEquals(0,db.entries().countKind(Kind.SHOWER,start,start+86_400_000L))
            assertEquals(2,visits(store.data.first().rows).size)
            store.remove(second)
            assertEquals("未记录",store.data.first().countLabel(day,Kind.URINE))
            assertEquals(first,db.entries().all())
        }
    }

    @Test fun backupJsonAndCsvMergeWithoutReplacingLocalRecords() = runBlocking {
        withDb { _,from ->
            val options = Options(whenMade.minusDays(30).toLocalDate().toEpochDay(),21*60,6*60,true)
            from.change(options)
            from.add(whenMade,Action.BOTH)
            from.add(whenMade.plusMinutes(1),Action.URINE)
            from.zero(whenMade.minusDays(1).toLocalDate(),Kind.URINE,true)
            val snapshot = from.snapshot()
            val imported = Snapshot.read(snapshot.encode().byteInputStream())
            assertEquals(snapshot.entries.map { it.copy(id=0) },imported.entries)
            assertEquals(snapshot.zero,imported.zero)
            assertEquals(options,imported.settings)
            val csv = StringWriter().also { writeCsv(it,snapshot.entries) }.toString()
            val parsedCsv = Snapshot.read(csv.byteInputStream())
            assertEquals(imported.entries.toSet(),parsedCsv.entries.toSet())
            assertNull(parsedCsv.settings)
            withDb { db,to ->
                val original = to.add(whenMade.plusHours(1),Action.STOOL).single()
                assertEquals(3,to.restore(imported))
                assertEquals(0,to.restore(imported))
                assertEquals(0,to.restore(parsedCsv))
                assertEquals(options,db.entries().options())
                assertEquals(4,db.entries().all().size)
                assertEquals(original,db.entries().find(original.id))
                assertEquals(1,visits(db.entries().all()).count { it.paired })
                assertEquals(snapshot.zero,db.entries().zeros())
                val old = "$OLD_HEADER\r\n3,2024-12-31,23:30:15,+08:00,${whenMade.toInstant().toEpochMilli()}\r\n"
                assertEquals(0,to.restore(Snapshot.read(old.byteInputStream())))
                val previous = to.snapshot()
                val bad = listOf(snapshot.encode().dropLast(4),snapshot.encode()+"!",
                    snapshot.encode().replace("\"offset\":28800","\"offset\":28800.4"),
                    snapshot.encode().replace("\"uid\":\"","\"uid\":\"-"),
                    csv.replace("排尿","坏数据"),
                    snapshot.encode().replace("URINE","UNKNOWN"),"$OLD_HEADER\n1,wrong",
                    snapshot.encode().replace("\"nightEnd\":360","\"nightEnd\":1260"))
                bad.forEach { assertTrue(runCatching { Snapshot.read(it.byteInputStream()) }.isFailure) }
                assertEquals(previous,to.snapshot())
            }
        }
    }

    @Test fun rollbackWhenSecondInsertFailsDoesNotLoseEarlierRecords() = runBlocking {
        withDb { db,store ->
            val retained = store.add(whenMade,Action.STOOL)
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER abort_urine BEFORE INSERT ON entries WHEN NEW.kind='URINE' BEGIN SELECT RAISE(ABORT, 'test'); END")
            assertTrue(runCatching { store.add(whenMade.plusMinutes(10),Action.BOTH) }.isFailure)
            assertEquals(retained,db.entries().all())
        }
    }
}
