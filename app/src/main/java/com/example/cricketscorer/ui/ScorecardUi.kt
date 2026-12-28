package com.example.cricketscorer.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.BallEventEntity
import com.example.cricketscorer.data.InningsEntity
import com.example.cricketscorer.model.ExtraType
import com.example.cricketscorer.stats.ScorecardCalculator
import com.example.cricketscorer.ui.theme.cricket

// Scoreboard, scorecard and overs: the same on the scoring screen, live matches and old matches.

internal enum class BallKind { DOT, FOUR, SIX, WICKET, EXTRA }

internal fun ballKind(b: BallEventEntity): BallKind = when {
    b.isWicket -> BallKind.WICKET
    b.extraType != ExtraType.NONE -> BallKind.EXTRA
    b.runsScored == 4 && !b.isOverthrow -> BallKind.FOUR
    b.runsScored == 6 && !b.isOverthrow -> BallKind.SIX
    else -> BallKind.DOT
}

internal fun ballLabel(b: BallEventEntity): String {
    val more = if (b.runsScored > 0) "+${b.runsScored}" else ""
    return when {
        b.isWicket -> "W$more"
        b.extraType == ExtraType.WIDE -> "Wd$more"
        b.extraType == ExtraType.NO_BALL -> "Nb$more"
        b.extraType == ExtraType.BYE -> "B${b.runsScored}"
        b.extraType == ExtraType.LEG_BYE -> "Lb${b.runsScored}"
        b.extraType == ExtraType.PENALTY -> "P${b.extraRuns}"
        b.isOverthrow -> "${b.runsScored}ot"
        else -> b.runsScored.toString()
    }
}

/** "4", "6", "wide", "wicket"... for the Undo button. */
internal fun ballInWords(b: BallEventEntity): String = when {
    b.isWicket -> "wicket"
    b.extraType == ExtraType.WIDE -> "wide"
    b.extraType == ExtraType.NO_BALL -> "no ball"
    b.extraType == ExtraType.BYE -> "bye"
    b.extraType == ExtraType.LEG_BYE -> "leg bye"
    b.extraType == ExtraType.PENALTY -> "penalty"
    b.runsScored == 0 -> "dot ball"
    b.runsScored == 1 -> "1 run"
    else -> "${b.runsScored} runs"
}

private fun ballSentence(ball: BallEventEntity): String {
    val total = ball.runsScored + ball.extraRuns
    fun runs(n: Int) = if (n == 1) "1 run" else "$n runs"
    return when {
        ball.isWicket -> ScorecardCalculator.wicketLabel(ball)
        ball.extraType == ExtraType.WIDE -> "Wide, ${runs(total)}"
        ball.extraType == ExtraType.NO_BALL -> "No ball, ${runs(total)}"
        ball.extraType == ExtraType.BYE -> "Bye, ${runs(ball.runsScored)}"
        ball.extraType == ExtraType.LEG_BYE -> "Leg bye, ${runs(ball.runsScored)}"
        ball.extraType == ExtraType.PENALTY -> "Penalty, ${runs(ball.extraRuns)}"
        ball.isOverthrow -> "${runs(ball.runsScored)} with overthrow"
        else -> runs(ball.runsScored)
    }
}

@Composable
internal fun BallBadge(label: String, kind: BallKind) {
    val c = MaterialTheme.cricket
    val (fill, text) = when (kind) {
        BallKind.DOT -> c.dot to c.onDot
        BallKind.FOUR -> c.four to c.onFour
        BallKind.SIX -> c.six to c.onSix
        BallKind.WICKET -> c.wicket to c.onWicket
        BallKind.EXTRA -> c.extra to c.onExtra
    }
    Box(
        Modifier.defaultMinSize(minWidth = 34.dp, minHeight = 34.dp).background(fill, CircleShape).padding(horizontal = 7.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) { Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = text, maxLines = 1) }
}

/** For live summaries, which only carry the label ("4", "W", "Wd", "2b"). */
internal fun kindOfLabel(label: String): BallKind = when {
    label == "W" -> BallKind.WICKET
    label == "4" -> BallKind.FOUR
    label == "6" -> BallKind.SIX
    label.all { it.isDigit() } -> BallKind.DOT
    else -> BallKind.EXTRA
}

/** The dark score panel at the top of a match. */
@Composable
internal fun ScoreBoard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.cricket.board, contentColor = MaterialTheme.cricket.onBoard
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

/** "118/4", rolling to the new score when it changes. */
@Composable
internal fun RollingScore(score: String) {
    AnimatedContent(
        targetState = score,
        transitionSpec = {
            (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180))) togetherWith
                (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(120)))
        },
        label = "score"
    ) { Text(it, style = MaterialTheme.typography.displayLarge, maxLines = 1) }
}

/** One innings, ready to show. Built once per change with [scorecardOf]. */
@Immutable
internal class Scorecard(
    val innings: InningsEntity,
    val batting: List<ScorecardCalculator.BattingLine>,
    val bowling: List<ScorecardCalculator.BowlingLine>,
    val fallOfWickets: List<String>,
    val overs: List<Over>
) {
    @Immutable
    class Over(
        val number: Int, val bowler: String, val runs: Int, val wickets: Int,
        val totalRuns: Int, val totalWickets: Int, val balls: List<BallEventEntity>
    )
}

