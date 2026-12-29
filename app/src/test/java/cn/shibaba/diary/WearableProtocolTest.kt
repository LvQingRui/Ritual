package cn.shibaba.diary

import org.junit.Assert.*
import org.junit.Test

class WearableProtocolTest {
    private val stamp = 1798530100571L
    private val sample = mapOf(
        "version" to 1L, "type" to "CREATE_RECORD", "source" to "MI_BAND_9_PRO",
        "kind" to "URINE", "eventId" to "band_1798530100571_f1c9aefd90624c9c",
        "timestamp" to stamp, "offsetSeconds" to 28800L
    )

    @Test fun preservesEachKindOffsetAndOriginalTimeOnLateDelivery() {
        for (kind in Kind.entries) {
            val msg = sample + ("kind" to kind.name)
            val event = WearableProtocol.event(msg,stamp + 86_400_000L)
            assertEquals(WearableEvent(sample["eventId"] as String,kind,stamp,28800),event)
        }
    }

    @Test fun rejectsMissingFieldsInvalidSourceAndOutOfRangeValues() {
        sample.keys.forEach { assertNull(WearableProtocol.event(sample - it,stamp)) }
        listOf("kind" to "BOTH", "kind" to "stool", "source" to "PHONE", "type" to "RECORD_ACK",
            "timestamp" to stamp.toString(), "timestamp" to stamp - 1, "version" to 2L, "version" to "1",
            "offsetSeconds" to -43260L, "offsetSeconds" to 50460L, "offsetSeconds" to 42L,
            "eventId" to "band_1798530100571_!", "extra" to 1L).forEach {
            assertNull(it.first,WearableProtocol.event(sample + it,stamp))
        }
        assertNull(WearableProtocol.event(sample,stamp - 120_001))
        assertNotNull(WearableProtocol.event(sample,stamp - 120_000))
    }
}
