package cn.shibaba.diary

import android.widget.NumberPicker
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.font.FontWeight.Companion.SemiBold
import androidx.compose.ui.text.font.FontWeight.Companion.Medium
import androidx.compose.ui.text.font.FontWeight.Companion.ExtraBold
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import java.time.*

@Composable
fun CalendarScreen(data: DiaryData, today: LocalDate, model: DiaryModel) {
    var all by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(today) }
    var followingToday by rememberSaveable { mutableStateOf(true) }
    var selection by rememberSaveable { mutableStateOf<Kind?>(null) }
    val filter = selection?.takeIf { it in data.kinds }
    LaunchedEffect(today) { if (followingToday || selected > today) selected = today }
    val editor = rememberEditor(data)
    var picking by rememberSaveable { mutableStateOf(false) }
    val add = { editor.add(if (all) today else selected, (filter ?: data.options.homeOrder.first()).action) }
    val pickDay: (LocalDate) -> Unit = {
        selected = it
        followingToday = it == today
    }
    val rows = remember(data,filter) { data.rows.filter { filter == null || it.kind == filter } }
    val chosen = data.byDate[selected].orEmpty()
    val lines = remember(data,selected,filter,all) {
        visits(if (all) rows else chosen.filter { filter == null || it.kind == filter })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        ScreenTitle("日历", "${rows.size} 条记录  ·  ${remember(rows) { rows.distinctBy { it.day }.size }} 天") {
            TextButton(onClick = { all = !all }) {
                Icon(if (all) Icons.Rounded.CalendarMonth else Icons.AutoMirrored.Rounded.FormatListBulleted, null, Modifier.size(19.dp))
                Text(if (all) " 月历" else " 列表")
            }
            FilledTonalButton(onClick = add, contentPadding = PaddingValues(horizontal = 13.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(17.dp))
                Text("补录")
            }
        }
        CategoryPicker(data.kinds,"全部",filter) { selection = it }
        Spacer(Modifier.height(10.dp))
        key(all,filter) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 36.dp)) {
                if (!all) {
                    item {
                        Paper(padding = 9) {
                            MonthGrid(selected,today,data,pickDay,{ picking = true },filter)
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp,bottom = 3.dp),horizontalArrangement = Arrangement.Center) {
                                data.kinds.filter { filter == null || it == filter }.forEach {
                                    Text("● ${it.label}   ",color = paint.tone(it),fontSize = 12.sp)
                                }
                                Text("– 未记  · 未启用  + 10次以上",fontSize = 11.sp,color = paint.muted)
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp,top = 6.dp).heightIn(min = 44.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Section(if (selected == today) "今天" else selected.format(shortDate) + "  " + selected.weekName())
                            Spacer(Modifier.weight(1f))
                            if (selected != today) TextButton(onClick = { pickDay(today) }) { Text("回到今天") }
                        }
                        DayInfo(data, selected, filter, model)
                        Spacer(Modifier.height(9.dp))
                    }
                }
                if (lines.isEmpty()) item {
                    EmptyCard(if (all) "暂时还没有对应记录" else "这一天没有对应时间记录",
                        "忘了记？现在补上也来得及。", if (all) "补录一次" else "补录这一天", add,filter ?: data.kinds.first())
                }
                itemsIndexed(lines, key = { _, visit -> visit.first.id }) { i, visit ->
                    val day = visit.first.day
                    if (all && (i == 0 || day != lines[i-1].first.day)) {
                        Text("${day.format(fullDate)}  ${day.weekName()}", Modifier.padding(vertical = 10.dp),
                            fontSize = 15.sp, fontWeight = SemiBold)
                    }
                    VisitLine(visit,editor)
                }
            }
        }
    }
    if (picking) DateDialog("跳到日期", selected, today, { picking = false }) {
        pickDay(it)
        picking = false
    }
    EditorDialogs(editor,today,model,data.options.actions,pickDay)
}