internal fun scorecardOf(innings: InningsEntity, balls: List<BallEventEntity>): Scorecard {
    var runs = 0
    var wickets = 0
    val falls = mutableListOf<String>()
    val overs = balls.groupBy { it.overNumber }.toSortedMap().map { (number, overBalls) ->
        overBalls.forEach { b ->
            runs += b.runsScored + b.extraRuns
            if (b.isWicket) {
                wickets++
                falls += "$runs/$wickets ${ScorecardCalculator.dismissedName(b)} ($number.${b.ballNumberInOver})"
            }
        }
        Scorecard.Over(
            number + 1, overBalls.first().bowlerName,
            overBalls.sumOf { it.runsScored + it.extraRuns }, overBalls.count { it.isWicket }, runs, wickets, overBalls
        )
    }
    return Scorecard(
        innings, ScorecardCalculator.battingLines(innings, balls), ScorecardCalculator.bowlingLines(balls), falls, overs.asReversed()
    )
}

@Composable
private fun TableRow(name: @Composable () -> Unit, cells: List<String>, bold: Boolean = false, boldCell: Int = -1) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { name() }
        cells.forEachIndexed { i, cell ->
            Text(
                cell, textAlign = TextAlign.End, maxLines = 1,
                style = if (bold) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                color = if (bold) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (bold || i == boldCell) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(start = 6.dp).then(CellWidth.of(i == cells.lastIndex))
            )
        }
    }
}

private object CellWidth {
    fun of(last: Boolean): Modifier = Modifier.defaultMinSize(minWidth = if (last) 48.dp else 30.dp)
}

@Composable
internal fun ScorecardView(card: Scorecard) {
    val inn = card.innings
    val live = !inn.isCompleted
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "bat") {
            WicktCard {
                Text("${inn.battingTeam} batting", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TableRow({ QuietText("Batter") }, listOf("R", "B", "4s", "6s", "SR"), bold = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                card.batting.forEach { b ->
                    val atCrease = live && !b.isOut && (b.name == inn.strikerName || b.name == inn.nonStrikerName)
                    Surface(
                        color = if (atCrease) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
                        shape = MaterialTheme.shapes.extraSmall
                    ) {
                        Box(Modifier.padding(horizontal = if (atCrease) 8.dp else 0.dp, vertical = 4.dp)) {
                            TableRow({
                                Column {
                                    Text(
                                        b.name + if (atCrease && b.name == inn.strikerName) " *" else "",
                                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    QuietText(if (atCrease) "batting" else b.dismissal)
                                }
                            }, listOf("${b.runs}", "${b.balls}", "${b.fours}", "${b.sixes}", "%.1f".format(b.strikeRate)), boldCell = 0)
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TotalLine(
                    "Extras", "${ScorecardCalculator.extrasTotal(inn)}",
                    "wd ${inn.wideRuns}, nb ${inn.noBallRuns}, b ${inn.byeRuns}, lb ${inn.legByeRuns}, p ${inn.penaltyRuns}"
                )
                TotalLine("Total", "${inn.totalRuns}/${inn.wickets}", "${inn.completedOvers}.${inn.ballsThisOver} overs")
            }
        }
        if (card.fallOfWickets.isNotEmpty()) item(key = "fall") {
            WicktCard {
                Text("Fall of wickets", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(card.fallOfWickets.joinToString("  •  "), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item(key = "bowl") {
            WicktCard {
                Text("${inn.bowlingTeam} bowling", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TableRow({ QuietText("Bowler") }, listOf("O", "M", "R", "W", "Econ"), bold = true)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (card.bowling.isEmpty()) QuietText("No balls bowled yet.")
                card.bowling.forEach { b ->
                    Box(Modifier.padding(vertical = 4.dp)) {
                        TableRow(
                            { Text(b.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            listOf(b.overs, "${b.maidens}", "${b.runs}", "${b.wickets}", "%.1f".format(b.economy)), boldCell = 3
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TotalLine(label: String, value: String, detail: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Bold)
            QuietText(detail)
        }
        Text(value, style = MaterialTheme.typography.headlineSmall)
    }
}

/** Every over, newest first: one row of coloured balls. Tap an over to read each ball. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OversView(card: Scorecard) {
    if (card.overs.isEmpty()) {
        EmptyState(Icons.Default.SportsCricket, "No balls yet", "Each over of this innings shows here.")
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(PagePadding),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(card.overs, key = { it.number }) { over ->
            var open by rememberSaveable(over.number) { mutableStateOf(false) }
            WicktCard(onClick = { open = !open }, modifier = Modifier.animateContentSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Over ${over.number}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        QuietText(
                            "${over.bowler}: ${over.runs} ${if (over.runs == 1) "run" else "runs"}" +
                                if (over.wickets > 0) ", ${over.wickets} ${if (over.wickets == 1) "wicket" else "wickets"}" else ""
                        )
                    }
                    Text("${over.totalRuns}/${over.totalWickets}", style = MaterialTheme.typography.headlineSmall)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics { contentDescription = "Balls of over ${over.number}. Tap for details." }
                ) { over.balls.forEach { BallBadge(ballLabel(it), ballKind(it)) } }
                if (open) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    over.balls.forEach { b ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            QuietText("${over.number - 1}.${b.ballNumberInOver}")
                            Text(
                                b.strikerName.ifBlank { "Batter ${b.strikerBatsmanNumber}" }, Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                ballSentence(b), Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium, textAlign = TextAlign.End
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Keeps [scorecardOf] from running again unless the innings or its balls changed. */
@Composable
internal fun rememberScorecard(innings: InningsEntity, balls: List<BallEventEntity>): Scorecard =
    remember(innings, balls) { scorecardOf(innings, balls) }
