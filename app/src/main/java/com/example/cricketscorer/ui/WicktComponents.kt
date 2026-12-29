package com.example.cricketscorer.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.cricketscorer.ui.theme.cricket

// The parts every screen is built from. Change one here and it changes everywhere.

/** Margin at the sides of every page. */
internal val PagePadding = 16.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScreenBar(
    title: String,
    /** Null on the four main tabs, which have no page to go back to. */
    onBack: (() -> Unit)?,
    subtitle: String? = null,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        title = {
            Column {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(
                    subtitle, style = MaterialTheme.typography.labelMedium, color = subtitleColor,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        actions = actions
    )
}

/** Top bar while ticking entries of a list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionBar(count: Int, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    TopAppBar(
        title = { Text(if (count == 0) "Tap to select" else "$count selected", fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Stop selecting") } },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    )
}

internal class MenuAction(val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/** The three-dot menu. Shows nothing when there is nothing in it. */
@Composable
internal fun MoreMenu(actions: List<MenuAction>, description: String = "More options") {
    if (actions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = description) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { a ->
                DropdownMenuItem(
                    text = { Text(a.label, color = if (a.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; a.onClick() }
                )
            }
        }
    }
}

/** Two to four tabs in one rounded bar. */
@Composable
internal fun SegmentTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** The one card style of every list. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WicktCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.medium
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
    ) {
        val tap = if (onClick != null) Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick) else Modifier
        Column(tap.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
internal fun QuietText(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = textAlign)

@Composable
internal fun ErrorText(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

/** Small coloured label, e.g. Shared, Active, LIVE. */
@Composable
internal fun Tag(
    text: String,
    color: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    Surface(color = color, contentColor = contentColor, shape = RoundedCornerShape(6.dp)) {
        Text(
            text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** On everything that belongs to a test match, so it is never taken for a real one. */
@Composable
internal fun TestTag() = Tag("TEST", MaterialTheme.cricket.extra, MaterialTheme.cricket.onExtra)

@Composable
internal fun LiveTag() {
    val pulse by rememberInfiniteTransition(label = "live").animateFloat(
        initialValue = 1f, targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "live"
    )
    Box(Modifier.alpha(pulse)) { Tag("LIVE", MaterialTheme.cricket.wicket, MaterialTheme.cricket.onWicket) }
}

/** A choice in a list: the whole row can be tapped, not only the circle. */
@Composable
internal fun ChoiceRow(text: String, selected: Boolean, onClick: () -> Unit, detail: String? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            if (detail != null) QuietText(detail)
        }
    }
}

@Composable
internal fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (detail != null) QuietText(detail)
    }
}

/** Large tappable choice (toss, how out, which team). Several sit side by side in a [Row]. */
@Composable
internal fun BigChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false
) {
    val accent = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val fill = if (danger) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val onFill = if (danger) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        selected = selected, onClick = onClick, modifier = modifier.heightIn(min = 56.dp), shape = RoundedCornerShape(14.dp),
        color = if (selected) fill else MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = if (selected) onFill else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) accent else MaterialTheme.colorScheme.outline)
    ) {
        Box(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                text, style = MaterialTheme.typography.titleSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** [Pill]s that wrap over several lines. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PillFlow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun Pill(text: String, selected: Boolean, soft: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        selected = selected, onClick = onClick, shape = CircleShape, modifier = Modifier.heightIn(min = 48.dp),
        color = when { selected -> c.primary; soft -> c.primaryContainer; else -> c.surfaceContainerLowest },
        contentColor = when { selected -> c.onPrimary; soft -> c.onPrimaryContainer; else -> c.onSurface },
        border = if (selected || soft) null else BorderStroke(1.dp, c.outline)
    ) {
        Box(Modifier.defaultMinSize(minWidth = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A whole number with minus and plus. Only digits can be typed; [error] shows under the field. */
@Composable
internal fun StepperField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier,
    /** Off = an empty field is just empty, not wrong yet. */
    showErrorWhenEmpty: Boolean = true
) {
    val number = value.toIntOrNull()
    val wrong = if (value.isBlank()) showErrorWhenEmpty else number == null || number !in min..max
    OutlinedTextField(
        value = value,
        onValueChange = { v -> if (v.length <= 4 && v.all { it.isDigit() }) onChange(v) },
        label = { Text(label) },
        singleLine = true,
        isError = wrong,
        supportingText = if (wrong) ({ Text("Enter $min to $max") }) else null,
        leadingIcon = {
            IconButton(onClick = { onChange(((number ?: min) - 1).coerceIn(min, max).toString()) }, enabled = (number ?: min) > min) {
                Icon(Icons.Default.Remove, contentDescription = "Less")
            }
        },
        trailingIcon = {
            IconButton(onClick = { onChange(((number ?: (min - 1)) + 1).coerceIn(min, max).toString()) }, enabled = (number ?: min) < max) {
                Icon(Icons.Default.Add, contentDescription = "More")
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.fillMaxWidth()
    )
}

/** Shown when a page has nothing in it yet, with the next step when there is one. Scrolls, so
 *  pull to refresh works on it too. */
@Composable
internal fun EmptyState(icon: ImageVector, title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(34.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) Button(onClick = onAction) { Text(action) }
    }
}

/** Grey rows in the shape of the list that is still loading. */
@Composable
internal fun LoadingRows(count: Int = 6, rowHeight: Int = 84) {
    val pulse by rememberInfiniteTransition(label = "loading").animateFloat(
        initialValue = 0.9f, targetValue = 0.4f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "loading"
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PagePadding).alpha(pulse),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        repeat(count) {
            Spacer(Modifier.fillMaxWidth().height(rowHeight.dp).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium))
        }
    }
}

/** Every "are you sure?". Red only when something is lost. */
@Composable
internal fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    dismiss: String = "Cancel"
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (danger) ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError
                ) else ButtonDefaults.buttonColors()
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } }
    )
}

