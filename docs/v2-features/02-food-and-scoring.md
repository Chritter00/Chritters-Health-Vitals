# V2 Feature Spec: Food Logging & Metabolic Meal Scoring

## 1. Purpose
Adds structured meal/photo logging, optional on-device Gemma 3 1B macro extraction, and deterministic 2-hour post-meal **Metabolic Scoring (`0..100`)** that adapts automatically to CGM mode (postprandial glucose delta/iAUC) or Non-CGM mode (autonomic HR, HRV RMSSD, and stress response).

---

## 2. Persistence Schema (`AppRoomDatabase` `version = 6`, `MIGRATION_5_6` in Milestone 1)

### Room Entity (`com.chritter.healthvitals.data.v2.food`)
```kotlin
@Entity(
    tableName = "food_entries",
    indices = [Index("logged_at_ms"), Index("score_status"), Index("meal_type")]
)
data class FoodEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "logged_at_ms") val loggedAtMs: Long,
    @ColumnInfo(name = "meal_type") val mealType: String, // "BREAKFAST" | "LUNCH" | "DINNER" | "SNACK"
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "raw_input_text") val rawInputText: String,
    @ColumnInfo(name = "items_json") val itemsJson: String, // JSON list of FoodItemMacro(name, serving, kcal, carbsG, proteinG, fatG)
    @ColumnInfo(name = "photo_rel_path") val photoRelPath: String? = null, // "food_photos/<uuid>.jpg"
    @ColumnInfo(name = "calories_kcal") val caloriesKcal: Float? = null,
    @ColumnInfo(name = "carbs_g") val carbsG: Float? = null,
    @ColumnInfo(name = "protein_g") val proteinG: Float? = null,
    @ColumnInfo(name = "fat_g") val fatG: Float? = null,
    @ColumnInfo(name = "fiber_g") val fiberG: Float? = null,
    @ColumnInfo(name = "macro_source") val macroSource: String, // "MANUAL" | "GEMMA_TEXT" | "HC_IMPORT"
    @ColumnInfo(name = "score_status") val scoreStatus: String = "PENDING", // "PENDING" | "SCORED" | "INSUFFICIENT_DATA"
    @ColumnInfo(name = "score_mode") val scoreMode: String? = null, // "CGM_POSTPRANDIAL" | "NON_CGM_AUTONOMIC"
    @ColumnInfo(name = "metabolic_score") val metabolicScore: Int? = null, // 0..100
    @ColumnInfo(name = "pre_glucose_mgdl") val preGlucoseMgdl: Float? = null,
    @ColumnInfo(name = "peak_glucose_mgdl") val peakGlucoseMgdl: Float? = null,
    @ColumnInfo(name = "glucose_delta_mgdl") val glucoseDeltaMgdl: Float? = null,
    @ColumnInfo(name = "glucose_iauc") val glucoseIauc: Float? = null,
    @ColumnInfo(name = "two_hr_return_delta_mgdl") val twoHrReturnDeltaMgdl: Float? = null,
    @ColumnInfo(name = "pre_hr_bpm") val preHrBpm: Float? = null,
    @ColumnInfo(name = "post_hr_delta_bpm") val postHrDeltaBpm: Float? = null,
    @ColumnInfo(name = "pre_rmssd_ms") val preRmssdMs: Float? = null,
    @ColumnInfo(name = "post_rmssd_delta_pct") val postRmssdDeltaPct: Float? = null,
    @ColumnInfo(name = "post_stress_delta") val postStressDelta: Float? = null,
    @ColumnInfo(name = "scored_at_ms") val scoredAtMs: Long? = null,
    @ColumnInfo(name = "health_log_sync_status") val healthLogSyncStatus: String = "NONE" // "NONE" | "QUEUED" | "SYNCED"
)
```

