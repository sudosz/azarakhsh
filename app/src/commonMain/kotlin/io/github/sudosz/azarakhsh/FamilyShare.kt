package io.github.sudosz.azarakhsh

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** A reviewed, privacy-safe plain-text snapshot for one selected home. */
internal class FamilyShareSnapshot(
    val placeIndex: Int,
    private val identity: String,
    val subject: String,
    val text: String,
) {
    internal fun sameSelection(index: Int, other: FamilyShareSnapshot): Boolean =
        placeIndex == index && other.placeIndex == index && identity == other.identity

    override fun equals(other: Any?): Boolean =
        other is FamilyShareSnapshot &&
            placeIndex == other.placeIndex &&
            identity == other.identity &&
            subject == other.subject &&
            text == other.text

    override fun hashCode(): Int {
        var result = placeIndex
        result = 31 * result + identity.hashCode()
        result = 31 * result + subject.hashCode()
        result = 31 * result + text.hashCode()
        return result
    }

    override fun toString(): String =
        "FamilyShareSnapshot(placeIndex=$placeIndex, subject=$subject, text=$text)"
}

internal sealed interface FamilyShareReview {
    data class Ready(val snapshot: FamilyShareSnapshot) : FamilyShareReview

    data class Changed(val snapshot: FamilyShareSnapshot) : FamilyShareReview

    data object Unavailable : FamilyShareReview
}

private fun Place.familyShareIdentity(): String {
    val bill = billId?.takeIf { it.isNotBlank() } ?: account?.bill?.takeIf { it.isNotBlank() }
    if (bill != null) return "bill:$bill"
    val custom = name.trim()
    return if (custom.isNotEmpty()) "name:$custom" else "local"
}

/**
 * Builds localized generic text from the same fresh, validated, deduplicated windows used by the
 * calendar export. Home names, account details and outage/provider identifiers are never included.
 * The internal selection identity stays private and is only used to revalidate the chosen home.
 */
internal fun Household.familyShareSnapshot(placeIndex: Int, now: Long): FamilyShareSnapshot? {
    val place = places.getOrNull(placeIndex) ?: return null
    val manual = place.useManual
    val windows = upcomingOutageWindows(placeIndex, now) ?: return null
    val identity = place.familyShareIdentity()
    val words = Words(language)
    return runCatching {
        val subject = words.familyShareSubject(demo, manual)
        val lines = ArrayList<String>(windows.size + 3)
        lines += subject
        for (window in windows) {
            lines += "• ${words.familyShareWindow(window.start, window.end)}"
        }
        lines += ""
        lines += words.familyShareTimeZone
        lines += if (manual) words.familyShareManualFooter else words.familyShareFooter
        FamilyShareSnapshot(placeIndex, identity, subject, lines.joinToString("\n"))
    }
        .getOrNull()
}

/**
 * Recomputes the preview against the current state and time before handing text to the share sheet.
 * A changed or no-longer-fresh selection is never reported as ready to share.
 */
internal fun Household.revalidateFamilyShare(
    preview: FamilyShareSnapshot,
    placeIndex: Int,
    now: Long,
): FamilyShareReview {
    if (preview.placeIndex != placeIndex) return FamilyShareReview.Unavailable
    val current = familyShareSnapshot(placeIndex, now) ?: return FamilyShareReview.Unavailable
    if (!preview.sameSelection(placeIndex, current)) return FamilyShareReview.Unavailable
    return if (current == preview) FamilyShareReview.Ready(current)
    else FamilyShareReview.Changed(current)
}

/**
 * Reads the saved household off the main thread at confirmation time and revalidates the reviewed
 * preview against it. Missing, corrupt or unreadable saved state fails closed.
 */
internal suspend fun confirmFamilyShare(
    platform: Platform,
    preview: FamilyShareSnapshot,
    placeIndex: Int,
    now: Long,
): FamilyShareReview =
    withContext(ioDispatcher) {
        val saved =
            try {
                load(platform)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext FamilyShareReview.Unavailable
            }
        saved.revalidateFamilyShare(preview, placeIndex, now)
    }

internal fun Words.familyShareWindow(start: Long, end: Long): String {
    val startDate = tehranDate(start)
    val endDate = tehranDate(end)
    return if (startDate == endDate) {
        "${date(startDate)} · ${time(start)}$to${time(end)}"
    } else {
        "${date(startDate)} ${time(start)}$to${date(endDate)} ${time(end)}"
    }
}

