package io.github.sudosz.azarakhsh

internal val Words.manualTitle
    get() = choose("برنامهٔ دستی", "Manual schedule", "Manuel program")

internal val Words.manualIntro
    get() =
        choose(
            "بازه‌های خاموشی را به وقت تهران وارد کنید. تغییرات فقط پس از ذخیره اعمال می‌شوند.",
            "Enter outage windows in Tehran time. Changes apply only after you save.",
            "Kesinti aralıklarını Tahran saatine göre girin. Değişiklikler yalnızca kaydettiğinizde uygulanır.",
        )

internal val Words.manualTehranNote
    get() =
        choose(
            "همهٔ زمان‌ها به وقت تهران‌اند.",
            "All times use Tehran’s clock.",
            "Tüm saatler Tahran saatine göredir.",
        )

internal val Words.manualSave
    get() = choose("ذخیرهٔ برنامه", "Save schedule", "Programı kaydet")

internal val Words.manualEdit
    get() = choose("ویرایش", "Edit", "Düzenle")

internal val Words.manualDelete
    get() = choose("حذف", "Delete", "Sil")

internal val Words.manualEmptyTitle
    get() = choose("هنوز بازه‌ای ثبت نشده است", "No intervals yet", "Henüz aralık yok")

internal val Words.manualEmptyBody
    get() =
        choose(
            "برای شروع، یک بازهٔ هفتگی یا تاریخ‌دار اضافه کنید یا برنامه را خالی ذخیره کنید.",
            "Add a weekly or dated interval to begin, or save to keep the schedule empty.",
            "Başlamak için haftalık veya tarihli bir aralık ekleyin ya da programı boş kaydedin.",
        )

internal val Words.manualWeeklyTitle
    get() = choose("برنامهٔ هفتگی", "Weekly schedule", "Haftalık program")

internal val Words.manualWeeklyIntro
    get() =
        choose(
            "در روزهای انتخاب‌شده، هر هفته تکرار می‌شود.",
            "Repeats on the selected weekdays every week.",
            "Seçilen hafta günlerinde her hafta tekrarlanır.",
        )

internal val Words.manualWeeklyEmpty
    get() =
        choose(
            "هنوز بازهٔ هفتگی اضافه نشده است.",
            "No weekly intervals added yet.",
            "Henüz haftalık aralık eklenmedi.",
        )

internal val Words.manualAddWeekly
    get() = choose("افزودن بازهٔ هفتگی", "Add weekly interval", "Haftalık aralık ekle")

internal val Words.manualEditWeekly
    get() = choose("ویرایش بازهٔ هفتگی", "Edit weekly interval", "Haftalık aralığı düzenle")

internal val Words.manualWeekdaysLabel
    get() = choose("روزهای هفته", "Weekdays", "Hafta günleri")

internal val Words.manualDatedTitle
    get() = choose("بازه‌های تاریخ‌دار", "Dated intervals", "Tarihli aralıklar")

internal val Words.manualDatedIntro
    get() =
        choose(
            "فقط در تاریخ‌های میلادی انتخاب‌شده اجرا می‌شود.",
            "Applies only on the selected Gregorian dates.",
            "Yalnızca seçilen Miladi tarihlerde uygulanır.",
        )

internal val Words.manualDatedEmpty
    get() =
        choose(
            "هنوز بازهٔ تاریخ‌دار اضافه نشده است.",
            "No dated intervals added yet.",
            "Henüz tarihli aralık eklenmedi.",
        )

internal val Words.manualAddDated
    get() = choose("افزودن بازهٔ تاریخ‌دار", "Add dated interval", "Tarihli aralık ekle")

internal val Words.manualEditDated
    get() = choose("ویرایش بازهٔ تاریخ‌دار", "Edit dated interval", "Tarihli aralığı düzenle")

internal val Words.manualOverridesTitle
    get() = choose("روزهای استثنا", "Day exceptions", "Gün istisnaları")

