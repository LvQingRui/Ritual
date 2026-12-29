package cn.shibaba.diary

import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest
import java.util.Base64

data class WearableReceipt(
    val success: Boolean,
    val todayCount: Int? = null,
    val deleted: Boolean = false,
    val error: String? = null,
    val inserted: Boolean = false
)

data class WearableStats(val lastSync: Long?, val todayCount: Int) {
    @Ignore constructor() : this(null, 0)
}

/**
 * Intentionally independent of entries. The original message remains consumed even
 * when its diary row is edited or deleted. Do not keep a second plaintext copy of
 * the eventId (contains the recording time) or the event details after deletion.
 * Only first-time inserts via interconnect have a receivedAt for sync statistics.
 */
@Entity(tableName = "wearable_ledger", indices = [Index("receivedAt")])
data class WearableDelivery(
    @PrimaryKey val eventKey: String,
    val payloadKey: String?,
    val receivedAt: Long?
)

internal fun deliveryKey(value: String): String =
    Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

internal fun WearableEvent.payloadKey() =
    deliveryKey("$eventId|${kind.name}|$timestamp|$offsetSeconds")

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE wearable_ledger (
            eventKey TEXT NOT NULL, payloadKey TEXT, receivedAt INTEGER, PRIMARY KEY(eventKey))""")
        db.execSQL("CREATE INDEX index_wearable_ledger_receivedAt ON wearable_ledger(receivedAt)")
    }
}
