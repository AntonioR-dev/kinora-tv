@file:OptIn(ExperimentalTvMaterial3Api::class)

package it.homecinema.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.homecinema.tv.R

/**
 * One field at a time, in a dialog: the text field exists only here,
 * so on the page the remote does not get trapped in the cursor.
 */
@Composable
fun TextEntryDialog(
    label: String,
    initial: String,
    secret: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    /** With [secret], adds a Show/Hide button so a typo can be spotted. Starts masked; the choice is not saved. */
    revealable: Boolean = false,
    /** null: a password keyboard with [secret], otherwise the address keyboard. */
    keyboardType: KeyboardType? = null,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    /** Longer input is cut. */
    maxLength: Int? = null,
    imeAction: ImeAction = ImeAction.Done,
    /** A line under the field, for what may be typed. */
    hint: String? = null,
) {
    // remember and not rememberSaveable: the password must not go into the saved state.
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var shown by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    Dialog(onDismissRequest = onDismiss) {
        val dialogFocusManager = LocalFocusManager.current
        Column(
            Modifier
                .width(520.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(label, style = MaterialTheme.typography.titleLarge, color = Color.White)
            BasicTextField(
                value = value,
                onValueChange = { value = if (maxLength == null) it else it.limitedTo(maxLength) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White),
                cursorBrush = SolidColor(Color.White),
                visualTransformation = if (secret && !(revealable && shown)) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = capitalization,
                    autoCorrectEnabled = false,
                    keyboardType = keyboardType ?: if (secret) KeyboardType.Password else KeyboardType.Uri,
                    imeAction = imeAction,
                ),
                keyboardActions = KeyboardActions(onDone = { onConfirm(value.text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onPreviewKeyEvent {
                        // With the keyboard closed, Down moves to the confirm button.
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown) {
                            dialogFocusManager.moveFocus(FocusDirection.Down)
                        } else {
                            false
                        }
                    }
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .padding(14.dp),
            )
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onConfirm(value.text) }) {
                    Text(stringResource(R.string.ok))
                }
                if (secret && revealable) {
                    Button(onClick = { shown = !shown }) {
                        Text(stringResource(if (shown) R.string.tmdb_settings_hide else R.string.tmdb_settings_show))
                    }
                }
            }
        }
        LaunchedEffect(Unit) { fieldFocus.requestFocus() }
    }
}

/** At most [max] UTF-16 units, without splitting a surrogate pair. */
private fun TextFieldValue.limitedTo(max: Int): TextFieldValue {
    if (text.length <= max) return this
    val cut = text.take(max).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
    return TextFieldValue(cut, TextRange(selection.end.coerceAtMost(cut.length)))
}
