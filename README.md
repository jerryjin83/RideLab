<div align="center">

<img src="docs/assets/banner.jpg" alt="RideLab Banner" width="100%" />

# RideLab

**Free, open-source, offline-first indoor cycling computer for Android.**

Watch movies or YouTube while training with a floating HUD · BLE ERG control · 1–4 Hz background recording · Multi-track telemetry · Optional CyclingClaw course import

[![Download APK](https://img.shields.io/badge/Download-Latest%20APK-35D0BA?style=for-the-badge&logo=android&logoColor=white)](https://github.com/JigenDaisuke66/RideLab/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue?style=for-the-badge)](LICENSE)
[![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin + Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://developer.android.com/compose)

[English](README.md) · [简体中文](README.zh-CN.md) · [繁體中文](docs/i18n/README.zh-TW.md) · [日本語](docs/i18n/README.ja.md) · [Español](docs/i18n/README.es.md) · [Português (Brasil)](docs/i18n/README.pt-BR.md) · [Français](docs/i18n/README.fr.md)

</div>

---

## Why RideLab?

Tired of paying monthly subscriptions just to hold a steady ERG wattage while watching YouTube, Netflix, or Bilibili on your indoor trainer?

**RideLab** turns your Android phone into a clean, reliable indoor cycling dashboard with **zero accounts, zero cloud lock-in, and zero subscriptions**. All ride samples, analytics, and backups stay strictly on your device.

<div align="center">
  <img src="docs/assets/showcase.jpg" alt="RideLab UI Showcase" width="100%" />
  <sub><i>Interface concept showcase — live power zone dashboard, floating capsule HUD over video, and multi-track ride history detail.</i></sub>
</div>

---

## Key Features

- **⚡ Live Power Zone Dashboard** — Real-time power, heart rate, cadence, elapsed time, dynamic 7-zone glow & indicator bar, plus 5-minute live telemetry charts.
- **🪟 Floating Capsule HUD (Picture-in-Picture style)** — Semi-transparent draggable overlay showing timer, power bars (colored by FTP zone), HR, and cadence while you watch videos or browse other apps. Supports collapse mode, proportional scaling, and transparency tuning.
- **🗺️ Simulated Routes from CyclingClaw** — Includes 11 built-in climbs (Taiwan westbound Wuling, Miaofengshan, Zheduo, Balang, Baima, Qinling, Alpe d’Huez, Mont Ventoux, Stelvio, Tourmalet, Angliru), plus imported roadbooks (left-swipe to delete; built-ins cannot be deleted). Ride on a Leaflet/OpenStreetMap segment map with a live position marker. Simulated-route rides never offer ERG control, but pre-ride bike weight and tire pressure (pressure changes rolling resistance); optional position-following Google Street View through the CyclingClaw proxy (off by default, server key required); automatic grade resistance changes trainer resistance via FTMS/FE-C; map tiles prefer the CyclingClaw proxy and fall back to the same OpenStreetMap tile server when that proxy is unavailable. Uploads to Strava or intervals.icu merge the ride data with the roadbook GPS/elevation track. Strava segments matched to the roadbook trigger a live “segment started” card with KOM/current positions and a KOM marker on the map.
- **🛣️ Flat-Road Virtual Distance** — Live power-based virtual speed and distance while riding and in ride history; uses Tarmac SL9 aero road bike data and the body-weight snapshot taken at ride start. Normal rides are flat; simulated routes apply roadbook grade so climbs slow and descents accelerate.
- **🎛️ Safe Manual ERG, Zwift `.zwo` Import & Structured Workouts** — Direct watt entry, ±5 W quick steps, explicit **Apply** confirmation, per-trainer target memory (never auto-dispatched on reconnect), built-in courses, **Zwift `.zwo` file import** (with intensity profile previews, estimated TSS, target cadence & timed `<textevent>` coach cues), **CyclingClaw exported `.zwo` workouts** (share/open or file picker), and FTP Ramp Tests.
- **🧠 Free-Ride Smart ERG & Heart-Rate Lock** — Opt in before a free ride: smart adjust asks CyclingClaw every 60 seconds for a small, safety-bounded ERG target change based on the last minute of trainer power, cadence, heart rate and your declared intent; heart-rate lock is a local-only 15-second feedback loop. Mutually exclusive, never available on simulated routes or structured workouts.
- **⏱️ Configurable Sampling Rate** — Choose 1–4 Hz ride sample recording (default 1 Hz) in Settings → Recording; a change takes effect from the next sample.
- **🔋 Rock-Solid Background Recording** — Foreground service owns BLE connections and 1–4 Hz Room database recording so you lose zero data when switching apps, rotating, or locking the screen.
- **📊 Interactive Post-Ride Analytics** — Hero workout summary (NP / TSS / IF / kcal with food equivalents), **multi-channel overlay chart** (compare Power + HR + Cadence on one shared time axis with scrubbing HUD & FTP reference line), stacked Power/Cadence zone bars, and interactive **PDC curve + Best Efforts / PR tracking**.
- **☁️ Optional CyclingClaw Connection** — Sign in to CyclingClaw (official or self-hosted) to sync your FTP and body weight, browse your training calendar and import structured cycling courses as `.zwo` into the local workout library. Completed RideLab rides can also be uploaded to Strava or intervals.icu through CyclingClaw. HTTPS only; LAN HTTP requires explicit consent. The password is never stored — only an encrypted bearer token. This is the app's only network connection.
- **📦 Full Data Ownership** — Export single rides as `.csv`, bulk export all rides as `.zip`, or create/restore full `.ridelab` backups locally.
- **🎨 Customizable & Multilingual** — 5 accent palettes, Light / Dark / System theme modes, and 7 built-in languages.

---

## Quick Start

1. **Install**: Download the latest APK from [**Releases**](https://github.com/JigenDaisuke66/RideLab/releases) (requires **Android 11 / API 30+** with Bluetooth LE), or build from source in Android Studio. XTEINK S4 E-Ink devices use a dedicated high-contrast, compact layout; see [XTEINK S4 adaptation](docs/XTEINK_S4.md).
2. **Connect**: Grant Nearby Devices / Bluetooth permissions and pair your smart trainer and heart-rate monitor independently from Home.
3. **Ride**: Tap **Start Ride** (grant notification permission to keep background recording reliable). Set ERG targets manually or pick a workout from the Workout Library.
4. **Watch While Training**: Enable the **Floating HUD** from the Ride toolbar (requires *Display over other apps* permission) and switch to any video app.

---

## Device Compatibility

RideLab discovers capabilities from actual GATT services and characteristics rather than guessing by device name. Power measurement and ERG control are treated as independent capabilities.

| Device / Protocol | Supported Behavior | Verification Status |
| --- | --- | --- |
| **ThinkRider X2 MAX** | Cycling Power + FE-C over BLE ERG (50–2000 W) + automatic structured workouts | Physically verified primary trainer |
| **Standard FTMS Trainers** | Indoor Bike Data + manual ERG (when features, control point, and valid power range exist) | Protocol & unit-tested; hardware reports welcome |
| **Other FE-C over BLE Trainers** | Conservative 50–200 W manual ERG when full FEC1/FEC2/FEC3 layout is discovered | Unverified hardware; auto workouts disabled |
| **Cycling Power Meters** | Standard power & crank cadence measurement | Measurement only (no ERG assumed) |
| **BLE Heart Rate Sensors** | Standard Heart Rate Service (`0x180D`), UINT8/UINT16 BPM | Verified running simultaneously with trainer |

> For detailed capability rules, safety boundaries, and how to test new trainer models, see [docs/TRAINER_COMPATIBILITY.md](docs/TRAINER_COMPATIBILITY.md).

---

## Export & Backup Formats

| Format | Purpose | Importable Back? |
| --- | --- | --- |
| Single `.csv` | Inspect one ride’s recorded samples in Excel / Sheets / Python | No |
| Bulk CSV `.zip` | `summary.csv` + per-ride CSVs for all finished sessions | No |
| `.ridelab` Archive | Full compressed & checksummed ride backup (including historical FTP & weight snapshots) | **Yes** (merges without overwriting active rides) |

---

## Building from Source

```bash
git clone https://github.com/JigenDaisuke66/RideLab.git
cd RideLab
```

Open in Android Studio (JDK 21 recommended) and run `app` on a physical Android 11+ device for BLE testing.

Run unit tests and compilation checks:

```bash
# macOS / Linux
./gradlew :app:testDebugUnitTest :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin

# Windows PowerShell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
```

### Project Structure

```text
app/src/main/java/com/isaac/ridelab/
├── ble/          Native Android BLE scanner, FTMS, FE-C, Cycling Power & HR clients
├── service/      RideRecordingService (BLE ownership, 1–4 Hz Room recording, overlay)
├── workout/      Structured workouts & FTP Ramp Test controller
├── data/         Room database, repositories & preference stores
├── analytics/    Pure Kotlin NP/IF/TSS, power zones, PDC, PR & calorie calculators
├── cyclingclaw/  CyclingClaw API client, endpoint policy & course import
├── export/       CSV, ZIP & .ridelab backup/restore
├── locale/       7-language runtime localization policy
└── ui/           Jetpack Compose screens, ViewModels, charts, themes & HUD capsule
```

---

## Documentation & Contributing

- Architecture & Docs: [Project Overview](docs/PROJECT.md) · [UI Architecture](docs/UI_ARCHITECTURE.md) · [CyclingClaw Integration](docs/CYCLINGCLAW_INTEGRATION.md) · [Trainer Compatibility](docs/TRAINER_COMPATIBILITY.md) · [Roadmap](docs/ROADMAP.md)
- Verification Logs: [docs/verification/](docs/verification/)

Hardware compatibility reports, bug reports, and pull requests are very welcome! When opening a device issue in [Issues](https://github.com/JigenDaisuke66/RideLab/issues), please include your phone model, Android version, trainer model/firmware, and relevant `RideLabGatt` / `RideLabWorkout` / `RideLabOverlay` logs.

---

## License

Released under the [MIT License](LICENSE).

<div align="center">
  If RideLab makes your indoor trainer sessions more enjoyable, consider giving it a ⭐ on GitHub!
</div>
