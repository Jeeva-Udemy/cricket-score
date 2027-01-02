package com.example.cricketscorer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.model.DismissedEnd
import com.example.cricketscorer.model.ExtraType
import com.example.cricketscorer.model.WicketType
import com.example.cricketscorer.stats.CreasePositions
import com.example.cricketscorer.viewmodel.ScoringUiState

private fun sameName(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

/** Start of an innings: striker, non-striker and bowler, one after the other. */
@Composable
internal fun OpeningPlayersDialog(
    battingTeam: String,
    bowlingTeam: String,
    batters: List<String>,
    bowlers: List<String>,
    onLeave: () -> Unit,
    onConfirm: (striker: String, nonStriker: String, bowler: String) -> Unit
) {
    var striker by rememberSaveable { mutableStateOf("") }
    var nonStriker by rememberSaveable { mutableStateOf("") }
    // key-like branches: each step gets its own, empty search box.
    when {
        striker.isBlank() -> androidx.compose.runtime.key("striker") {
            PlayerPickDialog(
                title = "Who faces the first ball?", subtitle = "$battingTeam batting  •  1 of 3",
                names = batters, onPick = { striker = it }, onDismiss = onLeave
            )
        }
        nonStriker.isBlank() -> androidx.compose.runtime.key("nonStriker") {
            PlayerPickDialog(
                title = "Who is at the other end?", subtitle = "$battingTeam batting  •  2 of 3",
                names = batters, blocked = mapOf(striker to "On strike"),
                onPick = { nonStriker = it }, onDismiss = { striker = "" }
            )
        }
        else -> androidx.compose.runtime.key("bowler") {
            PlayerPickDialog(
                title = "Who bowls the first over?", subtitle = "$bowlingTeam bowling  •  3 of 3",
                names = bowlers, onPick = { onConfirm(striker, nonStriker, it) }, onDismiss = { nonStriker = "" }
            )
        }
    }
}

/** Next over ([mandatory]) or a correction. Bowlers used so far come first, with their figures. */
@Composable
internal fun BowlerDialog(
    state: ScoringUiState,
    mandatory: Boolean,
    onDismiss: () -> Unit,
    onUndo: () -> Unit = {},
    onPick: (String) -> Unit
) {
    val innings = state.currentInnings ?: return
    val previous = state.previousOverBowler.orEmpty()
    val betweenOvers = innings.completedOvers > 0 && !state.newOverStarted
    val figures = remember(state.bowlerStats) { state.bowlerStats.associate { it.name to "${it.wickets}/${it.runsConceded} (${it.oversBowled})" } }
    PlayerPickDialog(
        title = if (mandatory) "Who bowls over ${innings.completedOvers + 1}?" else "Change bowler",
        subtitle = "${innings.battingTeam} ${innings.totalRuns}/${innings.wickets} after ${state.oversDisplay} overs",
        names = state.existingBowlers.filter { !it.startsWith("Bowler 1") || it in figures },
        details = figures,
        blocked = if (betweenOvers && previous.isNotBlank()) mapOf(previous to "Bowled the last over") else emptyMap(),
        selected = if (mandatory) "" else innings.currentBowlerName,
        onPick = onPick, onDismiss = onDismiss,
        bottom = if (mandatory && state.lastBall != null) ({
            OutlinedButton(onClick = onUndo, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Undo ${state.lastBall?.let { ballInWords(it) }.orEmpty()}")
            }
        }) else null
    )
}

internal class WicketEntry(
    val type: WicketType, val runs: Int, val nextBatter: String, val end: DismissedEnd,
    val incomingAtStrikerEnd: Boolean, val fielder: String, val fielder2: String
)

private val WicketTypes = listOf(
    WicketType.BOWLED to "Bowled", WicketType.CAUGHT to "Caught", WicketType.LBW to "LBW",
    WicketType.RUN_OUT to "Run out", WicketType.STUMPED to "Stumped", WicketType.HIT_WICKET to "Hit wicket"
)

/**
 * How, who took it, who comes in. For a run-out the scorer taps which batter is out (nothing is
 * chosen beforehand, so it can't silently be the striker), the runs completed, and the end the
 * new batter comes in at. The line above the button says what will be recorded.
 */
@Composable
internal fun WicketDialog(state: ScoringUiState, onDismiss: () -> Unit, onConfirm: (WicketEntry) -> Unit) {
    val innings = state.currentInnings ?: return
    val striker = innings.strikerName
    val nonStriker = innings.nonStrikerName
    val bowler = innings.currentBowlerName

    var type by rememberSaveable { mutableStateOf<WicketType?>(null) }
    var runs by rememberSaveable { mutableIntStateOf(0) }
    var next by rememberSaveable { mutableStateOf("") }
    var runOutEnd by rememberSaveable { mutableStateOf<DismissedEnd?>(null) }
    // Null = the usual end for this batter and these runs.
    var endOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var fielder by rememberSaveable { mutableStateOf("") }
    var fielder2 by rememberSaveable { mutableStateOf("") }
    var askSecond by rememberSaveable { mutableStateOf(false) }

    val isRunOut = type == WicketType.RUN_OUT
    val end = if (isRunOut) runOutEnd else DismissedEnd.STRIKER
    val atStriker = endOverride ?: CreasePositions.defaultIncomingAtStrikerEnd(isRunOut, end ?: DismissedEnd.STRIKER, runs)
    // Always asked: local teams send anyone in next. Only the wicket that ends the innings can go without.
    val lastWicket = state.isLastWicket
    val missing = when {
        type == null -> "Choose how the batter was out"
        end == null -> "Choose who was run out"
        type?.needsFielder == true && fielder.isBlank() -> if (isRunOut) "Choose who ran the batter out" else "Choose the fielder"
        !lastWicket && next.isBlank() -> "Choose who comes in next"
        else -> null
    }

    FullScreenDialog(
        title = "Wicket", subtitle = "Bowler: $bowler", onDismiss = onDismiss,
        bottom = {
            val chosen = type
            if (missing != null || chosen == null || end == null) QuietText(missing.orEmpty())
            else {
                val out = if (end == DismissedEnd.STRIKER) striker else nonStriker
                Text("Out: $out", fontWeight = FontWeight.Bold)
                if (!lastWicket) {
                    val survivor = if (end == DismissedEnd.NON_STRIKER) striker else nonStriker
                    // The ends swap after the over, so on the 6th ball the other end faces next.
                    val lastBall = innings.ballsThisOver == 5
                    val onStrike = if (atStriker != lastBall) next else survivor
                    QuietText("Next ball: $onStrike on strike" + if (lastBall) " (new over)" else "")
                } else QuietText("All out: this ends the innings.")
            }
            WideButton("Confirm wicket", danger = true, enabled = missing == null, onClick = {
                val t = type ?: return@WideButton
                val e = end ?: return@WideButton
                onConfirm(WicketEntry(t, runs, next, e, atStriker, fielder, fielder2))
            })
        }
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Heading("How was the batter out?")
            WicketTypes.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (t, label) ->
                        BigChoice(label, selected = type == t, danger = true, modifier = Modifier.weight(1f), onClick = {
                            if (type != t) { fielder = ""; fielder2 = ""; askSecond = false; runs = 0; runOutEnd = null; endOverride = null }
                            type = t
                        })
                    }
                }
            }
            if (isRunOut) {
                Heading("Who is out?")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(DismissedEnd.STRIKER to "$striker *", DismissedEnd.NON_STRIKER to nonStriker).forEach { (e, name) ->
                        BigChoice(name, selected = runOutEnd == e, danger = true, modifier = Modifier.weight(1f), onClick = {
                            runOutEnd = e; endOverride = null
                        })
                    }
                }
                Heading("Runs completed before it")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0..3).forEach { r -> Pill("$r", selected = runs == r) { runs = r; endOverride = null } }
                }
                QuietText("Out going for the 3rd run? Then 2 runs were completed.")
            }
            if (type?.needsFielder == true) {
                Heading(
                    when (type) {
                        WicketType.CAUGHT -> "Who took the catch?"
                        WicketType.STUMPED -> "Who did the stumping?"
                        else -> "Who ran the batter out?"
                    }
                )
                val names = remember(state.fielderNames, type) {
                    if (type == WicketType.CAUGHT) listOf(bowler) + state.fielderNames.filter { it != bowler } else state.fielderNames
                }
                NamePills(names, fielder, "Choose the fielder", label = { if (type == WicketType.CAUGHT && it == bowler) "$it (c & b)" else it }) { fielder = it }
                if (isRunOut && fielder.isNotBlank()) {
                    if (askSecond || fielder2.isNotBlank()) {
                        Heading("Second fielder")
                        NamePills(state.fielderNames.filter { it != fielder }, fielder2, "Choose the second fielder") { fielder2 = if (fielder2 == it) "" else it }
                    } else TextButton(onClick = { askSecond = true }) { Text("Add a second fielder") }
                }
            }
            if (type != null) {
                Heading("Who comes in next?")
                if (lastWicket) QuietText("This wicket ends the innings, so you can leave this empty.")
                NamePills(state.availableIncomingBatsmen, next, "Who comes in next?", blocked = mapOf(striker to "Batting now", nonStriker to "Batting now")) { next = it }
                if (isRunOut && runOutEnd != null && (!lastWicket || next.isNotBlank())) {
                    Heading("${next.ifBlank { "New batter" }} comes in at")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BigChoice("Striker's end", atStriker, { endOverride = true }, Modifier.weight(1f))
                        BigChoice("Bowler's end", !atStriker, { endOverride = false }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

/** Up to eight names to tap, and "Someone else" for the full list or a new name. */
@Composable
private fun NamePills(
    names: List<String>,
    selected: String,
    title: String,
    blocked: Map<String, String> = emptyMap(),
    label: (String) -> String = { it },
    onPick: (String) -> Unit
) {
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = remember(names, selected) {
        val few = names.take(8)
        if (selected.isNotBlank() && selected !in few) few + selected else few
    }
    PillFlow {
        shown.forEach { name -> Pill(label(name), selected = name == selected) { onPick(name) } }
        Pill(if (names.isEmpty()) "Choose or type a name" else "Someone else", selected = false, soft = true) { all = true }
    }
    if (all) PlayerPickDialog(
        title = title, names = names, blocked = blocked, selected = selected,
        onPick = { all = false; if (it != selected) onPick(it) }, onDismiss = { all = false }
    )
}

/** Number buttons in rows of four, for every kind of extra. */
@Composable
private fun RunsGrid(choices: List<Int>, label: (Int) -> String, onPick: (Int) -> Unit) {
    choices.chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { r -> BigChoice(label(r), selected = false, onClick = { onPick(r) }, modifier = Modifier.weight(1f)) }
            repeat(4 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun ExtraRunsDialog(type: ExtraType, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val automatic = type == ExtraType.WIDE || type == ExtraType.NO_BALL
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when (type) {
                    ExtraType.WIDE -> "Wide"
                    ExtraType.NO_BALL -> "No ball"
                    ExtraType.LEG_BYE -> "Leg bye"
                    else -> "Bye"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (type) {
                        ExtraType.WIDE -> "Runs the batters also ran. The 1 for the wide is added by itself."
                        ExtraType.NO_BALL -> "Runs off the bat. The 1 for the no ball is added by itself."
                        else -> "How many runs? They count as extras, not for the batter."
                    }
                )
                // A bye without a run is just a dot ball.
                RunsGrid(if (automatic) (0..7).toList() else (1..7).toList(), { if (automatic) "+$it" else "$it" }, onConfirm)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Total runs on the ball including overthrows (1..10), all credited to the batter. */
@Composable
internal fun OverthrowDialog(onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Overthrow") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Total runs, overthrow included. All go to the batter, and never count as a 4 or 6.")
                RunsGrid((1..10).toList(), { "$it" }, onConfirm)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun PenaltyRunsDialog(onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf("5") }
    val runs = text.toIntOrNull()?.takeIf { it in 1..50 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Penalty runs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Added to the batting team's score. It doesn't use up a ball.")
                StepperField("Runs", text, { text = it }, min = 1, max = 50)
            }
        },
        // An empty box adds nothing: it used to add 5 without saying so.
        confirmButton = { Button(onClick = { runs?.let(onConfirm) }, enabled = runs != null) { Text("Add ${runs ?: ""} runs".replace("  ", " ")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Everything that isn't needed on every ball. */
@Composable
internal fun MoreActionsDialog(state: ScoringUiState, onDismiss: () -> Unit, onOpen: (ScoringPopup) -> Unit, onSwap: () -> Unit) {
    val innings = state.currentInnings ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("More") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigChoice("Overthrow", false, { onOpen(ScoringPopup.OVERTHROW) }, Modifier.weight(1f))
                    BigChoice("Penalty runs", false, { onOpen(ScoringPopup.PENALTY) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigChoice("Change bowler", false, { onOpen(ScoringPopup.BOWLER) }, Modifier.weight(1f))
                    BigChoice("Change batters", false, { onOpen(ScoringPopup.EDIT_BATTERS) }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigChoice("Swap strike", false, onSwap, Modifier.weight(1f))
                    if (innings.inningsNumber == 2) BigChoice("Set target", false, { onOpen(ScoringPopup.SET_TARGET) }, Modifier.weight(1f))
                }
                BigChoice("Correct a player's name", false, { onOpen(ScoringPopup.CORRECT_NAME) }, Modifier.fillMaxWidth())
                BigChoice("Complete innings", false, { onOpen(ScoringPopup.COMPLETE_INNINGS) }, Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun EditBattersDialog(striker: String, nonStriker: String, available: List<String>, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var s by rememberSaveable { mutableStateOf(striker) }
    var n by rememberSaveable { mutableStateOf(nonStriker) }
    val same = sameName(s, n)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change batters") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("For a different player, from the next ball on. If only the name is wrong, use \"Correct a player's name\" instead: it changes the whole match.")
                PlayerPickerField("Striker", s, { s = it }, (available + striker).filter { it != n })
                PlayerPickerField("Non-striker", n, { n = it }, (available + nonStriker).filter { it != s })
                if (same) ErrorText("Choose two different players.")
            }
        },
        confirmButton = { Button(onClick = { onConfirm(s, n) }, enabled = s.isNotBlank() && n.isNotBlank() && !same) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Ends an innings with a final score that can be corrected, for games not entered ball by ball. */
@Composable
internal fun CompleteInningsDialog(
    runs: Int, wickets: Int, maxWickets: Int, setsTarget: Boolean, nextTeam: String,
    onDismiss: () -> Unit, onConfirm: (runs: Int, wickets: Int) -> Unit
) {
    var runsText by rememberSaveable { mutableStateOf("$runs") }
    var wicketsText by rememberSaveable { mutableStateOf("$wickets") }
    val r = runsText.toIntOrNull()
    val w = wicketsText.toIntOrNull()?.takeIf { it in 0..maxWickets }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Complete innings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Check the final score. Correct it if not every ball was entered.")
                StepperField("Runs", runsText, { runsText = it }, min = 0, max = 999)
                StepperField("Wickets", wicketsText, { wicketsText = it }, min = 0, max = maxWickets)
                if (r != null && w != null) Text(
                    if (setsTarget) "$nextTeam will need ${r + 1} to win." else "This ends the match.", fontWeight = FontWeight.Bold
                )
            }
        },
        confirmButton = { Button(onClick = { if (r != null && w != null) onConfirm(r, w) }, enabled = r != null && w != null) { Text("Complete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun SetTargetDialog(current: Int?, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.toString().orEmpty()) }
    val target = text.toIntOrNull()?.takeIf { it in 1..999 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set target") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Use this when the first innings wasn't entered ball by ball.")
                StepperField("Runs to win", text, { text = it }, min = 1, max = 999, showErrorWhenEmpty = false)
            }
        },
        confirmButton = { Button(onClick = { target?.let(onConfirm) }, enabled = target != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun SuperOverDialog(teamA: String, teamB: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Super Over: who bats first?") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(teamA, teamB).forEach { BigChoice(it, false, { onConfirm(it) }, Modifier.weight(1f)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** QR code and code of a shared match, with Copy and Share. */
@Composable
internal fun ShareCodeDialog(code: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join this match") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuietText("On the other phone: Home, Shared match, Join, Scan.")
                QrImage(code, Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f))
                CodeActions(code)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
internal fun CodeActions(code: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(code, style = MaterialTheme.typography.displaySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copyText(context, code); copied = true }) { Text(if (copied) "Copied" else "Copy code") }
            OutlinedButton(onClick = { shareText(context, "Join our match in Wickt with the code $code") }) { Text("Share code") }
        }
    }
}

private fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Match code", text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Share match code")) }
}