@Composable
private fun DayInfo(data: DiaryData, day: LocalDate, filter: Kind?, model: DiaryModel) {
    val urine = remember(data,day) { Intervals(data.byDate[day].orEmpty().filter { it.kind == Kind.URINE }) }
    Paper(padding = 12) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            data.kinds.filter { filter == null || filter == it }.forEach { kind ->
                val label = data.countLabel(day,kind)
                Column(Modifier.weight(1f),horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Mascot(kind,Modifier.size(24.dp))
                        Text(" ${kind.label}",fontSize = 14.sp,fontWeight = Bold,color = paint.tone(kind))
                    }
                    Text(label + if (label.toIntOrNull() != null) " 次" else "",modifier = Modifier.padding(top = 4.dp),
                        color = if (label.toIntOrNull() != null) paint.tone(kind) else paint.muted,
                        fontWeight = SemiBold, fontSize = 15.sp)
                    if (data.count(day,kind) == 0 && label != "未启用") {
                        val confirmed = data.confirmed(day,kind)
                        TextButton(onClick = { model.zero(day,kind,!confirmed) },
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            colors = ButtonDefaults.textButtonColors(contentColor = paint.tone(kind))) {
                            Text(if (confirmed) "撤销确认" else "确认 0 次", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        if (Kind.URINE in data.kinds && (filter == null || filter == Kind.URINE)) {
            Spacer(Modifier.height(5.dp))
            Note("平均排尿间隔  " + (urine.average?.let { durationText(it) } ?: "当天需至少两条排尿记录"))
        }
    }
}

class Editor {
    var rows by mutableStateOf(emptyList<Entry>())
    var day by mutableStateOf<LocalDate?>(null)
    var action by mutableStateOf(Action.STOOL)
    var deleting by mutableStateOf(false)
    fun add(date: LocalDate, type: Action = Action.STOOL) {
        rows = emptyList()
        action = type
        day = date
    }
    fun change(list: List<Entry>,delete: Boolean = false) {
        rows = list
        action = when {
            list.size == 2 -> Action.BOTH
            else -> list.first().kind.action
        }
        if (delete) deleting = true else day = list.first().day
    }
}

@Composable
fun rememberEditor(data: DiaryData): Editor {
    // Keep only references in saved UI state. Never turn an invalid edit into a new record.
    val saver = listSaver<Editor,Any>(
        save = { editor ->
            listOf(editor.day?.toEpochDay() ?: Long.MIN_VALUE,editor.action.name,editor.deleting,
                editor.rows.map { it.id }.toLongArray(), editor.rows.map { it.millis }.toLongArray())
        },
        restore = { fields ->
            val ids = fields[3] as LongArray
            val times = fields[4] as LongArray
            val targets = ids.indices.mapNotNull { i -> data.rows.firstOrNull { it.id == ids[i] && it.millis == times[i] } }
            Editor().apply {
                if (ids.size == targets.size) {
                    rows = targets
                    day = (fields[0] as Long).takeIf { it != Long.MIN_VALUE }?.let(LocalDate::ofEpochDay)
                    action = Action.valueOf(fields[1] as String)
                    deleting = fields[2] as Boolean
                }
            }
        }
    )
    return rememberSaveable(saver = saver) { Editor() }
}

@Composable
fun VisitLine(visit: Visit, editor: Editor) {
    var menu by remember { mutableStateOf(false) }
    val row = visit.first
    Paper(Modifier.padding(bottom = 7.dp), padding = 0) {
        Row(Modifier.fillMaxWidth().clickable { menu = true }.padding(start = 16.dp,end = 12.dp)
            .heightIn(min = 57.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(row.clock, fontWeight = Bold, fontSize = 19.sp, modifier = Modifier.widthIn(min = 77.dp))
            Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
                visit.entries.forEach { Mascot(it.kind,Modifier.size(27.dp)) }
            }
            Text(visit.label,Modifier.weight(1f).padding(start = 10.dp), fontWeight = Medium,
                color = if (visit.paired) paint.ink else paint.tone(row.kind))
            Icon(Icons.Rounded.MoreHoriz,"修改或删除", tint = paint.muted)
        }
    }
    if (menu) Dialog(onDismissRequest = { menu = false }) {
        Paper(Modifier.verticalScroll(rememberScrollState())) {
            Section("${row.day.format(shortDate)}  ${row.clock}  ·  ${visit.label}")
            if (visit.paired) Note("可以一起调整，也可以只改其中一条。")
            val targets = if (visit.paired) listOf(visit.entries) + visit.entries.map { listOf(it) } else listOf(visit.entries)
            targets.forEach { list ->
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (list.size == 2) "两条一起" else (if (visit.paired) "仅" else "") + list.first().kind.label,
                        Modifier.weight(1f),fontWeight = SemiBold)
                    TextButton(onClick = { menu = false; editor.change(list) }) { Text("修改") }
                    TextButton(onClick = { menu = false; editor.change(list,true) }) {
                        Text("删除",color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            TextButton({ menu = false }, Modifier.align(Alignment.End)) { Text("取消") }
        }
    }
}

@Composable
fun EditorDialogs(editor: Editor,today: LocalDate,model: DiaryModel,actions: List<Action>,pick: (LocalDate) -> Unit = {}) {
    editor.day?.let { day ->
        EntryDialog(editor.rows,day,today,editor.action,actions,{ editor.day = null }) { action,time ->
            model.save(editor.rows,action,time)
            pick(time.toLocalDate())
            editor.day = null
        }
    }
    if (editor.deleting) {
        val row = editor.rows.first()
        val target = if (editor.rows.size == 2) "排便和排尿两条记录" else "这条${row.kind.label}记录"
        AlertDialog(onDismissRequest = { editor.deleting = false },title = { Text("删除$target？") },
            text = { Text("${row.day.format(fullDate)}  ${row.clock} 的${target}将被永久删除。") },
            confirmButton = {
                TextButton(onClick = { model.delete(editor.rows); editor.deleting = false }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            }, dismissButton = { TextButton(onClick = { editor.deleting = false }) { Text("取消") } })
    }
}

@Composable
private fun MonthGrid(
    selected: LocalDate, today: LocalDate, data: DiaryData?,
    select: (LocalDate) -> Unit, pickMonth: (() -> Unit)? = null, filter: Kind? = null
) {
    val first = selected.withDayOfMonth(1)
    val offset = first.dayOfWeek.value - 1
    val compact = data == null
    val earliest = LocalDate.of(1900,1,1)
    fun shift(months: Long) { select(selected.plusMonths(months).coerceIn(earliest, today)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (compact) IconButton({ shift(-12) }, enabled = first.year > 1900, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.KeyboardDoubleArrowLeft, "上一年")
        }
        IconButton({ shift(-1) }, enabled = first > earliest, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Rounded.ChevronLeft, "上个月")
        }
        Row(Modifier.weight(1f).clip(CircleShape)
            .then(if (pickMonth != null) Modifier.clickable(onClick = pickMonth) else Modifier)
            .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(selected.format(monthLabel), fontWeight = Bold, fontSize = if (compact) 15.sp else 18.sp)
            if (!compact) Icon(Icons.Rounded.ExpandMore, "跳到日期", Modifier.size(18.dp))
        }
        IconButton({ shift(1) }, enabled = first.plusMonths(1) <= today, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Rounded.ChevronRight, "下个月")
        }
        if (compact) IconButton({ shift(12) }, enabled = first.year < today.year, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.KeyboardDoubleArrowRight, "下一年")
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        weekNames.forEach {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(it.last().toString(), fontSize = 13.sp, color = paint.muted)
            }
        }
    }
    repeat((offset + first.lengthOfMonth() + 6) / 7) { week ->
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { col ->
                val number = week * 7 + col - offset + 1
                val size = Modifier.weight(1f).height(if (compact) 40.dp else 53.dp).padding(1.dp)
                if (number !in 1..first.lengthOfMonth()) Spacer(size)
                else {
                    val date = first.withDayOfMonth(number)
                    val active = date == selected
                    val amounts = if (date > today || data == null) emptyList() else
                        data.kinds.filter { filter == null || it == filter }.map { it to data.countLabel(date,it) }
                    val color = when {
                        active -> if (compact) paint.paper else paint.ink
                        date > today -> paint.muted.copy(alpha = 0.36f)
                        date == today -> paint.accent
                        else -> paint.ink
                    }
                    val shape = RoundedCornerShape(15.dp)
                    Column(
                        size.clip(shape)
                            .then(when {
                                active -> if (compact) Modifier.background(paint.accent) else Modifier.background(paint.tint).border(1.dp,paint.accent,shape)
                                date == today -> Modifier.border(1.dp, paint.caramel, shape)
                                else -> Modifier
                            })
                            .clickable(enabled = date <= today) { select(date) }
                            .semantics { contentDescription = date.format(fullDate) + amounts.joinToString { it.first.label + it.second } },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        Text("$number", color = color, fontSize = 15.sp, fontWeight = if (active || date == today) Bold else Medium)
                        if (!compact) {
                            Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                amounts.forEach { (kind,text) ->
                                    val n = text.toIntOrNull()
                                    val mark = n != null && n > 0
                                    if (amounts.size == 1) {
                                        if (mark) Box(Modifier.size(4.dp).background(paint.bar(kind),CircleShape))
                                        Text(n?.toString() ?: if (text == "未启用") "·" else "–",
                                            color = if (n == null) paint.muted else paint.tone(kind),fontSize = 11.sp,
                                            fontWeight = Bold,lineHeight = 13.sp,maxLines = 1)
                                    } else {
                                        Box(Modifier.size(11.dp).background(
                                            if (mark) paint.soft(kind) else androidx.compose.ui.graphics.Color.Transparent,CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            Text(when {
                                                n == null -> if (text == "未启用") "·" else "–"
                                                n > 9 -> "+"
                                                else -> n.toString()
                                            },color = if (n == null) paint.muted else paint.tone(kind),
                                                fontSize = 9.sp,fontWeight = Bold,lineHeight = 10.sp,maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DateDialog(title: String, initial: LocalDate, today: LocalDate, dismiss: () -> Unit, confirm: (LocalDate) -> Unit) {
    var date by rememberSaveable { mutableStateOf(minOf(initial, today)) }
    Dialog(onDismissRequest = dismiss) {
        Paper(Modifier.verticalScroll(rememberScrollState()), padding = 14) {
            Text(title, Modifier.padding(start = 8.dp, top = 6.dp, bottom = 8.dp), fontWeight = Bold, fontSize = 19.sp)
            MonthGrid(date, today, null, { date = it })
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { date = today }) { Text("今天") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = dismiss) { Text("取消") }
                Button(onClick = { confirm(date) }) { Text("确定") }
            }
        }
    }
}

@Composable
private fun EntryDialog(
    rows: List<Entry>, initial: LocalDate, today: LocalDate, initialAction: Action, actions: List<Action>,
    dismiss: () -> Unit, confirm: (Action, ZonedDateTime) -> Unit
) {
    val existing = rows.firstOrNull()
    var action by rememberSaveable { mutableStateOf(initialAction) }
    val start = remember { existing?.local ?: LocalDateTime.now().with(initial) }
    var day by rememberSaveable { mutableStateOf(start.toLocalDate()) }
    var hour by rememberSaveable { mutableIntStateOf(start.hour) }
    var minute by rememberSaveable { mutableIntStateOf(start.minute) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Dialog(onDismissRequest = dismiss) {
        Paper(Modifier.verticalScroll(rememberScrollState()), padding = 22) {
            Section(if (existing == null) "补录一次" else "修改${action.label}时间")
            if (existing == null) {
                Spacer(Modifier.height(10.dp))
                Choices(actions.map { if (it == Action.BOTH) "一起" else it.label },actions.indexOf(action)) {
                    action = actions[it]
                }
            } else if (existing.pairId != null && rows.size == 1) {
                Note("单独修改后，两条记录将分开展示。")
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(paint.tint)
                .clickable { showDate = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CalendarMonth, null, tint = paint.accent)
                Text(day.format(fullDate), Modifier.weight(1f).padding(start = 10.dp), fontWeight = SemiBold)
                Icon(Icons.Rounded.ExpandMore, "选择日期")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Wheel("小时", 23, hour) { hour = it; error = "" }
                Text(":", fontWeight = Bold, fontSize = 24.sp)
                Wheel("分钟", 59, minute) { minute = it; error = "" }
            }
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            else Note("上下滑动选择时间，使用24小时制。")
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = dismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val local = day.atTime(hour, minute)
                    val time = editedTime(local, existing, ZoneId.systemDefault())
                    when {
                        time == null -> error = "该时间在当前时区不存在，请换个时间"
                        time.toInstant() > Instant.now() -> error = "还没到这个时间，请重新选择"
                        existing != null && existing.local.withSecond(0).withNano(0) == local -> dismiss()
                        else -> confirm(action,time)
                    }
                }) { Text("保存") }
            }
        }
    }
    if (showDate) DateDialog("选择日期",day,today,{ showDate = false }) {
        day = it
        error = ""
        showDate = false
    }
}

@Composable
fun Wheel(title: String, max: Int, initial: Int, changed: (Int) -> Unit) {
    val current by rememberUpdatedState(changed)
    val dark = paint.night
    key(dark) {
    AndroidView(
        factory = { context ->
            val pickerTheme = if (dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light
            NumberPicker(android.view.ContextThemeWrapper(context,pickerTheme)).apply {
                contentDescription = title
                minValue = 0
                maxValue = max
                displayedValues = Array(max + 1) { it.two() }
                value = initial
                wrapSelectorWheel = true
                descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
                setOnValueChangedListener { _, _, n -> current(n) }
            }
        },
        modifier = Modifier.width(88.dp).height(154.dp)
    )
    }
}
