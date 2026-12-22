# Azarakhsh · آذرخش

**How much time do I have before a planned power outage?** Azarakhsh shows the next scheduled window in Tehran time and can remind you 30 and 5 minutes beforehand. You can also choose 60 or 15 minutes. Cached reminders work offline, even when a refresh fails.

<div align="center">
  <img src="screenshots/today-fa.png" alt="Persian home view with sample countdown and Tehran skyline" width="31%">
  <img src="screenshots/week-en.png" alt="English weekly calendar with sample data" width="31%">
  <img src="screenshots/today-tr.png" alt="Turkish home view in the light theme" width="31%">
</div>

**Development preview.** Select **دیدن نمونهٔ آفلاین** or **Explore offline demo** to try fictional schedules without an account. Persian uses the Solar Hijri calendar. English and Turkish use Gregorian dates.

## Test a reminder on Android

Use the phone APK from the [offline preview releases](https://github.com/sudosz/azarakhsh/releases). The preview installs as **Azarakhsh Preview**. It has its own app ID, disables provider sign-in and omits the phone’s internet permission. Install the Wear APK only on a paired Wear OS watch.

1. Choose **English** and **Explore offline demo**.
2. Open **Reminders**, turn on the **Reminders** switch and allow notifications.
3. Tap **Test in 1 minute**, go back to the home screen and lock the phone. Look for a sample alert. Android can delay delivery without exact alarm access.
4. To cancel a pending test, tap **Cancel test reminder**. Use **Settings → Disconnect and delete data** to remove sample schedules and cancel the other reminders.

Build the matching pair with `./gradlew :app:assemblePreview :wear:assemblePreview`. These test builds use a development signature. If a later preview uses a different signing certificate, uninstall the previous preview before installing the new pair. This clears preview data.

## Connecting a home

The experimental adapter follows the SMS flow described by [B-Barq](https://github.com/hesCalledAJ/B-Barq). It requests a code for an Iranian mobile number, verifies the code and requests planned outages for one 13-digit electricity bill ID. The app sends requests directly to the service. There is no Azarakhsh account, proxy, analytics service or subscription.

Tests use simulated responses. Live sign-in, third-party access terms, bill ownership checks, rate limits and cancellation behavior still need provider confirmation before a household pilot. Use [Barghe Man](https://bargheman.com/profile/blackout/my-blackouts) to verify your schedule. The countdown reflects a plan. It cannot detect the actual state of the power supply.

The app marks data as out of date after three hours or a failed refresh. Reminders are opt-in. Check notification permissions and try a test alert. Device power management can delay background refresh and delivery.

## Platforms

| Target | Behavior |
| --- | --- |
| Android 7+ | Keystore-backed local storage, hourly WorkManager refresh requests and local alarms. Alarm times are approximate without exact alarm access. |
| iOS 16+ | SwiftUI host, Keychain, local notifications and system-scheduled background refresh. |
| Linux, Windows, macOS | Compose Desktop with a bundled Java runtime. The provider session lives in memory. Sign in again after quitting. Schedules and preferences remain in the local user profile. Reminders require a running app and a supported system tray. |
| Wear OS and watchOS | Companion views receive the phone’s summary. Wear OS uses Google Play services. Apple Watch uses WatchConnectivity. The phone handles alerts. |

Disconnect in **Settings** to remove the saved home and cancel reminders. To report a bug, include the platform, version and reproduction steps. Keep phone numbers, bill IDs, codes, tokens and household schedules private.

## Build

Install JDK 17 and Android SDK platform 35 with build tools 35.0.0. Set `ANDROID_HOME` or configure `local.properties`. Use `gradlew.bat` on Windows.

```sh
./gradlew :app:run
./gradlew checkProject
./gradlew :app:assembleDebug :wear:assembleDebug
```

The two debug APKs are under `app/build/outputs/apk/debug` and `wear/build/outputs/apk/debug`. Install the phone and watch apps with the same signing identity.

Build a standalone desktop installer on its target OS with `./gradlew :app:packageReleaseDistributionForCurrentOS`. Linux packaging needs fakeroot and rpm. The release build uses ProGuard and jlink. Users do not need to install Java.

For Apple builds, install Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen) on macOS. Run `cd apple && xcodegen generate && open Azarakhsh.xcodeproj`. Select the Azarakhsh scheme. The build script generates the shared Kotlin framework. Device builds require a signing team.

## Contribute

Use scoped Conventional Commits such as `fix(schedule): preserve overnight alerts`. Format Kotlin with ktfmt 0.65.1 using `--kotlinlang-style`. Shared tests cover schedule reconciliation, dates, authentication and household changes with mock data.

The Release workflow prepares a GitHub draft for review. Android signing uses the release environment secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. Without the keystore, the draft omits APKs. Keep signing keys outside the repository.

## Credits

Created and maintained by [sudosz](https://github.com/sudosz). Copyright © 2026 sudosz. Source licensed under [GPL-3.0-only](LICENSE). [Vazirmatn](https://github.com/rastikerdar/vazirmatn) is distributed under the [SIL Open Font License](app/src/commonMain/composeResources/files/Vazirmatn-OFL.txt).
