package cn.shibaba.diary

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import org.json.JSONObject

data class WearableEvent(val eventId: String, val kind: Kind, val timestamp: Long, val offsetSeconds: Int)

internal object WearableProtocol {
    private val idPattern = Regex("band_[0-9]{13}_[a-zA-Z0-9_-]{4,48}")
    private val integer = Regex("-?(0|[1-9][0-9]*)")
    private val recordKeys = setOf("type","version","source","eventId","timestamp","offsetSeconds","kind")
    const val LIMIT = 1024

    // No JSONObject coercions (e.g. 1.2 -> 1). Flat objects only, no duplicate keys,
    // invalid UTF-8, trailing JSON or unbounded nesting, even for a rejected message.
    private fun fields(bytes: ByteArray): Map<String, Any> {
        require(bytes.size in 1..LIMIT)
        val result = mutableMapOf<String, Any>()
        JsonReader(StringReader(bytes.decodeToString(throwOnInvalidSequence = true))).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                require(key !in result && result.size < recordKeys.size)
                result[key] = when (reader.peek()) {
                    JsonToken.NUMBER -> reader.nextString().also { require(integer.matches(it)) }.toLong()
                    JsonToken.STRING -> reader.nextString()
                    else -> error("invalid field")
                }
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT)
        }
        return result
    }

    fun decode(bytes: ByteArray): Map<String, Any>? = try {
        fields(bytes).takeIf { it["version"] == 1L }
    } catch (_: Exception) { null }

    fun eventId(fields: Map<String, Any>): String? =
        (fields["eventId"] as? String)?.takeIf { idPattern.matches(it) }

    fun event(fields: Map<String, Any>, now: Long): WearableEvent? {
        if (fields.keys != recordKeys || fields["version"] != 1L || fields["type"] != "CREATE_RECORD" ||
            fields["source"] != "MI_BAND_9_PRO") return null
        val id = eventId(fields) ?: return null
        val timestamp = fields["timestamp"] as? Long ?: return null
        val offset = fields["offsetSeconds"] as? Long ?: return null
        // Accept delayed deliveries without an expiry. Reject unset clocks and future
        // events beyond a small clock skew. getTimezoneOffset has minute precision.
        if (timestamp !in 1_000_000_000_000L..(now + 120_000) || !id.startsWith("band_${timestamp}_") ||
            offset !in -43_200L..50_400L || offset % 60L != 0L) return null
        val kind = Kind.entries.singleOrNull { it.name == fields["kind"] } ?: return null // BOTH reserved
        return WearableEvent(id, kind, timestamp, offset.toInt())
    }

    fun ack(id: String, result: WearableReceipt) = JSONObject().apply {
        put("version",1)
        put("type","RECORD_ACK")
        put("eventId",id)
        put("success",result.success)
        if (result.deleted) put("deleted",true)
        result.todayCount?.let { put("todayCount",it) }
        result.error?.let { put("error",it) }
    }.toString().toByteArray(Charsets.UTF_8)

    fun command(nonce: String? = null) = JSONObject().apply {
        put("version",1)
        put("type", if (nonce == null) "SYNC_REQUEST" else "PING")
        if (nonce != null) put("nonce",nonce)
    }.toString().toByteArray(Charsets.UTF_8)
}
