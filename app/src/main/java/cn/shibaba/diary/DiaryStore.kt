package cn.shibaba.diary

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.*
import java.time.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Keep the one-tap guard active for the entire time the previous entry can be undone.
const val UNDO_MS = 5_000L

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries ORDER BY millis DESC, id DESC")
    fun observe(): Flow<List<Entry>>

    @Query("SELECT * FROM entries ORDER BY millis DESC, id DESC")
    suspend fun all(): List<Entry>

    @Query("""
        SELECT COUNT(*) FROM entries
        WHERE millis + offsetSeconds * 1000 >= :start AND millis + offsetSeconds * 1000 < :end
    """)
    suspend fun countLocal(start: Long, end: Long): Int

    @Query("SELECT * FROM entries WHERE kind=:kind AND millis BETWEEN :after AND :before LIMIT 1")
    suspend fun recent(kind: Kind, after: Long, before: Long): Entry?

    @Query("SELECT * FROM entries WHERE id=:id")
    suspend fun find(id: Long): Entry?
    @Query("SELECT * FROM entries WHERE uid=:uid")
    suspend fun findByUid(uid: String): Entry?
    @Query("SELECT * FROM wearable_ledger WHERE eventKey=:key")
    suspend fun delivery(key: String): WearableDelivery?
    @Insert suspend fun rememberDelivery(delivery: WearableDelivery)
    @Query("""
        SELECT MAX(receivedAt) AS lastSync,
               (SELECT COUNT(*) FROM wearable_ledger WHERE receivedAt >= :start AND receivedAt < :end) AS todayCount
        FROM wearable_ledger
    """)
    fun wearableStats(start: Long, end: Long): Flow<WearableStats>

    @Query("UPDATE entries SET pairId=NULL WHERE pairId=:pair")
    suspend fun detach(pair: String)

    @Query("SELECT * FROM settings WHERE id=1") fun preferences(): Flow<Options?>
    @Query("SELECT * FROM settings WHERE id=1") suspend fun options(): Options
    @Query("SELECT * FROM settings WHERE id=1") suspend fun optionsOrNull(): Options?
    @Update suspend fun updateOptions(options: Options): Int

    @Query("SELECT * FROM confirmed_zero") fun observeZero(): Flow<List<ZeroDay>>
    @Query("SELECT * FROM confirmed_zero") suspend fun zeros(): List<ZeroDay>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun confirmZero(zero: ZeroDay)
    @Query("DELETE FROM confirmed_zero WHERE day=:day AND kind=:kind")
    suspend fun clearZero(day: Long, kind: Kind)
    @Query("SELECT COUNT(*) FROM entries WHERE kind=:kind AND millis + offsetSeconds * 1000 >= :start AND millis + offsetSeconds * 1000 < :end")
    suspend fun countKind(kind: Kind, start: Long, end: Long): Int
    @Query("SELECT MAX(millis) FROM entries WHERE kind=:kind")
    suspend fun latest(kind: Kind): Long?

    @Insert suspend fun insert(row: Entry): Long
    @Update suspend fun update(row: Entry): Int
    @Query("DELETE FROM entries WHERE id = :id AND millis = :millis")
    suspend fun deleteExact(id: Long, millis: Long): Int
}

@Database(entities = [Entry::class, Options::class, ZeroDay::class, WearableDelivery::class],
    version = 4, exportSchema = true)
abstract class DiaryDb : RoomDatabase() {
    abstract fun entries(): EntryDao
}

class DiaryApp : Application() {
    val store by lazy { DiaryStore(this) }
    internal val wearable by lazy { WearableManager(this) }

