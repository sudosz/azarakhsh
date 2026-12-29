package io.github.sudosz.azarakhsh

internal const val SETTINGS_CREDIT_PREFIX = "Made with ❤️ by "
internal const val SETTINGS_AUTHOR = "sudosz"
internal const val SETTINGS_AUTHOR_URL = "https://github.com/sudosz"
internal const val SETTINGS_CREDIT = "Made with ❤️ by sudosz"

internal enum class Language(val label: String) {
    FA("فارسی"),
    EN("English"),
    TR("Türkçe"),
}

internal class Words(val language: Language) {
    fun choose(fa: String, en: String, tr: String) =
        when (language) {
            Language.FA -> fa
            Language.EN -> en
            Language.TR -> tr
        }

    val app
        get() = choose("آذرخش", "Azarakhsh", "Azarakhsh")

    val today
        get() = choose("امروز", "Today", "Bugün")

    val calendar
        get() = choose("تقویم", "Calendar", "Takvim")

    val reminders
        get() = choose("یادآوری‌ها", "Reminders", "Hatırlatıcılar")

    val settings
        get() = choose("تنظیمات", "Settings", "Ayarlar")

    val home
        get() = choose("خانه", "Home", "Ev")

    val work
        get() = choose("محل کار", "Work", "İş yeri")

    val family
        get() = choose("خانهٔ پدر", "Dad’s home", "Babamın evi")

    val to
        get() = choose(" تا ", " – ", " – ")

    val stale
        get() = choose("برنامه به‌روز نیست", "Out of date", "Güncel değil")

    val empty
        get() = choose("خاموشی اعلام نشده", "None reported", "Kesinti bildirilmedi")

    val upcoming
        get() =
            choose(
                "تا خاموشی برنامه‌ریزی‌شدهٔ {0}",
                "{0} · Planned outage in",
                "{0} · Planlı kesintiye kalan süre",
            )

    val hours
        get() = choose("ساعت و", "hr", "saat")

    val minutes
        get() = choose("دقیقه", "min", "dakika")

    val reminder
        get() = choose("یادآوری", "Reminders", "Hatırlatıcılar")

    val before
        get() = choose("{0} دقیقه قبل", "{0} min before", "{0} dk önce")

    val off
        get() = choose("خاموش", "Off", "Kapalı")

    val locations
        get() = choose("مکان‌های من", "My places", "Yerlerim")

    val week
        get() = choose("برنامهٔ هفته", "This week", "Bu hafta")

    val sample
        get() = choose("دادهٔ نمونه", "Sample data", "Örnek veri")

    val reminderTitle
        get() = choose("یادآوری‌های {0}", "{0} reminders", "{0} hatırlatıcıları")

    val prompt
        get() =
            choose(
                "چند دقیقه قبل از خاموشی به شما خبر بدهیم؟",
                "How soon before the outage should we remind you?",
                "Kesintiden kaç dakika önce hatırlatalım?",
            )

    val disabled
        get() = choose("یادآوری‌ها خاموش‌اند.", "Reminders are off.", "Hatırlatıcılar kapalı.")

    val languageTitle
        get() = choose("زبان", "Language", "Dil")

    val light
        get() = choose("حالت روشن", "Light mode", "Açık tema")

    val offline
        get() = choose("شبیه‌سازی آفلاین", "Simulate offline mode", "Çevrimdışı modu dene")

    val credit
        get() = SETTINGS_CREDIT

    val connect
        get() = choose("اتصال به خانه", "Connect your home", "Evini bağla")

    val intro
        get() =
            choose(
                "با تأیید شماره در برق من، برنامهٔ خاموشی خانه به‌طور خودکار بررسی می‌شود.",
                "Verify your number with Barghe Man to refresh the schedule for your home automatically.",
                "Evinizin kesinti programını otomatik almak için numaranızı Barghe Man ile doğrulayın.",
            )

    val demo
        get() = choose("دیدن نمونهٔ آفلاین", "Explore offline demo", "Çevrimdışı demoyu aç")

