package io.github.sudosz.azarakhsh

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsCopyTest {
    @Test
    fun settingsCreditUsesExactCopyAndClickableAuthorLink() {
        assertEquals("Made with ❤️ by sudosz", SETTINGS_CREDIT)
        for (language in Language.entries) {
            assertEquals(SETTINGS_CREDIT, Words(language).credit, language.name)
        }

        val credit = settingsCreditAnnotatedString(lightColorScheme())
        assertEquals("Made with ❤️ by sudosz", credit.text)
        val link = credit.getLinkAnnotations(0, credit.length).single()
        assertEquals("https://github.com/sudosz", assertIs<LinkAnnotation.Url>(link.item).url)
        assertEquals("Made with ❤️ by sudosz".indexOf("sudosz"), link.start)
        assertEquals("Made with ❤️ by sudosz".length, link.end)
    }

    @Test
    fun authorLinkHasVisibleFocusWithoutAnUnderline() {
        for (scheme in listOf(lightColorScheme(), darkColorScheme())) {
            val credit = settingsCreditAnnotatedString(scheme)
            val styles = credit.getLinkAnnotations(0, credit.length).single().item.styles
            assertEquals(TextDecoration.None, styles?.style?.textDecoration)
            assertEquals(TextDecoration.None, styles?.focusedStyle?.textDecoration)
            assertEquals(TextDecoration.None, styles?.pressedStyle?.textDecoration)
            assertEquals(scheme.primary, styles?.focusedStyle?.background)
            assertEquals(scheme.onPrimary, styles?.focusedStyle?.color)
        }
    }

    @Test
    fun manualAddHomeUsesExactPersianLabelAndSettingsCopyIsLocalized() {
        assertEquals("افزودن دستی خانه", Words(Language.FA).manualAddHome)
        assertEquals(3, Language.entries.map { Words(it).manualAddHome }.toSet().size)

        val settingsKeys =
            listOf<(Words) -> String>(
                { it.settings },
                { it.languageTitle },
                { it.locations },
                { it.manageHint },
                { it.myBills },
                { it.addAccount },
                { it.connect },
                { it.manualTitle },
                { it.manualSetUp },
                { it.manualEditSchedule },
                { it.manualAddHome },
                { it.manualRemindersTitle },
                { it.manualRemindersNote },
                { it.manualUseTitle },
                { it.manualUseBody },
                { it.manualUseConfirm },
                { it.manualUseProvider },
                { it.reminders },
                { it.rename },
                { it.remove },
                { it.removeHint },
                { it.placeName },
                { it.saveName },
                { it.cancel },
                { it.offline },
                { it.demoWarning },
                { it.disconnect },
                { it.confirm },
                { it.themeTitle },
            )
        for (language in Language.entries) {
            val words = Words(language)
            for (key in settingsKeys) {
                assertTrue(key(words).isNotBlank(), "$language: blank settings copy")
            }
            assertFalse(words.credit.contains("ساخته"), language.name)
        }
    }

    @Test
    fun issueNoticesExplainInEachLanguageWithoutRawDiagnosticTokens() {
        for (language in Language.entries) {
            val words = Words(language)
            for (issue in FetchIssue.entries) {
                val notice = words.describe(issue)
                assertTrue(notice.isNotBlank(), "$language: $issue")
                assertFalse(notice.contains(issue.name), "$language: ${issue.name}: $notice")
                assertFalse(notice.contains("\u2066"), "$language: $issue leaked bidi token")
            }
            assertEquals(words.expired, words.describe(FetchIssue.SESSION), language.name)
        }

        assertEquals(
            "Check your internet connection.",
            Words(Language.EN).describe(FetchIssue.NETWORK),
        )
        assertEquals(
            "اتصال اینترنت را بررسی کنید.",
            Words(Language.FA).describe(FetchIssue.NETWORK),
        )
        // Detailed tokens remain available to provider diagnostics without entering the notice.
        assertEquals("NETWORK", FetchIssue.NETWORK.name)
    }
}
