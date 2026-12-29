package cn.shibaba.diary

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.time.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RitualDeviceTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext
    private val time = ZonedDateTime.of(2024,12,31,23,57,10,321_000_000, ZoneOffset.ofHours(8))

    private fun createLegacy(version: Int, name: String,rows: List<Entry>,zero: ZeroDay) {
        val raw = runner.context.assets.open("cn.shibaba.diary.DiaryDb/$version.json").bufferedReader().use { it.readText() }
        val schema = JSONObject(raw).getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        context.openOrCreateDatabase(name,0,null).use { db ->
            repeat(entities.length()) { i ->
                val table = entities.getJSONObject(i)
                fun sql(v: JSONObject) = v.getString("createSql").replace("\${TABLE_NAME}",table.getString("tableName"))
                db.execSQL(sql(table))
                val indices = table.optJSONArray("indices")
                if (indices != null) repeat(indices.length()) { db.execSQL(sql(indices.getJSONObject(it))) }
            }
            val setup = schema.getJSONArray("setupQueries")
            repeat(setup.length()) { db.execSQL(setup.getString(it)) }
            rows.forEach {
                db.execSQL("INSERT INTO entries(id,millis,offsetSeconds,kind,pairId,uid) VALUES(?,?,?,?,?,?)",
                    arrayOf(it.id,it.millis,it.offsetSeconds,it.kind.name,it.pairId,it.uid))
            }
            db.execSQL("INSERT INTO settings(urineEnabled,nightStart,nightEnd,privacy,id) VALUES(19000,1350,360,1,1)")
            if (version == 3) db.execSQL("""UPDATE settings SET showerEnabled=19750, hidden='SHOWER',
                cardOrder='URINE,SHOWER,STOOL', vibration=0, animations=0, playful=0, appearance='DARK'""")
            db.execSQL("INSERT INTO confirmed_zero(day,kind) VALUES(?,?)",arrayOf(zero.day,zero.kind.name))
            db.version = version
        }
    }

    private suspend fun trial(block: suspend (DiaryDb,DiaryStore) -> Unit) {
        val name = "isolated-${UUID.randomUUID()}.db"
        val db = openDiary(context,name)
        try { block(db,DiaryStore(context,db) {}) }
        finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun realRoomV2SchemaMigratesInPlaceAndPersistsAcrossReopen() = runBlocking {
        val name = "legacy-${UUID.randomUUID()}.db"
        val source = (Action.BOTH.at(time) + Action.STOOL.at(time) +
            Action.URINE.at(time.plusMinutes(5)) + Action.URINE.at(time.withZoneSameInstant(ZoneOffset.ofHours(-3))))
            .mapIndexed { i,row -> row.copy(id=10L+i*3L) }
        val zero = ZeroDay(time.minusDays(2).toLocalDate().toEpochDay(),Kind.URINE)
        createLegacy(2,name,source,zero)
        val before = LocalDate.now()
        var db = openDiary(context,name)
        try {
            val store = DiaryStore(context,db) {}
            val migrated = store.snapshot()
            assertEquals(4,db.openHelper.readableDatabase.version)
            assertEquals(source,migrated.entries.sortedBy { it.id })
            assertEquals(listOf(zero),migrated.zero)
            val opts = migrated.settings!!
            assertEquals(19000L,opts.urineEnabled)
            assertTrue(opts.privacy && opts.animations && opts.vibration && opts.playful)
            assertEquals(NightWindow(1350,360),opts.night)
            assertEquals(Kind.entries,opts.homeOrder)
            assertTrue(opts.activation(Kind.SHOWER)!! in before..LocalDate.now())
            assertEquals(1,visits(migrated.entries).count { it.paired })
            val bath = store.quick(time,Action.SHOWER).single()
            assertTrue(bath.id > source.maxOf { it.id })
            assertNull(bath.pairId)
            db.close()
            db = openDiary(context,name)
            assertEquals(source + bath,db.entries().all().sortedBy { it.id })
            assertEquals(opts,db.entries().options())
            assertEquals(listOf(zero),db.entries().zeros())
            assertEquals("ok",db.openHelper.readableDatabase.query("PRAGMA integrity_check").use {
                it.moveToFirst()
                it.getString(0)
            })
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun v3UpgradePreservesAllDiaryDataAndStartsWithEmptyLedger() = runBlocking {
        val name = "ritual-v3-${UUID.randomUUID()}.db"
        val source = (Action.BOTH.at(time) + Action.SHOWER.at(time.plusHours(3)))
            .mapIndexed { index, row -> row.copy(id = 7L + index * 2) }
        val zero = ZeroDay(time.minusDays(1).toLocalDate().toEpochDay(), Kind.URINE)
        createLegacy(3, name, source, zero)
        val db = openDiary(context, name)
        try {
            val store = DiaryStore(context, db) {}
            val expected = Options(19000, 1350, 360, true, showerEnabled = 19750, hidden = "SHOWER",
                cardOrder = "URINE,SHOWER,STOOL", vibration = false, animations = false, playful = false,
                appearance = Appearance.DARK)
            assertEquals(Snapshot(source.reversed(), listOf(zero), expected), store.snapshot())
            assertEquals(4, db.openHelper.readableDatabase.version)
            assertEquals(WearableStats(), store.wearableStats(time.toLocalDate()).first())
            val millis = time.toInstant().toEpochMilli()
            val event = WearableEvent("band_${millis}_a8f2", Kind.URINE, millis, time.offset.totalSeconds)
            assertTrue(store.receiveWearable(event, millis).inserted)
            assertTrue(db.entries().findByUid(event.eventId)!!.id > source.last().id)
            assertEquals(source, db.entries().all().filterNot { it.uid == event.eventId }.sortedBy { it.id })
            assertEquals(listOf(zero), db.entries().zeros())
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun concurrentShowerUndoZeroAndEditNeverMutatePair() = runBlocking {
        trial { db,store ->
            val pair = store.quick(time,Action.BOTH)
            store.zero(time.toLocalDate(),Kind.SHOWER,true)
            val rows = coroutineScope {
                (1..12).map { async(Dispatchers.Default) { store.quick(time,Action.SHOWER) } }.awaitAll().flatten()
            }
            assertEquals(1,rows.size)
            assertTrue(db.entries().zeros().isEmpty())
            assertTrue(store.quick(time.plusSeconds(4),Action.SHOWER).isEmpty())
            store.remove(rows)
            assertEquals(pair.toSet(),db.entries().all().toSet())
            val fresh = store.quick(time,Action.SHOWER)
            val second = store.quick(time.plusSeconds(5),Action.SHOWER)
            assertEquals(1,second.size)
            assertEquals(2,store.data.first().count(time.toLocalDate(),Kind.SHOWER))
            store.edit(fresh,time.plusMinutes(10))
            assertEquals(1,store.data.first().count(time.toLocalDate().plusDays(1),Kind.SHOWER))
            assertTrue(runCatching { store.remove(fresh) }.isFailure)
            store.remove(second)
            assertTrue(db.entries().all().containsAll(pair))
            assertEquals(1,visits(db.entries().all()).count { it.paired })
        }
    }

    @Test fun hiddenSwitchPreventsStaleWidgetInsertAndBackupKeepsHiddenData() = runBlocking {
        trial { db,store ->
            val saved = store.quick(time,Action.SHOWER).single()
            store.update { it.toggle(Kind.SHOWER,false).move(Kind.SHOWER,-1) }
            store.update { it.copy(appearance=Appearance.DARK,vibration=false,animations=false,playful=false) }
            assertTrue(store.quick(time.plusDays(1),Action.SHOWER).isEmpty())
            assertTrue(store.data.first().forDisplay().rows.isEmpty())
            assertTrue(WidgetStyle.SHOWER.shown(store.preferences()).isEmpty())
            assertEquals(saved,store.snapshot().entries.single())
            store.update { it.toggle(Kind.SHOWER,true) }
            assertEquals(saved,store.data.first().forDisplay().rows.single())
            assertEquals(Kind.SHOWER,db.entries().options().homeOrder[1])
            assertFalse(store.preferences().vibration)
            assertEquals(Appearance.DARK,store.preferences().appearance)
        }
    }

    @Test fun backupsRoundTripNewSettingsAndContinueToReadOldJsonAndSingleTypeCsv() = runBlocking {
        trial { _,store ->
            val oldDay = time.toLocalDate().minusDays(5).toEpochDay()
            val opts = Options(oldDay,1290,380,true,showerEnabled = oldDay+2,
                vibration=false,playful=false,animations=false,appearance=Appearance.DARK)
                .toggle(Kind.URINE,false).move(Kind.SHOWER,-1)
            store.add(time,Action.BOTH)
            store.add(time.plusHours(1),Action.SHOWER)
            store.zero(time.minusDays(1).toLocalDate(),Kind.SHOWER,true)
            store.change(opts)
            val backup = store.snapshot()
            val parsed = Snapshot.read(backup.encode().byteInputStream())
            assertEquals(opts,parsed.settings)
            assertEquals(backup.zero,parsed.zero)
            trial { _,dest ->
                assertEquals(3,dest.restore(parsed))
                assertEquals(0,dest.restore(parsed))
                assertEquals(opts,dest.preferences())
                assertEquals(2,dest.data.first().forDisplay().rows.size)
                assertEquals(parsed.entries,dest.snapshot().entries.map { it.copy(id=0) })
            }
            Kind.entries.forEach { k ->
                val csv = StringWriter().also { writeCsv(it,backup.csvRows(k)) }.toString()
                val imported = Snapshot.read(csv.byteInputStream())
                assertEquals(k,imported.entries.single().kind)
                assertNull(imported.entries.single().pairId)
                assertEquals(0,store.restore(imported))
            }
            val json = JSONObject(backup.copy(entries=backup.entries.filterNot { it.kind == Kind.SHOWER },zero=emptyList()).encode())
            json.put("format","shibaba/1").put("nightStart",1275).put("privacy",false)
            listOf("cardOrder","hidden","vibration","playful","appearance","animations","showerEnabled").forEach { json.remove(it) }
            val legacy = Snapshot.read(json.toString().byteInputStream())
            assertTrue(legacy.legacySettings)
            assertEquals(0,store.restore(legacy))
            assertEquals(opts.copy(nightStart=1275),store.preferences())
            val broken = listOf(
                JSONObject(backup.encode()).put("appearance","BROKEN"),
                JSONObject(backup.encode()).put("cardOrder","STOOL,STOOL,URINE"),
                JSONObject(backup.encode()).put("hidden","OTHER"),
                JSONObject(backup.encode()).put("animations",0),
                JSONObject(backup.encode()).put("showerEnabled",3.14),
                JSONObject(backup.encode()).apply {
                    val rows = getJSONArray("entries")
                    for (i in 0 until rows.length()) if (rows.getJSONObject(i).getString("kind") == "URINE")
                        rows.getJSONObject(i).put("kind","SHOWER")
                }
            )
            broken.forEach { assertTrue(runCatching { Snapshot.read(it.toString().byteInputStream()) }.isFailure) }
            assertEquals(backup.entries,store.snapshot().entries)
        }
    }

    @Test fun pngReportsDecodeWithAllKindsOrOneAndWithZeroOnly() = runBlocking {
        trial { _,store ->
            store.add(time,Action.BOTH)
            store.add(time,Action.SHOWER)
            store.zero(time.minusWeeks(1).toLocalDate(),Kind.SHOWER,true)
            val data = store.data.first()
            val justShower = data.copy(options = data.options.toggle(Kind.URINE,false).toggle(Kind.STOOL,false)).forDisplay()
            val last = time.toLocalDate()
            for (report in listOf(LifeReport(data,Cycle.WEEK,last,last),LifeReport(justShower,Cycle.MONTH,last,last),
                LifeReport(justShower,Cycle.WEEK,last.minusWeeks(1),last))) {
                val out = ByteArrayOutputStream()
                drawReport(context,report,out)
                val bytes = out.toByteArray()
                val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
                assertEquals(1080,bitmap.width)
                assertTrue(bitmap.height > 1600)
                bitmap.recycle()
            }
        }
    }
}
