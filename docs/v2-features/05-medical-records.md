# V2 Feature Spec: Local Medical Records Vault

## 1. Purpose
Provides a strictly local vault for storing lab reports, imaging summaries, PDFs/images, and structured biomarker values with longitudinal trends and an explicit opt-in toggle to inject a compact summary into Gemma 3 1B AI Insights.

---

## 2. Persistence Schema (`AppRoomDatabase` `version = 6`, `MIGRATION_5_6` in Milestone 1)

### Room Entities (`com.chritter.healthvitals.data.v2.records`)
```kotlin
@Entity(
    tableName = "medical_records",
    indices = [Index("record_date_ms"), Index("record_type")]
)
data class MedicalRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "record_type") val recordType: String, // "LAB_PANEL" | "IMAGING" | "CLINICAL_NOTE" | "VACCINE" | "OTHER"
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "provider") val provider: String = "",
    @ColumnInfo(name = "record_date_ms") val recordDateMs: Long,
    @ColumnInfo(name = "attachment_rel_path") val attachmentRelPath: String? = null, // "medical_records/<uuid>.pdf|jpg|png"
    @ColumnInfo(name = "mime_type") val mimeType: String? = null, // "application/pdf" | "image/jpeg" | "image/png"
    @ColumnInfo(name = "file_size_bytes") val fileSizeBytes: Long? = null,
    @ColumnInfo(name = "notes") val notes: String = "",
    @ColumnInfo(name = "include_in_ai_context") val includeInAiContext: Boolean = false,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long
)

@Entity(
    tableName = "lab_biomarkers",
    foreignKeys = [ForeignKey(entity = MedicalRecordEntity::class, parentColumns = ["id"], childColumns = ["record_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("record_id"), Index("biomarker_key"), Index("collected_at_ms")]
)
data class LabBiomarkerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "record_id") val recordId: Long,
    @ColumnInfo(name = "biomarker_key") val biomarkerKey: String, // canonical uppercase e.g. "HBA1C", "LDL", "HDL", "VITAMIN_D", "TSH"
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "value") val value: Float,
    @ColumnInfo(name = "unit") val unit: String,
    @ColumnInfo(name = "ref_low") val refLow: Float? = null,
    @ColumnInfo(name = "ref_high") val refHigh: Float? = null,
    @ColumnInfo(name = "flag") val flag: String, // "LOW" | "NORMAL" | "HIGH" | "CRITICAL"
    @ColumnInfo(name = "collected_at_ms") val collectedAtMs: Long
)
```

### Room DAO (`MedicalRecordsDao`)
- `observeAllRecordsWithBiomarkers(): Flow<List<MedicalRecordWithBiomarkers>>`
- `observeRecordById(id: Long): Flow<MedicalRecordWithBiomarkers?>`
- `observeDistinctBiomarkerKeys(): Flow<List<String>>`
- `observeBiomarkerSeries(biomarkerKey: String): Flow<List<LabBiomarkerEntity>>`
- `suspend fun getAiEnabledBiomarkers(): List<LabBiomarkerEntity>` (joins `medical_records` where `include_in_ai_context = 1`)
- `suspend fun insertRecord(record: MedicalRecordEntity): Long`
- `suspend fun replaceBiomarkersForRecord(recordId: Long, items: List<LabBiomarkerEntity>)`
- `suspend fun setIncludeInAiContext(recordId: Long, enabled: Boolean)`
- `suspend fun deleteRecordById(id: Long)`

---

## 3. Local File Import, Viewing & Privacy Rules

### Attachment Storage (`MedicalFileVault`)
- **Import**: Launch `ActivityResultContracts.OpenDocument` filtered to `arrayOf("application/pdf", "image/*")`.
- **Sandbox Copy**: Never rely solely on persistable external SAF URIs that can vanish. Copy into `context.filesDir/medical_records/<uuid>.<ext>`.
  - **Size Guards**: Compress images `> 4 MB` down to max `2048px` JPEG (`88%` quality), stripping EXIF location metadata; reject PDFs `> 25 MB` with clear inline error.
