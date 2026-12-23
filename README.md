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

The connected build is private for testing. On a Redmi running Android 16, SMS verification, linked bills and a background schedule check worked. The check returned no planned outages. A real outage, its time and reminder delivery still need comparison with Barghe Man. Android delayed one scheduled check by over 100 minutes.

The provider can return valid outage rows with `is_planned: false`. Azarakhsh validates the date and time fields and keeps those rows.

The integration follows community examples from [B-Barq](https://github.com/hesCalledAJ/B-Barq) and [bargheman](https://github.com/Aviandot/bargheman). Third-party provider support remains unconfirmed.

### Manage multiple homes in the connected build

1. Choose فارسی, English or Türkçe from the globe menu. Verify your mobile number in the app.
2. Select individual bills or **Select all**, then **Add bills**. To enter an authorized 13-digit ID manually, choose **Enter a bill ID → Add to list** first.
3. If some schedules fail, **Retry** requests the failed selections again. **Save available homes** keeps the successful ones. For new linked bills, **Save and sync automatically** saves your selection and session before the first schedule arrives. You can close the app on Android. A pending home shows **Schedule unavailable** and has no reminders until a schedule arrives.
4. Use **Settings → My bills** to add more places. For a different login, use **Add another account** with the account holder’s consent. A bill ID alone does not guarantee access.
5. In **Settings**, rename or remove individual places and set reminder times for each one. The master switch controls notifications for all places.

<p dir="rtl">پس از تأیید شماره، قبض‌های دلخواه یا «انتخاب همه» را بزنید و سپس «افزودن قبض‌ها» را انتخاب کنید. اگر برنامهٔ یک قبض دریافت نشد، دوباره تلاش کنید یا «ذخیرهٔ قبض‌های آماده» را بزنید. برای قبض‌های جدیدِ متصل به حساب، «ذخیره و همگام‌سازی خودکار» را بزنید تا بدون انتظار برای دریافت برنامه ذخیره شوند. برای تغییر نام، حذف مکان یا تنظیم یادآوری هر مکان به تنظیمات بروید.</p>

Azarakhsh requests schedules directly from the provider. The bill list stays in memory during selection. Manual IDs require a successful schedule check before saving. There is no Azarakhsh account or relay server. If refresh fails or the last successful check is more than three hours old, the app marks the schedule out of date. Cached reminders can still fire. Confirm changes and cancellations with the provider.

**If a schedule fails to load**, check the short label. `REQUEST` means the provider rejected the request without identifying a specific field. `BILL` means the response mentioned the bill ID. `DATE_RANGE` means it mentioned the dates. For `TIMEOUT`, try again later. Keep IDs and verification codes private.

**Testing a connected phone build?** Compare the next date and time with Barghe Man for the same bill. Leave the app in the background with internet access. On Android, allow at least one hour for the first scheduled check. After a successful background update, **Settings** shows **Last background sync** under the corresponding place. If a fetch fails, report only the short category shown in the app, such as `TIMEOUT` or `FORMAT`. Foreground refreshes can update **Last checked** without changing the background timestamp. An empty schedule alone cannot confirm that outage times are correct.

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
