package cn.shibaba.diary

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.*
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.*
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val CHANNEL = "band_reception"
private const val NOTIFICATION_ID = 207
private const val STOP = "cn.shibaba.diary.STOP_BAND_RECEPTION"
private const val REQUESTED = "backgroundReception"
private const val NEED_BT = "请在系统设置中允许「附近的设备」，再打开后台接收。"
private const val START_FAILED = "系统未能启动后台接收，请回到应用内重试。"

private fun Context.bandPrefs() = getSharedPreferences("band", Context.MODE_PRIVATE)
private fun Context.canConnect() = Build.VERSION.SDK_INT < 31 ||
    checkSelfPermission(BLUETOOTH_CONNECT) == PERMISSION_GRANTED

private data class Reception(val active: Boolean = false, val message: String = "")
private val reception = MutableStateFlow(Reception())

@Composable
internal fun BandBackgroundSetting(manager: WearableManager, ui: BandState) {
    val context = LocalContext.current
    val mode by reception.collectAsStateWithLifecycle()
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (manager.state.value.enabled) BandReceiverService.request(context)
    }
    Preference("后台接收", mode.active, when {
        mode.active -> "已开启持续监听。请保持小米运动健康连接。要完全停止收件，请关闭上方的手环记录。"
        else -> "锁屏后持续监听。需附近设备权限，会显示通知，可能增加耗电。"
    }) { enable ->
        if (!enable) {
            BandReceiverService.stop(context)
        } else if (ui.needsUserAction || (!ui.listening && !context.bandPrefs().contains("lastNode"))) {
            reception.value = Reception(message = "请先点「检查连接」，完成手环授权。")
            manager.checkConnection(prompt = true)
        } else {
            val missing = buildList {
                if (!context.canConnect()) add(BLUETOOTH_CONNECT)
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED)
                    add(POST_NOTIFICATIONS)
            }
            if (missing.isEmpty()) BandReceiverService.request(context)
            else permissions.launch(missing.toTypedArray())
        }
    }
    if (mode.message.isNotEmpty()) Note(mode.message)
}

/**
 * Optional user-started connected-device session. Only XMS carries diary data.
 * The service shares the application listener and watches Bluetooth reconnect
 * events. It never scans, reads device identifiers or acquires a wake lock.
 */
class BandReceiverService : Service() {
    private val manager get() = (application as DiaryApp).wearable
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watching = false
    private var lastCheck = -15000L
    private val bluetooth = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!canConnect()) return stop(this@BandReceiverService)
            val enabled = intent.action == BluetoothAdapter.ACTION_STATE_CHANGED &&
                intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON
            val connected = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
            val now = SystemClock.elapsedRealtime()
            if (enabled || (connected && !manager.state.value.listening && now - lastCheck >= 15000)) {
                lastCheck = now
                manager.checkConnection()
            }
        }
    }

    override fun onBind(intent: Intent?): Nothing? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !requested(this) || !canConnect()) {
            stop(this)
            return START_NOT_STICKY
        }
        if (watching) return START_STICKY
        try {
            val notifications = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(CHANNEL, "手环后台接收", NotificationManager.IMPORTANCE_LOW)
            channel.setShowBadge(false)
            notifications.createNotificationChannel(channel)
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(manager.state.value),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
            // Android's Bluetooth process is outside our UID. These two system
            // broadcasts are protected. Neither carries a diary message.
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            }
            ContextCompat.registerReceiver(this, bluetooth, filter, ContextCompat.RECEIVER_EXPORTED)
            watching = true
            reception.value = Reception(true, if (notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
                "" else "通知已关闭。可在这里关闭后台接收。")
            scope.launch {
                manager.state.map { Triple(it.enabled, it.listening, it.needsUserAction) }
                    .distinctUntilChanged().collect { (enabled, _, blocked) ->
                    if (!enabled || !canConnect() || blocked) {
                        stop(this@BandReceiverService)
                        if (enabled && blocked) reception.value = Reception(message = "后台接收已暂停。连接恢复后请重新开启。")
                    } else if (requested(this@BandReceiverService) && notifications.areNotificationsEnabled()) {
                        notifications.notify(NOTIFICATION_ID, notification(manager.state.value))
                    }
                }
            }
            if (!manager.state.value.listening) manager.checkConnection()
        } catch (_: RuntimeException) {
            stop(this)
            reception.value = Reception(message = START_FAILED)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun notification(state: BandState): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, BandReceiverService::class.java)
            .setAction(STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.launcher_mono)
            .setContentTitle("仪式感 · 手环后台接收")
            .setContentText(if (state.listening) "正在监听手环消息" else "等待手环连接")
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).addAction(0, "关闭持续监听", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    override fun onDestroy() {
        scope.cancel()
        if (watching) unregisterReceiver(bluetooth)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (reception.value.active) reception.value = Reception()
        super.onDestroy()
    }

    companion object {
        private fun requested(context: Context) = context.bandPrefs().run {
            getBoolean("enabled", false) && getBoolean(REQUESTED, false)
        }

        internal fun request(context: Context) {
            if (!context.bandPrefs().getBoolean("enabled", false)) return
            context.bandPrefs().edit().putBoolean(REQUESTED, true).apply()
            resumeIfRequested(context)
        }

        // Only called from visible UI, never from an alarm or a boot receiver.
        internal fun resumeIfRequested(context: Context) {
            if (!requested(context) || reception.value.active) return
            if (!context.canConnect()) {
                stop(context)
                reception.value = Reception(message = NEED_BT)
                return
            }
            try {
                ContextCompat.startForegroundService(context, Intent(context, BandReceiverService::class.java))
            } catch (_: RuntimeException) {
                stop(context)
                reception.value = Reception(message = START_FAILED)
            }
        }

        internal fun stop(context: Context) {
            context.bandPrefs().edit().remove(REQUESTED).apply()
            context.stopService(Intent(context, BandReceiverService::class.java))
            reception.value = Reception()
        }
    }
}
