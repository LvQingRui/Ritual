package cn.shibaba.diary

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import androidx.compose.ui.graphics.toArgb
import java.io.OutputStream
import kotlin.math.roundToInt

/** Draw a self-contained, fixed-width print layout. No window screenshot or network service. */
fun drawReport(context: Context, report: LifeReport, output: OutputStream) {
    require(report.recorded && report.items.isNotEmpty())
    val config = Configuration(context.resources.configuration)
    config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
    val paper = context.createConfigurationContext(config)
    val height = 1660 + report.insights.size * 92
    val bitmap = Bitmap.createBitmap(1080,height,Bitmap.Config.ARGB_8888)
    try {
        ReportPage(paper,Canvas(bitmap)).draw(report)
        check(bitmap.compress(Bitmap.CompressFormat.PNG,100,output))
    } finally {
        bitmap.recycle()
    }
}

private class ReportPage(val context: Context,val canvas: Canvas) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val c = dayPalette
    private val ink = c.ink.toArgb()
    private val muted = c.muted.toArgb()
    private val green = c.accent.toArgb()
    private val mid = Paint.Align.CENTER
    private val right = Paint.Align.RIGHT

    private fun text(s: String,x: Float,y: Float,size: Float,color: Int = ink,bold: Boolean = false,
                     align: Paint.Align = Paint.Align.LEFT,max: Float = 870f) {
        p.typeface = Typeface.DEFAULT
        p.textAlign = align
        p.textSize = size
        p.color = color
        p.isFakeBoldText = bold
        val width = p.measureText(s)
        if (width > max) p.textSize = size*max/width
        canvas.drawText(s,x,y,p)
        p.isFakeBoldText = false
    }

    private fun rect(x: Float,y: Float,w: Float,h: Float,color: Int,r: Float = 38f) {
        p.color = color
        canvas.drawRoundRect(x,y,x+w,y+h,r,r,p)
    }

    private fun icon(id: Int,x: Float,y: Float,size: Int) {
        val left = x.roundToInt()-size/2
        val top = y.roundToInt()-size/2
        checkNotNull(context.getDrawable(id)).mutate().apply {
            setBounds(left,top,left+size,top+size)
            draw(canvas)
        }
    }

    fun draw(report: LifeReport) {
        canvas.drawColor(c.paper.toArgb())
        p.color = c.tint.toArgb()
        canvas.drawCircle(1004f,5f,282f,p)
        p.color = 0xFFFFE3B8.toInt()
        canvas.drawCircle(846f,249f,21f,p)
        icon(R.drawable.brand_mark,102f,98f,78)
        text("仪式感  Ritual",160f,111f,35f,green,true)
        val start = report.span.start
        val issue = if (report.cycle == Cycle.WEEK) {
            val iso = java.time.temporal.WeekFields.ISO
            "${start.get(iso.weekBasedYear())}  /  第 ${start.get(iso.weekOfWeekBasedYear())} 周"
        } else "${start.year}  /  ${start.monthValue.two()} 月"
        text(issue,991f,111f,31f,green,true,right)
        text(report.title,70f,233f,75f,ink,true)
        text(report.periodLabel,73f,306f,39f,muted)
        val col = 960f / report.items.size
        report.items.forEachIndexed { i,r ->
            val x = 60f + i*col
            val center = x+col/2
            val tone = c.tone(r.kind).toArgb()
            rect(x+8,365f,col-16,357f,c.soft(r.kind).toArgb())
            icon(r.kind.art,center,456f,124)
            text(r.kind.label,center,555f,35f,tone,true,mid)
            text(report.total(r),center,630f,if (r.observed == 0) 50f else 61f,tone,true,mid,col-54)
            text(report.comparison(r),center,686f,30f,tone,false,mid,col-48)
        }
        rect(68f,756f,944f,410f,Color.WHITE)
        text("每天的节奏",113f,838f,43f,ink,true)
        text("按颜色区分记录次数",961f,834f,27f,muted,false,right)
        val days = report.span.days
        val totals = List(days) { day ->
            report.items.sumOf { it.daily[report.span.start.plusDays(day.toLong())] ?: 0 }
        }
        val max = totals.max().coerceAtLeast(1)
        val gap = 842f/days
        val width = minOf(48f,gap*.68f)
        val base = 1073f
        for (i in totals.indices) {
            val date = report.span.start.plusDays(i.toLong())
            val x = 119f + gap*(i+.5f)
            var y = base
            rect(x-width/2,899f,width,174f,c.paper.toArgb(),width*.38f)
            val total = totals[i]
            for (r in report.items) {
                val n = r.daily[date] ?: continue
                if (n == 0) continue
                val h = n * 174f/max
                y -= h
                rect(x-width/2,y,width,h,c.bar(r.kind).toArgb(),minOf(width*.36f,h/3))
            }
            if (days <= 8 && report.items.any { date in it.daily }) text("$total",x,y-12f,28f,ink,true,mid)
            if (days <= 8 || i%5 == 0 && days-i > 2 || i == days-1) {
                text(if (report.cycle == Cycle.WEEK) date.weekName() else "${date.dayOfMonth}日",x,1125f,26f,muted,false,mid)
            }
        }
        val block = 92f*report.insights.size
        rect(68f,1198f,944f,block+137f,Color.WHITE)
        text("生活片段",113f,1279f,43f,ink,true)
        report.insights.forEachIndexed { i,insight ->
            val y = 1365f+i*92
            val kind = insight.kind
            p.color = c.bar(kind).toArgb()
            canvas.drawCircle(124f,y-12,10f,p)
            text(insight.title,154f,y,34f,muted,max = 365f)
            text(insight.text,960f,y,37f,c.tone(kind).toArgb(),true,right,423f)
            if (i < report.insights.lastIndex) rect(116f,y+30f,845f,2f,c.line.toArgb(),1f)
        }
        val footer = 1370f+block
        rect(68f,footer,944f,170f,green)
        text(report.summary,115f,footer+72,39f,Color.WHITE,true,max = 850f)
        text(report.footnote,115f,footer+128,27f,0xFFD2F8EE.toInt(),max = 850f)
        text("仪式感   ·   Ritual",540f,footer+245,30f,green,true,mid)
    }
}
