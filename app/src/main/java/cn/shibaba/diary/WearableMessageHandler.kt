package cn.shibaba.diary

import kotlinx.coroutines.CancellationException

data class BandReply(val bytes: ByteArray, val receipt: WearableReceipt)

class WearableMessageHandler(private val store: DiaryStore) {
    suspend fun receive(bytes: ByteArray, now: Long = System.currentTimeMillis()): BandReply? =
        WearableProtocol.decode(bytes)?.let { handle(it,now) }

    internal suspend fun handle(fields: Map<String,Any>, now: Long): BandReply? {
        if (fields["type"] != "CREATE_RECORD") return null
        val id = WearableProtocol.eventId(fields) ?: return null
        val event = WearableProtocol.event(fields,now)
        val receipt = if (event == null) WearableReceipt(false, error = "INVALID") else try {
            store.receiveWearable(event,now)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            WearableReceipt(false, error = "STORAGE")
        }
        return BandReply(WearableProtocol.ack(id,receipt),receipt)
    }
}
