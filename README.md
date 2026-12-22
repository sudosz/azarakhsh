<div align="center">
  <img src="app/icons/azarakhsh.png" alt="" width="88">
  <h1>آذرخش · Azarakhsh</h1>
  <p dir="rtl"><strong>تا خاموشی بعدی چقدر وقت دارم؟</strong></p>
  <p>See the next planned power outage in Tehran time and choose when to get a reminder.</p>
  <p>
    <a href="https://github.com/sudosz/azarakhsh/actions/workflows/ci.yml"><img src="https://github.com/sudosz/azarakhsh/actions/workflows/ci.yml/badge.svg?branch=main" alt="Continuous Integration"></a>
    <a href="https://github.com/sudosz/azarakhsh/actions/workflows/preview.yml"><img src="https://github.com/sudosz/azarakhsh/actions/workflows/preview.yml/badge.svg?branch=main" alt="Android Preview"></a>
    <a href="https://github.com/sudosz/azarakhsh/releases"><img src="https://img.shields.io/github/v/release/sudosz/azarakhsh?include_prereleases&amp;label=GitHub%20release&amp;color=cb8521" alt="Latest release including previews"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--only-45555f" alt="GPL-3.0-only"></a>
  </p>
  <p>
    <a href="https://github.com/sudosz/azarakhsh/releases/download/preview-0.1.0-2/Azarakhsh-Phone.apk"><strong>دانلود اندروید · Android preview</strong></a>
    &nbsp; · &nbsp; <a href="https://github.com/sudosz/azarakhsh/releases/download/preview-0.1.0-2/Azarakhsh-Wear.apk">Wear OS</a>
    &nbsp; · &nbsp; <a href="https://github.com/sudosz/azarakhsh/releases/tag/preview-0.1.0-2">Release notes and checksums</a>
  </p>
</div>

