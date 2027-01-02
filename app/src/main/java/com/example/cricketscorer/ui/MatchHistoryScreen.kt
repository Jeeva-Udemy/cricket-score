package com.example.cricketscorer.ui

import com.example.cricketscorer.data.isTest
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.backup.ShareUtils
import com.example.cricketscorer.data.BackupDataScope
import com.example.cricketscorer.data.MatchEntity
import com.example.cricketscorer.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Matches tab: every match by day, newest first. The newest day is open. */
@Composable
fun MatchHistoryScreen(
    viewModel: HomeViewModel,
    onOpenMatch: (matchId: Long) -> Unit,
    onOpenDashboard: (matchId: Long) -> Unit,
    onStartMatch: () -> Unit,
    /** Admin's "All phones" tab. */
    allPhonesContent: @Composable () -> Unit = {}
) {
    val allMatches by viewModel.matches.collectAsState()
    val shareState by viewModel.shareState.collectAsState()
    val selectedIds by viewModel.selectedMatchIds.collectAsState()
    val isAdmin by viewModel.isAdmin.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectMode by rememberSaveable { mutableStateOf(false) }
    val selecting = selectMode || selectedIds.isNotEmpty()
    fun stopSelecting() { selectMode = false; viewModel.clearSelection() }
    BackHandler(enabled = selecting) { stopSelecting() }

    // Admin: 0 = every match from every phone, 1 = only what is on this phone.
    var adminTab by rememberSaveable { mutableIntStateOf(0) }
    val showAllPhones = isAdmin && adminTab == 0 && !selecting
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<MatchEntity?>(null) }
    var deleteTests by rememberSaveable { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    // UTC midnight of the chosen day, as the date picker gives it.
    var day by rememberSaveable { mutableStateOf<Long?>(null) }
    val listState = rememberLazyListState()

    val groups = remember(allMatches, day) {
        val local = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val wanted = day?.let { utcFormat("yyyy-MM-dd").format(Date(it)) }
        allMatches.groupBy { local.format(Date(it.createdAt)) }
            .filterKeys { wanted == null || it == wanted }
            .toSortedMap(compareByDescending { it })
            .map { (key, list) -> DayGroup(key, list.sortedByDescending { it.createdAt }) }
    }
    // Days that were tapped: the newest one starts open, all others closed.
    var toggled by rememberSaveable(day) { mutableStateOf(emptyList<String>()) }
    fun isOpen(index: Int, key: String) = day != null || ((index == 0) != (key in toggled))

    Column(Modifier.fillMaxSize()) {
        if (selecting) SelectionBar(selectedIds.size, onClose = ::stopSelecting) {
            IconButton(onClick = { viewModel.selectAll() }) { Icon(Icons.Default.SelectAll, contentDescription = "Select all") }
            // Sends the selected matches (with their teams) to a teammate.
            IconButton(enabled = selectedIds.isNotEmpty(), onClick = {
                val ids = selectedIds.toList()
                scope.launch {
                    val file = viewModel.buildShareFile(BackupDataScope.BOTH, ids) ?: return@launch
                    ShareUtils.shareFile(context, file.first, "application/json", file.second, "Share selected matches", preferWhatsApp = false)
                    stopSelecting()
                }
            }) { Icon(Icons.Default.Share, contentDescription = "Share selected matches") }
            if (isAdmin) IconButton(onClick = { confirmDelete = true }, enabled = selectedIds.isNotEmpty()) {
                Icon(Icons.Default.Delete, contentDescription = "Delete selected", tint = MaterialTheme.colorScheme.error)
            }
        } else ScreenBar("Matches", onBack = null, actions = {
            if (!showAllPhones && allMatches.isNotEmpty()) {
                IconButton(onClick = { pickDate = true }) { Icon(Icons.Default.CalendarMonth, contentDescription = "Choose a day") }
                MoreMenu(buildList {
                    add(MenuAction("Select matches") { selectMode = true })
                    if (isAdmin && allMatches.any { it.isTest }) add(MenuAction("Delete all test matches", danger = true) { deleteTests = true })
                })
            }
        })

        if (isAdmin && !selecting) SegmentTabs(listOf("All phones", "This phone"), adminTab, { adminTab = it })

        val thisPhone: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                day?.let { millis ->
                    Row(Modifier.padding(horizontal = PagePadding), verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(
                            onClick = { day = null }, label = { Text(utcFormat("dd MMM yyyy").format(Date(millis))) },
                            trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Show all days") }
                        )
                    }
                }
                RefreshBox(refreshing = refreshing, onRefresh = { viewModel.refresh() }) {
                    if (groups.isEmpty()) EmptyState(
                        Icons.Default.History, if (day != null) "No matches on this day" else "No matches yet",
                        if (day != null) "Choose another day, or show all days." else "Every match you score shows here.",
                        action = if (day != null) "Show all days" else "Start match",
                        onAction = { if (day != null) day = null else onStartMatch() }
                    ) else LazyColumn(
                        Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(PagePadding),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        groups.forEachIndexed { index, group ->
                            val open = isOpen(index, group.key)
                            item(key = "day_${group.key}", contentType = "day") {
                                DayHeader(group.matches.first().createdAt, group.matches.size, open) {
                                    toggled = if (group.key in toggled) toggled - group.key else toggled + group.key
                                }
                            }
                            if (open) items(group.matches, key = { it.matchId }, contentType = { "match" }) { match ->
                                MatchSummaryCard(
                                    match, viewModel::matchCard, info = timeOf(match.createdAt),
                                    selecting = selecting, selected = match.matchId in selectedIds,
                                    onClick = { if (selecting) viewModel.toggleMatchSelection(match.matchId) else onOpenMatch(match.matchId) },
                                    onLongClick = { viewModel.toggleMatchSelection(match.matchId) },
                                    menu = buildList {
                                        add(MenuAction("Match summary and share") { onOpenDashboard(match.matchId) })
                                        // Admin only: remove matches created while testing.
                                        if (isAdmin) add(MenuAction("Delete match", danger = true) { toDelete = match })
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isAdmin && !selecting) SwipeTabs(selected = adminTab, count = 2, onSelect = { adminTab = it }, keepNeighbours = true) { page ->
            if (page == 0) allPhonesContent() else thisPhone()
        } else thisPhone()
    }

    toDelete?.let { match ->
        ConfirmDialog(
            "Delete match?",
            if (match.isTest) DELETE_TEST_TEXT
            else "${match.teamAName} vs ${match.teamBName} is also removed from the team's shared matches and the web page. This can't be undone.",
            confirm = "Delete", danger = true, onDismiss = { toDelete = null },
            onConfirm = { viewModel.deleteMatch(match.matchId); toDelete = null }
        )
    }
    if (deleteTests) allMatches.count { it.isTest }.let { n ->
        ConfirmDialog(
            if (n == 1) "Delete 1 test match?" else "Delete $n test matches?", DELETE_TEST_TEXT,
            confirm = "Delete", danger = true, onDismiss = { deleteTests = false },
            onConfirm = { viewModel.deleteAllTestMatches(); deleteTests = false }
        )
    }
    if (confirmDelete) ConfirmDialog(
        if (selectedIds.size == 1) "Delete 1 match?" else "Delete ${selectedIds.size} matches?",
        "They are also removed from the team's shared matches and the web page. This can't be undone.",
        confirm = "Delete", danger = true, onDismiss = { confirmDelete = false },
        onConfirm = { viewModel.deleteSelectedMatches(); confirmDelete = false; selectMode = false }
    )
    ShareDataStatusDialogs(state = shareState, onConfirmImport = { viewModel.confirmImport(it) }, onDismiss = { viewModel.dismissShareState() })
    if (pickDate) MatchDayPicker(allMatches, day, onDismiss = { pickDate = false }) { day = it; pickDate = false }
}

internal const val DELETE_TEST_TEXT = "It is removed from this phone and from the web page, with its photos. Real matches are not touched. This can't be undone."

internal const val DELETE_MATCH_TEXT = "It is removed from this phone, the team's shared matches, the stats and the web page, for everyone. This can't be undone."

private class DayGroup(val key: String, val matches: List<MatchEntity>)

/** One day of the match lists (This phone and All phones); a tap opens or closes it. */
@Composable
internal fun DayHeader(millis: Long, count: Int, open: Boolean, onClick: () -> Unit) {
    val weekday = remember(millis) { SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(millis)) }
    GroupHeader(dateOf(millis), "$weekday  •  $count ${if (count == 1) "match" else "matches"}", open, onClick = onClick)
}

/** Title of a part of a list that opens and closes: a day of matches, a team of players. */
@Composable
internal fun GroupHeader(title: String, detail: String, open: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            QuietText(detail)
        }
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = if (open) "Close" else "Open")
    }
}

/** Only days with a match can be chosen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MatchDayPicker(matches: List<MatchEntity>, selected: Long?, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    val played = remember(matches) {
        val local = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        matches.map { local.format(Date(it.createdAt)) }.toSet()
    }
    val dates = remember(played) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcFormat("yyyy-MM-dd").format(Date(utcTimeMillis)) in played
        }
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = selected, selectableDates = dates)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(state.selectedDateMillis) }, enabled = state.selectedDateMillis != null) { Text("Show") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    ) { DatePicker(state = state) }
}

/** The date picker always talks in UTC midnights, whatever the phone's time zone. */
internal fun utcFormat(pattern: String): SimpleDateFormat =
    SimpleDateFormat(pattern, if (pattern.startsWith("yyyy")) Locale.US else Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("UTC") }
