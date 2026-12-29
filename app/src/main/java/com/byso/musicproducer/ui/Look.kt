package com.byso.musicproducer.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.byso.musicproducer.mix.Role as Part

/** The bright, raised look from the approved mixer mock-up. */
internal object M {
    val Bg = Color(0xFFEEF3FF); val Ink = Color(0xFF17213F); val Soft = Color(0xFF3B4870); val Tray = Color(0xFFDDE5F6); val TrayTop = Color(0xFFBCC9E6); val Lane = Color(0xFFC9D5EE)
    val Pink = Color(0xFFE11D63); val Blue = Color(0xFF1257D6); val Green = Color(0xFF0B7A4B); val Red = Color(0xFFC8143C); val Sun = Color(0xFFFFC62E); val Hot = Color(0xFFFF7A00)
    fun part(r: Part) = when (r) { Part.TUNE -> Color(0xFFD81B60); Part.ALONG -> Color(0xFF9C27B0); Part.CHORDS -> Color(0xFF1257D6); Part.LONG -> Color(0xFF0E6F85); Part.BASS -> Color(0xFF6D3BD1); Part.DRUMS -> Color(0xFFC2410C); Part.SHAKE -> Color(0xFF8A6100) }
}

private fun icon(d: String, fill: Boolean = false) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
    val ink = SolidColor(Color.Black)
    if (fill) addPath(addPathNodes(d), fill = ink) else addPath(addPathNodes(d), stroke = ink, strokeLineWidth = 2.4f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}.build()

internal object Ic {
    val Note = icon("M9 18V5l11-2v13M3 18a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M14 16a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    val Add = icon("M12 4v16M4 12h16"); val Undo = icon("M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3"); val Play = icon("M7 4v16l13-8z", true); val Pause = icon("M6 5h4v14H6zM14 5h4v14h-4z", true)
    val Film = icon("M4 5h16v14H4zM8 5v14M16 5v14M4 9h4M4 15h4M16 9h4M16 15h4"); val Down = icon("M6 9l6 6l6-6"); val Up = icon("M6 15l6-6l6 6"); val Bin = icon("M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13")
    val Loud = icon("M4 9v6h4l5 4V5L8 9zM17 9a4 4 0 0 1 0 6"); val Quiet = icon("M4 9v6h4l5 4V5L8 9zM17 9l5 6M22 9l-5 6"); val Save = icon("M12 4v11M7 11l5 5l5-5M4 20h16"); val Pen = icon("M4 20l4-1L20 7l-3-3L5 16z")
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(lightColorScheme(primary = M.Pink, secondary = M.Blue, background = M.Bg, onBackground = M.Ink, surface = Color.White, onSurface = M.Ink), content = content)

fun Color.darker(f: Float = 0.72f) = Color(red * f, green * f, blue * f, alpha)
private fun Color.over(b: Color) = Color(red * alpha + b.red * (1 - alpha), green * alpha + b.green * (1 - alpha), blue * alpha + b.blue * (1 - alpha))

@Composable
internal fun Modifier.tap(f: () -> Unit): Modifier { val g by rememberUpdatedState(f); return pointerInput(Unit) { detectTapGestures { g() } } }

/** Raised button. [active] fills it with a colour; otherwise it is a light knob. */
@Composable
internal fun Knob(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, text: String? = null, active: Color? = null, height: Dp = 48.dp, size: Int = 15, state: String? = null) {
    val face = active ?: Color(0xFFF7F9FF); val ink = if (active == null || active == M.Sun) M.Ink else Color.White; val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.padding(bottom = 3.dp).heightIn(min = height)
            .drawBehind { drawRoundRect(face.darker(if (active != null) 0.68f else 0.8f), Offset(0f, 3.dp.toPx()), this.size, CornerRadius(16.dp.toPx())) }
            .clip(shape).background(Brush.verticalGradient(0f to Color.White.copy(alpha = if (active != null) 0.35f else 1f).over(face), 0.3f to face, 1f to face.darker(0.95f)))
            .semantics { contentDescription = label; role = Role.Button; if (state != null) stateDescription = state; onClick { onClick(); true } }
            .tap(onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = ink)
            if (text != null) Text(text, color = ink, fontSize = size.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(modifier.fillMaxWidth(), RoundedCornerShape(22.dp), Color.White, shadowElevation = 5.dp) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
/** Sunken tray, darker along the top edge. */
@Composable
internal fun Sunk(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brush.verticalGradient(0f to M.TrayTop, 0.1f to M.Tray, 1f to M.Tray)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
)
@Composable internal fun Label(t: String, size: Int = 16, color: Color = M.Ink, modifier: Modifier = Modifier, lines: Int = 3) = Text(t, modifier, color = color, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, maxLines = lines, overflow = TextOverflow.Ellipsis)
@Composable internal fun Small(t: String, modifier: Modifier = Modifier, color: Color = M.Soft) = Text(t, modifier, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
@Composable internal fun Bar(progress: Float, color: Color = M.Hot) = Box(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(M.TrayTop)) { Box(Modifier.fillMaxWidth(progress.coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(color)) }

fun clock(frames: Long): String { val s = frames / com.byso.musicproducer.audio.RATE; return "%d:%02d".format(s / 60, s % 60) }
fun spoken(ms: Long): String { val s = ms / 1000; return if (s < 60) "$s sec" else if (s < 600) "${s / 60} min ${s % 60} sec" else "${(s + 30) / 60} min" }
fun toast(ctx: Context, text: String) = androidx.core.content.ContextCompat.getMainExecutor(ctx).execute { Toast.makeText(ctx, text, Toast.LENGTH_LONG).show() }
