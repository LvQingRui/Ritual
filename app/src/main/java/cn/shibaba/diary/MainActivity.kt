package cn.shibaba.diary

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class LocalCreate(mime: String) : ActivityResultContracts.CreateDocument(mime) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private class LocalOpen : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context,input).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
}

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        (application as DiaryApp).wearable.checkConnection()
        BandReceiverService.resumeIfRequested(this)
    }

    override fun attachBaseContext(base: Context) {
        val config = Configuration(base.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val model: DiaryModel = viewModel()
            val data by model.data.collectAsStateWithLifecycle()
            DiaryTheme(data?.options?.appearance ?: Appearance.SYSTEM) {
                val dark = paint.night
                val view = LocalView.current
                SideEffect {
                    WindowCompat.getInsetsController(window,view).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                Diary(model,data)
            }
        }
    }
}

@Composable
private fun Diary(model: DiaryModel, state: DiaryData?) {
    val display = remember(state) { state?.forDisplay() }
    val cannotOpen by model.cannotOpen.collectAsStateWithLifecycle()
    val notices by model.notices.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = ZonedDateTime.now()
                delay(minOf(10_000L, 60_000L - System.currentTimeMillis() % 60_000))
            }
        }
    }
    val today = now.toLocalDate()
    LaunchedEffect(today) { model.syncDay() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var pulse by remember { mutableStateOf<Notice?>(null) }
    var handled by rememberSaveable { mutableLongStateOf(0L) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val showSettings = { settings = true }
    val pending by model.pendingRestore.collectAsStateWithLifecycle()
    LaunchedEffect(notices) {
        val event = notices.lastOrNull { it.undo.isNotEmpty() }
        if (event == null) {
            pulse = null
            return@LaunchedEffect
        }
        if (handled < event.key && SystemClock.elapsedRealtime() - event.since < UNDO_MS) {
            handled = event.key
            now = ZonedDateTime.now()
            pulse = event
            if (state?.options?.vibration == true) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }
    val holder = rememberSaveableStateHolder()
    var exporting by rememberSaveable { mutableStateOf<Kind?>(null) }
    val reportImage = rememberLauncherForActivityResult(remember { LocalCreate("image/png") }) {
        model.finishImage(it)
    }
    val saveReport: (LifeReport) -> Unit = { report ->
        model.pendingImage = report
        reportImage.launch("仪式感-${report.title}-${report.span.start}.png")
    }
    val export = rememberLauncherForActivityResult(remember { LocalCreate("text/csv") }) {
        it?.let { uri -> model.export(uri,false,exporting) }
    }
    val backup = rememberLauncherForActivityResult(remember { LocalCreate("application/json") }) {
        it?.let { uri -> model.export(uri,true) }
    }
    val open = rememberLauncherForActivityResult(remember { LocalOpen() }) { it?.let(model::prepare) }
    val exportCsv: (Kind?) -> Unit = { category ->
        exporting = category
        export.launch("仪式感-${category?.label ?: "全部"}-$today.csv")
    }
    val csv = { exportCsv(null) }
    val statsScroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    BackHandler(tab != 0 && !settings) { tab = 0 }
    BackHandler(settings) { settings = false }
    Scaffold(
        containerColor = paint.paper,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!settings) BottomTabs(tab) {
                if (tab == 2 && it == tab) scope.launch {
                    if (state?.options?.animations == false) statsScroll.scrollToItem(0) else statsScroll.animateScrollToItem(0)
                }
                tab = it
            }
        }
    ) { insets ->
        Box(Modifier.fillMaxSize()
            .padding(insets), contentAlignment = Alignment.TopCenter) {
            val data = display
            if (cannotOpen) {
                Box(Modifier.align(Alignment.Center).widthIn(max = 450.dp).padding(22.dp)) {
                    EmptyCard("暂时无法读取本机记录","请检查手机剩余空间后重试。为保护记录，请勿卸载或清除应用数据。",
                        "重新读取",model::retryOpen,icon = Icons.Rounded.Refresh)
                }
            } else if (data == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                if (settings) Settings(data.options,now,model::change,{ settings = false },exportCsv,
                    { backup.launch("仪式感-备份-$today.json") },{ open.launch(arrayOf("*/*")) })
                else holder.SaveableStateProvider(tab) {
                    if (tab != 0 && data.kinds.isEmpty()) Box(Modifier.padding(18.dp)) { DisabledCard(showSettings) }
                    else when (tab) {
                        0 -> Home(data, now, pulse, model, csv, showSettings)
                        1 -> CalendarScreen(data, today, model)
                        2 -> Statistics(data, now, csv, showSettings, statsScroll,saveReport)
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                notices.forEach { item ->
                    key(item.key) { Feedback(item, Modifier) { model.undo(item) } }
                }
            }
            pending?.let { file ->
                if (state != null) RestoreDialog(file,state,model::restore) { model.pendingRestore.value = null }
            }
        }
    }
}

@Composable
private fun BottomTabs(tab: Int, onSelect: (Int) -> Unit) {
    Surface(color = paint.card, shadowElevation = 5.dp) {
        NavigationBar(
            containerColor = paint.card, tonalElevation = 0.dp,
            windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
        ) {
            listOf("首页", "日历", "统计").forEachIndexed { index, title ->
                NavigationBarItem(
                    selected = tab == index, onClick = { onSelect(index) },
                    icon = {
                        when (index) {
                            0 -> Icon(Icons.Rounded.Home, null)
                            1 -> Icon(Icons.Rounded.CalendarMonth, null)
                            else -> Icon(Icons.Rounded.BarChart, null)
                        }
                    },
                    label = { Text(title, fontSize = 13.sp, fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Medium) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = paint.accent, unselectedIconColor = paint.muted,
                        selectedTextColor = paint.accent, unselectedTextColor = paint.muted, indicatorColor = paint.tint
                    )
                )
            }
        }
    }
}

@Composable
private fun Feedback(notice: Notice, modifier: Modifier, onUndo: () -> Unit) {
    val limit = (UNDO_MS / 1000).toInt()
    var seconds by remember { mutableIntStateOf(limit) }
    LaunchedEffect(notice) {
        while (notice.undo.isNotEmpty() && seconds > 0) {
            seconds = ((UNDO_MS + 999 - (SystemClock.elapsedRealtime() - notice.since)) / 1000).toInt().coerceIn(0, limit)
            delay(100)
        }
    }
    if (seconds == 0) return
    Surface(
        modifier.padding(horizontal = 13.dp,vertical = 3.dp).widthIn(max = 430.dp).semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(20.dp), color = paint.ink, contentColor = paint.paper, shadowElevation = 5.dp
    ) {
        Row(Modifier.padding(start = 18.dp, end = 10.dp).heightIn(min = 54.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (notice.error) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle, null, Modifier.size(19.dp))
            Text(notice.message, Modifier.padding(horizontal = 10.dp).weight(1f, fill = false), fontSize = 14.sp)
            if (notice.undo.isNotEmpty()) {
                TextButton(onClick = onUndo, colors = ButtonDefaults.textButtonColors(contentColor = paint.paper)) {
                    Text("撤销 ${seconds}秒", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
