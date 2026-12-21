# 08 — Settings Flows, Personal Profile & About Developer

*(Debug-only menus such as `BuildConfig.DEBUG` "Debug: Test Notifications" are excluded.)*

## 1. Settings Navigation & Search (`SettingsScreen.kt`, `SettingsViewModel.kt`)

- **Top Bar**: back button (`BackHandler` returns from sub-route to `MAIN`, or exits `SettingsScreen`) + dynamic sub-route title + status banner toast (`AnimatedVisibility`).
- **Search Bar**: `"Search settings..."` (`InputBg`, `14.dp` radius) filters `SearchableSettingItem` entries (25 V1 entries + V2 mode/cycle items; glucose-only entries hidden when `!isCgmEnabled`) across sub-screens and dialogs by title, description, or category.
- **Sub-Routes (`SettingsSubRoute`)**: `MAIN`, `PERSONAL_PROFILE`, `DASHBOARD_DISPLAY`, `CHARTS_TIMELINES`, `HEALTH_GOALS`, `ALERTS_NOTIFICATIONS`, `CYCLE_TRACKING` *(V2)*, `ABOUT_DEVELOPER`.

## 2. Settings Main Screen Cards (`SettingsSubRoute.MAIN`)

1. **Hardware & Sync Status**: `#1A1D20` card, `galaxy_watch_6_classic` image (`48x56.dp`), watch name, `"Connected"` (`#22C55E`) or `"Disconnected"` (`#3F2022`/`#F87171`) badge (connected if `isOnWrist || age < 15m`), `"Sync Now"` pill button (`triggerSyncNow()`), live 1s-ticking relative sync label.
2. **Settings Directory**: `DirectoryRow` items showing live `FullSettingsState` summaries:
   - `Personal Profile & AI Context` -> `PERSONAL_PROFILE`
   - `Dashboard & Display` -> `DASHBOARD_DISPLAY` (`displayThemeSummary`)
   - `Charts & Graph Timelines` -> `CHARTS_TIMELINES` (`chartsSummary`)
   - `Health Goals & Glucose Targets` -> `HEALTH_GOALS` (`goalsSummary`)
   - `Alerts & Notifications` -> `ALERTS_NOTIFICATIONS` (`alertsSummary`)
   - `Cycle Tracking & Predictions` *(V2)* -> `CYCLE_TRACKING` (`"On · Day X"` or `"Off · Tap to enable"`; accessible for manual opt-in/opt-out regardless of biological sex)
3. **Data & Integrations**:
   - `Health Connect Permissions` (`"Connected"` / `"Grant Access"` -> opens system HC settings or launches `PermissionController`).
   - `Nightscout Backup & Restore` -> Dialog: URL (`cleanNightscoutUrl`), Token, `"Sync Past History / Backfill (90d)"`, `"Save"`.
   - `HealthLog Server & Sync` -> Dialog: Background Sync switch, Daily Scheduled Sync switch + `TimePicker` dialog (`default 2:00 AM`), Base URL (`cleanHealthLogUrl`), masked Bearer Token, Outbox Queue Status card (`Pending`, `Synced`, `Failed`, `Last upload`), `"Sync Now"` (`uploadToHealthLogNow()`), conditional `"Retry Failed (N)"`.
   - `Wearable & Sensor Calibration` -> Dialog: `"Wrist-On Auto Sync"` switch, `"Sync Interval (minutes)"` (`5..60`, step `5`), `"Reset Skin Temp Baseline"` button.
   - `Export & Diagnostics` -> Dialog: `"Export CSV"` & `"Export JSON"` buttons (write `vitals_export_<ts>.<ext>` header file to `externalFilesDir/exports/`) + `"Sync Logs Viewer"` (HC, Watch, Nightscout, HealthLog URL, Outbox Pending/Failed counts).
4. **Account & App Info**: `HealthVitals App` (`v${BuildConfig.VERSION_NAME}`), `About the Developer` (`ABOUT_DEVELOPER`), `"Background Live Sync Service"` switch (`VitalsForegroundService.setEnabled`).

## 3. Settings Sub-Screens

