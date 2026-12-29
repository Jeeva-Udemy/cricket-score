package com.example.cricketscorer.ui

import com.example.cricketscorer.data.isTest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.stats.MatchCard
import com.example.cricketscorer.stats.MatchCards
import com.example.cricketscorer.stats.PlayerStatsCalculator
import com.example.cricketscorer.ui.theme.cricket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun timeOf(millis: Long): String = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(millis))
internal fun dateOf(millis: Long): String = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(millis))

/** One team's line: name left, score right. */
@Composable
internal fun ScoreLine(team: String, score: String, overs: String, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            team, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(score, style = MaterialTheme.typography.headlineSmall)
        QuietText("($overs)")
    }
}

/** A match in any list: both scores, result, best player. [load] is only asked when shown. */
@Composable
internal fun MatchSummaryCard(
    match: MatchEntity,
    load: suspend (MatchEntity) -> MatchCard,
    onClick: () -> Unit,
    /** Shown under the scores, e.g. the time or date. */
    info: String,
    onLongClick: (() -> Unit)? = null,
    selecting: Boolean = false,
    selected: Boolean = false,
    menu: List<MenuAction> = emptyList(),
    showKind: Boolean = true,
    extra: (@Composable () -> Unit)? = null
) {
    val card by produceState(remember(match) { MatchCards.ready(match) } ?: MatchCard(), match) { value = runCatching { load(match) }.getOrDefault(MatchCard()) }
    WicktCard(onClick = onClick, onLongClick = onLongClick, selected = selected) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selecting) Checkbox(checked = selected, onCheckedChange = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (card.scores.isEmpty()) {
                    Text("${match.teamAName} vs ${match.teamBName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                } else {
                    val last = card.scores.last()
                    card.scores.forEach { s ->
                        ScoreLine(s.team + if (s.isSuperOver) " (Super Over)" else "", "${s.runs}/${s.wickets}", s.overs, bold = s == last && !match.isCompleted)
                    }
                    if (card.scores.size == 1) {
                        val batting = card.scores.first().team
                        QuietText("vs " + if (batting == match.teamAName) match.teamBName else match.teamAName)
                    }
                }
                Text(
                    match.resultSummary ?: if (match.isCompleted) "Match completed" else "In progress",
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium,
                    color = if (match.isCompleted) MaterialTheme.cricket.good else MaterialTheme.colorScheme.tertiary
                )
                card.playerOfTheMatch?.let { QuietText("Player of the match: ${it.playerName}, ${formatAward(it)}") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (match.isTest) TestTag()
                    if (showKind && !match.shareCode.isNullOrBlank()) Tag("Shared")
                    QuietText("$info  •  ${match.totalOvers} overs")
                }
                extra?.invoke()
            }
            if (!selecting) MoreMenu(menu, description = "Options for this match")
        }
    }
}

/** Player of the Match / Series figures, e.g. "45 (32) & 2/15" or just "45 (32)". */
internal fun formatAward(award: PlayerStatsCalculator.PlayerAward): String {
    val battingPart = if (award.ballsFaced > 0) "${award.runs} (${award.ballsFaced})" else null
    val bowlingPart = if (award.ballsBowled > 0) "${award.wickets}/${award.runsConceded}" else null
    return listOfNotNull(battingPart, bowlingPart).joinToString(" & ").ifBlank { "${award.runs} runs" }
}