internal val Words.manualOverridesIntro
    get() =
        choose(
            "برای یک تاریخ مشخص، خاموشی‌های آن روز را رد کنید یا با بازه‌های دلخواه جایگزین کنید.",
            "Skip outages on one date, or replace that day with custom intervals.",
            "Belirli bir tarihte o günün kesintisini atlayın veya aralıkları değiştirin.",
        )

internal val Words.manualOverridesEmpty
    get() =
        choose(
            "هنوز استثنایی ثبت نشده است.",
            "No day exceptions yet.",
            "Henüz gün istisnası yok.",
        )

internal val Words.manualAddOverride
    get() = choose("افزودن استثنا", "Add exception", "İstisna ekle")

internal val Words.manualEditOverride
    get() = choose("ویرایش استثنا", "Edit exception", "İstisnayı düzenle")

internal val Words.manualSkipDay
    get() = choose("رد کردن این روز", "Skip this day", "Bu günü atla")

internal val Words.manualSkipDayNote
    get() =
        choose(
            "در این تاریخ هیچ خاموشی‌ای اجرا نمی‌شود.",
            "No outages run on this date.",
            "Bu tarihte hiçbir kesinti uygulanmaz.",
        )

internal val Words.manualReplaceDay
    get() = choose("جایگزینی برنامهٔ روز", "Replace day’s schedule", "Günün programını değiştir")

internal val Words.manualReplaceDayNote
    get() =
        choose(
            "در این تاریخ فقط بازه‌های زیر اجرا می‌شوند.",
            "Only the intervals below run on this date.",
            "Bu tarihte yalnızca aşağıdaki aralıklar uygulanır.",
        )

internal val Words.manualSkipped
    get() = choose("رد شده", "Skipped", "Atlandı")

internal val Words.manualReplacementTitle
    get() = choose("بازه‌های جایگزین", "Replacement intervals", "Değiştirme aralıkları")

internal val Words.manualReplacementEmpty
    get() =
        choose(
            "هنوز بازه‌ای برای جایگزینی اضافه نشده است.",
            "No replacement intervals added yet.",
            "Henüz değiştirme aralığı eklenmedi.",
        )

internal val Words.manualSaveOverride
    get() = choose("ذخیرهٔ استثنا", "Save exception", "İstisnayı kaydet")

internal val Words.manualNewInterval
    get() = choose("بازهٔ جدید", "New interval", "Yeni aralık")

internal val Words.manualStartTime
    get() = choose("ساعت شروع", "Start time", "Başlangıç saati")

internal val Words.manualEndTime
    get() = choose("ساعت پایان", "End time", "Bitiş saati")

internal val Words.manualOvernight
    get() = choose("پایان در روز بعد", "Ends next day", "Ertesi gün biter")

internal val Words.manualOvernightNote
    get() =
        choose(
            "برای بازه‌های شبانه که از نیمه‌شب عبور می‌کنند، روشن کنید.",
            "Turn on for overnight intervals that cross midnight.",
            "Gece yarısını aşan aralıklar için açın.",
        )

internal val Words.manualStartPlaceholder
    get() = choose("مثلاً ۲۳:۰۰", "e.g. 23:00", "örn. 23:00")

internal val Words.manualEndPlaceholder
    get() = choose("مثلاً ۰۶:۰۰", "e.g. 06:00", "örn. 06:00")

internal val Words.manualAddInterval
    get() = choose("افزودن بازه", "Add interval", "Aralık ekle")

internal val Words.manualUpdateInterval
    get() = choose("به‌روزرسانی بازه", "Update interval", "Aralığı güncelle")

internal val Words.manualDateLabel
    get() = choose("تاریخ میلادی", "Gregorian date", "Miladi tarih")

internal val Words.manualDateHint
    get() =
        choose(
            "مثلاً ۲۰۲۶-۱۲-۲۶ (ارقام فارسی و عربی هم پذیرفته می‌شوند)",
            "Use 2026-12-26 (Persian or Arabic digits also accepted)",
            "Örnek: 2026-12-26 (Farsça ve Arapça rakamlar da kabul edilir)",
        )