### Room DAO
```kotlin
@Dao
interface FoodLogDao {
    @Query("SELECT * FROM food_entries WHERE logged_at_ms BETWEEN :startMs AND :endMs ORDER BY logged_at_ms DESC")
    fun observeEntriesBetween(startMs: Long, endMs: Long): Flow<List<FoodEntryEntity>>

    @Query("SELECT * FROM food_entries ORDER BY logged_at_ms DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<FoodEntryEntity>>

    @Query("SELECT * FROM food_entries WHERE id = :id")
    fun observeById(id: Long): Flow<FoodEntryEntity?>

    @Query("SELECT * FROM food_entries WHERE score_status = 'PENDING' AND logged_at_ms <= :readyBeforeMs")
    suspend fun getPendingScoreable(readyBeforeMs: Long): List<FoodEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: FoodEntryEntity): Long

    @Update
    suspend fun update(entry: FoodEntryEntity)

    @Query("DELETE FROM food_entries WHERE id = :id")
    suspend fun deleteById(id: Long)
}
```

---

## 3. Local Photo Storage & Macro Extraction

### Photo Pipeline (`FoodPhotoStorage`)
- **Capture**: Launch `ActivityResultContracts.TakePicture(tempCacheUri)` (temp file inside `cacheDir` served via `${applicationId}.fileprovider`) or `PickVisualMedia`.
- **Storage**: Add `<files-path name="food_photos" path="food_photos/" />` to `app/src/main/res/xml/file_paths.xml`.
- **Compression**: Read EXIF orientation, scale proportionally with `max(width, height) <= 1080`, compress as JPEG quality `85` to `filesDir/food_photos/<uuid>.jpg`, and delete temp cache file. On entry delete, unlink `photo_rel_path`.

### Macro Extraction & Sync
- **Manual / Preset Entry**: Direct editable fields (`kcal`, `carbsG`, `proteinG`, `fatG`, `fiberG`).
- **Gemma 3 1B Text Parser** (runs via `LocalAiCoachManager` CPU pipeline, strict `<= 120` input tokens + `< 128` output tokens): User describes meal (or labels photo), prompt requests strict pipe-delimited output `MEAL|<title>|<kcal>|<carbsG>|<proteinG>|<fatG>|<fiberG>`. Parse defensively with regex and let user review/confirm before saving (`macroSource = "GEMMA_TEXT"`). Fallback cleanly to manual entry if model unavailable.
- **HealthLog & Health Connect**: On save with calories/macros present, optionally enqueue into `HealthLogSyncOutboxEntity` using existing V1 allowlisted `dataType = "NUTRITION"` (`unit = "kcal"`, `payloadJson` containing `carbsG`, `proteinG`, `fatG`, `fiberG`) and queue `HealthLogSyncWorker`.

---

## 4. Dual-Mode Metabolic / Meal Scoring (`MealScorer`)

### Scheduling & Windows
- Upon insert, schedule `OneTimeWorkRequest` (`MealScoringWorker`, input `entryId`) with `initialDelay = 130 minutes` (`logged_at_ms + 130m - now`). Also sweep `getPendingScoreable(now - 125m)` on app foreground/sync.
- **Baseline Window**: `[t_meal - 30 min, t_meal)`.
- **Postprandial Window**: `[t_meal, t_meal + 120 min]`.

### Mode A: CGM Postprandial Scoring (`scoreMode = "CGM_POSTPRANDIAL"`)
Requires `AppPrefs.isCgmEnabled == true`, `>= 1` point in baseline `[t_meal - 30m, t_meal]`, and `>= 4` points in `[t_meal, t_meal + 120m]` from `GdhGlucoseDao`:
1. `baselineMgdl = mean(prePoints.mgdl)` (or closest reading `<= t_meal` within 30m).
2. `peakMgdl = max(postPoints.mgdl)` and `glucoseDelta = max(0f, peakMgdl - baselineMgdl)`.
3. `pctAboveHigh = count(postPoints where mgdl > AppPrefs.glucoseHigh) / postPoints.size.toFloat() * 100f`.
4. `twoHrMean = mean(points in [t_meal + 105m, t_meal + 120m])` (fallback last point); `twoHrReturnDelta = max(0f, twoHrMean - baselineMgdl)`.
5. `glucoseIauc = trapezoidal integral over postPoints of max(0f, mgdl - baselineMgdl)` (`mg·min/dL`).
6. **Deterministic Formula (`0..100`)**:
   - `deltaPenalty = ((glucoseDelta / 90f) * 55f).coerceIn(0f, 55f)`
   - `highPenalty = (pctAboveHigh * 0.30f).coerceIn(0f, 25f)`
   - `returnPenalty = ((twoHrReturnDelta / 50f) * 20f).coerceIn(0f, 20f)`
   - `metabolicScore = (100f - deltaPenalty - highPenalty - returnPenalty).roundToInt().coerceIn(0, 100)`
   - Labels: `80..100` = `Steady`, `60..79` = `Moderate`, `0..59` = `Spike`.

