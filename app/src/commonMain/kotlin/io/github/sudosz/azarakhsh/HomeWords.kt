package io.github.sudosz.azarakhsh

internal val Words.selectAll
    get() = choose("انتخاب همه", "Select all", "Tümünü seç")
internal val Words.addAccount
    get() = choose("افزودن حساب دیگر", "Add another account", "Başka hesap ekle")
internal val Words.addBills
    get() = choose("افزودن قبض‌ها", "Add bills", "Fatura ekle")
internal val Words.savePending
    get() =
        choose(
            "ذخیره و همگام‌سازی خودکار",
            "Save and sync automatically",
            "Kaydet ve otomatik eşitle",
        )
internal val Words.pendingHint
    get() =
        choose(
            "قبض‌های انتخابی و نشست حساب ذخیره می‌شوند. یادآوری هر مکان پس از دریافت برنامه فعال می‌شود.",
            "Save selected bills and your session. Reminders need a schedule first.",
            "Seçilen faturalar ve oturumunuz kaydedilir. Hatırlatmalar için önce program alınmalıdır.",
        )
internal val Words.saveReady
    get() = choose("ذخیرهٔ قبض‌های آماده", "Save available homes", "Hazır evleri kaydet")
internal val Words.ready
    get() = choose("آمادهٔ ذخیره", "Ready to save", "Kayda hazır")
internal val Words.rename
    get() = choose("تغییر نام", "Rename", "Adı değiştir")
internal val Words.placeName
    get() = choose("نام مکان", "Place name", "Yer adı")
internal val Words.remove
    get() = choose("حذف", "Remove", "Kaldır")
internal val Words.removeHint
    get() =
        choose(
            "برنامه و یادآوری‌های این مکان از این دستگاه حذف می‌شود.",
            "This removes the schedule and reminders for this place from this device.",
            "Bu yerin programı ve hatırlatmaları cihazdan silinecek.",
        )
internal val Words.saveName
    get() = choose("ذخیره", "Save", "Kaydet")
internal val Words.allReminders
    get() =
        choose(
            "یادآوری‌های همهٔ مکان‌ها",
            "Reminders for all places",
            "Tüm yerler için hatırlatmalar",
        )
internal val Words.manageHint
    get() =
        choose(
            "برای تغییر یادآوری‌ها، مکان را انتخاب کنید.",
            "Select a place to change its reminders.",
            "Hatırlatmaları değiştirmek için bir yer seçin.",
        )

internal fun Words.describe(issue: FetchIssue): String {
    val explanation =
        when (issue) {
            FetchIssue.PENDING ->
                choose(
                    "در انتظار اولین دریافت برنامه. تا آن زمان یادآوری ندارید.",
                    "Waiting for the first schedule. Reminders start after sync.",
                    "İlk program bekleniyor. Hatırlatmalar eşitlemeden sonra başlar.",
                )
            FetchIssue.NETWORK ->
                choose(
                    "اتصال اینترنت را بررسی کنید.",
                    "Check your internet connection.",
                    "İnternet bağlantınızı kontrol edin.",
                )
            FetchIssue.TIMEOUT ->
                choose(
                    "پاسخ برق من دیر رسید. دوباره تلاش کنید.",
                    "Barghe Man timed out. Try again.",
                    "Yanıt gecikti. Tekrar deneyin.",
                )
            FetchIssue.SESSION -> expired
            FetchIssue.REQUEST ->
                choose(
                    "برق من درخواست برنامه را نپذیرفت. بعداً دوباره تلاش کنید.",
                    "Barghe Man rejected the schedule request. Try again later.",
                    "Barghe Man program isteğini reddetti. Daha sonra tekrar deneyin.",
                )
            FetchIssue.DATE_RANGE ->
                choose(
                    "برق من بازهٔ زمانی را نپذیرفت. تاریخ دستگاه را بررسی کنید.",
                    "Barghe Man rejected the date range. Check your device date.",
                    "Barghe Man tarih aralığını reddetti. Cihaz tarihini kontrol edin.",
                )
            FetchIssue.BILL ->
                choose(
                    "برق من درخواست را نپذیرفت. قبض را در برق من بررسی کنید.",
                    "Request rejected. Check this bill in Barghe Man.",
                    "İstek reddedildi. Faturayı Barghe Man’de kontrol edin.",
                )
            FetchIssue.SERVER ->
                choose(
                    "برق من در دسترس نیست. بعداً تلاش کنید.",
                    "Barghe Man is unavailable. Try later.",
                    "Barghe Man kullanılamıyor. Daha sonra deneyin.",
                )
            FetchIssue.FORMAT ->
                choose(
                    "پاسخ قابل خواندن نیست. برنامه را در برق من بررسی کنید.",
                    "Couldn’t read the schedule. Check Barghe Man.",
                    "Program okunamadı. Barghe Man’i kontrol edin.",
                )
            FetchIssue.PARTIAL ->
                choose(
                    "برنامه ناقص است. زمان‌ها را در برق من بررسی کنید.",
                    "Schedule incomplete. Check times in Barghe Man.",
                    "Program eksik. Saatleri Barghe Man’de kontrol edin.",
                )
            FetchIssue.RATE_LIMIT ->
                choose(
                    "تعداد درخواست‌ها زیاد است. بعداً تلاش کنید.",
                    "Too many requests. Try later.",
                    "Çok fazla istek. Daha sonra deneyin.",
                )
        }
    return "$explanation · \u2066${issue.name}\u2069"
}