internal val Words.manualDatePlaceholder
    get() = "2026-12-26"

internal val Words.manualErrorTime
    get() =
        choose(
            "زمان را مانند ۲۳:۰۰ وارد کنید (ساعت ۰ تا ۲۳، دقیقه ۰ تا ۵۹؛ پایان تا ۲۴:۰۰).",
            "Enter a time like 23:00 (hour 0–23, minute 0–59; end up to 24:00).",
            "23:00 gibi bir saat girin (saat 0–23, dakika 0–59; bitiş 24:00’e kadar).",
        )

internal val Words.manualErrorSameTime
    get() =
        choose(
            "شروع و پایان نباید یکی باشند.",
            "Start and end must be different.",
            "Başlangıç ve bitiş farklı olmalı.",
        )

internal val Words.manualErrorOvernightNeeded
    get() =
        choose(
            "پایان باید بعد از شروع باشد؛ برای عبور از نیمه‌شب «پایان در روز بعد» را روشن کنید.",
            "End must be after start; turn on “Ends next day” to cross midnight.",
            "Bitiş başlangıçtan sonra olmalı; gece yarısını geçmek için “Ertesi gün biter” seçeneğini açın.",
        )

internal val Words.manualErrorOvernightMismatch
    get() =
        choose(
            "در بازهٔ شبانه، پایان باید پیش از شروع باشد.",
            "For an overnight interval, end must be before start.",
            "Gece yarısını aşan aralıkta bitiş, başlangıçtan önce olmalı.",
        )

internal val Words.manualErrorDays
    get() =
        choose(
            "حداقل یک روز هفته را انتخاب کنید.",
            "Select at least one weekday.",
            "En az bir hafta günü seçin.",
        )

internal val Words.manualErrorDate
    get() =
        choose(
            "تاریخ میلادی معتبری مانند ۲۰۲۶-۱۲-۲۶ وارد کنید.",
            "Enter a valid Gregorian date such as 2026-12-26.",
            "2026-12-26 gibi geçerli bir Miladi tarih girin.",
        )

internal val Words.manualErrorDuplicateOverride
    get() =
        choose(
            "برای این تاریخ از قبل استثنا ثبت شده است.",
            "A day exception already exists for this date.",
            "Bu tarih için zaten bir gün istisnası var.",
        )

internal val Words.manualErrorOverrideEmpty
    get() =
        choose(
            "برای جایگزینی، حداقل یک بازه اضافه کنید یا حالت «رد کردن این روز» را انتخاب کنید.",
            "Add at least one interval to replace the day, or choose “Skip this day”.",
            "Günü değiştirmek için en az bir aralık ekleyin veya “Bu günü atla” seçeneğini seçin.",
        )

internal val Words.manualErrorInvalidSchedule
    get() =
        choose(
            "برنامه معتبر نیست. ورودی‌ها را بررسی کنید.",
            "The schedule isn’t valid. Check the entries.",
            "Program geçerli değil. Girdileri kontrol edin.",
        )

internal val Words.manualErrorDuplicateRule
    get() =
        choose(
            "این بازه از قبل ثبت شده است.",
            "This interval already exists.",
            "Bu aralık zaten var.",
        )

internal val Words.manualErrorLimit
    get() =
        choose(
            "حد مجاز تعداد موارد پر شده است.",
            "The maximum number of entries is reached.",
            "En fazla giriş sayısına ulaşıldı.",
        )

internal val Words.manualSaveFailed
    get() =
        choose(
            "ذخیره نشد. تغییرات شما از بین نرفته؛ دوباره تلاش کنید.",
            "Save failed. Your changes are kept; try again.",
            "Kaydedilemedi. Değişiklikleriniz korunuyor; tekrar deneyin.",
        )

internal val Words.manualEveryDay
    get() = choose("هر روز", "Every day", "Her gün")