    val notice
        get() =
            choose(
                "اتصال آزمایشی است. فقط از قبض خودتان استفاده کنید.",
                "Experimental connection. Use only your own bill.",
                "Deneysel bağlantı. Yalnızca kendi faturanızı kullanın.",
            )

    val send
        get() = choose("دریافت کد پیامکی", "Send SMS code", "SMS kodu gönder")

    val phone
        get() = choose("شمارهٔ همراه", "Mobile number", "Cep telefonu")

    val code
        get() = choose("کد پیامکی", "SMS code", "SMS kodu")

    val bill
        get() = choose("شناسهٔ قبض ۱۳ رقمی", "13-digit bill ID", "13 haneli fatura no.")

    val verifyCode
        get() = choose("تأیید کد", "Verify code", "Kodu doğrula")

    val pickBill
        get() = choose("انتخاب قبض‌ها", "Choose bills", "Faturaları seç")

    val myBills
        get() = choose("قبض‌های من", "My bills", "Faturalarım")

    val manualBill
        get() = choose("وارد کردن شناسهٔ قبض", "Enter a bill ID", "Fatura numarası gir")

    val noBills
        get() =
            choose(
                "قبضی برای این شماره پیدا نشد.",
                "No bills linked to this number.",
                "Bu numaraya bağlı fatura yok.",
            )

    val billsUnavailable
        get() =
            choose(
                "فهرست قبض‌ها دریافت نشد. شناسه را وارد کنید یا دوباره تلاش کنید.",
                "Couldn’t load your bills. Enter an ID or retry.",
                "Faturalar yüklenemedi. Numarayı girin veya tekrar deneyin.",
            )

    val retry
        get() = choose("تلاش دوباره", "Retry", "Tekrar dene")

    val loadingBills
        get() = choose("در حال دریافت قبض‌ها…", "Loading your bills…", "Faturalar yükleniyor…")

    val currentBill
        get() = choose("ذخیره شده", "Saved", "Kayıtlı")

    val refresh
        get() = choose("به‌روزرسانی", "Refresh", "Yenile")

    val checked
        get() = choose("آخرین بررسی", "Last checked", "Son kontrol")

    val backgroundSync
        get() =
            choose(
                "آخرین همگام‌سازی پس‌زمینه",
                "Last background sync",
                "Son arka plan eşitlemesi",
            )

    val current
        get() =
            choose(
                "در بازهٔ خاموشی برنامه‌ریزی‌شده",
                "Scheduled outage window",
                "Planlı kesinti aralığı",
            )

    val unavailable
        get() =
            choose(
                "برنامه به‌روزرسانی نشد. اتصال را بررسی کنید و دوباره تلاش کنید.",
                "Couldn’t refresh. Check your connection and try again.",
                "Güncellenemedi. Bağlantınızı kontrol edip tekrar deneyin.",
            )

    // A transport error alone says nothing about the user's egress country.
    fun loginError(stage: Connection.Stage, cause: Exception): String {
        if (stage == Connection.Stage.BILL || cause !is io.ktor.utils.io.errors.IOException)
            return connectionError(stage)
        return choose(
            "اتصال برقرار نشد. لطفاً دوباره تلاش کنید.",
            "Couldn’t connect. Please try again.",
            "Bağlantı kurulamadı. Lütfen tekrar deneyin.",
        )
    }

    fun connectionError(stage: Connection.Stage) =
        when (stage) {
            Connection.Stage.PHONE ->
                choose(
                    "درخواست کد انجام نشد. شماره و اتصال اینترنت را بررسی کنید.",
                    "Couldn’t start sign-in. Check your number and connection.",
                    "Giriş başlatılamadı. Numaranızı ve bağlantınızı kontrol edin.",
                )
            Connection.Stage.CODE ->
                choose(
                    "کد تأیید نشد. کد پیامک و اتصال اینترنت را بررسی کنید.",
                    "Couldn’t verify the code. Check the SMS and your connection.",
                    "Kod doğrulanamadı. SMS’i ve bağlantınızı kontrol edin.",
                )
            Connection.Stage.BILL ->
                choose(
                    "برنامهٔ خاموشی دریافت نشد. قبض را بررسی کنید و دوباره تلاش کنید.",
                    "Couldn’t load the schedule. Check your bill and try again.",
                    "Program alınamadı. Faturanızı kontrol edip tekrar deneyin.",
                )
        }

