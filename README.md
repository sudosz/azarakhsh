<div align="center">
  <img src="screenshots/azarakhsh.png" alt="Azarakhsh opening artwork: Persian tagline, a sample outage countdown over the Tehran skyline, and a sample app screen" width="100%">
  <h1>آذرخش · Azarakhsh</h1>
  <p><strong>Know when the next planned power outage starts — and when to get ready.</strong></p>
  <p>
    <a href="https://github.com/sudosz/azarakhsh/actions/workflows/ci.yml"><img src="https://github.com/sudosz/azarakhsh/actions/workflows/ci.yml/badge.svg?branch=main" alt="Continuous Integration"></a>
    <a href="https://github.com/sudosz/azarakhsh/actions/workflows/preview.yml"><img src="https://github.com/sudosz/azarakhsh/actions/workflows/preview.yml/badge.svg?branch=main" alt="Android Preview"></a>
    <a href="https://github.com/sudosz/azarakhsh/releases"><img src="https://img.shields.io/github/v/release/sudosz/azarakhsh?include_prereleases&amp;label=GitHub%20release&amp;color=cb8521" alt="GitHub releases including previews"></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--only-45555f" alt="GPL-3.0-only"></a>
  </p>
  <p>
    <a href="https://github.com/sudosz/azarakhsh/releases/download/v0.2.4/azarakhsh-v0.2.4-app-signed.apk"><strong>دانلود اندروید · Android</strong></a>
    &nbsp; · &nbsp; <a href="https://github.com/sudosz/azarakhsh/releases/download/v0.2.4/azarakhsh-v0.2.4-wear-signed.apk">Wear OS</a>
    &nbsp; · &nbsp; <a href="https://github.com/sudosz/azarakhsh/releases/tag/v0.2.4">Desktop downloads, release notes and checksums</a>
  </p>
</div>

