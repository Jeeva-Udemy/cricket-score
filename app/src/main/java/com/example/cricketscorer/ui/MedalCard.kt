package com.example.cricketscorer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The first three players of a ranking. The web page draws the same cards (medalCard in index.html).
 * The colours are the same in dark mode: metal stays metal, with dark text on it.
 */
internal enum class Medal(
    val place: String, val ending: String, val label: String,
    val dark: Color, val mid: Color, val light: Color, val ink: Color, val quiet: Color
) {
    GOLD("1", "st", "GOLD", Color(0xFFB98A1E), Color(0xFFDCB140), Color(0xFFFBEB9E), Color(0xFF2E2100), Color(0xFF4A3700)),
    SILVER("2", "nd", "SILVER", Color(0xFF9DA5AA), Color(0xFFC3C9CD), Color(0xFFF4F6F7), Color(0xFF1B2326), Color(0xFF333D42)),
    BRONZE("3", "rd", "BRONZE", Color(0xFFC17D4F), Color(0xFFD39568), Color(0xFFF3CBA9), Color(0xFF2C1403), Color(0xFF451F07));

    companion object {
        /** Null from the 4th place on. */
        fun of(rank: Int): Medal? = entries.getOrNull(rank - 1)
    }
}

private val CardShape = RoundedCornerShape(16.dp)

/** Metal card with the medal at the top left; [content] keeps [MedalSpace] free for it. */
@Composable
internal fun MedalCard(medal: Medal, content: @Composable () -> Unit) {
    // The paper bits of the gold card fly a little outside it, so they are drawn before clipping.
    Box(Modifier.fillMaxWidth().drawBehind { if (medal == Medal.GOLD) paperBits() }) {
        Box(Modifier.fillMaxWidth().clip(CardShape).drawBehind { metal(medal) }) {
            CompositionLocalProvider(LocalContentColor provides medal.ink) { content() }
            MedalPicture(medal, Modifier.padding(start = 8.dp))
        }
    }
}

/** Width a card's first line leaves free at its start, and its least height, for the medal. */
internal val MedalSpace = 50.dp
internal val MedalHeight = 74.dp

@Composable
private fun MedalPicture(medal: Medal, modifier: Modifier) {
    // Sized in dp, not sp: the text is part of the picture and must stay inside it.
    val density = LocalDensity.current
    fun text(size: Float) = with(density) { size.dp.toSp() }
    Box(modifier.size(52.dp, 84.dp).clearAndSetSemantics { contentDescription = "${medal.place}${medal.ending} place" }) {
        Canvas(Modifier.size(52.dp, 84.dp)) { medalShape(medal) }
        Text(
            buildAnnotatedString {
                append(medal.place)
                withStyle(SpanStyle(fontSize = text(8f))) { append(medal.ending) }
            },
            Modifier.align(Alignment.TopCenter).offset(y = 35.dp), color = medal.ink,
            fontSize = text(16f), lineHeight = text(20f), fontWeight = FontWeight.Black, maxLines = 1
        )
        Text(
            medal.label, Modifier.align(Alignment.TopCenter).offset(y = 57.dp), color = medal.ink,
            fontSize = text(8.5f), lineHeight = text(12f), letterSpacing = text(0f), fontWeight = FontWeight.Black, maxLines = 1, softWrap = false
        )
    }
}

/** Five small stars beside the name of the first player. */
@Composable
internal fun GoldStars(modifier: Modifier = Modifier) {
    Canvas(modifier.size(76.dp, 16.dp)) {
        val u = 1.dp.toPx()
        listOf(Triple(6f, 10f, 4.5f), Triple(21f, 9f, 6f), Triple(38f, 8f, 8f), Triple(55f, 9f, 6f), Triple(70f, 10f, 4.5f))
            .forEach { (x, y, r) -> drawPath(star(x * u, y * u, r * u, 5, 0.45f), Color(0xFF8A6208)) }
    }
}

private fun star(x: Float, y: Float, radius: Float, points: Int, inner: Float): Path = Path().apply {
    for (i in 0 until points * 2) {
        val angle = PI * (i.toDouble() / points - 0.5)
        val r = if (i % 2 == 0) radius else radius * inner
        val px = x + r * cos(angle).toFloat()
        val py = y + r * sin(angle).toFloat()
        if (i == 0) moveTo(px, py) else lineTo(px, py)
    }
    close()
}

/** Closed shape through the points x1, y1, x2, y2, ... each times [u]. */
private fun shapeOf(u: Float, vararg xy: Float): Path = Path().apply {
    for (i in xy.indices step 2) if (i == 0) moveTo(xy[0] * u, xy[1] * u) else lineTo(xy[i] * u, xy[i + 1] * u)
    close()
}

