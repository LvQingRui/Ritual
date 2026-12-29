package cn.shibaba.diary

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream
import java.time.*
import java.util.UUID

data class Snapshot(val entries: List<Entry>, val zero: List<ZeroDay>, val settings: Options?,
                    val legacySettings: Boolean = false) {
    fun encode(): String {
        val config = checkNotNull(settings)
        return JSONObject().apply {
            put("format","ritual/2")
            put("showerEnabled",config.showerEnabled)
            put("cardOrder",config.cardOrder)
            put("hidden",config.hidden)
            put("vibration",config.vibration)
            put("animations",config.animations)
            put("playful",config.playful)
            put("appearance",config.appearance.name)
            put("urineEnabled",config.urineEnabled)
            put("nightStart",config.nightStart)
            put("nightEnd",config.nightEnd)
            put("privacy",config.privacy)
            put("entries", JSONArray().apply {
                entries.forEach { row -> put(JSONObject().apply {
                    put("uid",row.uid)
                    put("millis",row.millis)
                    put("offset",row.offsetSeconds)
                    put("kind",row.kind.name)
                    row.pairId?.let { put("pair",it) }
                }) }
            })
            put("zero",JSONArray().apply {
                zero.forEach { z -> put(JSONObject().put("day",z.day).put("kind",z.kind.name)) }
            })
        }.toString()
    }

    companion object {
        private val token = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")
        fun read(input: InputStream): Snapshot {
            val text = input.bufferedReader().use { reader ->
                buildString {
                    val buf = CharArray(8192)
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        require(length + n <= 16 * 1024 * 1024)
                        appendRange(buf,0,n)
                    }
                }
            }.removePrefix("\uFEFF").trim()
            val result = if (text.startsWith("{")) {
                val reader = JSONTokener(text)
                val obj = reader.nextValue() as JSONObject
                require(reader.nextClean() == '\u0000')
                json(obj)
            } else csv(text)
            result.settings?.let {
                require(it.enabledDay.year in 1900..9999)
                require(LocalDate.ofEpochDay(it.showerEnabled).year in 1900..9999)
                require(it.order.size == Kind.entries.size && it.order.toSet() == Kind.entries.toSet())
                if (it.hidden.isNotEmpty()) {
                    val hidden = it.hidden.split(',').map(Kind::valueOf)
                    require(hidden.size == hidden.distinct().size)
                }
                require(it.nightStart in 0..1439 && it.nightEnd in 0..1439 && it.nightStart != it.nightEnd)
            }
            require(result.entries.map { it.uid }.toSet().size == result.entries.size)
            require(result.zero.distinct().size == result.zero.size)
            val present = result.entries.map { ZeroDay(it.day.toEpochDay(), it.kind) }.toSet()
            require(result.zero.none { it in present || it.date.year !in 1900..9999 })
            result.entries.forEach {
                require(it.day.year in 1900..9999 && token.matches(it.uid))
                require(it.pairId == null || token.matches(it.pairId))
            }
            result.entries.filter { it.pairId != null }.groupBy { it.pairId }.values.forEach { pair ->
                require(pair.size == 2 && pair.map { it.kind }.toSet() == setOf(Kind.STOOL,Kind.URINE) &&
                    pair[0].millis == pair[1].millis && pair[0].offsetSeconds == pair[1].offsetSeconds)
            }
            return result
        }

        // JSONObject.getInt/getLong accept floating point and numeric strings, truncating
        // invalid input. Only accept integer fields actually written by this app.
        private fun JSONObject.integer(field: String): Long = when (val value = get(field)) {
            is Int -> value.toLong()
            is Long -> value
            else -> error("备份中的整数无效")
        }
        private fun JSONObject.string(field: String) = get(field) as String
        private fun json(data: JSONObject): Snapshot {
            val legacy = data.string("format") == "shibaba/1"
            require(legacy || data.string("format") == "ritual/2")
            val old = Options(data.integer("urineEnabled"),Math.toIntExact(data.integer("nightStart")),
                Math.toIntExact(data.integer("nightEnd")),data.get("privacy") as Boolean)
            val cfg = if (legacy) old else old.copy(
                showerEnabled = data.integer("showerEnabled"), cardOrder = data.string("cardOrder"),
                hidden = data.string("hidden"), appearance = Appearance.valueOf(data.string("appearance")),
                playful = data.get("playful") as Boolean, animations = data.get("animations") as Boolean,
                vibration = data.get("vibration") as Boolean)
            val rows = data.getJSONArray("entries")
            val zero = data.getJSONArray("zero")
            return Snapshot(List(rows.length()) { i ->
                val obj = rows.getJSONObject(i)
                Entry(0,obj.integer("millis"),Math.toIntExact(obj.integer("offset")),Kind.valueOf(obj.string("kind")),
                    if (obj.has("pair")) obj.string("pair") else null, obj.string("uid"))
            },List(zero.length()) { i ->
                val obj = zero.getJSONObject(i)
                ZeroDay(obj.integer("day"),Kind.valueOf(obj.string("kind")))
            },cfg,legacy)
        }

        // Accept only the fixed, comma-free fields emitted by this app (including 1.0.0).
        private fun csv(text: String): Snapshot {
            val lines = text.lineSequence().iterator()
            val first = lines.next()
            val old = first == OLD_HEADER
            require(old || first == CSV_HEADER)
            val rows = lines.asSequence().filter { it.isNotBlank() }.map { line ->
                val f = line.split(',')
                require(f.size == if (old) 5 else 8)
                require(f[0].toLong() >= 0)
                val kind = if (old) Kind.STOOL else Kind.entries.single { it.label == f[5] }
                val row = Entry(0,f[4].toLong(),ZoneOffset.of(f[3]).totalSeconds,kind,
                    f.getOrNull(6)?.ifEmpty { null }, f.getOrNull(7) ?: UUID.randomUUID().toString())
                require(row.day.toString() == f[1] && row.local.format(csvTime) == f[2])
                row
            }.toList()
            return Snapshot(rows,emptyList(),null)
        }
    }
}

fun Snapshot.csvRows(kind: Kind?): List<Entry> = if (kind == null) entries else
    entries.filter { it.kind == kind }.map { it.copy(pairId = null) }

private fun Entry.fingerprint() = Triple(kind, millis, offsetSeconds)

/** Merge by stable identity or exact time with multiplicity, never overwrite a local row. */
fun Snapshot.additions(local: List<Entry>): List<Entry> {
    val existingIds = local.mapTo(hashSetOf()) { it.uid }
    val localPairs = local.mapNotNullTo(hashSetOf()) { it.pairId }
    val remaining = local.groupingBy { it.fingerprint() }.eachCount().toMutableMap()
    val result = mutableListOf<Entry>()
    entries.sortedByDescending { it.uid in existingIds }.forEach { row ->
        val key = row.fingerprint()
        val copies = remaining[key] ?: 0
        if (copies > 0) remaining[key] = copies - 1
        else if (row.uid !in existingIds) result.add(row.copy(id = 0))
    }
    val pairs = result.groupingBy { it.pairId }.eachCount()
    return result.map { row ->
        if (row.pairId != null && (row.pairId in localPairs || pairs[row.pairId] != 2))
            row.copy(pairId = null) else row
    }
}
