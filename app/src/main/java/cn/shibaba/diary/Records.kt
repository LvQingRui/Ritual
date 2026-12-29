package cn.shibaba.diary

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import android.content.Context
import java.time.*
import java.util.UUID

enum class Kind(val label: String, val verb: String, val nickname: String) {
    STOOL("排便","拉了！","拉屎"),
    URINE("排尿","尿了！","尿尿"),
    SHOWER("洗澡","洗了！","洗澡");

    val action get() = Action.valueOf(name)
}

enum class Action(val label: String, vararg val kinds: Kind) {
    STOOL("排便", Kind.STOOL), URINE("排尿", Kind.URINE), BOTH("大小便", Kind.STOOL, Kind.URINE),
    SHOWER("洗澡", Kind.SHOWER);

    fun at(time: ZonedDateTime): List<Entry> {
        val pair = if (this == BOTH) UUID.randomUUID().toString() else null
        return kinds.map { Entry.at(time, kind = it, pairId = pair) }
    }
}

enum class Appearance(val title: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

private const val ORDER = "STOOL,URINE,SHOWER"

@Entity(tableName = "settings")
data class Options(
    val urineEnabled: Long,
    val nightStart: Int = 23 * 60,
    val nightEnd: Int = 7 * 60,
    val privacy: Boolean = false,
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(defaultValue = "0") val showerEnabled: Long = LocalDate.now().toEpochDay(),
    @ColumnInfo(defaultValue = "'$ORDER'") val cardOrder: String = ORDER,
    @ColumnInfo(defaultValue = "''") val hidden: String = "",
    @ColumnInfo(defaultValue = "1") val vibration: Boolean = true,
    @ColumnInfo(defaultValue = "1") val animations: Boolean = true,
    @ColumnInfo(defaultValue = "1") val playful: Boolean = true,
    @ColumnInfo(defaultValue = "'SYSTEM'") val appearance: Appearance = Appearance.SYSTEM
) {
    val enabledDay: LocalDate get() = LocalDate.ofEpochDay(urineEnabled)
    val night: NightWindow get() = NightWindow(nightStart, nightEnd)
    fun activation(kind: Kind): LocalDate? = when (kind) {
        Kind.STOOL -> null
        Kind.URINE -> enabledDay
        Kind.SHOWER -> LocalDate.ofEpochDay(showerEnabled)
    }

    val order get() = cardOrder.split(',').map(Kind::valueOf)
    val visible get() = Kind.entries.filter { it.name !in hidden.split(',') }
    val homeOrder get() = order.filter { it in visible }
    val actions get() = visible.map { it.action } + listOfNotNull(Action.BOTH.takeIf { a -> a.kinds.all { it in visible } })
    fun toggle(kind: Kind, show: Boolean): Options {
        val active = if (show) visible + kind else visible - kind
        return copy(hidden = Kind.entries.filterNot { it in active }.joinToString(",") { it.name })
    }
    fun move(kind: Kind, by: Int): Options {
        val list = order.toMutableList()
        val target = list.indexOf(kind) + by
        if (target !in list.indices) return this
        list.remove(kind)
        list.add(target,kind)
        return copy(cardOrder = list.joinToString(",") { it.name })
    }
}

@Entity(tableName = "confirmed_zero", primaryKeys = ["day", "kind"])
data class ZeroDay(val day: Long, val kind: Kind) {
    val date: LocalDate get() = LocalDate.ofEpochDay(day)
}

data class DiaryData(val rows: List<Entry>, val zero: List<ZeroDay>, val options: Options) {
    val kinds = options.visible
    // Only the view is filtered. A file backup and its merge preview always use the full data.
    fun forDisplay() = if (kinds.size == Kind.entries.size) this
        else copy(rows = rows.filter { it.kind in kinds },zero = zero.filter { it.kind in kinds })
    val byDate = rows.groupBy { it.day }
    val zeros = zero.toSet()
    fun confirmed(day: LocalDate, kind: Kind) = ZeroDay(day.toEpochDay(), kind) in zeros
    fun count(day: LocalDate, kind: Kind) = byDate[day].orEmpty().count { it.kind == kind }
    fun countLabel(day: LocalDate, kind: Kind): String {
        val n = count(day,kind)
        return when {
            n > 0 || confirmed(day,kind) -> n.toString()
            options.activation(kind)?.let { day < it } == true -> "未启用"
            else -> "未记录"
        }
    }
}

/** Only an explicit pair ID joins records. Independent taps in the same minute stay independent. */
data class Visit(val entries: List<Entry>) {
    val first get() = entries.first()
    val paired get() = entries.size == 2
    val label get() = if (paired) "大小便" else first.kind.label
}

fun visits(rows: List<Entry>): List<Visit> {
    val pairs = rows.filter { it.pairId != null }.groupBy { it.pairId }
    return rows.sortedWith(compareByDescending<Entry> { it.millis }.thenByDescending { it.id })
        .mapNotNull { row ->
            val linked = row.pairId?.let { pairs[it] }
            when {
                linked == null || linked.size != 2 || linked.map { it.kind }.toSet() != setOf(Kind.STOOL,Kind.URINE) ||
                    linked[0].millis != linked[1].millis || linked[0].offsetSeconds != linked[1].offsetSeconds ->
                    Visit(listOf(row))
                row.kind == Kind.STOOL -> Visit(linked.sortedBy { it.kind.ordinal })
                else -> null
            }
        }
}

private fun initializeSettings(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT OR IGNORE INTO settings(urineEnabled,nightStart,nightEnd,privacy,id) VALUES(?,1380,420,0,1)",
        arrayOf(LocalDate.now().toEpochDay()))
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Keep every original id, millisecond and UTC offset. Only populate the new columns.
        db.execSQL("ALTER TABLE entries ADD COLUMN kind TEXT NOT NULL DEFAULT 'STOOL'")
        db.execSQL("ALTER TABLE entries ADD COLUMN pairId TEXT")
        db.execSQL("ALTER TABLE entries ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE entries SET uid=lower(hex(randomblob(16))) WHERE uid=''")
        db.execSQL("CREATE UNIQUE INDEX index_entries_uid ON entries(uid)")
        db.execSQL("CREATE INDEX index_entries_pairId ON entries(pairId)")
        db.execSQL("""CREATE TABLE settings (urineEnabled INTEGER NOT NULL, nightStart INTEGER NOT NULL,
            nightEnd INTEGER NOT NULL, privacy INTEGER NOT NULL, id INTEGER NOT NULL, PRIMARY KEY(id))""")
        db.execSQL("""CREATE TABLE confirmed_zero (day INTEGER NOT NULL, kind TEXT NOT NULL, PRIMARY KEY(day,kind))""")
        initializeSettings(db)
    }
}

// Extending the TEXT enum needs no rewrite of entries, uid, pairId or confirmed_zero.
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE settings ADD COLUMN showerEnabled INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE settings ADD COLUMN cardOrder TEXT NOT NULL DEFAULT '$ORDER'")
        db.execSQL("ALTER TABLE settings ADD COLUMN hidden TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE settings ADD COLUMN vibration INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE settings ADD COLUMN animations INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE settings ADD COLUMN playful INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE settings ADD COLUMN appearance TEXT NOT NULL DEFAULT 'SYSTEM'")
        initializeV3(db)
    }
}

private fun initializeV3(db: SupportSQLiteDatabase) {
    initializeSettings(db)
    db.execSQL("UPDATE settings SET showerEnabled=? WHERE id=1", arrayOf(LocalDate.now().toEpochDay()))
}

fun openDiary(context: Context, name: String = "diary.db") =
    Room.databaseBuilder(context, DiaryDb::class.java, name)
        .addMigrations(MIGRATION_1_2,MIGRATION_2_3,MIGRATION_3_4)
        .addCallback(object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = initializeV3(db)
        }).build()
