package cn.shibaba.diary

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog

@Composable
fun Settings(options: Options, now: java.time.ZonedDateTime, change: ((Options) -> Options) -> Unit, close: () -> Unit,
             csv: (Kind?) -> Unit, backup: () -> Unit, restore: () -> Unit) {
    var editingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var widgets by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val version = remember(context) {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName,0).versionName
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp),verticalAlignment = Alignment.CenterVertically) {
            IconCircle(Icons.AutoMirrored.Rounded.ArrowBack,"返回",close)
            Text("设置与备份",Modifier.weight(1f).padding(start = 12.dp),fontSize = 22.sp,fontWeight = Bold)
            Note("仪式感 · Ritual")
        }
        LazyColumn(contentPadding = PaddingValues(top = 5.dp,bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Paper {
                    Section("首页卡片","用箭头调整顺序。关闭只会隐藏这一项，历史记录仍保留。")
                    Spacer(Modifier.height(8.dp))
                    options.order.forEachIndexed { index,kind ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 57.dp),verticalAlignment = Alignment.CenterVertically) {
                            Mascot(kind,Modifier.size(33.dp))
                            Text(kind.label,Modifier.weight(1f).padding(start = 9.dp),fontWeight = Bold,color = paint.tone(kind))
                            IconButton({ change { it.move(kind,-1) } },enabled = index > 0) {
                                Icon(Icons.Rounded.ArrowUpward,"上移${kind.label}",Modifier.size(21.dp))
                            }
                            IconButton({ change { it.move(kind,1) } },enabled = index < options.order.lastIndex) {
                                Icon(Icons.Rounded.ArrowDownward,"下移${kind.label}",Modifier.size(21.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Switch(checked = kind in options.visible,
                                modifier = Modifier.semantics { contentDescription = "显示${kind.label}" },
                                onCheckedChange = { show -> change { it.toggle(kind,show) } })
                        }
                    }
                }
            }
            item { WearableSettings(now) }
            item {
                Paper {
                    Section("桌面小组件")
                    FileAction(Icons.Rounded.Widgets,"添加到桌面","组合或单项，轻点就能记录") { widgets = true }
                    Preference("小组件隐私模式",options.privacy,"隐藏次数和上次记录时间") { flag ->
                        change { it.copy(privacy = flag) }
                    }
                }
            }
            item {
                Paper {
                    Section("外观与反馈")
                    Spacer(Modifier.height(12.dp))
                    Choices(Appearance.entries.map { it.title },options.appearance.ordinal) { n ->
                        change { it.copy(appearance = Appearance.entries[n]) }
                    }
                    Spacer(Modifier.height(7.dp))
                    Preference("记录震动",options.vibration,"跟随手机的触感反馈设置") { flag ->
                        change { it.copy(vibration = flag) }
                    }
                    Preference("动画效果",options.animations) { flag -> change { it.copy(animations = flag) } }
                    Preference("趣味文案",options.playful) { flag -> change { it.copy(playful = flag) } }
                }
            }
            if (Kind.URINE in options.visible) item {
                Paper {
                    Section("夜间排尿时段", "按开始日期归属，结束时刻不计入。")
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp),verticalAlignment = Alignment.CenterVertically) {
                        listOf(true,false).forEach { start ->
                            if (!start) Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(paint.mist)
                                .clickable { editingStart = start }.padding(12.dp)) {
                                Note(if (start) "开始" else if (options.night.crosses) "次日结束" else "当天结束")
                                Text(minutesText(if (start) options.nightStart else options.nightEnd),fontSize = 21.sp,
                                    color = paint.blue,fontWeight = Bold)
                            }
                        }
                    }
                }
            }
            item {
                Paper {
                    Section("本机数据","完整备份和全部导出包含隐藏项目。文件为明文，请保存在私密位置。")
                    Spacer(Modifier.height(6.dp))
                    FileAction(Icons.Rounded.Save,"备份到本机","全部记录、零次确认和设置 · JSON",backup)
                    FileAction(Icons.Rounded.Restore,"从文件恢复","先预览再合并，支持新旧 JSON 和 CSV",restore)
                    HorizontalDivider(Modifier.padding(vertical = 6.dp),color = paint.line)
                    FileAction(Icons.Rounded.FileDownload,"导出全部 CSV","保留记录类型和关联编号") { csv(null) }
                    options.visible.forEach { kind ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { csv(kind) }
                            .heightIn(min = 48.dp),verticalAlignment = Alignment.CenterVertically) {
                            Mascot(kind,Modifier.size(25.dp))
                            Text("仅导出${kind.label} CSV",Modifier.weight(1f).padding(start = 10.dp),
                                fontSize = 15.sp,color = paint.tone(kind))
                            Icon(Icons.Rounded.ChevronRight,null,tint = paint.muted,modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth(),horizontalAlignment = Alignment.CenterHorizontally) {
                    options.visible.forEach { kind -> options.activation(kind)?.let { Note("${kind.label}启用于 ${it.format(fullDate)}") } }
                    Note("仪式感  ·  Ritual  $version",Modifier.padding(top = 8.dp))
                }
            }
        }
    }
    if (widgets) WidgetDialog(options) { widgets = false }
    editingStart?.let { start ->
        val initial = if (start) options.nightStart else options.nightEnd
        var hour by rememberSaveable { mutableIntStateOf(initial / 60) }
        var minute by rememberSaveable { mutableIntStateOf(initial % 60) }
        val value = hour * 60 + minute
        val updated = if (start) options.copy(nightStart = value) else options.copy(nightEnd = value)
        val valid = updated.nightStart != updated.nightEnd
        Dialog(onDismissRequest = { editingStart = null }) {
            Paper(Modifier.verticalScroll(rememberScrollState())) {
                Section(if (start) "夜间开始时间" else "夜间结束时间")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,verticalAlignment = Alignment.CenterVertically) {
                    Wheel("小时",23,hour) { hour = it }
                    Text(":", fontWeight = Bold, fontSize = 24.sp)
                    Wheel("分钟",59,minute) { minute = it }
                }
                Note(if (valid) updated.night.label else "开始和结束时间不能相同")
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ editingStart = null }) { Text("取消") }
                    Button(onClick = {
                        change { if (start) it.copy(nightStart = value) else it.copy(nightEnd = value) }
                        editingStart = null
                    },enabled = valid) { Text("保存") }
                }
            }
        }
    }
}