    override fun onCreate() {
        super.onCreate()
        // Receive the system date change while the process is live. The widget also has
        // a non-waking alarm for times when Android has reclaimed this process.
        ContextCompat.registerReceiver(this, DiaryWidget(), IntentFilter(Intent.ACTION_DATE_CHANGED).apply { addAction(Intent.ACTION_CONFIGURATION_CHANGED) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
        wearable.checkConnection()
    }
}

class DiaryStore(
    private val context: Context,
    private val db: DiaryDb = openDiary(context),
    private val refresh: suspend (EntryDao) -> Unit = { dao ->
        if (DiaryWidget.isInstalled(context)) DiaryWidget.render(context, dao)
    }
) {
    private val dao = db.entries()
    val data = combine(dao.observe(),dao.observeZero(),dao.preferences().map { checkNotNull(it) },::DiaryData)
        .flowOn(Dispatchers.Default)
    private val writes = Mutex()

    // Serialize mutations and RemoteViews updates so a slow refresh cannot overwrite a newer count.
    suspend fun refreshWidget() = writes.withLock { refresh(dao) }

    private suspend fun <T> mutate(
        refreshWhen: (T) -> Boolean = { true },
        block: suspend () -> T
    ): T = writes.withLock {
        val result = db.withTransaction { block() }
        if (!refreshWhen(result)) return@withLock result
        // The entry has already been committed if the launcher becomes unavailable.
        try {
            refresh(dao)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The system also requests periodic refreshes.
        }
        result
    }

    private suspend fun insert(row: Entry): Entry {
        dao.clearZero(row.day.toEpochDay(), row.kind)
        return row.copy(id = dao.insert(row))
    }

    suspend fun quick(now: ZonedDateTime, action: Action): List<Entry> = mutate {
        if (dao.optionsOrNull()?.let { action !in it.actions } == true) return@mutate emptyList()
        val batch = action.at(now)
        val ms = batch.first().millis
        if (batch.any { dao.recent(it.kind,ms - UNDO_MS + 1, ms + UNDO_MS - 1) != null })
            emptyList()
        else batch.map { insert(it) }
    }

    suspend fun add(time: ZonedDateTime, action: Action) = mutate {
        check(dao.optionsOrNull()?.let { action in it.actions } != false)
        action.at(time).map { insert(it) }
    }

    fun wearableStats(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Flow<WearableStats> =
        dao.wearableStats(day.atStartOfDay(zone).toInstant().toEpochMilli(),
            day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())

    // The transaction commits the diary entry, zero correction and delivery marker
    // together. Only the caller, after this returns, may send a positive ACK.
    suspend fun receiveWearable(event: WearableEvent, receivedAt: Long): WearableReceipt =
        mutate<WearableReceipt>(refreshWhen = { it.inserted }) {
            val key = deliveryKey(event.eventId)
            val original = dao.delivery(key)
            val payload = event.payloadKey()
            if (original?.payloadKey != null && original.payloadKey != payload)
                return@mutate WearableReceipt(false, error = "CONFLICT")

            val saved = dao.findByUid(event.eventId)
            if (original != null && saved == null)
                return@mutate WearableReceipt(true, deleted = true)

            val visible = event.kind in dao.options().visible
            val row = Entry(millis = event.timestamp, offsetSeconds = event.offsetSeconds,
                kind = event.kind, uid = event.eventId)
            if (saved == null) {
                if (!visible) return@mutate WearableReceipt(false, error = "HIDDEN")
                insert(row)
                dao.rememberDelivery(WearableDelivery(key, payload, receivedAt))
            } else if (original == null) {
                // A backup from another phone can already contain this uid.
                if (saved.copy(id = 0) != row) return@mutate WearableReceipt(false, error = "CONFLICT")
                dao.rememberDelivery(WearableDelivery(key, payload, null))
            }

            val today = Instant.ofEpochMilli(receivedAt).atOffset(ZoneOffset.ofTotalSeconds(row.offsetSeconds)).toLocalDate()
            val count = if (visible && row.day == today && (saved == null || saved.day == today && saved.kind == row.kind)) {
                val start = today.toEpochDay() * 86_400_000L
                dao.countKind(row.kind, start, start + 86_400_000L)
            } else null
            WearableReceipt(true, todayCount = count, inserted = saved == null)
        }

    private suspend fun verify(rows: List<Entry>) {
        require(rows.isNotEmpty())
        rows.forEach { check(dao.find(it.id) == it) }
    }

    suspend fun edit(rows: List<Entry>, time: ZonedDateTime) = mutate {
        verify(rows)
        if (rows.size == 1) rows.first().pairId?.let { dao.detach(it) }
        rows.forEach {
            val updated = it.copy(millis = time.toInstant().toEpochMilli(), offsetSeconds = time.offset.totalSeconds,
                pairId = if (rows.size == 1) null else it.pairId)
            dao.clearZero(updated.day.toEpochDay(), updated.kind)
            check(dao.update(updated) == 1)
        }
    }

    suspend fun remove(rows: List<Entry>) = mutate {
        verify(rows)
        rows.forEach {
            // Imported band rows have a uid but no delivery history on this phone.
            if (it.uid.startsWith("band_")) {
                val key = deliveryKey(it.uid)
                if (dao.delivery(key) == null) dao.rememberDelivery(WearableDelivery(key, null, null))
            }
            check(dao.deleteExact(it.id,it.millis) == 1)
        }
        if (rows.size == 1) rows.first().pairId?.let { dao.detach(it) }
    }

    suspend fun zero(day: LocalDate, kind: Kind, confirm: Boolean) = mutate {
        val start = day.toEpochDay() * 86_400_000L
        if (confirm) {
            check(dao.countKind(kind,start,start + 86_400_000L) == 0)
            dao.confirmZero(ZeroDay(day.toEpochDay(),kind))
        } else dao.clearZero(day.toEpochDay(),kind)
    }

    suspend fun change(options: Options) = mutate {
        check(dao.updateOptions(options) == 1)
    }

    suspend fun update(transform: (Options) -> Options) = mutate {
        check(dao.updateOptions(transform(dao.options())) == 1)
    }

    suspend fun preferences() = dao.options()

    suspend fun snapshot(): Snapshot = db.withTransaction { Snapshot(dao.all(),dao.zeros(),dao.options()) }

    suspend fun export(uri: Uri, backup: Boolean, kind: Kind? = null) = withContext(Dispatchers.IO) {
        val snapshot = snapshot()
        val output = snapshot.csvRows(if (backup) null else kind)
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
            .bufferedWriter(Charsets.UTF_8).use {
                if (backup) it.write(snapshot.encode()) else writeCsv(it, output)
            }
        output.size
    }

    suspend fun read(uri: Uri) = withContext(Dispatchers.IO) {
        checkNotNull(context.contentResolver.openInputStream(uri)).use { Snapshot.read(it) }
    }

    suspend fun restore(snapshot: Snapshot): Int = mutate {
        val before = dao.all()
        val added = snapshot.additions(before)
        // Both exports keep the DAO's descending id order for equal timestamps. Insert
        // those rows in reverse so a fresh restore displays ties in their original order.
        added.asReversed().forEach { insert(it) }
        val present = (before + added).map { ZeroDay(it.day.toEpochDay(),it.kind) }.toSet()
        snapshot.zero.filterNot { it in present }.forEach { dao.confirmZero(it) }
        snapshot.settings?.let {
            val local = dao.options()
            val base = if (snapshot.legacySettings) local.copy(nightStart = it.nightStart,nightEnd = it.nightEnd)
                else it.copy(showerEnabled = minOf(local.showerEnabled,it.showerEnabled))
            check(dao.updateOptions(base.copy(urineEnabled = minOf(local.urineEnabled,it.urineEnabled),
                privacy = local.privacy || it.privacy)) == 1)
        }
        added.size
    }
}

data class Notice(val message: String, val undo: List<Entry> = emptyList(), val error: Boolean = false,
                  val since: Long = SystemClock.elapsedRealtime(), val key: Long = SystemClock.elapsedRealtimeNanos())

class DiaryModel(app: Application) : AndroidViewModel(app) {
    private val store = (app as DiaryApp).store
    private val reload = MutableStateFlow(0)
    val cannotOpen = MutableStateFlow(false)
    @OptIn(ExperimentalCoroutinesApi::class)
    val data = reload.flatMapLatest {
        store.data.onEach { cannotOpen.value = false }.catch { cannotOpen.value = true }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun retryOpen() { reload.update { it + 1 } }
    val notices = MutableStateFlow<List<Notice>>(emptyList())
    val pendingRestore = MutableStateFlow<Snapshot?>(null)

    private fun notify(message: String, undo: List<Entry> = emptyList(), error: Boolean = false) {
        val item = Notice(message,undo,error)
        notices.update { old -> old.filter { it.undo.isNotEmpty() } + item }
        viewModelScope.launch {
            delay(if (undo.isNotEmpty()) UNDO_MS else 2800L)
            notices.update { it - item }
        }
    }

    private fun perform(error: String, task: suspend () -> Unit) {
        viewModelScope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify(error, error = true) }
        }
    }

    fun record(action: Action) {
        val now = ZonedDateTime.now()
        perform("没能保存，请检查手机存储空间") {
            val rows = store.quick(now,action)
            val status = if (data.value?.options?.playful != false) "${action.label}记好啦" else "已记录${action.label}"
            if (rows.isNotEmpty()) notify("$status  ${rows.first().clock}",rows)
            else {
                val active = notices.value.flatMap { it.undo }.map { it.kind }.toSet()
                if (active.isEmpty()) notify("刚刚已有记录，请查看时间轴")
                else if (action == Action.BOTH && active.size == 1) notify("刚记过其中一项，可单独点另一项")
            }
        }
    }

    fun undo(item: Notice) {
        if (item.undo.isEmpty() || item !in notices.value || SystemClock.elapsedRealtime() - item.since >= UNDO_MS) return
        notices.update { it - item }
        perform("记录已变动，请到日历检查") {
            store.remove(item.undo)
            notify(if (item.undo.size == 2) "两条记录都已撤销" else "已撤销这次记录")
        }
    }

    private fun invalidate(rows: List<Entry>) {
        notices.update { list -> list.filterNot { it.undo.any { row -> row in rows } } }
    }

    fun save(rows: List<Entry>, action: Action, time: ZonedDateTime) = perform("保存失败，请稍后重试") {
        if (rows.isEmpty()) store.add(time,action) else store.edit(rows,time)
        invalidate(rows)
        notify(if (rows.isEmpty()) "已补录${action.label}" else "时间已修改")
    }

    fun delete(rows: List<Entry>) = perform("删除失败，请稍后重试") {
        store.remove(rows)
        invalidate(rows)
        notify("已删除 ${rows.size} 条记录")
    }

    fun zero(day: LocalDate,kind: Kind,confirm: Boolean) = perform("已有记录，请检查这一天") {
        store.zero(day,kind,confirm)
        notify(if (confirm) "已确认${kind.label} 0 次" else "已改为未记录")
    }

    fun change(transform: (Options) -> Options) = perform("设置保存失败") { store.update(transform) }

    fun export(uri: Uri, backup: Boolean,kind: Kind? = null) = perform("导出失败，请检查保存位置和剩余空间") {
        val n = store.export(uri,backup,kind)
        notify(if (backup) "已备份 $n 条记录和设置" else "已导出 $n 条记录")
    }
    var pendingImage: LifeReport? = null
    fun finishImage(uri: Uri?) {
        val report = pendingImage
        pendingImage = null
        if (uri == null) return
        if (report == null) {
            notify("请重新选择报告并保存",error = true)
            return
        }
        perform("图片未能保存，请检查本机空间") {
            withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).use { drawReport(app,report,it) }
            }
            notify("${report.title}已保存为长图")
        }
    }
    fun prepare(uri: Uri) = perform("文件无效，请选择本应用的备份或 CSV") {
        pendingRestore.value = store.read(uri)
    }
    fun restore() {
        val snapshot = pendingRestore.value ?: return
        pendingRestore.value = null
        perform("恢复失败，原数据未更改") {
            val count = store.restore(snapshot)
            notify("恢复完成，新增 $count 条，跳过 ${snapshot.entries.size - count} 条")
        }
    }
    fun syncDay() = perform("小组件暂时无法刷新") { store.refreshWidget() }
}
