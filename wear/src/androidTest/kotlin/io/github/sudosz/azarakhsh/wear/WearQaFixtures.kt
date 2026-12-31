package io.github.sudosz.azarakhsh.wear

import android.Manifest
import android.app.Instrumentation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Zero-data synthetic fixtures for Wear OS instrumented QA. Every payload sets sample=true, uses
 * relative timestamps and generic non-PII labels, and never implies an actual paired phone.
 */
internal object WearQaFixtures {
    private const val PREFS = "wear_reminders"
    private const val KEY_TIMESTAMP = "timestamp"
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 60 * MINUTE_MS
    private val lastTimestamp = AtomicLong(0L)

    enum class Scenario {
        UPCOMING,
        NEAR,
        ACTIVE,
        STALE,
        OFFLINE,
        MANUAL,
        EMPTY,
        NONE,
        ENDED,
    }

    fun nextTimestamp(context: Context, anchorNow: Long): Long {
        val persisted =
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_TIMESTAMP, 0L)
        val floor = maxOf(anchorNow - MINUTE_MS, persisted + 1L)
        return lastTimestamp.updateAndGet { current -> maxOf(floor, current + 1L) }
    }

    fun stateFor(
        context: Context,
        scenario: Scenario,
        language: WearLanguage,
        now: Long = System.currentTimeMillis(),
        plan: WearReminderPlan = armedPlan(language, now),
    ): WatchState {
        val ts = nextTimestamp(context, now)
        val payload =
            when (scenario) {
                Scenario.UPCOMING ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.OK,
                        checkedAt = now - 2 * MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = now + 90 * MINUTE_MS,
                        windowEnd = now + 150 * MINUTE_MS,
                    )
                Scenario.NEAR ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 2,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.OK,
                        checkedAt = now - MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = now + 25 * MINUTE_MS,
                        windowEnd = now + 85 * MINUTE_MS,
                    )
                Scenario.ACTIVE ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.OK,
                        checkedAt = now - 3 * MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = now - 15 * MINUTE_MS,
                        windowEnd = now + 45 * MINUTE_MS,
                    )
                Scenario.STALE ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 2,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.STALE,
                        checkedAt = now - 4 * HOUR_MS,
                        validUntil = now - HOUR_MS,
                        windowStart = now + 35 * MINUTE_MS,
                        windowEnd = now + 95 * MINUTE_MS,
                    )
                Scenario.OFFLINE ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.OFFLINE,
                        checkedAt = now - 20 * MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = now + 40 * MINUTE_MS,
                        windowEnd = now + 100 * MINUTE_MS,
                    )
                Scenario.MANUAL ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.MANUAL,
                        status = WearDisplayStatus.OK,
                        checkedAt = 0L,
                        validUntil = 0L,
                        windowStart = now + 50 * MINUTE_MS,
                        windowEnd = now + 110 * MINUTE_MS,
                    )
                Scenario.EMPTY ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.EMPTY,
                        checkedAt = now - 5 * MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = 0L,
                        windowEnd = 0L,
                    )
                Scenario.NONE ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 0,
                        source = WearDisplaySource.NONE,
                        status = WearDisplayStatus.NO_SCHEDULE,
                        checkedAt = 0L,
                        validUntil = 0L,
                        windowStart = 0L,
                        windowEnd = 0L,
                    )
                Scenario.ENDED ->
                    WearDisplayPayload(
                        language = language,
                        sample = true,
                        homeNumber = 1,
                        source = WearDisplaySource.PROVIDER,
                        status = WearDisplayStatus.OK,
                        checkedAt = now - 2 * MINUTE_MS,
                        validUntil = now + 6 * HOUR_MS,
                        windowStart = now - 90 * MINUTE_MS,
                        windowEnd = now - 30 * MINUTE_MS,
                    )
            }
        val summary = syntheticSummary(scenario, language)
        return WatchState(summary = summary, timestamp = ts, plan = plan, displayPayload = payload)
    }

    fun armedPlan(language: WearLanguage, now: Long): WearReminderPlan =
        WearReminderPlan(
            enabled = true,
            language = language,
            sample = true,
            reminders =
                listOf(
                    WearReminder(now + 20 * MINUTE_MS, WearReminderKind.SOON),
                    WearReminder(now + 40 * MINUTE_MS, WearReminderKind.START),
                ),
        )

    fun dueReminderPlan(
        language: WearLanguage,
        now: Long,
        dueOffsetMs: Long = -5_000L,
        futureOffsetMs: Long = 10 * MINUTE_MS,
    ): WearReminderPlan =
        WearReminderPlan(
            enabled = true,
            language = language,
            sample = true,
            reminders =
                listOf(
                    WearReminder(now + dueOffsetMs, WearReminderKind.SOON),
                    WearReminder(now + futureOffsetMs, WearReminderKind.END),
                ),
        )

    fun syntheticSummary(scenario: Scenario, language: WearLanguage): String =
        when (language) {
            WearLanguage.FA -> "دادهٔ نمونه · ${scenario.name}\nآزمایش بومی ساعت"
            WearLanguage.TR -> "Örnek veri · ${scenario.name}\nYerel saat testi"
            WearLanguage.EN -> "Sample data · ${scenario.name}\nNative watch test"
        }

    fun localeFor(language: WearLanguage): Locale =
        when (language) {
            WearLanguage.FA -> Locale.forLanguageTag("fa")
            WearLanguage.TR -> Locale.forLanguageTag("tr")
            WearLanguage.EN -> Locale.forLanguageTag("en")
        }

    fun layoutDirectionFor(language: WearLanguage): LayoutDirection =
        if (language == WearLanguage.FA) LayoutDirection.Rtl else LayoutDirection.Ltr
}

