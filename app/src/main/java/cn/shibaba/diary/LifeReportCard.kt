package cn.shibaba.diary

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.time.LocalDate

@Composable
fun ReportCard(data: DiaryData,today: LocalDate,span: Span,initial: Cycle,save: (LifeReport) -> Unit) {
    var cycle by rememberSaveable { mutableStateOf(initial) }
    var anchor by rememberSaveable { mutableStateOf(minOf(today,span.end)) }
    var dialog by rememberSaveable { mutableStateOf(false) }
    val report = remember(data,cycle,anchor,today) { LifeReport(data,cycle,anchor,today) }
    val first = report.span.start
    val next = cycle.unit.shift(first,1)
    if (dialog) DateDialog("选择${cycle.label}内任意一天",anchor,today,{ dialog = false }) {
        anchor = it
        dialog = false
    }
    Paper(padding = 15) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(report.title,Modifier.weight(1f),fontSize = 18.sp,fontWeight = FontWeight.Bold)
            Choices(listOf("周报","月报"),cycle.ordinal,Modifier.width(130.dp)) { cycle = Cycle.entries[it] }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { anchor = first.minusDays(1) },enabled = first > LocalDate.of(1900,1,1)) {
                Icon(Icons.Rounded.ChevronLeft,"前一${cycle.label}报告")
            }
            Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { dialog = true }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.Center) {
                Text(report.periodLabel,fontSize = 14.sp,fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f,fill = false),textAlign = TextAlign.Center)
                Icon(Icons.Rounded.ExpandMore,"选择报告日期",Modifier.size(17.dp))
            }
            IconButton(onClick = { anchor = next },enabled = next <= today) {
                Icon(Icons.Rounded.ChevronRight,"后一${cycle.label}报告")
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            report.items.forEach { r ->
                Column(Modifier.weight(1f).fillMaxHeight().background(paint.soft(r.kind),RoundedCornerShape(18.dp))
                    .padding(horizontal = 3.dp,vertical = 12.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                    Mascot(r.kind,Modifier.size(38.dp))
                    Text(r.kind.label,color = paint.tone(r.kind),fontSize = 13.sp)
                    Text(report.total(r),fontSize = if (r.observed > 0) 21.sp else 17.sp,fontWeight = FontWeight.Bold,
                        color = paint.tone(r.kind),modifier = Modifier.heightIn(min = 30.dp))
                    Text(report.comparison(r),fontSize = 12.sp,color = paint.tone(r.kind),textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        report.insights.forEach { DataRow(it.title,it.text,it.kind) }
        Text(report.summary,Modifier.padding(vertical = 8.dp),fontSize = 15.sp,lineHeight = 22.sp,
            color = paint.accent,fontWeight = FontWeight.Medium)
        Note(report.footnote)
        Spacer(Modifier.height(13.dp))
        Button(onClick = { save(report) },modifier = Modifier.fillMaxWidth().heightIn(min = 47.dp),enabled = report.recorded) {
            Icon(Icons.Rounded.SaveAlt,null,Modifier.size(19.dp))
            Text("  保存${cycle.label}报长图",fontWeight = FontWeight.Bold)
        }
    }
}