internal val Words.manualNextDaySuffix
    get() = choose(" (روز بعد)", " (next day)", " (ertesi gün)")

internal fun Words.manualWeekday(day: Int): String =
    when (day) {
        1 -> choose("دوشنبه", "Monday", "Pazartesi")
        2 -> choose("سه‌شنبه", "Tuesday", "Salı")
        3 -> choose("چهارشنبه", "Wednesday", "Çarşamba")
        4 -> choose("پنج‌شنبه", "Thursday", "Perşembe")
        5 -> choose("جمعه", "Friday", "Cuma")
        6 -> choose("شنبه", "Saturday", "Cumartesi")
        7 -> choose("یکشنبه", "Sunday", "Pazar")
        else -> num(day)
    }

// Presentation order only; persisted weekday identifiers remain ISO 1 (Monday) through 7.
internal val Words.manualWeekdayOrder: List<Int>
    get() =
        when (language) {
            Language.FA -> listOf(6, 7, 1, 2, 3, 4, 5)
            Language.EN -> listOf(7, 1, 2, 3, 4, 5, 6)
            Language.TR -> listOf(1, 2, 3, 4, 5, 6, 7)
        }

internal fun Words.manualWeekdayShort(day: Int): String =
    when (day) {
        1 -> choose("د", "Mo", "Pt")
        2 -> choose("س", "Tu", "Sa")
        3 -> choose("چ", "We", "Ça")
        4 -> choose("پ", "Th", "Pe")
        5 -> choose("ج", "Fr", "Cu")
        6 -> choose("ش", "Sa", "Ct")
        7 -> choose("ی", "Su", "Pa")
        else -> num(day)
    }

internal fun Words.manualWeekdays(days: Set<Int>): String {
    val selected = days.filter { it in 1..7 }.toSet()
    if (selected.isEmpty()) return ""
    if (selected == setOf(1, 2, 3, 4, 5, 6, 7)) return manualEveryDay
    return manualWeekdayOrder
        .filter { it in selected }
        .joinToString(choose("، ", ", ", ", ")) { manualWeekday(it) }
}

internal fun Words.manualClock(minute: Int): String {
    val value = minute.coerceIn(0, 1440)
    val hour = (value / 60).toString().padStart(2, '0')
    val mins = (value % 60).toString().padStart(2, '0')
    return num("$hour:$mins")
}

internal fun Words.manualRange(interval: ManualInterval): String {
    val start = "\u2066${manualClock(interval.startMinute)}\u2069"
    val end = "\u2066${manualClock(interval.endMinute)}\u2069"
    return "$start${to}$end" + if (interval.overnight) manualNextDaySuffix else ""
}

internal fun Words.manualOverrideSummary(count: Int): String {
    val n = num(count)
    return when (language) {
        Language.FA -> "جایگزین · $n بازه"
        Language.EN ->
            if (count == 1) "Replaces day · $n interval" else "Replaces day · $n intervals"
        Language.TR -> "Günü değiştirir · $n aralık"
    }
}

internal val Words.billIdLabel
    get() = choose("شناسهٔ قبض", "Bill ID", "Fatura numarası")

internal val Words.manualRemindersTitle
    get() =
        choose(
            "یادآوری‌های برنامهٔ دستی",
            "Manual schedule reminders",
            "Elle girilen program hatırlatıcıları",
        )

internal val Words.manualRemindersNote
    get() =
        choose(
            "یادآوری‌های این برنامهٔ محلی جدا از اعلان‌های ارائه‌دهنده‌اند، فقط با روشن‌بودن اعلان‌ها کار می‌کنند و سکوت، توقف و زمان‌های یادآوری را رعایت می‌کنند.",
            "Reminders for this local schedule are separate from provider alerts, require notifications on, and respect quiet hours, pause and reminder times.",
            "Bu yerel programın hatırlatıcıları sağlayıcı uyarılarından ayrıdır, bildirimler açıkken çalışır ve sessiz saatlere, duraklatmaya ve hatırlatma sürelerine uyar.",
        )

