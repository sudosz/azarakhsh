package io.github.sudosz.azarakhsh

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.ktor.utils.io.errors.IOException
import kotlin.test.*

class RecoveryCopyTest {
    @Test
    fun transportFailureDoesNotEstablishEgressCountry() {
        assertEquals(
            "Couldn’t connect. Please try again.",
            Words(Language.EN).loginError(Connection.Stage.CODE, IOException()),
        )
        for (language in Language.entries) {
            val w = Words(language)
            for (stage in Connection.Stage.entries) {
                assertFalse("VPN" in w.loginError(stage, IOException()))
                for (error in
                    listOf(ExpiredLogin(), IllegalArgumentException(), NoSuchElementException())) {
                    assertFalse("VPN" in w.loginError(stage, error))
                }
            }
            for (issue in FetchIssue.entries) assertFalse("VPN" in w.describe(issue))
            assertFalse("VPN" in w.unavailable + w.billsUnavailable + w.intro + w.notice)
        }
    }

    @Test
    fun singleEditorNormalizesPasteSelectionAndBackspaceWithoutTruncation() {
        val paste = "۰۱ ٢٣-۴5"
        val normalized = normalizeCode(TextFieldValue(paste, TextRange(paste.length)))!!
        assertEquals("012345", normalized.text)
        assertEquals(TextRange(6), normalized.selection)
        assertEquals(
            TextRange(1, 3),
            normalizeCode(TextFieldValue("۱-۲۳", TextRange(2, 4)))!!.selection,
        )
        val deleted = normalizeCode(TextFieldValue(normalized.text.dropLast(1), TextRange(5)))!!
        assertEquals("01234", deleted.text)
        assertEquals(TextRange(5), deleted.selection)
        for (n in 0..8) {
            val digits = "۱۲۳۴۵۶۷۸".take(n)
            assertEquals("12345678".take(n), normalizeCode(TextFieldValue(digits))!!.text)
            assertEquals(maxOf(6, n), codeCells(n))
        }
        assertNull(normalizeCode(TextFieldValue("123456789")))
        assertNull(normalizeCode(TextFieldValue("x123456")))
    }
}