- **FileProvider**: Add `<files-path name="medical_records" path="medical_records/" />` in `app/src/main/res/xml/file_paths.xml` for secure share/open (`${applicationId}.fileprovider`).
- **Inline Rendering**:
  - PDFs: Render crisp pages via `android.graphics.pdf.PdfRenderer` on `Dispatchers.IO` (`Bitmap.createBitmap(...)` sized to screen width) so no external viewer is required.
  - Images: Pinch-zoomable Compose `Image`.
- **Cloud Sync Isolation**: Medical records and biomarkers stay **strictly on-device**. Never enqueue them into `HealthLogSyncOutbox` or upload via `HealthLogApiService`.

---

## 4. Biomarker Normalization, Trends & AI Context Injection

### Canonical Key & Flag Logic
- Canonical biomarker catalog presets (custom biomarkers normalize to `uppercase().replace(Regex("[^A-Z0-9]+"), "_")`):
  - `HBA1C` (`%`), `FASTING_GLUCOSE` (`mg/dL`), `LDL` (`mg/dL`), `HDL` (`mg/dL`), `TRIGLYCERIDES` (`mg/dL`), `TSH` (`mIU/L`), `VITAMIN_D` (`ng/mL`), `ALT` (`U/L`), `AST` (`U/L`), `CREATININE` (`mg/dL`), `EGFR` (`mL/min/1.73m²`), `FERRITIN` (`ng/mL`), `HS_CRP` (`mg/L`), `TESTOSTERONE_TOTAL` (`ng/dL`).
- **Flag Thresholds**:
  - `"CRITICAL"`: `(refLow != null && value < refLow * 0.70f) || (refHigh != null && value > refHigh * 1.50f)`
  - `"LOW"`: `refLow != null && value < refLow`
  - `"HIGH"`: `refHigh != null && value > refHigh`
  - `"NORMAL"`: otherwise.

### Trend Calculation (`BiomarkerTrendCalculator`)
- Groups `LabBiomarkerEntity` by `biomarkerKey` ascending by `collectedAtMs`.
- Computes `latestValue`, `priorValue`, `deltaFromPrior = latest - prior`, `pctChange = if (prior != 0f) (delta / abs(prior)) * 100f else null`, and counts of abnormal results.

### Optional Gemma 3 1B Context Injection (`MedicalContextFormatter`)
- Controlled by two gates: per-record `includeInAiContext == true` AND user preference `"Include Opted-In Labs in AI Insights"`.
- Deduplicates to the latest value per `biomarkerKey`, prioritizes `CRITICAL`/`HIGH`/`LOW` markers first, caps at max `5` biomarkers (`<= 60` tokens total) inside `VitalsPromptBuilder`'s `750`-token prompt budget:
  - Example packet: `Labs(2026-10-14): LDL 142mg/dL[HIGH], VitD 24ng/mL[LOW], HbA1c 5.6%[NORMAL].`
- When `AppPrefs.isCgmEnabled == false`, suppress `FASTING_GLUCOSE`/`HBA1C` from prompt unless flagged `HIGH`/`CRITICAL`.

---

## 5. ViewModel State & UI Routes

```kotlin
data class MedicalRecordsUiState(
    val selectedTypeFilter: String? = null, // null = ALL
    val records: List<MedicalRecordWithBiomarkers> = emptyList(),
    val biomarkerKeys: List<String> = emptyList(),
    val selectedTrendKey: String? = null,
    val trendPoints: List<LabBiomarkerEntity> = emptyList(),
    val aiOptedInRecordCount: Int = 0,
    val errorMessage: String? = null
)
```
- **Routes**:
  - `AppRoute.RECORDS_VAULT`: Top filter chips (`All | Labs | Imaging | Notes | Vaccines`), abnormal count banner, record cards with attachment badge and per-card `"AI Context"` switch.
  - `AppRoute.RECORD_EDITOR/{recordId?}`: Metadata form, PDF/image picker, structured `"Add Biomarker Row"` inline list with canonical autocomplete and automatic flag calculation.
  - `AppRoute.RECORD_DETAIL/{recordId}`: `PdfRenderer` / image preview + biomarker table.
  - `AppRoute.BIOMARKER_TREND/{biomarkerKey}`: Multi-point line chart with shaded `[refLow, refHigh]` band and delta table.
