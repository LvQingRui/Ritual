package cn.shibaba.diary

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.ui.graphics.toArgb
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*

class MediumWidget : DiaryWidget()
class TodayWidget : DiaryWidget()
class StoolWidget : DiaryWidget()
class UrineWidget : DiaryWidget()
class ShowerWidget : DiaryWidget()

enum class WidgetStyle(val title: String,val size: String,val provider: Class<out DiaryWidget>,
                       val layout: Int,vararg val kinds: Kind) {
    TODAY("今日卡片","4 × 2",TodayWidget::class.java,R.layout.widget_today,*Kind.entries.toTypedArray()),
    MEDIUM("快捷记录","4 × 1",MediumWidget::class.java,R.layout.widget_medium,*Kind.entries.toTypedArray()),
    COMPACT("迷你双项","2 × 1",DiaryWidget::class.java,R.layout.widget,Kind.STOOL,Kind.URINE),
    STOOL("单项排便","1 × 1",StoolWidget::class.java,R.layout.widget_stool,Kind.STOOL),
    URINE("单项排尿","1 × 1",UrineWidget::class.java,R.layout.widget_urine,Kind.URINE),
    SHOWER("单项洗澡","1 × 1",ShowerWidget::class.java,R.layout.widget_shower,Kind.SHOWER);

    fun shown(options: Options) = kinds.filter { it in options.visible }
    val detailed get() = this == TODAY || this == MEDIUM
}

