package cn.shibaba.diary

import android.content.Context
import android.content.Intent
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.exception.PermissionDeniedException
import com.xiaomi.xms.wearable.node.DataItem
import com.xiaomi.xms.wearable.node.DataSubscribeResult
import com.xiaomi.xms.wearable.service.OnServiceConnectionListener
import com.xiaomi.xms.wearable.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class BandNode(val id: String, val name: String?)
internal class MissingWearableService : Exception()

internal interface BandLink {
    fun watchService(change: ((Boolean) -> Unit)?)
    suspend fun discover(): List<BandNode>
    suspend fun authorize(id: String, prompt: Boolean): Boolean
    suspend fun installed(id: String): Boolean?
    suspend fun subscribe(id: String, change: (String, Boolean) -> Unit)
    suspend fun listen(id: String, receive: (String, ByteArray) -> Unit)
    suspend fun unsubscribe(id: String)
    suspend fun removeListener(id: String)
    suspend fun send(id: String, bytes: ByteArray)
}

// XMS 1.4 uses its own Task, including Task<Void> whose successful value is null.
private suspend fun <T> Task<T>.awaitResult(timeout: Long = 4000): T? = withTimeout(timeout) {
    suspendCancellableCoroutine { waiter ->
        addOnSuccessListener { if (waiter.isActive) waiter.resume(it) }
        addOnFailureListener { if (waiter.isActive) waiter.resumeWithException(it) }
    }
}

internal class XiaomiLink(private val app: Context) : BandLink {
    private val nodes by lazy { Wearable.getNodeApi(app) }
    private val auth by lazy { Wearable.getAuthApi(app) }
    private val messages by lazy { Wearable.getMessageApi(app) }
    private val service by lazy { Wearable.getServiceApi(app) }
    private var observer: OnServiceConnectionListener? = null

    override fun watchService(change: ((Boolean) -> Unit)?) {
        if (change == null) {
            observer?.let { service.unregisterServiceConnectionListener(it) }
            observer = null
        } else if (observer == null) {
            // XMS 1.4 queues SDK calls if there is no service to bind to. Check
            // the same two packages exposed by its manifest before creating it.
            val available = listOf("com.mi.health", "com.xiaomi.wearable").any { pkg ->
                val intent = Intent("com.xiaomi.wearable.XMS_WEARABLE_SERVICE").setPackage(pkg)
                app.packageManager.resolveService(intent,0) != null
            }
            if (!available) throw MissingWearableService()
            val listener = object : OnServiceConnectionListener {
                override fun onServiceConnected() = change(true)
                override fun onServiceDisconnected() = change(false)
            }
            service.registerServiceConnectionListener(listener)
            observer = listener
        }
    }

    override suspend fun discover() = nodes.connectedNodes.awaitResult().orEmpty()
        .filter { !it.id.isNullOrBlank() }.map { BandNode(it.id,it.name) }

    override suspend fun authorize(id: String, prompt: Boolean): Boolean {
        val permission = Permission.DEVICE_MANAGER
        val granted = try { auth.checkPermission(id,permission).awaitResult() == true }
            catch (_: PermissionDeniedException) { false }
        if (granted || !prompt) return granted
        return auth.requestPermission(id,permission).awaitResult(60_000)
            ?.any { it.name == permission.name } == true
    }

    override suspend fun installed(id: String) = nodes.isWearAppInstalled(id).awaitResult()

    override suspend fun subscribe(id: String, change: (String, Boolean) -> Unit) {
        nodes.subscribe(id,DataItem.ITEM_CONNECTION) { from, item, data ->
            // XMS 1.4 documents 3/4 (connection failed / device removed) in
            // addition to the two named constants. Ignore uninitialized status 0.
            if (item.type == DataItem.ITEM_CONNECTION.type) when (data.connectedStatus) {
                DataSubscribeResult.RESULT_CONNECTION_CONNECTED -> change(from,true)
                DataSubscribeResult.RESULT_CONNECTION_DISCONNECTED, 3, 4 -> change(from,false)
            }
        }.awaitResult()
    }

    override suspend fun listen(id: String, receive: (String, ByteArray) -> Unit) {
        messages.addListener(id) { from, bytes -> receive(from,bytes) }.awaitResult()
    }

    override suspend fun unsubscribe(id: String) {
        nodes.unsubscribe(id,DataItem.ITEM_CONNECTION).awaitResult(1500)
    }

    override suspend fun removeListener(id: String) {
        messages.removeListener(id).awaitResult(1500)
    }

    override suspend fun send(id: String, bytes: ByteArray) {
        messages.sendMessage(id,bytes).awaitResult()
    }
}
