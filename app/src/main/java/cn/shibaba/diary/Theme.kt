package cn.shibaba.diary

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight.Companion.Bold
import androidx.compose.ui.text.font.FontWeight.Companion.SemiBold
import androidx.compose.ui.text.font.FontWeight.Companion.Medium
import androidx.compose.ui.text.font.FontWeight.Companion.ExtraBold
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class Palette(
    val paper: Color, val card: Color, val ink: Color, val muted: Color, val line: Color,
    val accent: Color, val caramel: Color, val honey: Color, val tint: Color,
    val sage: Color, val mint: Color, val night: Boolean
)

internal val dayPalette = Palette(
    Color(0xFFF8F8F6), Color.White, Color(0xFF252525), Color(0xFF686D6D), Color(0xFFE6E9E6),
    Color(0xFF14685C), Color(0xFFB9825A), Color(0xFFDAEFE8), Color(0xFFE2F3ED),
    Color(0xFF096952), Color(0xFFDCF6ED), false
)
internal val nightPalette = Palette(
    Color(0xFF161B1B), Color(0xFF232A2A), Color(0xFFF4F4F0), Color(0xFFB6BFBC), Color(0xFF394441),
    Color(0xFF91DFCE), Color(0xFFE6A979), Color(0xFF31544F), Color(0xFF24433E),
    Color(0xFF86E2CA), Color(0xFF1B483E), true
)
private val LocalPalette = staticCompositionLocalOf { dayPalette }
val paint: Palette @Composable get() = LocalPalette.current

@Composable
fun DiaryTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.DARK -> true
        Appearance.LIGHT -> false
        Appearance.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = if (dark) nightPalette else dayPalette
    val scheme = if (colors.night) darkColorScheme() else lightColorScheme()
    CompositionLocalProvider(LocalPalette provides colors) {
        MaterialTheme(
            colorScheme = scheme.copy(
                primary = colors.accent, onPrimary = colors.paper, background = colors.paper,
                onBackground = colors.ink, surface = colors.card, onSurface = colors.ink,
                surfaceContainerHigh = colors.card, onSurfaceVariant = colors.muted,
                outline = colors.muted, outlineVariant = colors.line, surfaceVariant = colors.line,
                primaryContainer = colors.tint, onPrimaryContainer = colors.accent,
                secondaryContainer = colors.honey, onSecondaryContainer = colors.ink
            ),
            content = content
        )
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 28.sp, fontWeight = ExtraBold, color = paint.ink, letterSpacing = 1.sp)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, fontSize = 13.sp, color = paint.muted)
        }
        actions()
    }
}

@Composable
fun IconCircle(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick, modifier = Modifier.size(44.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = paint.card, contentColor = paint.ink)
    ) {
        Icon(icon, label, Modifier.size(22.dp))
    }
}

@Composable
fun Paper(
    modifier: Modifier = Modifier,
    color: Color = paint.card,
    padding: Int = 18,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), color = color,
        contentColor = paint.ink, shadowElevation = if (paint.night) 0.dp else 2.dp
    ) {
        Column(Modifier.padding(padding.dp), content = content)
    }
}

@Composable
fun Section(title: String, desc: String? = null) {
    Text(title, fontSize = 17.sp, color = paint.ink, fontWeight = Bold)
    if (desc != null) {
        Spacer(Modifier.height(5.dp))
        Note(desc)
    }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = paint.muted, fontSize = 13.sp, lineHeight = 20.sp)
}

@Composable
fun Badge(text: String, green: Boolean = false) {
    Text(text, Modifier.clip(CircleShape).background(if (green) paint.mint else paint.tint)
        .padding(horizontal = 10.dp, vertical = 5.dp),
        color = if (green) paint.sage else paint.accent, fontWeight = Medium, fontSize = 12.sp)
}

@Composable
fun EmptyCard(title: String, desc: String, action: String? = null, onAction: () -> Unit = {},
              kind: Kind? = null, icon: ImageVector = Icons.Rounded.Add) {
    Paper {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (kind == null) Image(painterResource(if (paint.night) R.drawable.brand_dark else R.drawable.brand_mark),
                null,Modifier.size(64.dp))
            else Mascot(kind,Modifier.size(76.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = Bold, fontSize = 17.sp)
            Spacer(Modifier.height(5.dp))
            Text(desc, color = paint.muted, textAlign = TextAlign.Center, fontSize = 13.sp)
            if (action != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = onAction) {
                    Icon(icon, null, Modifier.size(18.dp))
                    Text(action)
                }
            }
        }
    }
}

val Palette.blue get() = if (night) Color(0xFF90CAFF) else Color(0xFF185F9C)
val Palette.water get() = if (night) Color(0xFF65BAEF) else Color(0xFF559FE4)
val Palette.mist get() = if (night) Color(0xFF1E3A50) else Color(0xFFE5F2FF)
fun Palette.tone(kind: Kind) = when (kind) {
    Kind.STOOL -> if (night) Color(0xFFF7BE94) else Color(0xFF864A25)
    Kind.URINE -> blue
    Kind.SHOWER -> sage
}
fun Palette.soft(kind: Kind) = when (kind) {
    Kind.STOOL -> if (night) Color(0xFF50382B) else Color(0xFFF8EADC)
    Kind.URINE -> mist
    Kind.SHOWER -> mint
}
fun Palette.bar(kind: Kind) = when (kind) {
    Kind.STOOL -> caramel
    Kind.URINE -> water
    Kind.SHOWER -> if (night) Color(0xFF5FD1B1) else Color(0xFF46BFA0)
}

val Kind.art get() = when (this) {
    Kind.STOOL -> R.drawable.mascot
    Kind.URINE -> R.drawable.drop
    Kind.SHOWER -> R.drawable.shower
}

@Composable
fun Mascot(kind: Kind, modifier: Modifier = Modifier) {
    Image(painterResource(kind.art), null, modifier)
}

@Composable
fun CategoryPicker(kinds: List<Kind>, first: String, selected: Kind?, choose: (Kind?) -> Unit) {
    val choices = listOf(null) + kinds
    Choices(choices.map { it?.label ?: first },choices.indexOf(selected),colors = choices) { choose(choices[it]) }
}

@Composable
fun Choices(labels: List<String>, selected: Int, modifier: Modifier = Modifier,
            colors: List<Kind?> = emptyList(), onSelect: (Int) -> Unit) {
    val iconsFit = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 356 &&
        androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.2f
    Row(modifier.fillMaxWidth().background(paint.card, RoundedCornerShape(19.dp)).padding(4.dp)) {
        labels.forEachIndexed { index, label ->
            val kind = colors.getOrNull(index)
            val picked = selected == index
            Row(Modifier.weight(1f).clip(RoundedCornerShape(15.dp))
                .background(if (picked) kind?.let { paint.soft(it) } ?: paint.tint else paint.card)
                .clickable(role = Role.RadioButton) { onSelect(index) }.semantics { this.selected = picked }
                .heightIn(min = 40.dp).padding(vertical = 5.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (kind != null && iconsFit) Mascot(kind, Modifier.size(21.dp).padding(end = 2.dp))
                Text(label, color = if (picked) kind?.let { paint.tone(it) } ?: paint.accent else paint.muted,
                    fontWeight = if (picked) Bold else Medium, fontSize = 14.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