@Composable
internal fun FileAction(icon: ImageVector, title: String, hint: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = action)
        .padding(vertical = 10.dp),verticalAlignment = Alignment.CenterVertically) {
        Icon(icon,null,tint = paint.accent)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title,fontSize = 15.sp,fontWeight = Bold)
            Note(hint)
        }
        Icon(Icons.Rounded.ChevronRight,null,tint = paint.muted,modifier = Modifier.size(18.dp))
    }
}

@Composable
fun RestoreDialog(file: Snapshot, data: DiaryData, confirm: () -> Unit, close: () -> Unit) {
    val added = remember(file,data) { file.additions(data.rows) }
    AlertDialog(onDismissRequest = close,title = { Text("合并到本机记录？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("文件中有 ${file.entries.size} 条记录，预计新增" + Kind.entries.joinToString("、") { kind ->
                    "${kind.label} ${added.count { it.kind == kind }} 条"
                } + "。")
                Text("本机已有的记录会保留，重复项会跳过。")
                file.settings?.let {
                    if (!file.legacySettings) Note("将采用备份中的卡片顺序、显示开关、外观和反馈设置。")
                    Note("同时合并零次确认，采用备份的夜间时段 ${it.night.label}，保留较早的启用日期和已开启的隐私模式。")
                } ?: Note("CSV 只恢复记录，保留本机设置。")
            }
        },confirmButton = { Button(onClick = confirm) { Text("合并恢复") } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
@Composable
internal fun Preference(title: String,checked: Boolean,hint: String? = null,changed: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 55.dp),verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title,fontSize = 15.sp,fontWeight = Bold)
            if (hint != null) Note(hint)
        }
        Switch(checked,changed,modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun WidgetDialog(options: Options, close: () -> Unit) {
    val context = LocalContext.current
    val manager = AppWidgetManager.getInstance(context)
    var supported by remember { mutableStateOf(manager.isRequestPinAppWidgetSupported) }
    Dialog(onDismissRequest = close) {
        Paper(Modifier.verticalScroll(rememberScrollState())) {
            Section("添加桌面小组件","也可以长按桌面空白处 → 小组件（窗口小工具）→ 仪式感。")
            if (!supported) Note("当前桌面不支持应用内添加，请按上面的路径添加。")
            if (options.visible.isEmpty()) Note("先开启至少一种记录类型。")
            WidgetStyle.entries.filter { it.shown(options).isNotEmpty() }.forEach { style ->
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = supported) {
                        val sent = runCatching {
                            manager.requestPinAppWidget(ComponentName(context,style.provider),null,null)
                        }.getOrDefault(false)
                        if (sent) close() else supported = false
                    },verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.width(72.dp),horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                        style.shown(options).forEach { Mascot(it,Modifier.size(25.dp)) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(style.title,fontWeight = Bold,fontSize = 15.sp)
                        Note(style.size)
                    }
                    if (supported) Icon(Icons.Rounded.AddCircleOutline,"添加${style.title}",tint = paint.accent)
                }
            }
            TextButton(onClick = close,modifier = Modifier.align(Alignment.End)) { Text("关闭") }
        }
    }
}
