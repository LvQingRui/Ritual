package cn.shibaba.diary

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZonedDateTime

@Composable
internal fun WearableSettings(now: ZonedDateTime) {
    val app = LocalContext.current.applicationContext as DiaryApp
    val manager = app.wearable
    val ui by manager.state.collectAsStateWithLifecycle()
    val day = now.toLocalDate()
    val zone = now.zone
    val stats by remember(day,zone) { app.store.wearableStats(day,zone) }
        .collectAsStateWithLifecycle(initialValue = null)
    var guide by rememberSaveable { mutableStateOf(false) }
    Paper {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Watch,null,Modifier.size(23.dp),tint = paint.accent)
            Spacer(Modifier.width(6.dp))
            Section("手环与设备")
            Spacer(Modifier.weight(1f))
            Badge(ui.status,ui.listening)
        }
        Spacer(Modifier.height(8.dp))
        Preference("启用手环记录",ui.enabled,ui.name ?: "适配 Xiaomi Smart Band 9 Pro") { enabled ->
            manager.enable(enabled)
            if (!enabled) BandReceiverService.stop(app)
        }
        if (ui.enabled) BandBackgroundSetting(manager, ui)
        if (ui.enabled || stats?.lastSync != null) {
            HorizontalDivider(Modifier.padding(vertical = 6.dp),color = paint.line)
            val last = stats?.lastSync?.let { Instant.ofEpochMilli(it).atZone(zone) }
            DataRow("最近同步", when {
                stats == null -> "—"
                last == null -> "暂无记录"
                last.toLocalDate() == day -> last.format(isoTime)
                else -> last.format(fullDate) + " " + last.format(isoTime)
            })
            DataRow("今日同步",stats?.let { "${it.todayCount} 条" } ?: "—")
        }
        if (ui.enabled) {
            if (ui.installed != null) DataRow("手环应用",if (ui.installed == true) "已安装" else "未检测到")
            if (ui.detail.isNotBlank()) Note(
                ui.detail + if (ui.retrying) " 正在自动重试，也可点「同步数据」立即重连。" else "",
                Modifier.padding(vertical = 6.dp))
            val idle = !ui.testing && !ui.syncing
            FilledTonalButton({ manager.checkConnection(prompt = true) },
                enabled = !ui.checking && idle,modifier = Modifier.fillMaxWidth()) {
                Text(if (ui.checking) "正在检查…" else "检查连接")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(manager::ping,Modifier.weight(1f),enabled = idle && ui.listening) {
                    Text(if (ui.testing) "等待回复…" else "测试通信")
                }
                Button(manager::sync,Modifier.weight(1f),enabled = idle && (ui.listening || !ui.checking)) {
                    Text(if (ui.syncing) "请求中…" else "同步数据")
                }
            }
        }
        FileAction(Icons.AutoMirrored.Rounded.MenuBook,"安装及使用教程","配对、授权与离线补传") { guide = true }
    }
    if (guide) AlertDialog(onDismissRequest = { guide = false },
        title = { Text("连接小米手环 9 Pro") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("1. 在小米运动健康确认手环已连接。将与手机安装包同版本、同签名的 RPK 复制到手机。")
                Text("2. 如果小米运动健康有「我的 → 关于 → Debug → 第三方应用」，选 Install third app 安装 RPK。普通版可能没有此入口，请参考项目安装指南。")
                Text("3. 开启手环记录，点「检查连接」并按提示授权。打开手环上的仪式感，点手机「测试通信」。收到回复表示双向可达。")
                Text("4. 在手环点一次，看到「已同步」后核对手机时间轴。今日同步只统计今天首次入库的手环记录。")
                Text("5. 离线记录留在手环。重新打开两端，点「同步数据」或手环底部的同步。隐藏类型需先在手机恢复显示。")
                Text("6. 若需要打开手机应用才同步，可开启「后台接收」，允许附近设备和通知。锁屏时允许仪式感与小米运动健康在后台运行。")
                Note("手机进程退出或快应用关闭时，自动补传可能延迟。请先确认待同步数为零，再换机、卸载或清除数据。")
            }
        },confirmButton = { TextButton({ guide = false }) { Text("知道了") } })
}
