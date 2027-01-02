package com.example.cricketscorer.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cricketscorer.data.SquadEntity

/** A field that opens something when tapped. Looks the same for players, teams and lists. */
@Composable
internal fun PickField(
    label: String,
    value: String,
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    value.ifBlank { placeholder },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (value.isBlank()) FontWeight.Normal else FontWeight.Bold,
                    color = if (value.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One player: tap to choose from the list or type a new name. */
@Composable
internal fun PlayerPickerField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    availablePlayerNames: List<String>,
    modifier: Modifier = Modifier
) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, value, "Tap to choose", onClick = { open = true }, modifier = modifier)
    if (open) PlayerPickDialog(
        title = "Choose $label".replaceFirstChar { it.uppercase() },
        names = availablePlayerNames,
        selected = value,
        onPick = { onValueChange(it); open = false },
        onDismiss = { open = false }
    )
}

/**
 * Pick one player: search, tap a name, done. Typing a name that isn't in the list offers to add
 * it. Used for the next bowler, batters and fielders alike.
 */
@Composable
internal fun PlayerPickDialog(
    title: String,
    names: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    selected: String = "",
    canClose: Boolean = true,
    /** Name -> text at the right, e.g. bowling figures. These names are listed first. */
    details: Map<String, String> = emptyMap(),
    /** Name -> why it can't be picked. */
    blocked: Map<String, String> = emptyMap(),
    /** Name -> text at the right that doesn't change the order, e.g. the player's own team. */
    notes: Map<String, String> = emptyMap(),
    bottom: (@Composable ColumnScope.() -> Unit)? = null
) {
    var query by rememberSaveable { mutableStateOf("") }
    val typed = query.trim().replace(Regex("\\s+"), " ")
    val ordered = remember(names, details, blocked) {
        val all = (names + details.keys + blocked.keys).filter { it.isNotBlank() }.distinct()
        details.keys.filter { it in all && it !in blocked } +
            all.filter { it !in details && it !in blocked }.sortedBy { it.lowercase() } +
            all.filter { it in blocked }
    }
    val shown = remember(ordered, typed) { if (typed.isEmpty()) ordered else ordered.filter { it.contains(typed, ignoreCase = true) } }
    val existing = ordered.firstOrNull { it.equals(typed, ignoreCase = true) }

    fun pick(name: String) { if (name !in blocked) onPick(name) }

    FullScreenDialog(title = title, onDismiss = onDismiss, canClose = canClose, subtitle = subtitle, bottom = bottom) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = capitalizeWords(it) },
            placeholder = { Text("Search or type a new name") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (typed.isNotEmpty()) pick(existing ?: typed) }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = PagePadding)
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (typed.isNotEmpty() && existing == null) item(key = "add") {
                PersonRow(name = "Add \"$typed\"", detail = "New name", icon = true, highlighted = true) { pick(typed) }
            }
            items(shown, key = { "p_$it" }) { name ->
                val reason = blocked[name]
                PersonRow(
                    name = name, detail = reason ?: details[name] ?: notes[name].orEmpty(),
                    chosen = name == selected, enabled = reason == null
                ) { pick(name) }
            }
            if (shown.isEmpty() && typed.isEmpty()) item(key = "none") {
                QuietText("No names saved yet. Type a name above to add it.", Modifier.padding(vertical = 16.dp))
            }
        }
    }
}

@Composable
private fun PersonRow(
    name: String,
    detail: String,
    chosen: Boolean = false,
    enabled: Boolean = true,
    icon: Boolean = false,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (chosen || highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = if (chosen || highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 58.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.alpha(if (enabled) 1f else 0.6f)) {
                if (icon) Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.padding(8.dp)) else Initials(name)
            }
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelLarge)
            if (chosen) Icon(Icons.Default.Check, contentDescription = "Chosen")
        }
    }
}

/** A team: pick a saved one or type a new name, in one field. */
@Composable
internal fun TeamPickField(
    label: String,
    name: String,
    teams: List<SquadEntity>,
    onPickSaved: (SquadEntity) -> Unit,
    onTypeName: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, name, "Choose team", onClick = { open = true }, modifier = modifier)
    if (open) PlayerPickDialog(
        title = "Choose ${label.lowercase()}",
        subtitle = "Saved teams bring their players along.",
        names = teams.map { it.teamName },
        selected = name,
        onPick = { picked ->
            teams.firstOrNull { it.teamName == picked }?.let(onPickSaved) ?: onTypeName(picked)
            open = false
        },
        onDismiss = { open = false }
    )
}

/** Pick one entry of a short fixed list (role, batting style, what to send). */
@Composable
internal fun ListPickField(
    label: String,
    value: String,
    options: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var open by rememberSaveable { mutableStateOf(false) }
    PickField(label, value, "Not set", onClick = { open = true }, modifier = modifier, enabled = enabled)
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(options) { option ->
                    ChoiceRow(option.ifBlank { "Not set" }, selected = option == value, onClick = { onPick(option); open = false })
                    HorizontalDivider(Modifier.clip(MaterialTheme.shapes.small), color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { open = false }) { Text("Close") } }
    )
}