/** Popup that fills the screen, for picking and longer forms: the keyboard never hides it. */
@Composable
internal fun FullScreenDialog(
    title: String,
    onDismiss: () -> Unit,
    /** False = must be answered: no close button, and Back does nothing. */
    canClose: Boolean = true,
    subtitle: String? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = { if (canClose) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = canClose, dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = if (canClose) 4.dp else PagePadding, end = PagePadding, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canClose) IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (subtitle != null) QuietText(subtitle)
                    }
                }
                Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                if (bottom != null) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
                    Column(Modifier.fillMaxWidth().padding(PagePadding), verticalArrangement = Arrangement.spacedBy(10.dp), content = bottom)
                }
            }
        }
    }
}

/** The main button of a page. */
@Composable
internal fun WideButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false) {
    Button(
        onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        colors = if (danger) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError
        ) else ButtonDefaults.buttonColors()
    ) { Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
}

/** Green WhatsApp button. Dark text: white on this green can't be read outdoors. */
@Composable
internal fun WhatsAppButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color(0xFF0B2E17))
    ) { Text("Send on WhatsApp", fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** The ring around every person's picture or initials, with a small gap so a dark photo doesn't
 *  hide it. [size] is the outside of the ring. */
@Composable
internal fun Modifier.profileRing(size: Dp): Modifier {
    val line = if (size >= 100.dp) 3.dp else 2.dp
    return this.size(size).border(line, MaterialTheme.colorScheme.primary, CircleShape).padding(line + 2.dp).clip(CircleShape)
}

/** Initials in a circle, for people without a photo. */
@Composable
internal fun Initials(name: String, size: Int = 40) {
    Box(
        Modifier.profileRing(size.dp).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initialsOf(name), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer,
            style = if (size > 60) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.labelLarge
        )
    }
}

internal fun initialsOf(name: String): String =
    name.trim().split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }

/** Big number with a small label under it. */
@Composable
internal fun BigNumber(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.displaySmall)
        QuietText(label)
    }
}

@Composable
internal fun HGap(width: Int) = Spacer(Modifier.width(width.dp))
