package com.tuxunchat.android.ui.chats

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import com.tuxunchat.android.util.TextSelectionLogic

/**
 * Which message is in text-selection mode, and the range it holds
 * (§108). Hoisted to the message list so only one message can be
 * selecting at a time; null means no selection anywhere.
 */
data class MessageTextSelection(
    val messageId: String,
    val selection: TextRange
)

/**
 * A message body that can be long-pressed into text selection
 * (§108, WeChat-style).
 *
 * A read-only [BasicTextField] (not SelectionContainer): the
 * framework does the word selection on long-press, the drag
 * handles and the floating Copy / Select All toolbar, while
 * [TextSelectionLogic.normalizeSelection] corrects the one thing
 * it cannot know — a long-press inside a link expands to the
 * whole link. Read-only means no keyboard, no cursor and no
 * editing; losing focus (tap on another bubble, the input bar)
 * clears the selection.
 */
@Composable
fun SelectableMessageText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    selection: TextRange,
    onSelectionChange: (TextRange) -> Unit,
    modifier: Modifier = Modifier
) {
    BasicTextField(
        value = TextFieldValue(text, selection),
        onValueChange = { next ->
            val normalized = TextSelectionLogic.normalizeSelection(
                text.text,
                selection,
                next.selection
            )
            if (normalized != next.selection) {
                onSelectionChange(normalized)
            } else {
                onSelectionChange(next.selection)
            }
        },
        readOnly = true,
        textStyle = style.copy(color = color),
        cursorBrush = SolidColor(Color.Transparent),
        modifier = modifier.onFocusChanged { focusState ->
            if (!focusState.isFocused && !selection.collapsed) {
                onSelectionChange(TextRange.Zero)
            }
        }
    )
}