    val browserError
        get() =
            choose(
                "سایت برق من باز نشد.",
                "Couldn’t open the Barghe Man website.",
                "Barghe Man sitesi açılamadı.",
            )

    val expired
        get() =
            choose(
                "برای به‌روزرسانی دوباره وارد شوید.",
                "Sign in again to refresh.",
                "Yenilemek için tekrar giriş yapın.",
            )

    val testLater
        get() = choose("یادآوری آزمایشی در یک دقیقه", "Test in 1 minute", "1 dakika sonra dene")

    val cancelTest
        get() =
            choose("لغو یادآوری آزمایشی", "Cancel test reminder", "Test hatırlatıcısını iptal et")

    val testHint
        get() =
            choose(
                "صفحه را قفل کنید. حدود یک دقیقه دیگر یک اعلان آزمایشی می‌فرستیم.",
                "Lock the screen. Expect a test alert in about a minute.",
                "Ekranı kilitleyin. Yaklaşık bir dakika içinde test bildirimi alacaksınız.",
            )

    val test
        get() = choose("ارسال اعلان آزمایشی", "Send test notification", "Test bildirimi gönder")

    val enable
        get() = choose("فعال کردن اعلان‌ها", "Enable notifications", "Bildirimleri etkinleştir")

    val testBody
        get() =
            choose(
                "این یک یادآوری آزمایشی است.",
                "This is a test reminder.",
                "Bu bir test hatırlatıcısıdır.",
            )

    val disconnect
        get() =
            choose(
                "قطع اتصال و حذف داده‌ها",
                "Disconnect and delete data",
                "Bağlantıyı kes ve verileri sil",
            )

    val confirm
        get() =
            choose(
                "برنامه و یادآوری‌ها از این دستگاه حذف می‌شوند.",
                "This removes the schedule and reminders from this device.",
                "Bu cihazdaki program ve hatırlatıcılar silinecek.",
            )

    val cancel
        get() = choose("لغو", "Cancel", "İptal")

    val change
        get() = choose("تغییر شماره", "Change number", "Numarayı değiştir")

    val next
        get() = choose("خاموشی برنامه‌ریزی‌شده", "Planned outage", "Planlı kesinti")

    val changeAlert
        get() =
            choose(
                "برنامهٔ خاموشی تغییر کرد",
                "Outage schedule changed",
                "Kesinti programı değişti",
            )

    val tomorrow
        get() = choose("فردا", "Tomorrow", "Yarın")

    val changed
        get() =
            choose(
                "برنامه را بررسی کنید.",
                "Check the latest schedule.",
                "Güncel programı kontrol edin.",
            )

    val demoWarning
        get() =
            choose(
                "این برنامه نمونه است. اعلان‌ها نیز آزمایشی‌اند.",
                "These schedules and alerts are fictional.",
                "Programlar ve uyarılar örnektir.",
            )

    val alerts
        get() = choose("یادآوری‌های این مکان", "Alerts for this place", "Bu yer için bildirimler")

    val supported
        get() =
            choose(
                "اعلان‌ها در این دستگاه در دسترس نیستند.",
                "Notifications are unavailable on this device.",
                "Bu cihazda bildirimler kullanılamıyor.",
            )

    val approximate
        get() =
            choose(
                "زمان اعلان‌ها تقریبی است.",
                "Alert times are approximate.",
                "Bildirim saatleri yaklaşıktır.",
            )

    val open
        get() = choose("مشاهده در برق من", "Open Barghe Man", "Barghe Man sitesini aç")

    val noSchedule
        get() = choose("برنامه‌ای در دسترس نیست", "Schedule unavailable", "Program mevcut değil")

