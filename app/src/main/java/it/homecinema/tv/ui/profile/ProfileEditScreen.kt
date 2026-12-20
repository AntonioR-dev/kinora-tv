package it.homecinema.tv.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R
import it.homecinema.tv.profile.NameError
import it.homecinema.tv.profile.Profile
import it.homecinema.tv.profile.ProfileRules
import it.homecinema.tv.ui.components.InitialFocus
import it.homecinema.tv.ui.components.MenuRow
import it.homecinema.tv.ui.components.PillButton
import it.homecinema.tv.ui.components.ScreenScaffold
import it.homecinema.tv.ui.settings.TextEntryDialog
import it.homecinema.tv.ui.theme.Light

private const val GRID_COLUMNS = 7
private const val PICK_FOCUS_SCALE = 1.14f

/** What the user chose on the create screen. */
data class ProfileDraft(val name: String, val avatar: String?, val color: String)

/**
 * Creation or change of a profile: live preview on the left; name, avatar, color, Save and Cancel on the
 * right. [editing] null creates one, and then the name dialog opens by itself once; otherwise a "Delete
 * Profile" row is added below. [saveFailed] shows that the last [onSave] could not be written.
 */
@Composable
fun ProfileEditScreen(
    profiles: List<Profile>,
    saving: Boolean,
    saveFailed: Boolean,
    onSave: (ProfileDraft) -> Unit,
    onCancel: () -> Unit,
    editing: Profile? = null,
    deleteModifier: Modifier = Modifier,
    onDelete: () -> Unit = {},
) {
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var avatar by rememberSaveable { mutableStateOf(editing?.avatar) }
    var color by rememberSaveable { mutableStateOf(editing?.color ?: ProfileRules.defaultColor(profiles)) }
    var editingName by rememberSaveable { mutableStateOf(editing == null) }
    // No "enter a name" before the user has had a chance to type one.
    var nameTouched by rememberSaveable { mutableStateOf(editing != null) }
    val nameFocus = remember { FocusRequester() }
    val avatarFocus = remember { FocusRequester() }
    val colorFocus = remember { FocusRequester() }

    // While saving, the new profile is already in the list: it must not count as a duplicate.
    val error = if (saving) null else ProfileRules.validateName(name, profiles, ownId = editing?.id)

    BackHandler(onBack = onCancel)

    ScreenScaffold(stringResource(if (editing == null) R.string.profiles_new else R.string.profiles_edit)) {
        Row {
            Preview(name, avatar, color)
            Spacer(Modifier.width(24.dp))
            // Scrolls only if it does not fit (the edit screen has one row more).
            // The bottom padding keeps a focused, enlarged button inside the scroll clip.
            Column(Modifier.width(540.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                MenuRow(
                    label = stringResource(R.string.profiles_name),
                    value = name,
                    onClick = { editingName = true },
                    modifier = Modifier.focusRequester(nameFocus),
                )
                val message = when {
                    saveFailed -> R.string.profiles_error_save
                    !nameTouched -> null
                    error == NameError.EMPTY -> R.string.profiles_error_empty
                    error == NameError.TAKEN -> R.string.profiles_error_taken
                    else -> null
                }
                Box(Modifier.height(16.dp).padding(start = 16.dp)) {
                    if (message != null) {
                        Text(
                            stringResource(message),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                        )
                    }
                }
                SectionLabel(R.string.profiles_avatar)
                Spacer(Modifier.height(11.dp))
                AvatarGrid(name, avatar, color, avatarFocus, onPick = { avatar = it })
                Spacer(Modifier.height(7.dp))
                SectionLabel(R.string.profiles_color)
                Spacer(Modifier.height(12.dp))
                ColorRow(color, colorFocus, onPick = { color = it })
                // Less room above the buttons when the delete row has to fit below them.
                Spacer(Modifier.height(if (editing == null) 42.dp else 16.dp))
                Row(
                    Modifier.padding(start = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PillButton(
                        text = stringResource(R.string.profiles_save),
                        icon = null,
                        enabled = error == null && !saving,
                        onClick = { onSave(ProfileDraft(name.trim(), avatar, color)) },
                        modifier = Modifier.widthIn(min = 96.dp),
                    )
                    PillButton(
                        text = stringResource(R.string.cancel),
                        icon = null,
                        primary = false,
                        onClick = onCancel,
                        modifier = Modifier.widthIn(min = 96.dp),
                    )
                }
                if (editing != null) {
                    Spacer(Modifier.height(4.dp))
                    MenuRow(
                        label = stringResource(R.string.profiles_delete),
                        onClick = onDelete,
                        modifier = deleteModifier,
                    )
                }
            }
        }
    }
    InitialFocus(nameFocus)

    if (editingName) {
        fun close() {
            editingName = false
            nameTouched = true
            runCatching { nameFocus.requestFocus() }
        }
        TextEntryDialog(
            label = stringResource(R.string.profiles_name_dialog),
            initial = name,
            secret = false,
            onConfirm = {
                name = it.trim()
                close()
            },
            onDismiss = ::close,
            keyboardType = KeyboardType.Text,
            capitalization = KeyboardCapitalization.Words,
            maxLength = ProfileRules.MAX_NAME_LENGTH,
        )
    }
}

@Composable
private fun Preview(name: String, avatar: String?, color: String) {
    val glow = rgb(AvatarCatalog.colors(color).top)
    Column(
        Modifier
            .width(300.dp)
            .drawBehind {
                val center = Offset(size.width / 2, 152.dp.toPx())
                val radius = 190.dp.toPx()
                drawCircle(
                    Brush.radialGradient(
                        0f to glow.copy(alpha = 0.2f),
                        0.45f to glow.copy(alpha = 0.11f),
                        1f to glow.copy(alpha = 0f),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        ProfileAvatar(avatar, name, color, 160.dp)
        Spacer(Modifier.height(18.dp))
        Text(
            name,
            style = MaterialTheme.typography.headlineMedium,
            color = Light,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SectionLabel(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelLarge,
        color = Light.copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 16.dp),
    )
}

/** "Initial" first, then the glyphs, 7 per row. Entering the grid focuses the chosen one. */
@Composable
private fun AvatarGrid(name: String, chosen: String?, color: String, chosenFocus: FocusRequester, onPick: (String?) -> Unit) {
    val initialLabel = stringResource(R.string.profiles_avatar_initial)
    Column(
        Modifier.padding(start = 16.dp).focusRestorer(chosenFocus).focusGroup(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        (listOf<String?>(null) + AvatarCatalog.IDS).chunked(GRID_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { id ->
                    val selected = id == chosen
                    Choice(
                        size = 56.dp,
                        selected = selected,
                        ringGap = 3.5.dp,
                        label = id ?: initialLabel,
                        modifier = if (selected) Modifier.focusRequester(chosenFocus) else Modifier,
                        onClick = { onPick(id) },
                    ) {
                        ProfileAvatar(id, name, color, 56.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorRow(chosen: String, chosenFocus: FocusRequester, onPick: (String) -> Unit) {
    Row(
        Modifier.padding(start = 16.dp).focusRestorer(chosenFocus).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ProfileRules.COLORS.forEach { id ->
            val selected = id == chosen
            Choice(
                size = 32.dp,
                selected = selected,
                ringGap = 4.dp,
                label = id,
                modifier = if (selected) Modifier.focusRequester(chosenFocus) else Modifier,
                onClick = { onPick(id) },
            ) {
                Box(Modifier.fillMaxSize().background(avatarBrush(id), CircleShape))
            }
        }
    }
}

/** A selectable circle: a thin ring around the chosen one while it is not focused. */
@Composable
private fun Choice(
    size: Dp,
    selected: Boolean,
    ringGap: Dp,
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (selected && !focused) {
            val ring = size + ringGap * 2
            // Larger than the cell, without moving the neighbours.
            Box(Modifier.requiredSize(ring).border(2.dp, Light.copy(alpha = 0.95f), CircleShape))
        }
        FocusableCircle(
            size = size,
            onClick = onClick,
            modifier = modifier
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    this.selected = selected
                    contentDescription = label
                },
            focusedScale = PICK_FOCUS_SCALE,
            content = content,
        )
    }
}
