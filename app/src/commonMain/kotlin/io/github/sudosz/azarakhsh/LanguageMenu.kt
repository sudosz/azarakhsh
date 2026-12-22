package io.github.sudosz.azarakhsh

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.sudosz.azarakhsh.resources.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun LanguageMenu(w: Words, change: (Language) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.heightIn(min = 48.dp),
            colors =
                ButtonDefaults.textButtonColors(
                    containerColor = colors.surfaceVariant,
                    contentColor = colors.onSurface,
                ),
            contentPadding = PaddingValues(horizontal = 14.dp),
        ) {
            Icon(
                painterResource(Res.drawable.ic_globe),
                w.languageTitle,
                Modifier.size(18.dp),
                tint = colors.primary,
            )
            Spacer(Modifier.width(8.dp))
            Text(w.language.label)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = colors.surface,
        ) {
            Column(Modifier.widthIn(min = 202.dp).selectableGroup()) {
                Language.entries.forEach { lang ->
                    val selected = lang == w.language
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .selectable(selected, role = Role.RadioButton) {
                                expanded = false
                                if (!selected) change(lang)
                            }
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            lang.label,
                            Modifier.weight(1f),
                            color = if (selected) colors.primary else colors.onSurface,
                        )
                        RadioButton(selected, onClick = null)
                    }
                }
            }
        }
    }
}