open class DiaryWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.action ?: return
        if (command == AppWidgetManager.ACTION_APPWIDGET_DISABLED) {
            if (!isInstalled(context)) context.getSystemService(AlarmManager::class.java).cancel(action(context,MIDNIGHT))
            return
        }
        val type = when (command) {
            RECORD -> Action.STOOL
            URINATE -> Action.URINE
            SHOWER -> Action.SHOWER
            else -> null
        }
        if (type == null && command != UNDO && command !in setOf(
                MIDNIGHT, AppWidgetManager.ACTION_APPWIDGET_UPDATE, AppWidgetManager.ACTION_APPWIDGET_ENABLED,
                AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED, AppWidgetManager.ACTION_APPWIDGET_RESTORED,
                Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_CONFIGURATION_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED
            )) return
        val now = ZonedDateTime.now()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = (context.applicationContext as DiaryApp).store
                when {
                    type != null -> {
                        val opts = store.preferences()
                        if (type !in opts.actions) {
                            store.refreshWidget()
                            toast(context,"此项已在设置中隐藏")
                            return@launch
                        }
                        val entry = store.quick(now,type).singleOrNull()
                        if (entry == null) toast(context, if (opts.playful) "刚刚已经记过啦" else "刚刚已有记录")
                        else {
                            val item = UndoEntry(entry,SystemClock.elapsedRealtime() + UNDO_MS)
                            recent[entry.kind] = item
                            // An outstanding goAsync receiver can serialize subsequent launcher
                            // taps. Only the visual reset waits; finish the broadcast immediately.
                            resets.launch {
                                delay((item.until - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                                if (recent.remove(entry.kind,item)) {
                                    runCatching { store.refreshWidget() }
                                }
                            }
                            store.refreshWidget()
                            toast(context,if (opts.playful) "${type.label}记好啦！" else "已记录${type.label}")
                        }
                    }
                    command == UNDO -> {
                        val id = intent.getLongExtra("id",-1)
                        val item = recent.values.firstOrNull { it.row.id == id }
                        if (item != null && SystemClock.elapsedRealtime() < item.until &&
                            recent.remove(item.row.kind,item)) {
                            store.remove(listOf(item.row))
                            toast(context,"已撤销这次${item.row.kind.label}")
                        } else {
                            store.refreshWidget()
                            toast(context,"撤销已过期，可在日历里修改")
                        }
                    }
                    else -> store.refreshWidget()
                }
            } catch (_: Exception) {
                if (type != null || command == UNDO) toast(context,"请到仪式感检查记录")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun toast(context: Context, text: String) = withContext(Dispatchers.Main) {
        Toast.makeText(context,text,Toast.LENGTH_SHORT).show()
    }

    companion object {
        // Retain the original receiver and action so existing widgets continue working on upgrade.
        private const val RECORD = "cn.shibaba.diary.RECORD"
        private const val URINATE = "cn.shibaba.diary.URINATE"
        private const val SHOWER = "cn.shibaba.diary.SHOWER"
        private const val UNDO = "cn.shibaba.diary.UNDO"
        private const val MIDNIGHT = "cn.shibaba.diary.MIDNIGHT"
        private data class UndoEntry(val row: Entry, val until: Long)
        private val recent = ConcurrentHashMap<Kind,UndoEntry>()
        private val resets = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun action(context: Context, cmd: String, id: Long = 0L) = PendingIntent.getBroadcast(
            context, id.toInt(), Intent(context,DiaryWidget::class.java).setAction(cmd).putExtra("id",id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        private fun providers(context: Context) = WidgetStyle.entries.associateWith { ComponentName(context,it.provider) }

        fun isInstalled(context: Context) = providers(context).values.any {
            AppWidgetManager.getInstance(context).getAppWidgetIds(it).isNotEmpty()
        }

        suspend fun render(context: Context, dao: EntryDao) {
            val manager = AppWidgetManager.getInstance(context)
            val now = ZonedDateTime.now()
            val start = now.toLocalDate().toEpochDay() * 86_400_000L
            val options = dao.options()
            val privacy = options.privacy
            val dark = when (options.appearance) {
                Appearance.DARK -> true
                Appearance.LIGHT -> false
                Appearance.SYSTEM -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            }
            val palette = if (dark) nightPalette else dayPalette
            val counts = Kind.entries.associateWith { dao.countKind(it,start,start + 86_400_000L) }
            val elapsed = Kind.entries.associateWith { kind ->
                dao.latest(kind)?.let { now.toInstant().toEpochMilli() - it }
            }
            val undoable = recent.filterValues {
                SystemClock.elapsedRealtime() < it.until && dao.find(it.row.id) == it.row
            }
            providers(context).forEach { (style,provider) ->
                if (manager.getAppWidgetIds(provider).isEmpty()) return@forEach
                val views = RemoteViews(context.packageName,style.layout)
                val visible = style.shown(options)
                fun show(id: Int,on: Boolean) = views.setViewVisibility(id,if (on) View.VISIBLE else View.GONE)
                val bg = if (dark) R.drawable.widget_dark else R.drawable.widget_light
                views.setInt(R.id.widget_root,"setBackgroundResource",bg)
                views.setInt(R.id.widget_hidden,"setBackgroundResource",bg)
                show(R.id.widget_hidden,visible.isEmpty())
                views.setTextColor(R.id.widget_hidden,palette.muted.toArgb())
                show(R.id.widget_root,visible.isNotEmpty())
                if (style == WidgetStyle.TODAY) views.setTextColor(R.id.widget_title,palette.accent.toArgb())
                fun bind(kind: Kind, button: Int,label: Int,count: Int,age: Int,undo: Int,command: String) {
                    if (kind !in style.kinds) return
                    show(button,kind in visible)
                    if (kind !in visible) return
                    val pending = undoable[kind]
                    val amount = counts.getValue(kind)
                    val color = palette.tone(kind).toArgb()
                    views.setOnClickPendingIntent(button,action(context,command))
                    views.setTextColor(count,color)
                    views.setTextColor(undo,color)
                    views.setTextViewText(count,when {
                        privacy -> "轻点记录"
                        style.detailed -> "今日 $amount 次"
                        else -> "$amount 次"
                    })
                    show(undo,pending != null)
                    if (pending != null) {
                        views.setTextViewText(undo, if (style.detailed || privacy) "撤销" else "${amount}次 · 撤销")
                        views.setOnClickPendingIntent(undo, action(context,UNDO,pending.row.id))
                    }
                    show(count,style.detailed || pending == null)
                    if (style.detailed) {
                        views.setTextColor(label,color)
                        views.setTextColor(age,palette.muted.toArgb())
                        show(age,!privacy && pending == null)
                        val ms = elapsed[kind]
                        views.setTextViewText(age,when {
                            privacy -> ""
                            ms == null -> "暂无记录"
                            ms < 0 -> "请核对时间"
                            ms < 60_000 -> "刚刚"
                            ms < 3_600_000 -> "${ms / 60_000}分钟前"
                            ms < 86_400_000 -> "${ms / 3_600_000}小时前"
                            else -> "${ms / 86_400_000}天前"
                        })
                    }
                }
                bind(Kind.STOOL,R.id.stool_button,R.id.stool_label,R.id.stool_count,R.id.stool_elapsed,R.id.stool_undo,RECORD)
                bind(Kind.URINE,R.id.urine_button,R.id.urine_label,R.id.urine_count,R.id.urine_elapsed,R.id.urine_undo,URINATE)
                bind(Kind.SHOWER,R.id.shower_button,R.id.shower_label,R.id.shower_count,R.id.shower_elapsed,R.id.shower_undo,SHOWER)
                manager.updateAppWidget(provider,views)
            }
            val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            context.getSystemService(AlarmManager::class.java).setWindow(
                AlarmManager.RTC, next.toInstant().toEpochMilli(), 10 * 60_000L, action(context,MIDNIGHT)
            )
        }
    }
}