> **v0.2.4 is available.** Download signed Android and Wear OS APKs and Linux, Windows or macOS desktop packages from the [release page](https://github.com/sudosz/azarakhsh/releases/tag/v0.2.4). Manual schedules work without provider sign-in. Connected provider access is experimental; check [Barghe Man](https://bargheman.com/profile/blackout/my-blackouts) for confirmed schedules. The screenshots below use fictional data.

<p dir="rtl"><strong>نسخهٔ ۰٫۲٫۴ منتشر شد.</strong> می‌توانید برنامهٔ خاموشی را دستی ثبت کنید. اتصال به ارائه‌دهنده آزمایشی است و تصاویر زیر دادهٔ نمونه دارند. برای تأیید برنامهٔ واقعی، <a href="https://bargheman.com/profile/blackout/my-blackouts">برق من</a> را بررسی کنید.</p>

<div align="center">
  <img src="screenshots/today-fa.png" alt="Persian Today screen with a sample outage countdown above the Tehran skyline" width="31%">
  <img src="screenshots/week-en.png" alt="English weekly calendar with sample outage windows" width="31%">
  <img src="screenshots/today-tr.png" alt="Turkish Today screen in light mode with sample data" width="31%">
</div>

<p align="center"><sub>Demo screens with fictional sample data.</sub></p>

**Contents:** [What it does](#what-it-does) · [Download and versions](#download-and-versions) · [Optional features](#optional-features) · [Platforms](#platforms) · [Privacy and data](#privacy-and-data) · [Troubleshooting](#troubleshooting) · [Build from source](#build-from-source) · [Contributing](#contributing) · [License](#license)

## What it does

Azarakhsh is a Persian-first household power-outage planner for **Tehran time** (`Asia/Tehran`). It shows the next planned outage window, a weekly calendar and the reminders you choose. Persian uses the Solar Hijri calendar; English and Turkish use Gregorian dates. An offline demo with fictional data works without an account.

> **Planned schedule, not live power state.** Azarakhsh displays windows reported by the electricity provider. It cannot detect whether power is actually out or restored. Countdowns, start and end reminders, and quiet hours follow the schedule; confirm changes and cancellations with the provider.

## Download and versions

| Build | How to get it | What it is |
| --- | --- | --- |
| **Current release · v0.2.4** | [Android APK](https://github.com/sudosz/azarakhsh/releases/download/v0.2.4/azarakhsh-v0.2.4-app-signed.apk) · [Wear OS APK](https://github.com/sudosz/azarakhsh/releases/download/v0.2.4/azarakhsh-v0.2.4-wear-signed.apk) · [Desktop packages and SHA-256 checksums](https://github.com/sudosz/azarakhsh/releases/tag/v0.2.4) | Signed mobile APKs, manual schedules, and experimental connected mode. Desktop installers are not OS-signed/notarized. iOS and watchOS remain source/simulator only. |
| **Offline preview · Build 2** (`preview-0.1.0-2`) | [Android APK](https://github.com/sudosz/azarakhsh/releases/download/preview-0.1.0-2/Azarakhsh-Phone.apk) · [Wear OS APK](https://github.com/sudosz/azarakhsh/releases/download/preview-0.1.0-2/Azarakhsh-Wear.apk) · [release notes and checksums](https://github.com/sudosz/azarakhsh/releases/tag/preview-0.1.0-2) | Earlier standalone demo snapshot with fictional schedules and reminders. Phone APK has no `INTERNET` permission or sign-in. Not the current source tree. |
| **Current source** (`main`, [version metadata](apple/Version.xcconfig)) | [Build from source](#build-from-source) | Build the preview APKs, connected debug APKs or desktop app. The Apple project requires macOS and Xcode. |

### Try the offline preview (Build 2)

1. Install `Azarakhsh-Phone.apk` on Android 7 or newer and open **Azarakhsh Preview**. Install `Azarakhsh-Wear.apk` only on a paired Wear OS watch, using the same preview build on both devices.
2. Choose **English → Explore offline demo → Reminders** (or the equivalent Persian or Turkish labels). Turn on reminders and allow notifications.
3. Tap **Test in 1 minute** and return to the home screen. To stop a pending test, tap **Cancel test reminder**. Turn reminders off when you finish; **Settings → Disconnect and delete data** removes sample schedules.

<p dir="rtl">فایل <bdi>Azarakhsh-Phone.apk</bdi> را نصب کنید. «دیدن نمونهٔ آفلاین» و سپس «یادآوری‌ها» را بزنید. یادآوری‌ها را روشن کنید، اجازهٔ اعلان بدهید و «یادآوری آزمایشی در یک دقیقه» را بزنید.</p>

**Upgrading from Build 1?** The preview signing certificate changed. Uninstall only **Azarakhsh Preview** before installing Build 2; this clears its local data. Android can delay alerts; timing depends on OS permissions, battery settings and Do Not Disturb.

## Optional features

These options describe the current source and v0.2.4 where supported, not the earlier downloadable Build 2. Features marked *connected* require provider sign-in. You can set reminders per home. Saved reminders can still fire when a refresh fails; check **Last checked** before relying on the times.

### Reminders and planning

- **Times, quiet hours and pause:** choose preset or custom offsets before each outage, including at outage start. Per-home quiet hours use the Tehran clock; a pause suppresses scheduled reminders for 8 or 24 hours. Both apply to start, end and briefing reminders. Optional end-of-window reminders and a 20:00 Tehran evening briefing cover scheduled outage ends and the next day's outages.
- **More reminder options (Android):** normal, silent or vibrate-only style; optional countdown to the scheduled start and, for at-start reminders, to the scheduled end (countdowns on Android 8+); 5-minute snooze on eligible alerts; optional battery hint when the device is under 40% and not charging (read once at delivery, no extra alarm).
- **Change notices:** when a fresh, complete schedule changes, an optional notice describes added or canceled windows, using neutral wording when data is uncertain.
- **Final reminder escalation (Android 8+, connected):** off by default. The last positive-lead reminder before a start can use a separate audible channel; channel settings and Do Not Disturb are respected, silent/vibrate/blocked channels are never upgraded, and only one notification is posted. **I'm ready** before the reminder suppresses escalation for that window only. A separate **Final alarm** option requests repeated sound until you dismiss it, tap **Stop alarm**, or reach the earlier of 60 seconds and the scheduled start. It requires audible channels, no Do Not Disturb, and no active start countdown. Android controls the sound and timing.

### Homes, watch and sharing

- **Manual homes and schedules:** add a home without provider sign-in, choose weekly outage windows and specific dates, and leave days without outages unchecked. Reminders follow your saved manual schedule, not the live power state.
- **Multiple homes (connected):** verify a mobile number, select bills (or add an authorized 13-digit ID), add another account with its holder's consent, then rename or remove homes and tune reminders per home.
- **Themes and languages:** System, Light and Dark themes; Persian, English and Turkish interface.
- **Wear OS watch reminders:** requires dual consent — enable **Watch reminders** on the phone and opt in on the watch with notification permission. The phone sends only a generic summary (numbered homes when multiple) and future reminder times and kinds; no home names, accounts, bills, provider IDs or tokens. The watch keeps the summary in memory, stores the reminder plan only after its own opt-in, and can alert locally offline from the last plan. Eligible native reminders can be snoozed once for five minutes. Phone mirroring may duplicate alerts. Optional mirror suppression applies only to matching reminders after Google Play services accepts the plan. That is **not** confirmation the watch received it: a disconnected watch may miss the alert. Leave suppression off if you rely on mirroring.
- **Calendar snapshots (Android):** exports a one-time `.ics` file of one home's fresh upcoming windows to a location you choose. It is a snapshot, not calendar sync, and will not update when the schedule changes. The file contains generic outage times only — no home name, bill ID, token or account.
- **Calendar sync (Android, connected):** separate from `.ics` export. Choose a writable calendar per home and grant calendar access only if you want automatic updates. Fresh schedules reconcile app-created events within their coverage. Past events and events you edit are left alone. Turning sync off leaves existing events in place. Anyone who can read the calendar may see outage times, including through its cloud service.
- **Family sharing and one-time Telegram (Android):** **Preview & share** shows the exact generic text, revalidates the saved schedule when you confirm, then opens the system share sheet. **Send via Telegram bot** (*connected*) sends the reviewed text once to a numeric chat ID. The app uses your bot token and chat ID to contact `https://api.telegram.org` directly, without redirects. It does not save either value or send your electricity account details. Neither feature sends automatic updates.
- **Telegram sandbox (Android, connected):** enable it for one home under Reminders. After an eligible pre-start alert, the app records a sample `sendMessage` payload locally with a fictional `sandbox` recipient. Review or clear the last sample there. No token, bot or network request is involved. The separate one-time send above is the only live Telegram option.
- **Home Assistant and MQTT (Android, connected):** configure a private HTTPS webhook and then enable it for the selected home. See [Route a reminder to MQTT](#route-a-reminder-to-mqtt). This is separate from the Telegram sandbox.
- **Tasker event (Android, connected):** per-home opt-in. After an eligible scheduled pre-start reminder notification is submitted, the app sends a best-effort broadcast to package `net.dinglisch.android.taskerm` with action `io.github.sudosz.azarakhsh.action.TASKER_REMINDER` and no extras. Configure a Tasker **Intent Received** event for that exact action; Azarakhsh does not configure Tasker, send commands or guarantee receipt. The broadcast follows notification submission, not a separate schedule, and is not proof the notification was displayed.

### History and status

- **Private outage history and charging clue (Android, connected):** per-home opt-in manual reports (**Power went out** / **Power stayed on**) for an ongoing window or up to 24 hours after it ends, capped at 50 entries per home. Reports are stored locally; turning history off, clearing it, disconnecting, resetting or session expiry deletes them; they are never sent to Wear, sharing or Telegram. The optional charging-loss clue is observed only while the history panel is open and never records anything automatically. The schedule itself never detects power.
- **Android home widget and desktop tray:** the Android widget shows the earliest live scheduled window using generic home numbers and stale or offline status. Desktop tray status is opt-in and refreshes while the app is running.

## Platforms

| Platform | Current source |
| --- | --- |
| **Android 7+** | Countdown timers and final escalation require Android 8 or newer. Connected build seals local state with Android Keystore (AES-GCM), requests hourly background work when online (Android decides when it runs) and schedules local alarms (exact when allowed, otherwise approximate). Preview phone build removes the `INTERNET` permission and disables sign-in. |
| **Wear OS (API 26+)** | Companion to the Android phone. Receives a generic summary and optional reminder plan over Google Play services; can alert locally offline after watch opt-in. |
| **iOS 16+ and watchOS 9+** | SwiftUI host with device-only Keychain storage, local notifications, opportunistic background refresh and a WatchConnectivity summary. CI builds, installs and launches the app on an iPhone simulator as a smoke test; physical devices still need verification. Android-only sharing, Tasker, history and local watch-reminder features are not exposed. |
| **Windows, Linux, macOS** | Compose Desktop with a bundled Java runtime. Reminders require the app to stay running; optional tray status. The provider session lives in memory and ends on quit; saved schedules and settings stay in the local profile without account, bill ID or home name. |

## Privacy and data

- **No Azarakhsh account, analytics or ads.** Azarakhsh has no server of its own. In connected mode the app requests schedules directly from the electricity provider over HTTPS and keeps the session local.
- **Local storage.** Android seals household state, alarms, snoozes and ready acknowledgements with Android Keystore AES-GCM; cloud backup and device transfer are disabled, as is cleartext traffic. iOS uses the device-only Keychain. Desktop keeps the provider session in memory and saves schedules and settings without account, bill ID or home name. The watch keeps display text in memory, stores only the reminder plan after watch opt-in, and disables backups.
- **Explicit sharing only.** Calendar sync and Home Assistant can run automatically only after you opt in. Keep webhook URLs private; the path is a credential. Calendar export, family share and live Telegram sends run only when you choose them. Family share and Telegram show a preview and revalidate the saved schedule when you confirm; calendar export saves a one-time `.ics` snapshot through the system picker. The shared schedule omits home names, bill IDs, provider IDs and account credentials. Telegram receives the bot token, destination chat ID and reviewed message when you tap **Send**. The app does not save the token or chat ID.
- **Private history.** Outage reports and the charging-loss clue stay on the device, are never sent to Wear, sharing or Telegram, and are deleted when history is turned off, cleared or disconnected, on reset, or when a session expires.
- **Keep private data out of reports.** Never post phone numbers, bill IDs, SMS codes, bot tokens or household schedules in issues, screenshots or logs; use fictional sample data.

### Route a reminder to MQTT

Use an existing Home Assistant installation with HTTPS and its MQTT integration configured. The phone sends only `{"event":"planned_reminder"}`. Home Assistant publishes to your broker; the phone never needs MQTT credentials. The event means a reminder was submitted, **not** that electricity went out. Do not use it as a power sensor or to switch safety-critical equipment.

1. Generate a long random webhook ID (letters, digits, `_` or `-`, 8–128 characters). Store it as `azarakhsh_webhook_id` in Home Assistant's `secrets.yaml`.
2. Add this automation to `automations.yaml`. Keep local-only access unless you have a separate secure access plan.

```yaml
- alias: Azarakhsh planned reminder
  triggers:
    - trigger: webhook
      webhook_id: !secret azarakhsh_webhook_id
      allowed_methods: [POST]
      local_only: true
  conditions:
    - condition: template
      value_template: "{{ trigger.json.event | default('') == 'planned_reminder' }}"
  actions:
    - action: mqtt.publish
      data:
        topic: azarakhsh/reminders
        payload: planned_reminder
        retain: false
```

3. In the home's reminder settings, save `https://YOUR-HOST/api/webhook/YOUR-ID` using your trusted server and secret. Enable the webhook separately. Disable it before changing destinations; clear the saved address to remove the credential.

Delivery is best effort. A fresh schedule, enabled notifications, an allowed channel and a timely pre-start reminder are required. Snoozes, preview tests and stale reminders do not send events. Work delayed by five minutes or until the outage starts is discarded. The app does not retry failed sends.

## Troubleshooting

- **Alerts are late or missing.** Android may delay inexact alarms; allow exact alarms if offered, check notification permission, channel settings and Do Not Disturb, and try **Test in 1 minute** in the offline demo. Watch reminders need both the phone toggle and watch consent plus notification permission; mirrored phone notifications may duplicate watch alerts.
- **A feature from this README is missing.** You may have installed downloadable Build 2 rather than building current source. Build 2 uses a different signing certificate from Build 1: uninstall **Azarakhsh Preview** before installing Build 2, and keep phone and watch previews on the same build.
- **Schedule is out of date or refresh fails.** A failed refresh or a last successful check older than three hours marks the schedule out of date; cached reminders can still fire. In the connected build, background refresh is an hourly WorkManager request and Android decides when it runs. Only a background run updates **Last background sync**; foreground refresh updates **Last checked**. Confirm changes and cancellations with the provider.
- **Connected sign-in or bill error.** Follow the message in the app. If the connection fails, check your internet access and retry. If your session expired, sign in again. For a rejected bill or date range, check the bill ID in Barghe Man or the date on your device. If the schedule is incomplete or unreadable, verify the times in Barghe Man. Technical codes such as `NETWORK` appear in diagnostic logs. Keep IDs and verification codes private.
- **Desktop or Apple reminders.** On Windows, Linux and macOS keep the app running for tray reminders; the connected session ends when you quit and must be signed in again. Apple builds are smoke-tested in CI on an iPhone simulator; physical devices still need verification.

## Build from source

Install JDK 17 and Android SDK platform 35 with build tools 35.0.0. Set `ANDROID_HOME` or configure `local.properties`. On Windows use `gradlew.bat`.

```sh
./gradlew checkProject
./gradlew :app:assemblePreview :wear:assemblePreview
./gradlew :app:assembleDebug :wear:assembleDebug
./gradlew :app:run
```

- `checkProject` runs shared desktop tests, Android lint for app and Wear, debug APK builds and Wear unit tests. CI also checks formatting, desktop packages, Apple simulator build, CodeQL and commit policy.
- Run `python3 -B -m unittest scripts.test_acceptance_reminders_unit` to test the Android driver without a device. For actual reminder delivery use **Actions → Android Reminder Acceptance → Run workflow** on a disposable API 34 or 35 emulator. It installs a separate `.acceptance` app without internet or calendar permissions and uses synthetic schedules to check denied and granted access, locked-screen edits, cancellation and reboot. Never run either emulator script on a personal device. These checks do not cover a paired watch or live provider.
- Preview APKs are in `app/build/outputs/apk/preview/` and `wear/build/outputs/apk/preview/`. Preview builds install as **Azarakhsh Preview** with fictional demo data and no sign-in; keep phone and watch builds signed with the same identity.
- Debug APKs are in `app/build/outputs/apk/debug/` and `wear/build/outputs/apk/debug/`; the Android debug build enables the connected sign-in flow.
- `./gradlew :app:run` starts the desktop app; choose **Explore offline demo** for fictional data or use the connected flow.

<details>
<summary>Desktop installers, Apple builds and release signing</summary>

**Desktop installers.** Build on each target OS with `./gradlew :app:packageReleaseDistributionForCurrentOS`. Formats are `.dmg` (macOS), `.msi` (Windows) and `.deb`/`.rpm` (Linux; requires `fakeroot` and `rpm`). ProGuard shrinks the app and jlink bundles its Java runtime. CI builds desktop packages for Linux, Windows and macOS as workflow artifacts.

**Apple builds.** On macOS install Xcode and XcodeGen, then run:

```sh
cd apple
xcodegen generate
open Azarakhsh.xcodeproj
```

Select the **Azarakhsh** scheme. Device builds need a signing team. CI builds, installs and launches the app on an iPhone simulator and uploads a screenshot; physical devices still need verification.

**Release signing.** `.github/workflows/release.yml` runs on `v*` tags or manual dispatch and prepares a **draft** GitHub release for review with build artifacts, a source archive and `SHA256SUMS`. Android signing uses the release environment secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`; missing credentials fail the job, and signing verifies the package ID, version and certificate fingerprint on both APKs. Keep signing keys and backups outside the repository.

</details>

## Contributing

The release version and build number live in [`apple/Version.xcconfig`](apple/Version.xcconfig).
Android, Wear OS, iOS, watchOS, Linux and Windows use that release version.
Before a release, increment `CURRENT_PROJECT_VERSION` and update `MARKETING_VERSION` to the release tag without its `v` prefix.
macOS desktop installers use `1.0.<build>` as their native version because JDK 17 `jpackage` rejects a zero major component; the numeric build version still increases across every release.
For example, release `v0.2.3` with build `6` uses desktop macOS package version `1.0.6`, not a separate product release.
CI verifies built package and bundle versions before upload or release.

- Open an issue with the build or source version, platform and OS version, steps and expected versus actual behavior. Remove phone numbers, bill IDs, SMS codes, tokens and household schedules; use fictional data in screenshots and tests.
- Use scoped Conventional Commit subjects such as `fix(schedule): preserve overnight alerts`; the same rule is enforced on pull request titles.
- Format Kotlin with ktfmt 0.65.1 and `--kotlinlang-style`. Run `./gradlew checkProject` before opening a pull request; CI runs formatting, tests, lint, desktop builds, Apple simulator build, CodeQL and commit policy checks.

## License

Created and maintained by **sudosz**. Copyright © 2026 sudosz.

Source code is licensed under [GPL-3.0-only](LICENSE). The bundled Vazirmatn font is distributed under the SIL Open Font License 1.1; see [Vazirmatn-OFL.txt](app/src/commonMain/composeResources/files/Vazirmatn-OFL.txt).

The Settings footer links to the author. When distributing builds, include the GPL text, the font copyright and license, and all required third-party notices. The author link does not replace these notices.
