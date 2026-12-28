<img src="docs/assets/app-icon.png" alt="Chritters Health Vitals app icon" width="72" align="left" />

# Chritters Health Vitals 💓

A personal Android + Wear OS health dashboard, companion sensor streamer, and home-screen widget suite built primarily for my own daily use and hardware setup.

<br clear="left" />

## 📊 Status: ~90% Complete (Active Personal Project / Stable Release)

> **Note:** This project is built exclusively around my own hardware and ecosystem—specifically my **Samsung Galaxy Watch6 Classic**, **FreeStyle Libre 3 Plus** (via GlucoDataHandler / Nightscout), and **Samsung Health** (alongside **Android Health Connect**). It is **not** intended as a generic public Play Store product, though the source code is shared here for reference and personal archiving. Builds are sideloaded directly via APK / Android Studio (or GitHub Releases, if published).

## ⌚ Hardware & Ecosystem

- **Wearable:** Samsung Galaxy Watch6 Classic (Wear OS, Samsung Health Sensor SDK `1.4.1`)
- **CGM:** FreeStyle Libre 3 Plus (local ingestion via GlucoDataHandler broadcasts + optional Nightscout backfill; sensor aging tracks a 15-day / 360-hour countdown with status thresholds)
- **Health Aggregators:** Samsung Health Data SDK `1.1.0` & Android Health Connect `1.1.0`
- **Optional Integrations:** Self-hosted HealthLog API sync & on-device AI Coach (MediaPipe GenAI / Gemma 3 1B `.task` model)

## 🏗️ Architecture

This is a dual-module Kotlin & Jetpack Compose project styled after **Samsung One UI**, targeting Android Studio with Gradle `8.13`, AGP `8.13.2`, Kotlin `2.0.21`, and JVM `17`.

| Module | Purpose | SDK Targets | Key Highlights |
| --- | --- | --- | --- |
| `:app` | Phone app & Glance widgets | `minSdk 29` / `targetSdk 35` / `compileSdk 36` | Jetpack Compose Material 3 One UI dashboard, 4 Jetpack Glance widgets (`Vitals Overview`, `Vitals Compact`, `Glucose`, `Time in Range`), Room local storage, Health Connect & Samsung Health Data SDK merging, WorkManager & foreground sync, Nightscout/HealthLog sync, and on-device AI insights |
| `:chrittershealthvitals` | Wear OS companion app | `minSdk 30` / `targetSdk 36` / `compileSdk 36` | Wear Compose Material 3 (`1.5.6`), Samsung Health Sensor SDK live streaming (`SensorStreamService`), local Watch Room DB (`WatchStressDatabase`), watchdog recovery (`ServiceWatchdogWorker` / `ServiceWatchdogReceiver`), and Wearable Data Layer sync to phone |

## 📱 Key Phone Package Layout (`:app`)
- `com.chritter.healthvitals.ai` — On-device AI Coach (`LocalAiCoachManager`, `VitalsPromptBuilder`)
- `com.chritter.healthvitals.chart` — Bitmap chart generators & gap anchoring for widgets/UI
- `com.chritter.healthvitals.data` — Room DB (`GdhGlucoseDatabase` / `AppRoomDatabase`), Health Connect, Samsung Health, Nightscout, HealthLog sync, and Watch vitals repository
- `com.chritter.healthvitals.model` — Domain models and stress mapping (`StressMapper`)
- `com.chritter.healthvitals.service` — Foreground service, Wear Data Layer listener, GDH broadcast receiver, glucose alerts, and reminders
- `com.chritter.healthvitals.ui` — Compose screens (Dashboard, Energy Score, Live Stress & Skin Temp 24h charts, AI Insights, Settings, Personal Profile, About)
- `com.chritter.healthvitals.widget` — Jetpack Glance home-screen widgets and refresh callbacks
- `com.chritter.healthvitals.work` — WorkManager jobs, boot receiver, and minute refresh scheduling

## ⌚ Key Wear OS Package Layout (`:chrittershealthvitals`)
- `com.chritter.healthvitals.data` — Watch Room DB (`WatchStressDatabase`)
- `com.chritter.healthvitals.model` — Shared `StressMapper`
- `com.chritter.healthvitals.presentation` — Wear Compose Material 3 UI (`MainActivity`, `WearIcons`, theme)
- `com.chritter.healthvitals.receiver` — `BootReceiver` and `ServiceWatchdogReceiver`
- `com.chritter.healthvitals.service` — `SensorStreamService`, `WearMessageListenerService`, and `ServiceWatchdogWorker`

For deeper architecture notes and V2 planning specs, see [docs/00-index.md](docs/00-index.md).

## 🛠️ Building & Running (Sideloaded)

1. Open the repository root in **Android Studio** (recent release supporting AGP `8.13.2` and JDK 17) and let Gradle sync.
   - Local Samsung Health SDK AARs are expected at:
     - `app/libs/samsung-health-data-api-1.1.0.aar`
     - `chrittershealthvitals/libs/samsung-health-sensor-api-1.4.1.aar`
2. Deploy `:app` to your phone and `:chrittershealthvitals` to your Galaxy Watch6 Classic via USB or wireless debugging.
3. Grant **Health Connect** permissions (and optional background read), **Samsung Health** permissions, and notification/sensor permissions on the watch.
4. For sideloaded Samsung Health access, enable **Developer Mode** in *Samsung Health → Settings → About Samsung Health* (tap the version number repeatedly until developer mode unlocks).
5. Set battery optimization to **Unrestricted** for the phone app, Wear OS companion, Health Connect, and Samsung Health for reliable background updates.
6. Long-press your home screen to add the Glance widgets (`Vitals Overview`, `Vitals Compact`, `Glucose`, `Time in Range`).

**GitHub Releases APK filenames:**
- Phone (`:app`): `app-release.apk` / `app-debug.apk`
- Wear OS (`:chrittershealthvitals`): `wear os-release.apk` / `wear os-debug.apk` (or `wear os.apk`)
- Checksums: `SHA256SUMS.txt`

*Note: Release signing uses debug signing config in this personal repo; provide your own keystore via an untracked `key.properties` if you want custom release builds. Never commit signing keys, `local.properties`, tokens, or compiled APKs/AABs.*

## 🤝 Credits & Development Assistance

- **Creator & Author:** Christopher Odom
- **AI Development Helpers / Collaborators:**
  - **Google Gemini** — architecture brainstorming, debugging, code reviews, and implementation assistance
  - **Google Antigravity** — agentic coding, refactoring, documentation, and workflow collaboration

## 📄 License / Distribution

Shared for personal use and reference only. Not published on Google Play, and no public support or generic device compatibility is guaranteed.
