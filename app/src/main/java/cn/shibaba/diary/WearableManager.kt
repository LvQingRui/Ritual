package cn.shibaba.diary

import android.content.Context
import android.content.SharedPreferences
import com.xiaomi.xms.wearable.exception.AppNotInstalledException
import com.xiaomi.xms.wearable.exception.DeviceDisconnectedException
import com.xiaomi.xms.wearable.exception.PermissionDeniedException
import com.xiaomi.xms.wearable.exception.SignatureVerifyFailedException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class BandState(
    val enabled: Boolean = false,
    val name: String? = null,
    val status: String = "未启用",
    val detail: String = "",
    val checking: Boolean = false,
    val listening: Boolean = false,
    val installed: Boolean? = null,
    val testing: Boolean = false,
    val syncing: Boolean = false,
    val retrying: Boolean = false,
    val needsUserAction: Boolean = false
)

// All state transitions run on Main. XMS callbacks may come from Binder threads.
// No wakeups or periodic polling. Only an explicit UI gesture may ask for access.
internal class WearableManager(
    private val prefs: SharedPreferences,
    private val link: BandLink,
    private val handler: WearableMessageHandler,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val retryDelaysMs: List<Long> = listOf(800L, 2_500L, 8_000L, 25_000L, 60_000L)
) {
    constructor(app: DiaryApp) : this(app.getSharedPreferences("band",Context.MODE_PRIVATE),
        XiaomiLink(app),WearableMessageHandler(app.store))

    private val mutable = MutableStateFlow(BandState(enabled = prefs.getBoolean("enabled",false)))
    val state = mutable.asStateFlow()
    private var ui: BandState
        get() = mutable.value
        set(value) { mutable.value = value }
    private val registration = Mutex()
    private var discovery: Job? = null
    private var retry: Job? = null
    private var attempts = 0
    private var metadata: Job? = null
    private var subscription: Job? = null
    private var probe: Job? = null
    private var syncRequest: Job? = null
    private var pendingNonce: String? = null
    private var subscribed: String? = null
    private var registered: String? = null
    private var authorized: String? = null
    private var resetRequired = false
    private var session = 0L
    private var observer = 0L

    fun enable(value: Boolean) {
        if (ui.enabled == value) return
        prefs.edit().putBoolean("enabled",value).apply()
        ui = BandState(enabled = value)
        observer++
        if (value) checkConnection(prompt = true) else {
            discovery?.cancel()
            retry?.cancel()
            invalidate()
            prefs.edit().remove("lastNode").apply()
            runCatching { link.watchService(null) }
            scope.launch { registration.withLock { detach() } }
        }
    }

    // App foreground and manual checks start a fresh, finite recovery window.
    fun checkConnection(prompt: Boolean = false) {
        if (!ui.enabled || ui.checking) return
        attempts = 0
        checkNow(prompt)
    }

    private fun checkNow(prompt: Boolean = false) {
        if (!ui.enabled || ui.checking) return
        retry?.cancel()
        retry = null
        ui = if (ui.listening) ui.copy(checking = true)
            else ui.copy(checking = true, status = if (attempts == 0) "正在连接" else "重连中",
                detail = "", retrying = false)
        discovery = scope.launch {
            try {
                registration.withLock { connect(prompt) }
            } catch (e: Exception) {
                ensureActive()
                unavailable(reason(e), canRetry(e))
            } finally {
                if (isActive) ui = ui.copy(checking = false)
            }
        }
    }

    private fun unavailable(detail: String, transient: Boolean) {
        authorized = null
        clearRequests()
        if (!transient) retry?.cancel()
        val wait = if (transient) retryDelaysMs.getOrNull(attempts) else null
        ui = ui.copy(status = if (wait != null) "等待重连" else if (transient) "未连接" else "未就绪",
            detail = detail, listening = false, installed = null, retrying = wait != null,
            needsUserAction = !transient)
        if (wait != null && retry?.isActive != true) {
            attempts++
            retry = scope.launch {
                delay(wait)
                retry = null
                if (!ui.listening) checkNow()
            }
        }
    }

    private suspend fun connect(prompt: Boolean) {
        val watch = observer
        link.watchService { connected -> serviceChanged(watch,connected) }
        val nodes = link.discover()
        val previous = prefs.getString("lastNode",null)
        val node = nodes.singleOrNull() ?: nodes.find { it.id == previous }
        if (resetRequired || node != null && (registered != null && registered != node.id ||
                subscribed != null && subscribed != node.id)) detach()
        if (node == null) {
            ui = ui.copy(name = null)
            if (nodes.isEmpty()) {
                unavailable("请确认小米运动健康已连接手环。",true)
                if (previous != null) subscribe(previous)
            } else unavailable("请只连接要使用的手环。",false)
            return
        }
        val id = node.id
        ui = ui.copy(name = node.name?.takeIf { it.isNotBlank() })
        if (!link.authorize(id,prompt)) {
            ui = ui.copy(status = "待授权", listening = false, installed = null, needsUserAction = true,
                detail = "点「检查连接」，允许设备管理授权。")
            detach()
            return
        }
        authorized = id
        prefs.edit().putString("lastNode",id).apply()
        if (registered == null) {
            // XMS 1.4 has one listener slot. A cancelled or timed-out registration
            // may finish in the SDK later. Never reuse that unconfirmed listener.
            registered = id
            resetRequired = true
            val token = session
            link.listen(id) { from, payload -> onMessage(token,from,payload) }
            resetRequired = false
        }
        attempts = 0
        ui = ui.copy(status = "已连接",listening = true, retrying = false, needsUserAction = false,
            detail = if (ui.listening && !prompt) ui.detail else "正在接收手环记录。")
        // Receive and request the queue immediately. Neither optional XMS task
        // below can delay the first SYNC_REQUEST or keep the controls disabled.
        requestSync(id,manual = false)
        subscribe(id)
        metadata?.cancel()
        metadata = scope.launch {
            val installed = try { link.installed(id) } catch (_: Exception) { null }
            if (isActive && authorized == id) ui = ui.copy(installed = installed)
        }
    }

    private fun subscribe(id: String) {
        if (subscribed == id) return
        val token = session
        subscribed = id
        subscription = scope.launch {
            for (attempt in 0..retryDelaysMs.size) {
                try {
                    link.subscribe(id) { from, connected ->
                        scope.launch {
                            if (ui.enabled && session == token && subscribed == from) {
                                if (connected) {
                                    if (!ui.listening) checkNow()
                                } else disconnected("手环连接已断开。")
                            }
                        }
                    }
                    return@launch
                } catch (e: Exception) {
                    ensureActive()
                    if (!canRetry(e) || attempt == retryDelaysMs.size) break
                    delay(retryDelaysMs[attempt])
                }
            }
            if (token == session && subscribed == id) {
                subscribed = null
                if (ui.listening) ui = ui.copy(detail = "可以接收记录，连接状态暂时无法自动更新。")
            }
        }
    }

    private fun serviceChanged(watch: Long, connected: Boolean) {
        scope.launch {
            if (!ui.enabled || watch != observer) return@launch
            if (connected) {
                if (!ui.listening) checkNow()
            } else {
                invalidate()
                disconnected("小米运动健康服务已断开。")
            }
        }
    }

    private fun disconnected(detail: String) {
        discovery?.cancel()
        ui = ui.copy(checking = false)
        unavailable(detail,true)
    }

    private fun invalidate() {
        session++
        resetRequired = true
        authorized = null
        subscription?.cancel()
        clearRequests()
    }

    private suspend fun detach() {
        invalidate()
        ui = ui.copy(listening = false,installed = null)
        registered?.let { runCatching { link.removeListener(it) } }
        subscribed?.let { runCatching { link.unsubscribe(it) } }
        currentCoroutineContext().ensureActive()
        subscribed = null
        registered = null
        resetRequired = false
    }

    private fun clearRequests() {
        metadata?.cancel()
        syncRequest?.cancel()
        clearProbe()
        ui = ui.copy(syncing = false)
    }

    private fun clearProbe() {
        probe?.cancel()
        pendingNonce = null
        ui = ui.copy(testing = false)
    }

    fun ping() {
        val id = authorized ?: return
        if (!ui.listening || ui.testing) return
        val nonce = UUID.randomUUID().toString()
        pendingNonce = nonce
        ui = ui.copy(testing = true,detail = "正在等待手环回复…")
        probe = scope.launch {
            val sent = withTimeoutOrNull(5000) {
                if (send(id,WearableProtocol.command(nonce),reportFailure = true)) awaitCancellation()
                false
            }
            if (pendingNonce == nonce) {
                pendingNonce = null
                ui = ui.copy(testing = false,detail = if (sent == null) "未收到手环回复。请打开手环上的仪式感后再试。" else ui.detail)
            }
        }
    }

    fun sync() {
        if (!ui.enabled || ui.syncing) return
        val id = authorized
        if (id == null || !ui.listening) checkConnection(prompt = true) else requestSync(id,manual = true)
    }

    private fun requestSync(id: String, manual: Boolean) {
        val requesting = "正在请求手环补传…"
        if (manual) ui = ui.copy(syncing = true,detail = requesting)
        if (syncRequest?.isActive == true) return
        syncRequest = scope.launch {
            val sent = send(id,WearableProtocol.command(),reportFailure = manual)
            if (ui.syncing && isActive && authorized == id) {
                ui = ui.copy(syncing = false,detail = when {
                    ui.detail != requesting -> ui.detail
                    sent -> "已发送请求。请在手环查看待同步数。"
                    else -> "补传请求未送达。请打开手环应用后再试。"
                })
            }
        }
    }

    private fun onMessage(token: Long, from: String, payload: ByteArray) {
        if (payload.size !in 1..WearableProtocol.LIMIT) return
        scope.launch {
            if (!ui.enabled || session != token || registered != from) {
                return@launch
            }
            val data = WearableProtocol.decode(payload) ?: return@launch
            if (authorized != from) {
                // XMS can deliver a message before the node callback, even after
                // our finite retries have stopped. Never write without permission.
                // Recheck authorization, then ask the band to resend the original ID.
                if (!resetRequired && data["type"] == "CREATE_RECORD") checkNow()
                return@launch
            }
            if (data["type"] == "PONG") {
                if (pendingNonce != null && data["nonce"] == pendingNonce) {
                    clearProbe()
                    ui = ui.copy(detail = "双向通信正常，手环已回复。")
                }
                return@launch
            }
            val reply = withContext(Dispatchers.IO) {
                handler.handle(data,System.currentTimeMillis())
            } ?: return@launch
            if (!ui.enabled || session != token || authorized != from) return@launch
            val result = reply.receipt
            ui = ui.copy(detail = when {
                result.deleted -> "这条记录已删除，未重新添加。"
                result.inserted -> "手环记录已保存到本机。"
                result.success -> "本机已有这条记录。"
                result.error == "HIDDEN" -> "此类记录已隐藏。重新显示后可在手环补传。"
                result.error == "STORAGE" -> "写入失败，请检查本机存储。"
                else -> "消息不符合要求，请检查两端版本和时钟。"
            })
            if (!send(from,reply.bytes) && result.success && authorized == from && token == session)
                ui = ui.copy(detail = "手机已处理，回执发送失败。手环可安全重试。")
        }
    }

    private suspend fun send(id: String, bytes: ByteArray, reportFailure: Boolean = false): Boolean {
        if (!ui.enabled || id != authorized) return false
        val token = session
        return try {
            link.send(id,bytes)
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (token == session && authorized == id) {
                if (e is PermissionDeniedException || e is SignatureVerifyFailedException) {
                    unavailable(reason(e),false)
                    scope.launch { registration.withLock { if (session == token) detach() } }
                } else if (reportFailure && e is DeviceDisconnectedException) disconnected(reason(e))
                else if (reportFailure) ui = ui.copy(detail = reason(e))
            }
            false
        }
    }

    private fun canRetry(e: Exception) = e !is MissingWearableService && e !is AppNotInstalledException &&
        e !is PermissionDeniedException && e !is SignatureVerifyFailedException && e !is SecurityException

    private fun reason(e: Exception) = when (e) {
        is MissingWearableService -> "未找到小米穿戴服务。请安装或更新支持第三方通信的小米运动健康。"
        is TimeoutCancellationException -> "小米穿戴服务未响应，请打开小米运动健康后重试。"
        is AppNotInstalledException -> "未找到配套应用，请检查小米运动健康及手环安装情况。"
        is PermissionDeniedException -> "需要设备管理授权。请点「检查连接」。"
        is SignatureVerifyFailedException -> "签名验证失败，请检查两端包名和证书。"
        is DeviceDisconnectedException -> "手环连接已断开，请在小米运动健康中确认。"
        is IllegalStateException -> "监听未就绪，请稍后再试。"
        else -> "未能连接小米穿戴服务，请打开小米运动健康并检查设备。"
    }
}