- **`DASHBOARD_DISPLAY`**: Unit System (`Imperial (lbs, mi)` vs `Metric (kg, km)`), 4 circular Accent Color swatches (`0..3`), `Show Sync Timestamps` switch, `Compact Card Density` switch.
- **`CHARTS_TIMELINES`**: Segmented pill selectors for `Default Analytics Window` (`7d/14d/30d/90d`), `Blood Glucose & Overview Widget Timeline` (`3h/6h/12h/24h`), `Live Stress Graph Timeline` (`3h/6h/12h/24h`), `Skin Temp Graph Timeline` (`3h/6h/12h/24h`), `Graph Max Glucose Ceiling` (`250/300/350/400 mg`).
- **`HEALTH_GOALS`**:
  - `Target Glucose Range`: presets `Standard` (`60/70/180/250`), `Tight` (`60/70/140/200`), `Custom` + steppers: `Urgent Low` (`50..80`, step `1`), `Target Low` (`60..110`, step `5`), `Target High` (`120..220`, step `5`), `Very High` (`180..350`, step `10`).
  - `Biometric Goals`: `Daily Step Goal` text dialog (`default 5000`), `Sleep Duration Target` stepper dialog (`Hours 4..12`, `Mins 0..45` step `15`, default `7h 30m`), `Weight Goal` float dialog (`lbs` or `kg` * `0.45359237f`).
- **`ALERTS_NOTIFICATIONS`**:
  - `Glucose Alerts`: `Urgent Low Alert` switch + threshold (`50..80`, step `1`, default `65`), `High Glucose Alert` switch + threshold (`160..350`, step `5`, default `250`).
  - `Heart Rate Alerts`: `Abnormal HR Alerts` switch + `High HR` (`100..180`, step `5`, default `130`) + `Low HR` (`40..70`, step `5`, default `50`).
  - `Weigh-In Reminders`: switch + `Reminder After (Days)` (`1..14`, step `1`, default `3`) + `Reminder Time` dialog (`0..23`h, `0..55`m step `5`, default `8:30 AM`).
  - `Reminders & Quiet Hours`: `Daily Streak Reminders` switch + `Quiet Hours` dialog (`0..23`h, `0..59`m step `15`, default `10:00 PM – 7:00 AM`).
- **`CYCLE_TRACKING` *(V2, `07-cycle-tracking.md`)***:
  - `Cycle Tracking Visibility` master switch (`isCycleTrackingEnabled`: controls `CyclePhaseCard`, `CycleGlanceWidget`, HC menstruation permissions, phase-segmented baselines, and AI prompt context; allows manual opt-in even if `biologicalSex` is `MALE` or `PREFER_NOT_TO_SAY`).
  - When enabled: `Average Cycle Length` stepper (`21..45d`, default `28`), `Average Period Length` stepper (`2..10d`, default `5`), `Prediction Notifications` switch (`cyclePredictionNotifEnabled`, 2-day advance period/fertile reminders respecting Quiet Hours), and `"Sync Menstruation & BBT via Health Connect"` button.

## 4. Personal Profile & About Developer

- **`PersonalProfileScreen.kt`** (`PersonalProfileViewModel`, auto-saves to `UserProfileRepository` & `UserModeRepository`):
  1. `Biological Sex & Birth Date` *(V2 sex selector)*: `Male | Female | Prefer not to say` chips (updates `biologicalSex` in `user_mode_config`, `AppPrefs`, and `user_profile_prefs`, with quick link to cycle toggle) + `DatePickerDialog` setting `birthDateMs` and age.
  2. `Medical Conditions & Clinical Notes`: preset `FilterChip`s (`Diabetes`, `Bipolar Disorder`, `Hypertension`, `Anxiety/ADHD`), `Other Conditions (comma-separated)`, `Medications & Clinical Notes`.
  3. `Work Schedule & Shift Rhythm`: live `"Currently On Shift"` / `"Currently Off Work"` pill, `Mon..Sun` `FilterChip`s, `Shift Start Time` & `Shift End Time` `TimePickerDialog`s (supports overnight wrap).
  4. `Substances & Vices`: `Nicotine`, `Cannabis`, `Alcohol` each with `None / Occasional / Daily` chips + `"Used in last 24h"` `Switch`.
- **`AboutDeveloperScreen.kt`**: `"Version 1.0"` pill, story cards (`"Who is Chritter?"`, `"Why I Built This"`, `"Built With AI, Zero Syntax"`), 2 zoomable photo tiles (`zelda_photo`, `aquarium_photo`) opening `FullscreenPhotoViewerDialog` (`1f..5f` pinch/pan, double-tap `2.5f`).