private fun DrawScope.metal(medal: Medal) {
    val u = 1.dp.toPx()
    drawRect(
        Brush.linearGradient(
            0f to medal.mid, 0.3f to medal.light, 0.48f to medal.mid, 0.66f to medal.light, 1f to medal.mid,
            start = Offset.Zero, end = Offset(size.width, size.width * 0.4f)
        )
    )
    if (medal == Medal.GOLD) {
        // A ribbon over two corners.
        val w = size.width
        val h = size.height
        fun ribbon(x: (Float) -> Float, y: (Float) -> Float) {
            val band = Path().apply {
                moveTo(x(20 * u), y(0f)); lineTo(x(34 * u), y(0f)); lineTo(x(0f), y(34 * u)); lineTo(x(0f), y(20 * u)); close()
            }
            drawPath(band, Color(0xFFE9C85C))
            drawPath(band, Color(0xFF9A6F10), style = Stroke(u))
        }
        ribbon({ w - it }, { it })
        ribbon({ it }, { h - it })
    }
    if (medal == Medal.SILVER) {
        val w = size.width
        val h = size.height
        listOf(
            Triple(w - 18 * u, 17 * u, 9f), Triple(w - 32 * u, 12 * u, 5f),
            Triple(15 * u, h - 30 * u, 8f), Triple(24 * u, h - 15 * u, 5f)
        ).forEach { (x, y, r) -> drawPath(star(x, y, r * u, 4, 0.2f), Color.White) }
    }
    fun frame(inset: Float, radius: Float, width: Float, color: Color) = drawRoundRect(
        color, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(radius), Stroke(width)
    )
    frame(u, 15 * u, 2 * u, medal.dark)
    frame(5 * u, 11 * u, u, medal.light)
}

/** Drawn on 52 x 84, the numbers of medalSvg in index.html. */
private fun DrawScope.medalShape(medal: Medal) {
    val u = 1.dp.toPx()
    val edge = medal.quiet.copy(alpha = 0.55f)
    fun piece(path: Path) {
        drawPath(path, medal.mid)
        drawPath(path, edge, style = Stroke(0.8f * u))
    }
    fun bothSides(draw: DrawScope.() -> Unit) {
        scale(scaleX = -1f, scaleY = 1f, pivot = Offset(26 * u, 42 * u)) { draw() }
        draw()
    }
    bothSides { piece(shapeOf(u, 14f, 62f, 10f, 83f, 17f, 78f, 23f, 84f, 25f, 64f)) }
    bothSides {
        piece(shapeOf(u, 6f, 0f, 18f, 0f, 31f, 28f, 21f, 32f))
        drawLine(medal.light, Offset(10 * u, 0f), Offset(23.5f * u, 30.5f * u), 1.4f * u)
        drawLine(medal.light, Offset(14 * u, 0f), Offset(27 * u, 29.5f * u), 1.4f * u)
    }
    val centre = Offset(26 * u, 48 * u)
    for (k in 0 until 18) {
        val angle = k * PI / 9
        drawCircle(medal.dark, 3.6f * u, Offset(centre.x + 19 * u * cos(angle).toFloat(), centre.y + 19 * u * sin(angle).toFloat()))
    }
    drawCircle(medal.mid, 19 * u, centre)
    drawCircle(medal.light, 15.5f * u, centre)
    drawCircle(medal.dark, 15.5f * u, centre, style = Stroke(1.2f * u))
    val at = Offset(4 * u, 56 * u)
    val banner = Size(44 * u, 12 * u)
    drawRoundRect(medal.light, at, banner, CornerRadius(3 * u))
    drawRoundRect(medal.dark, at, banner, CornerRadius(3 * u), Stroke(u))
}

/** Place as a part of the card's width and height, how far it is turned, light or dark gold. */
private class Bit(val x: Float, val y: Float, val turn: Float, val light: Boolean)

private val Bits = listOf(
    Bit(0.02f, 0f, 20f, false), Bit(0.09f, 0f, 70f, true), Bit(0.16f, 0f, -30f, false), Bit(0.81f, 0f, 40f, true),
    Bit(0.89f, 0f, -20f, false), Bit(0.97f, 0f, 60f, false), Bit(0f, 0.2f, 50f, true), Bit(0f, 0.46f, -30f, false),
    Bit(0f, 0.74f, 15f, true), Bit(1f, 0.26f, -40f, false), Bit(1f, 0.52f, 30f, true), Bit(1f, 0.8f, -10f, false)
)

private fun DrawScope.paperBits() {
    val u = 1.dp.toPx()
    val gap = 6 * u
    Bits.forEach { b ->
        val centre = Offset(
            when (b.x) { 0f -> -gap; 1f -> size.width + gap; else -> size.width * b.x },
            if (b.y == 0f) -5 * u else size.height * b.y
        )
        rotate(b.turn, centre) {
            drawRoundRect(
                if (b.light) Color(0xFFF0CF63) else Color(0xFFC79A2B),
                Offset(centre.x - 4 * u, centre.y - 2 * u), Size(8 * u, 4 * u), CornerRadius(u)
            )
        }
    }
}