/**
 * Configures and restores display metrics, font scale, per-app locale and sandbox runtime
 * permissions during emulator QA, and saves genuine device screenshots from UiAutomation.
 */
internal object WearQaEnvironment {
    private const val TAG = "WearQa"
    private const val SCREENSHOT_DIR = "qa-screenshots"
    private val overrideRegex = Regex("""Override (?:size|density):\s*(\S+)""")

    data class DisplaySnapshot(
        val fontScale: String,
        val wmSizeOverride: String?,
        val wmDensityOverride: String?,
        val appLocales: String?,
    )

    fun shell(instrumentation: Instrumentation, command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
            stream.bufferedReader().readText().trim()
        }
    }

    fun snapshot(instrumentation: Instrumentation, packageName: String): DisplaySnapshot {
        val fontScale = shell(instrumentation, "settings get system font_scale")
        val sizeOut = shell(instrumentation, "wm size")
        val densityOut = shell(instrumentation, "wm density")
        val sizeOverride = overrideRegex.find(sizeOut)?.groupValues?.getOrNull(1)
        val densityOverride = overrideRegex.find(densityOut)?.groupValues?.getOrNull(1)
        val appLocales =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                parseAppLocales(shell(instrumentation, "cmd locale get-app-locales $packageName"))
            } else {
                null
            }
        return DisplaySnapshot(fontScale, sizeOverride, densityOverride, appLocales)
    }

    fun restore(instrumentation: Instrumentation, packageName: String, snap: DisplaySnapshot) {
        if (snap.fontScale.isBlank() || snap.fontScale == "null") {
            shell(instrumentation, "settings delete system font_scale")
        } else {
            shell(instrumentation, "settings put system font_scale ${snap.fontScale}")
        }
        if (snap.wmSizeOverride != null) {
            shell(instrumentation, "wm size ${snap.wmSizeOverride}")
        } else {
            shell(instrumentation, "wm size reset")
        }
        if (snap.wmDensityOverride != null) {
            shell(instrumentation, "wm density ${snap.wmDensityOverride}")
        } else {
            shell(instrumentation, "wm density reset")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localesArg = snap.appLocales.orEmpty().ifBlank { "\"\"" }
            shell(instrumentation, "cmd locale set-app-locales $packageName --locales $localesArg")
        }
    }

    fun applyRoundViewport(
        instrumentation: Instrumentation,
        targetContext: Context,
        diameterDp: Int,
        fontScale: Float,
        densityDpi: Int = 320,
    ) {
        val px = (diameterDp * (densityDpi / 160f)).toInt()
        shell(instrumentation, "wm density $densityDpi")
        shell(instrumentation, "wm size ${px}x${px}")
        shell(instrumentation, "settings put system font_scale $fontScale")
        val deadline = SystemClock.elapsedRealtime() + 2_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val metrics = targetContext.resources.displayMetrics
            if (metrics.densityDpi == densityDpi && metrics.widthPixels == px) break
            SystemClock.sleep(50)
        }
        SystemClock.sleep(150)
    }

    fun setAppLocale(
        instrumentation: Instrumentation,
        packageName: String,
        language: WearLanguage,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val tag = WearQaFixtures.localeFor(language).toLanguageTag()
        shell(instrumentation, "cmd locale set-app-locales $packageName --locales $tag")
        val deadline = SystemClock.elapsedRealtime() + 2_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val current =
                parseAppLocales(shell(instrumentation, "cmd locale get-app-locales $packageName"))
            if (current.startsWith(tag)) break
            SystemClock.sleep(50)
        }
        return true
    }

    fun grantPostNotifications(instrumentation: Instrumentation, packageName: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    fun localizedConfigContext(
        baseContext: Context,
        language: WearLanguage,
        fontScale: Float,
        diameterDp: Int,
    ): Pair<Context, Configuration> {
        val locale = WearQaFixtures.localeFor(language)
        val config =
            Configuration(baseContext.resources.configuration).apply {
                setLocale(locale)
                setLayoutDirection(locale)
                this.fontScale = fontScale
                screenWidthDp = diameterDp
                screenHeightDp = diameterDp
                smallestScreenWidthDp = diameterDp
                screenLayout =
                    (screenLayout and Configuration.SCREENLAYOUT_ROUND_MASK.inv()) or
                        Configuration.SCREENLAYOUT_ROUND_YES
            }
        return baseContext.createConfigurationContext(config) to config
    }

    fun captureScreenshot(
        instrumentation: Instrumentation,
        targetContext: Context,
        name: String,
    ): File {
        instrumentation.waitForIdleSync()
        val bitmap =
            instrumentation.uiAutomation.takeScreenshot()
                ?: throw AssertionError("UiAutomation.takeScreenshot() returned null for $name")
        val root =
            targetContext.getExternalFilesDir(SCREENSHOT_DIR)
                ?: File(targetContext.filesDir, SCREENSHOT_DIR)
        if (!root.exists() && !root.mkdirs()) {
            throw AssertionError("Could not create screenshot directory: ${root.absolutePath}")
        }
        val outFile = File(root, name)
        FileOutputStream(outFile).use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Failed to encode screenshot PNG: ${outFile.absolutePath}"
            }
        }
        bitmap.recycle()
        Log.i(TAG, "Saved genuine screenshot: ${outFile.absolutePath}")
        return outFile
    }

    private fun parseAppLocales(output: String): String {
        val marker = "are ["
        val start = output.indexOf(marker)
        if (start < 0) return ""
        val end = output.indexOf(']', start + marker.length)
        if (end < 0) return ""
        return output.substring(start + marker.length, end).trim()
    }
}
