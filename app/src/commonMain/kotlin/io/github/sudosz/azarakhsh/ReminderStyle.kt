package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.Serializable

@Serializable
internal enum class ReminderStyle {
    NORMAL,
    SILENT,
    VIBRATE,
}

internal fun Household.withReminderStyle(index: Int, style: ReminderStyle): Household {
    if (index !in places.indices || places[index].reminderStyle == style) return this
    return copy(
        places =
            places.mapIndexed { i, place ->
                if (i == index) place.copy(reminderStyle = style) else place
            },
    )
}

internal fun Household.reminderStyleForAlert(alertId: String): ReminderStyle {
    val index = alertId.substringBefore('-').toIntOrNull() ?: return ReminderStyle.NORMAL
    return places.getOrNull(index)?.reminderStyle ?: ReminderStyle.NORMAL
}

internal val Words.reminderStyleTitle
    get() = choose("نوع یادآوری", "Reminder style", "Hatırlatma stili")

internal val Words.reminderStyleNote
    get() =
        choose(
            "تنظیمات اعلان دستگاه و حالت مزاحم‌نشو اعمال می‌شوند.",
            "Device notification settings and Do Not Disturb still apply.",
            "Cihaz bildirim ayarları ve Rahatsız Etmeyin geçerlidir.",
        )

internal fun Words.reminderStyleLabel(style: ReminderStyle): String =
    when (style) {
        ReminderStyle.NORMAL -> choose("عادی", "Normal", "Normal")
        ReminderStyle.SILENT -> choose("بی‌صدا", "Silent", "Sessiz")
        ReminderStyle.VIBRATE -> choose("فقط لرزش", "Vibrate only", "Yalnızca titreşim")
    }

@Composable
internal fun ReminderStylePicker(
    w: Words,
    selected: ReminderStyle,
    change: (ReminderStyle) -> Unit,
) {
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(w.reminderStyleTitle, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReminderStyle.entries.forEach { style ->
                    val active = style == selected
                    val shape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(
                                if (active) colors.secondaryContainer else colors.surfaceVariant,
                            )
                            .border(
                                1.dp,
                                if (active) colors.primary else Color.Transparent,
                                shape,
                            )
                            .selectable(
                                selected = active,
                                role = Role.RadioButton,
                                onClick = { if (!active) change(style) },
                            )
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            w.reminderStyleLabel(style),
                            color =
                                if (active) colors.onSecondaryContainer
                                else colors.onSurfaceVariant,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }
            }
            Text(w.reminderStyleNote, color = colors.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