    val unsupported
        get() =
            choose(
                "این میزکار از اعلان‌های سینی سیستم پشتیبانی نمی‌کند.",
                "This desktop has no system tray for reminders.",
                "Bu masaüstünde hatırlatıcılar için sistem tepsisi yok.",
            )

    val quit
        get() = choose("خروج", "Quit", "Çıkış")

    val invalid
        get() =
            choose(
                "اطلاعات ذخیره‌شده خوانده نشد.",
                "Could not access local storage.",
                "Kayıtlı veriler okunamadı.",
            )

    val remindersNotScheduled
        get() =
            choose(
                "ذخیره شد، اما یادآوری‌ها به‌روز نشدند.",
                "Saved, but reminders could not be updated.",
                "Kaydedildi, ancak hatırlatıcılar güncellenemedi.",
            )

    val watchRemindersTitle
        get() =
            choose(
                "یادآوری‌های ساعت هوشمند",
                "Watch reminders",
                "Akıllı saat hatırlatıcıları",
            )

    val watchRemindersNote
        get() =
            choose(
                "خلاصهٔ محلی برنامه را با شمارهٔ عمومی خانه‌ها و زمان‌های یادآوری آینده به ساعت Wear OS جفت‌شده می‌فرستد تا ساعت بدون گوشی و بدون نام یا شناسه، یادآوری محلی نشان دهد. یادآوری‌های گوشی باید روشن بمانند و ساعت باید اجازهٔ اعلان بدهد. در حالت مستقل، اگر اعلان‌های گوشی هم به ساعت برسند، ممکن است هر یادآوری دو بار دیده شود؛ می‌توانید پنهان‌کردن نسخهٔ آینه‌ای را جداگانه روشن کنید.",
                "Shares a localized schedule summary with generic home numbers and future reminder times to your paired Wear OS watch so it can alert locally offline, without names or IDs. Keep phone reminders on and allow notifications on the watch. Independent alerts can appear twice if phone notifications are also mirrored to the watch; you can separately hide matching mirrored copies below.",
                "Yerelleştirilmiş program özetini (genel numaralı evler) ve gelecekteki hatırlatma zamanlarını eşleştirilmiş Wear OS saatinize gönderir; saat ad veya kimlik olmadan çevrimdışı yerel uyarı verebilir. Telefon hatırlatıcıları açık kalmalı ve saatte bildirimlere izin verilmelidir. Telefon bildirimleri de saate yansıtılıyorsa bağımsız uyarılar iki kez görünebilir; eşleşen aynalı kopyaları aşağıdan ayrıca gizleyebilirsiniz.",
            )

    val watchMirrorSuppressionTitle
        get() =
            choose(
                "پنهان‌کردن اعلان‌های آینه‌ای گوشی در ساعت",
                "Hide mirrored phone alerts on watch",
                "Telefon aynalı uyarılarını saatte gizle",
            )

    val watchMirrorSuppressionNote
        get() =
            choose(
                "فقط نسخهٔ آینه‌ای یادآوری‌های زمان‌بندی‌شدهٔ منطبق با برنامهٔ ساعت پنهان می‌شود؛ اعلان گوشی و سایر اعلان‌ها خاموش نمی‌شوند. اگر ساعت جدا یا آفلاین باشد، جایگزین آینه‌ای نمی‌رسد و ساعت فقط از آخرین برنامهٔ همگام‌شده استفاده می‌کند.",
                "Hides only mirrored copies of matching scheduled phone reminders on the watch; phone alerts and unrelated notifications stay on. If the watch is disconnected or offline, no mirrored fallback arrives — the watch only uses its last synced plan.",
                "Yalnızca saat planıyla eşleşen planlı telefon hatırlatıcılarının aynalı kopyalarını saatte gizler; telefon uyarıları ve ilgisiz bildirimler açık kalır. Saat bağlı değilse veya çevrimdışıysa aynalı yedek gelmez; saat yalnızca son eşitlenen planı kullanır.",
            )
}