### Mode B: Non-CGM Autonomic Meal Load (`scoreMode = "NON_CGM_AUTONOMIC"`)
Used when `!isCgmEnabled` (or CGM gap), requiring `>= 3` readings in pre window and `>= 6` readings in post window from `StressReadingDao` (excluding minutes where Health Connect steps delta > `40 steps/min` to filter out walks/workouts):
1. `preHr = mean(pre.hr)`, `postHr = mean(post.hr)`, `postHrDelta = max(0f, postHr - preHr)`.
2. `preRmssd = median(pre.rmssd)`, `postRmssd = median(post.rmssd)`, `rmssdDropPct = if (preRmssd > 0f) ((preRmssd - postRmssd) / preRmssd * 100f).coerceAtLeast(0f) else 0f`.
3. `preStress = mean(pre.stressScore)`, `postStress = mean(post.stressScore)`, `postStressDelta = max(0f, postStress - preStress)`.
4. **Deterministic Formula (`0..100`)**:
   - `hrPenalty = ((postHrDelta / 18f) * 40f).coerceIn(0f, 40f)`
   - `hrvPenalty = ((rmssdDropPct / 45f) * 35f).coerceIn(0f, 35f)`
   - `stressPenalty = ((postStressDelta / 25f) * 25f).coerceIn(0f, 25f)`
   - `metabolicScore = (100f - hrPenalty - hrvPenalty - stressPenalty).roundToInt().coerceIn(0, 100)`
   - Labels: `80..100` = `Low Strain`, `60..79` = `Moderate Load`, `0..59` = `High Autonomic Load`.
- If neither mode meets minimum samples after `150 min`, mark `score_status = "INSUFFICIENT_DATA"`.

### Cycle-Phase Context (`isCycleTrackingEnabled == true`)
- When `AppPrefs.isCycleTrackingEnabled == true` and `CyclePredictionEntity.phase == "LUTEAL"` (`07-cycle-tracking.md`), post-meal scoring insights (`FoodDetailScreen` & summary banner) note **mild luteal-phase insulin resistance** context (progesterone-related reduced insulin sensitivity can elevate postprandial glucose delta/iAUC in CGM mode or slightly raise autonomic digestive load in Non-CGM mode) without altering the deterministic `0..100` score formula.
- Hidden completely when `isCycleTrackingEnabled == false`.

---

## 5. ViewModel State & UI Routes

### `FoodLogViewModel` (`com.chritter.healthvitals.ui.v2.food`)
```kotlin
data class FoodLogUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val isCgmEnabled: Boolean = false,
    val entries: List<FoodEntryEntity> = emptyList(),
    val dailyCalories: Float = 0f,
    val dailyCarbsG: Float = 0f,
    val avgMetabolicScore: Int? = null,
    val draftPhotoRelPath: String? = null,
    val draftText: String = "",
    val isEstimatingMacros: Boolean = false,
    val draftMacros: MacroDraft = MacroDraft(),
    val activeCyclePhase: String? = null, // non-null only when isCycleTrackingEnabled == true
    val selectedDetail: FoodEntryEntity? = null
)
```
- **Routes**:
  - `AppRoute.FOOD_LOG`: Day switcher, macro totals bar, meal list cards with photo thumbnail, carb/kcal pills, and color-coded `metabolicScore` badge (`Palette.Glucose` `>=80`, `Palette.EnergyScore` `60..79`, `Palette.HeartRate` `<60`).
  - `AppRoute.FOOD_DETAIL/{entryId}`: Full photo + `2h` response curve (glucose curve in CGM mode; HR/HRV/stress pre-vs-post chart in Non-CGM mode), conditional luteal-phase insulin resistance insight pill (when `activeCyclePhase == "LUTEAL"`), + re-score action.
  - `QuickLogMealSheet`: Bottom sheet reachable from `Overview` quick action, `Activity` tab, and Glance widget deep link `EXTRA_QUICK_LOG_TYPE = "FOOD"`.