internal val Words.manualRemindersOff
    get() =
        choose(
            "یادآوری‌های برنامهٔ دستی خاموش‌اند.",
            "Manual schedule reminders are off.",
            "Elle girilen program hatırlatıcıları kapalı.",
        )

internal val Words.manualUseTitle
    get() =
        choose(
            "استفاده از برنامهٔ دستی؟",
            "Use manual schedule?",
            "Elle girilen program kullanılsın mı?",
        )

internal val Words.manualUseBody
    get() =
        choose(
            "برنامهٔ دستی منبع فعال این مکان می‌شود. داده‌های برنامهٔ ارائه‌دهنده و حساب ذخیره می‌مانند، اما تا انتخاب دوبارهٔ برنامهٔ ارائه‌دهنده غیرفعال‌اند و به‌روزرسانی خودکار ارائه‌دهنده متوقف می‌شود.",
            "The manual schedule becomes this home’s active source. Provider feed and account stay saved but inactive until you choose the provider schedule again; automatic provider refresh pauses.",
            "Elle girilen program bu evin etkin kaynağı olur. Sağlayıcı verisi ve hesabı saklı kalır ancak sağlayıcı programını yeniden seçene kadar etkin olmaz; otomatik sağlayıcı yenilemesi duraklatılır.",
        )

internal val Words.manualUseConfirm
    get() =
        choose(
            "استفاده از برنامهٔ دستی",
            "Use manual schedule",
            "Elle girilen programı kullan",
        )

internal val Words.manualUseProvider
    get() =
        choose(
            "استفاده از برنامهٔ ارائه‌دهنده",
            "Use provider schedule",
            "Sağlayıcı programını kullan",
        )

internal val Words.manualEditSchedule
    get() =
        choose(
            "ویرایش برنامهٔ دستی",
            "Edit manual schedule",
            "Manuel programı düzenle",
        )

internal val Words.manualSetUp
    get() =
        choose(
            "تنظیم برنامهٔ دستی",
            "Set up manual schedule",
            "Manuel program oluştur",
        )

internal val Words.manualAddHome
    get() =
        choose(
            "افزودن دستی خانه",
            "Add manual home",
            "Manuel ev ekle",
        )

internal val Words.noUpcomingOutage
    get() =
        choose(
            "خاموشی برنامه‌ریزی‌شده‌ای در پیش نیست",
            "No upcoming outage in this schedule",
            "Bu programda yaklaşan kesinti yok",
        )

internal val Words.expiredDisplayedWindow
    get() =
        choose(
            "بازهٔ نمایش‌داده‌شده پایان یافت",
            "The displayed scheduled window has ended",
            "Gösterilen planlı aralık sona erdi",
        )

internal val Words.advancedRemindersTitle
    get() =
        choose(
            "تنظیمات پیشرفتهٔ یادآوری",
            "Advanced reminder settings",
            "Gelişmiş hatırlatma ayarları",
        )

internal val Words.advancedAlertsSection
    get() =
        choose(
            "اعلان‌های تغییر و خلاصه",
            "Change and summary alerts",
            "Değişiklik ve özet uyarıları",
        )

internal val Words.advancedTimingSection
    get() =
        choose(
            "نمایش و زمان‌بندی یادآوری",
            "Reminder display and timing",
            "Hatırlatma görünümü ve zamanlaması",
        )

internal val Words.advancedAutomationSection
    get() =
        choose(
            "ساعت، خودکارسازی و اتصال‌ها",
            "Watch, automation and connections",
            "Saat, otomasyon ve bağlantılar",
        )

internal val Words.advancedExpanded
    get() = choose("باز است", "Expanded", "Açık")

internal val Words.advancedCollapsed
    get() = choose("بسته است", "Collapsed", "Kapalı")

internal val Words.advancedExpand
    get() = choose("باز کردن", "Expand", "Genişlet")

internal val Words.advancedCollapse
    get() = choose("بستن", "Collapse", "Daralt")
