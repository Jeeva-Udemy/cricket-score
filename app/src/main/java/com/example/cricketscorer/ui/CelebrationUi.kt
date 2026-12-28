package com.example.cricketscorer.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.stats.Celebration
import com.example.cricketscorer.stats.Milestones
import com.example.cricketscorer.stats.Moment
import com.example.cricketscorer.ui.theme.cricket
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

private const val BIG_MS = 2600
private const val SMALL_MS = 1000

/**
 * The moment to celebrate right now, or null. [balls]: every ball of match [matchId], null while
 * loading. Ends by itself.
 */
@Composable
internal fun rememberCelebration(matchId: Long, balls: List<BallEventEntity>?): Celebration? {
    val tracker = remember(matchId) { Milestones.Tracker() }
    var finished by remember(matchId) { mutableLongStateOf(-1L) }
    val now = remember(tracker, balls) { tracker.next(balls) }?.takeIf { it.ballId != finished }
    LaunchedEffect(now) {
        if (now != null) {
            delay((if (now.moment.big) BIG_MS else SMALL_MS).toLong())
            finished = now.ballId
        }
    }
    return now
}

private class Paper(random: Random) {
    val x = random.nextFloat()
    val start = random.nextFloat() * 0.35f
    val speed = 0.9f + random.nextFloat() * 0.8f
    val sway = 8f + random.nextFloat() * 22f
    val turn = random.nextFloat() * 360f
    val spin = 360f + random.nextFloat() * 720f
    val color = random.nextInt(5)
    val size = 7f + random.nextFloat() * 6f
}

/** Drawn over the match. It takes no taps, so scoring can go on right through it. */
@Composable
internal fun CelebrationOverlay(celebration: Celebration?) {
    if (celebration == null) return
    key(celebration.ballId) {
        val c = MaterialTheme.cricket
        val view = LocalView.current
        val big = celebration.moment.big
        val total = if (big) BIG_MS else SMALL_MS
        val time = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            if (big) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            time.animateTo(1f, tween(total, easing = LinearEasing))
        }
        val (fill, onFill) = when (celebration.moment) {
            Moment.FOUR, Moment.HAT_TRICK_FOURS -> c.four to c.onFour
            Moment.SIX, Moment.HAT_TRICK_SIXES -> c.six to c.onSix
            Moment.WICKET, Moment.HAT_TRICK_WICKETS, Moment.FIVE_WICKETS -> c.wicket to c.onWicket
            Moment.FIFTY, Moment.HUNDRED -> c.highlight to c.onHighlight
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (big) {
                val papers = remember { Random(celebration.ballId).let { r -> List(80) { Paper(r) } } }
                val colors = listOf(c.highlight, c.four, c.six, c.extra, c.wicket)
                Canvas(Modifier.fillMaxSize()) {
                    val t = time.value
                    papers.forEach { p ->
                        val fall = (t - p.start) * p.speed / 0.75f
                        if (fall > 0f && fall < 1.1f) {
                            val at = Offset(p.x * size.width + p.sway.dp.toPx() * sin(fall * 3f * PI.toFloat()), (fall * 1.1f - 0.05f) * size.height)
                            val w = p.size.dp.toPx()
                            rotate(p.turn + p.spin * fall, pivot = Offset(at.x + w / 2, at.y + w / 4)) {
                                drawRect(colors[p.color], topLeft = at, size = Size(w, w / 2))
                            }
                        }
                    }
                }
            }
            Surface(
                color = fill, contentColor = onFill, shape = MaterialTheme.shapes.extraLarge, shadowElevation = 10.dp,
                modifier = Modifier.padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }.graphicsLayer {
                    val ms = time.value * total
                    // Pops up a little too large, settles, and fades out at the end.
                    val pop = when {
                        ms < 160f -> 0.6f + 0.52f * (ms / 160f)
                        ms < 280f -> 1.12f - 0.12f * ((ms - 160f) / 120f)
                        else -> 1f
                    }
                    scaleX = pop
                    scaleY = pop
                    alpha = minOf(ms / 90f, (total - ms) / 220f, 1f).coerceAtLeast(0f)
                }
            ) {
                Column(Modifier.padding(horizontal = 28.dp, vertical = if (big) 20.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        celebration.title, textAlign = TextAlign.Center,
                        style = if (big) MaterialTheme.typography.displayLarge else MaterialTheme.typography.displayMedium
                    )
                    if (celebration.detail.isNotBlank()) Text(
                        celebration.detail, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold,
                        style = if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
                    )
                }
            }
        }
    }
}
