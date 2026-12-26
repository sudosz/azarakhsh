package io.github.sudosz.azarakhsh

import androidx.compose.ui.graphics.Color
import io.github.sudosz.azarakhsh.resources.*
import kotlin.test.*

class ThemeTest {
    private class Device(initial: String? = null) : Platform {
        var data: String? = initial
        override val canConnect = true

        override fun enabled() = true

        override fun read() = data

        override fun save(value: String) {
            data = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }

    private val now = 1_790_000_000_000L
    private val bill = "0".repeat(13)

    @Test
    fun freshInstallDefaultsToSystemAndPersistsThroughSaveAndLoad() {
        val device = Device()
        val fresh = load(device)
        assertEquals(ThemeMode.SYSTEM, fresh.theme)
        assertFalse(fresh.light)

        save(device, fresh)
        val reloaded = load(device)
        assertEquals(fresh, reloaded)
        assertEquals(ThemeMode.SYSTEM, reloaded.theme)
        assertFalse(reloaded.light)
    }

    @Test
    fun legacyLightValuesAreHonoredAtLoadAndPersist() {
        fun migrated(initial: String): Household {
            val device = Device(initial)
            val loaded = load(device)
            save(device, loaded)
            val reloaded = load(device)
            assertEquals(loaded, reloaded)
            return reloaded
        }

        val light = migrated("""{"language":"EN","light":true}""")
        assertEquals(Language.EN, light.language)
        assertEquals(ThemeMode.LIGHT, light.theme)
        assertTrue(light.light)

        val explicitDark = migrated("""{"language":"FA","light":false}""")
        assertEquals(Language.FA, explicitDark.language)
        assertEquals(ThemeMode.DARK, explicitDark.theme)
        assertFalse(explicitDark.light)

        val implicitDark = migrated("""{"places":[]}""")
        assertEquals(ThemeMode.DARK, implicitDark.theme)
        assertFalse(implicitDark.light)
    }

    @Test
    fun storedSystemWithoutLegacyLightIsNotMigratedToDark() {
        val device = Device("""{"language":"TR","theme":"SYSTEM"}""")
        val system = load(device)
        assertEquals(Language.TR, system.language)
        assertEquals(ThemeMode.SYSTEM, system.theme)
        assertFalse(system.light)

        save(device, system)
        val reloaded = load(device)
        assertEquals(system, reloaded)
        assertEquals(ThemeMode.SYSTEM, reloaded.theme)
    }

    @Test
    fun allThemeSelectionsPersistAcrossSaveAndReload() {
        for (mode in ThemeMode.entries) {
            val device = Device()
            val selected = Household(language = Language.EN).withTheme(mode)
            save(device, selected)
            val reloaded = load(device)
            assertEquals(selected, reloaded)
            assertEquals(mode, reloaded.theme)
            assertEquals(mode == ThemeMode.LIGHT, reloaded.light)
        }
    }

    @Test
    fun automaticSerializationKeepsThemeWithAllHouseholdFields() {
        val place =
            Place(
                feed = Feed(),
                offsets = setOf(15, 0),
                account = Account("token", bill),
                lastBackgroundSync = 7L,
                name = "Villa",
                issue = FetchIssue.PARTIAL,
                billId = bill,
                quietStart = 22 * 60,
                quietEnd = 7 * 60,
                pausedUntil = 9L,
            )
        val state =
            Household(
                language = Language.TR,
                light = true,
                places = listOf(place),
                demo = true,
                offline = true,
                notify = true,
                testAt = 123L,
                theme = ThemeMode.LIGHT,
            )
        val device = Device()
        save(device, state)
        val restored = load(device)
        assertEquals(state.language, restored.language)
        assertEquals(state.light, restored.light)
        assertEquals(state.theme, restored.theme)
        assertEquals(state.demo, restored.demo)
        assertEquals(state.offline, restored.offline)
        assertEquals(state.notify, restored.notify)
        assertEquals(state.testAt, restored.testAt)
        val restoredPlace = restored.places.single()
        assertEquals(place.copy(account = null), restoredPlace.copy(account = null))
        assertEquals("token", restoredPlace.account?.token)
        assertEquals(bill, restoredPlace.account?.bill)
    }

