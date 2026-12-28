package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*

internal fun codeCells(length: Int) = maxOf(6, length)

internal fun normalizeCode(edit: TextFieldValue): TextFieldValue? {
    val raw = digits(edit.text)
    if (raw.any { it !in '0'..'9' && !it.isWhitespace() && it != '-' }) return null
    val text = raw.filter { it in '0'..'9' }
    if (text.length > 8) return null
    if (text == edit.text) return edit
    fun offset(index: Int) = raw.take(index).count { it in '0'..'9' }
    return TextFieldValue(text, TextRange(offset(edit.selection.start), offset(edit.selection.end)))
}

/** One native editing and autofill target; the cells never expose another copy to TalkBack. */
@Composable
internal fun VerificationCodeField(
    value: TextFieldValue,
    label: String,
    enabled: Boolean,
    change: (TextFieldValue) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val count = codeCells(value.text.length)
    Text(label, modifier = Modifier.clearAndSetSemantics {})
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BasicTextField(
            value = value,
            onValueChange = { normalizeCode(it)?.let(change) },
            enabled = enabled,
            singleLine = true,
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    autoCorrectEnabled = false,
                ),
            textStyle = TextStyle(color = Color.Transparent),
            cursorBrush = SolidColor(Color.Transparent),
            modifier =
                Modifier.fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused }
                    .semantics {
                        contentDescription = label
                        contentType = ContentType.SmsOtpCode
                    },
            decorationBox = { editor ->
                Box(contentAlignment = Alignment.CenterStart) {
                    editor()
                    Row(
                        Modifier.fillMaxWidth().clearAndSetSemantics {},
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        repeat(count) { index ->
                            val active =
                                focused && index == value.selection.end.coerceAtMost(count - 1)
                            val shape = RoundedCornerShape(12.dp)
                            Box(
                                Modifier.weight(1f)
                                    .height(56.dp)
                                    .background(
                                        if (active) colors.primary.copy(alpha = .08f)
                                        else colors.surface,
                                        shape,
                                    )
                                    .border(
                                        if (active) 2.dp else 1.dp,
                                        if (active) colors.primary else colors.outline,
                                        shape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index < value.text.length)
                                    Text(value.text[index].toString(), fontSize = 22.sp)
                                else if (active)
                                    Box(Modifier.size(2.dp, 22.dp).background(colors.primary))
                            }
                        }
                    }
                }
            },
        )
    }
    LaunchedEffect(enabled) { if (enabled) focus.requestFocus() }
}
