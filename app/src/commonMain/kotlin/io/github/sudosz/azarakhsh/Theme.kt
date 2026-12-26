package io.github.sudosz.azarakhsh

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sudosz.azarakhsh.resources.*
import org.jetbrains.compose.resources.DrawableResource

internal enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

internal val LocalDarkAppearance = staticCompositionLocalOf { false }

internal fun resolveDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean =
    when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

@Composable
internal fun resolvedDarkAppearance(mode: ThemeMode): Boolean =
    resolveDarkTheme(mode, isSystemInDarkTheme())

internal fun Household.withTheme(mode: ThemeMode): Household =
    copy(theme = mode, light = mode == ThemeMode.LIGHT)

internal fun appColorScheme(dark: Boolean): ColorScheme =
    if (dark)
        darkColorScheme(
            secondaryContainer = Color(0xff49331d),
            onSecondaryContainer = Color(0xffffc367),
            primary = Color(0xffffc367),
            onPrimary = Color(0xff161614),
            background = Color(0xff101113),
            onBackground = Color(0xfff6f6f6),
            surface = Color(0xff1b1d20),
            onSurface = Color(0xfff6f6f6),
            surfaceVariant = Color(0xff25282d),
            onSurfaceVariant = Color(0xffb5b7bd),
            outlineVariant = Color(0xff303236),
        )
    else
        lightColorScheme(
            secondaryContainer = Color(0xffffe5c1),
            onSecondaryContainer = Color(0xff683507),
            primary = Color(0xff884609),
            onPrimary = Color.White,
            background = Color(0xfff6f5f1),
            onBackground = Color(0xff1b1c20),
            surface = Color.White,
            onSurface = Color(0xff1b1c20),
            surfaceVariant = Color(0xffeae7df),
            onSurfaceVariant = Color(0xff585a63),
            outlineVariant = Color(0xffe4e3df),
        )

internal fun skylineDrawable(dark: Boolean): DrawableResource =
    if (dark) Res.drawable.tehran else Res.drawable.daylight

internal val Words.themeTitle
    get() = choose("پوسته", "Theme", "Tema")

internal fun Words.themeLabel(mode: ThemeMode): String =
    when (mode) {
        ThemeMode.SYSTEM -> choose("سیستم", "System", "Sistem")
        ThemeMode.LIGHT -> choose("روشن", "Light", "Açık")
        ThemeMode.DARK -> choose("تیره", "Dark", "Koyu")
    }

@Composable
internal fun ThemePicker(w: Words, selected: ThemeMode, change: (ThemeMode) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(w.themeTitle)
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                val active = mode == selected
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
                            onClick = { if (!active) change(mode) },
                        )
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        w.themeLabel(mode),
                        color =
                            if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