    @Test
    fun resetDisconnectAndDemoChangesPreserveTheme() {
        val connected =
            Household(
                language = Language.TR,
                places = listOf(Place(Feed(), account = Account("token", bill))),
                notify = true,
            )
        for (mode in ThemeMode.entries) {
            val selected = connected.withTheme(mode)
            val cleared = selected.reset()
            assertEquals(mode, cleared.theme)
            assertEquals(mode == ThemeMode.LIGHT, cleared.light)
            assertEquals(Language.TR, cleared.language)
            assertTrue(cleared.places.isEmpty())
            assertFalse(cleared.notify)

            val device = Device()
            save(device, selected)
            save(device, cleared)
            val disconnected = load(device)
            assertEquals(mode, disconnected.theme)
            assertEquals(mode == ThemeMode.LIGHT, disconnected.light)

            val demo = selected.simulate(now)
            assertTrue(demo.demo)
            assertEquals(mode, demo.theme)
            assertEquals(mode == ThemeMode.LIGHT, demo.light)
            assertEquals(Language.TR, demo.language)
            assertEquals(mode, demo.copy(offline = true, notify = false).theme)
            assertEquals(mode, demo.reset().theme)

            val demoDevice = Device()
            save(demoDevice, demo.copy(offline = true))
            val restoredDemo = load(demoDevice)
            assertEquals(mode, restoredDemo.theme)
            assertEquals(mode == ThemeMode.LIGHT, restoredDemo.light)
        }
    }

    @Test
    fun forcedModesIgnoreBothOsStatesWhileSystemFollowsSameAppearance() {
        val lightBackground = Color(0xfff6f5f1)
        val darkBackground = Color(0xff101113)

        for (systemDark in listOf(false, true)) {
            assertEquals(
                systemDark,
                resolveDarkTheme(ThemeMode.SYSTEM, systemDark),
            )
            assertEquals(false, resolveDarkTheme(ThemeMode.LIGHT, systemDark))
            assertEquals(true, resolveDarkTheme(ThemeMode.DARK, systemDark))

            for (mode in ThemeMode.entries) {
                val dark = resolveDarkTheme(mode, systemDark)
                assertEquals(
                    if (dark) Res.drawable.tehran else Res.drawable.daylight,
                    skylineDrawable(dark),
                )
                assertEquals(
                    if (dark) darkBackground else lightBackground,
                    appColorScheme(dark).background,
                )
            }
        }

        val device = Device()
        save(device, Household(language = Language.EN).withTheme(ThemeMode.SYSTEM))
        val stored = assertNotNull(device.data)
        resolveDarkTheme(load(device).theme, false)
        resolveDarkTheme(load(device).theme, true)
        assertEquals(stored, device.data)
        assertEquals(ThemeMode.SYSTEM, load(device).theme)
    }

    @Test
    fun themeLabelsAreLocalizedForPersianEnglishAndTurkish() {
        assertEquals("پوسته", Words(Language.FA).themeTitle)
        assertEquals("Theme", Words(Language.EN).themeTitle)
        assertEquals("Tema", Words(Language.TR).themeTitle)

        assertEquals(
            listOf("سیستم", "روشن", "تیره"),
            ThemeMode.entries.map(Words(Language.FA)::themeLabel),
        )
        assertEquals(
            listOf("System", "Light", "Dark"),
            ThemeMode.entries.map(Words(Language.EN)::themeLabel),
        )
        assertEquals(
            listOf("Sistem", "Açık", "Koyu"),
            ThemeMode.entries.map(Words(Language.TR)::themeLabel),
        )
    }
}