> **Offline preview · Build 2** uses fictional schedules and reminders. The phone APK has no internet permission or sign-in. Check [Barghe Man](https://bargheman.com/profile/blackout/my-blackouts) for your actual schedule.

<p dir="rtl"><strong>نسخهٔ آزمایشی آفلاین است.</strong> زمان خاموشی‌ها و یادآوری‌ها ساختگی‌اند. برای دیدن برنامهٔ واقعی، <a href="https://bargheman.com/profile/blackout/my-blackouts">برق من</a> را بررسی کنید.</p>

<div align="center">
  <img src="screenshots/today-fa.png" alt="Persian countdown to a sample outage above the Tehran skyline" width="31%">
  <img src="screenshots/week-en.png" alt="Weekly calendar in English with example outage windows" width="31%">
  <img src="screenshots/today-tr.png" alt="Turkish home screen in light mode" width="31%">
</div>

## Try a reminder

<p dir="rtl">فایل <bdi>Azarakhsh-Phone.apk</bdi> را نصب کنید. «دیدن نمونهٔ آفلاین» و سپس «یادآوری‌ها» را بزنید. یادآوری‌ها را روشن کنید، اجازهٔ ارسال اعلان بدهید و «یادآوری آزمایشی در یک دقیقه» را بزنید.</p>

1. Install **Azarakhsh-Phone.apk** on Android 7 or newer. Open **Azarakhsh Preview**.
2. Select **English → Explore offline demo → Reminders**. Turn on reminders and allow notifications.
3. Tap **Test in 1 minute** and return to your home screen. To stop a pending test, tap **Cancel test reminder**.
4. Turn reminders off when you finish. **Settings → Disconnect and delete data** removes sample schedules.

Android can delay alerts. On a Redmi running Android 16 with approximate timing, a one-minute test took about 105 seconds. The countdown shows a scheduled window. It cannot detect whether power is actually out.

**Upgrading from Build 1?** The preview signing certificate changed. Uninstall only **Azarakhsh Preview** before installing Build 2. This clears its local data. Install the Wear APK only on a paired Wear OS watch and use the same preview build on both devices.

## Plan ahead

- **Today** shows the next start and end times. Set reminders for 60, 30, 15 or 5 minutes before an outage.
- **Calendar** shows the week in Tehran time. Persian uses the Solar Hijri calendar. English and Turkish use Gregorian dates.
- **Settings** switches language and theme. Try **Simulate offline mode** to see how the app marks an old schedule while keeping cached times visible.

## Live sync status

The connected build is experimental. SMS verification worked on one test phone. Linked bills, schedule accuracy and background refresh still need live confirmation. The integration follows community examples from [B-Barq](https://github.com/hesCalledAJ/B-Barq) and [bargheman](https://github.com/Aviandot/bargheman). Third-party provider support remains unconfirmed.

### Choose a bill in the connected build

1. Use the globe menu to choose فارسی, English or Türkçe.
2. Enter your mobile number and verify the SMS code on your device.
3. Choose one linked bill and tap **Show schedule**. If the list is unavailable, retry or enter your own 13-digit bill ID.
4. To switch, open **Settings → My bills**. The previous schedule stays active until the new one loads successfully.

<p dir="rtl">پس از تأیید کد پیامک، قبض خود را انتخاب کنید و «نمایش برنامهٔ این قبض» را بزنید. برای تغییر قبض، در تنظیمات «قبض‌های من» را باز کنید. اگر فهرست بارگیری نشد، دوباره تلاش کنید یا شناسهٔ ۱۳ رقمی قبض خود را وارد کنید.</p>

The list stays in memory while you choose. Only the selected bill is saved after a successful schedule request.

The connected app requests one household’s schedule directly from the provider. There is no Azarakhsh account or relay server. If refresh fails or the last successful check is more than three hours old, the app marks the schedule out of date. Cached reminders can still fire. Confirm changes and cancellations with the provider.

**Testing a connected phone build?** Compare the next date and time with Barghe Man for the same bill. Leave the app in the background with internet access. On Android, allow at least one hour for the first scheduled check. After a successful background update, **Settings → Last background sync** shows its time. Foreground refreshes can update **Last checked** without changing the background timestamp. An empty schedule alone cannot confirm that outage times are correct.

| Platform | What runs today |
| --- | --- |
| Android 7+ | Public offline preview. The connected build uses Keystore-backed storage and requests hourly background work when online. Android decides when it runs. |
| Wear OS | Android phone companion. The summary uses Google Play services. The phone handles alerts. |
| iPhone and Apple Watch | SwiftUI host, Keychain, local notifications and WatchConnectivity. Tested in CI with an iPhone simulator. Physical devices still need verification. |
| Windows, Linux and macOS | Desktop builds bundle Java. Keep the app running for tray reminders. The connected session ends when you quit. Schedules and settings stay in your local profile. |

## Build from source

Install JDK 17 and Android SDK platform 35 with build tools 35.0.0. Set `ANDROID_HOME` or configure `local.properties`. On Windows, use `gradlew.bat`.

```sh
./gradlew checkProject
./gradlew :app:assemblePreview :wear:assemblePreview
./gradlew :app:run
```

The preview APKs are in `app/build/outputs/apk/preview/` and `wear/build/outputs/apk/preview/`. The desktop command starts the connected build. Choose **Explore offline demo** for fictional data.

<details>
<summary>Desktop installers, Apple builds and release signing</summary>

Build on each target OS with `./gradlew :app:packageReleaseDistributionForCurrentOS`. Linux packaging requires fakeroot and rpm. ProGuard shrinks the app and jlink bundles its runtime.

On macOS, install Xcode and [XcodeGen](https://github.com/yonaskolb/XcodeGen). Run `cd apple && xcodegen generate && open Azarakhsh.xcodeproj`. Select the Azarakhsh scheme. Device builds need a signing team.

The [Release workflow](.github/workflows/release.yml) creates a draft for review. For CI signing, the release environment uses `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. The signing step checks the package ID, release version and certificate fingerprint on both APKs. Missing signing credentials stop the release. Keep keys and backups outside the repository.

</details>

## Contribute

[Report a problem](https://github.com/sudosz/azarakhsh/issues/new) with the build, OS version, steps and expected behavior. **Keep phone numbers, bill IDs, SMS codes, tokens and household schedules private.** Use fictional data in screenshots and tests.

Use scoped Conventional Commits such as `fix(schedule): preserve overnight alerts`. Format Kotlin with ktfmt 0.65.1 and `--kotlinlang-style`. Run `./gradlew checkProject` before opening a pull request.

Created and maintained by [sudosz](https://github.com/sudosz). Copyright © 2026 sudosz. [GPL-3.0-only](LICENSE) · [Vazirmatn](https://github.com/rastikerdar/vazirmatn) under the [SIL Open Font License](app/src/commonMain/composeResources/files/Vazirmatn-OFL.txt).