internal fun Words.familyShareSubject(isDemo: Boolean, manual: Boolean = false): String {
    val base =
        if (manual) {
            choose(
                "خاموشی‌های برنامهٔ دستی · Asia/Tehran",
                "Manual schedule outages · Asia/Tehran",
                "Elle girilen program kesintileri · Asia/Tehran",
            )
        } else {
            choose(
                "خاموشی‌های برنامه‌ریزی‌شده · Asia/Tehran",
                "Scheduled power outages · Asia/Tehran",
                "Planlı elektrik kesintileri · Asia/Tehran",
            )
        }
    return if (isDemo) "$sample · $base" else base
}

internal val Words.familyShareTitle
    get() =
        choose(
            "اشتراک‌گذاری با خانواده · {0}",
            "Share with family · {0}",
            "Aileyle paylaş · {0}",
        )

internal val Words.familyShareAction
    get() = choose("پیش‌نمایش و اشتراک‌گذاری", "Preview & share", "Önizle ve paylaş")

internal val Words.familyShareNote
    get() =
        choose(
            "فقط تاریخ و ساعت‌های عمومی خاموشی این مکان را نشان می‌دهد؛ بدون نام مکان، شناسهٔ قبض، توکن یا حساب. ابتدا پیش‌نمایش را ببینید؛ پیام فقط پس از انتخاب برنامه و ارسال در آن فرستاده می‌شود.",
            "Shows only this home’s generic outage dates and times—no home name, bill ID, token or account. Review the preview first; the message is sent only after you choose an app and send it there.",
            "Yalnızca bu evin genel kesinti tarih ve saatlerini gösterir: ev adı, fatura no., belirteç veya hesap içermez. Önce önizlemeyi inceleyin; ileti yalnızca bir uygulama seçip orada gönderdiğinizde iletilir.",
        )

internal val Words.familyShareDialogTitle
    get() = choose("پیش‌نمایش پیام", "Message preview", "Mesaj önizlemesi")

internal val Words.familyShareTimeZone
    get() =
        choose(
            "زمان‌ها به وقت تهران (Asia/Tehran) است.",
            "Times are in Tehran time (Asia/Tehran).",
            "Saatler Tahran saatine (Asia/Tehran) göredir.",
        )

internal val Words.familyShareFooter
    get() =
        choose(
            "نسخهٔ لحظه‌ای از آخرین برنامهٔ تازه؛ ممکن است با تغییر برنامه عوض شود.",
            "One-time snapshot of the latest fresh schedule; it may change when the schedule changes.",
            "Son güncel programın tek seferlik anlık görüntüsü; program değişince değişebilir.",
        )

internal val Words.familyShareManualFooter
    get() =
        choose(
            "نسخهٔ لحظه‌ای از برنامهٔ دستی این مکان؛ ممکن است با تغییر برنامهٔ دستی عوض شود.",
            "One-time snapshot of this home’s manual schedule; it may change when the manual schedule changes.",
            "Bu evin elle girilen programının tek seferlik anlık görüntüsü; elle girilen program değişince değişebilir.",
        )

internal val Words.familyShareConfirm
    get() = choose("باز کردن صفحهٔ اشتراک‌گذاری", "Open share sheet", "Paylaşım sayfasını aç")

internal val Words.familyShareChanged
    get() =
        choose(
            "برنامه تغییر کرد. پیش‌نمایش به‌روز شد؛ دوباره بررسی کنید.",
            "The schedule changed. Preview updated—review it again.",
            "Program değişti. Önizleme güncellendi; yeniden inceleyin.",
        )

internal val Words.familyShareOpenFailed
    get() =
        choose(
            "صفحهٔ اشتراک‌گذاری باز نشد.",
            "Couldn’t open the share sheet.",
            "Paylaşım sayfası açılamadı.",
        )

internal val Words.familyShareUnavailable
    get() =
        choose(
            "برنامهٔ تازه با خاموشی پیش‌رو لازم است.",
            "Needs a fresh schedule with upcoming outages.",
            "Yaklaşan kesintileri olan güncel bir program gerekli.",
        )
