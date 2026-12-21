package com.chritter.healthvitals.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.HealthDataRepository
import com.chritter.healthvitals.data.UserProfileRepository
import com.chritter.healthvitals.data.WatchVitalsState
import com.chritter.healthvitals.model.VitalsSnapshot
import com.chritter.healthvitals.ui.EnergyScoreUiState
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

sealed class AiReportUiState {
    data object Idle : AiReportUiState()
    data class MissingModel(val searchedPaths: List<String>) : AiReportUiState()
    data class LoadingModel(val modelName: String) : AiReportUiState()
    data class Generating(val partialText: String, val modelName: String) : AiReportUiState()
    data class Success(
        val report: ParsedAiReport,
        val modelName: String,
        val updatedAtMs: Long
    ) : AiReportUiState()
    data class Error(val message: String, val detailError: String? = null) : AiReportUiState()
}

class LocalAiCoachManager private constructor(context: Context) {

    private val appCtx = context.applicationContext
    private val prefs = AppPrefs(appCtx)
    private val gson = Gson()
    private val scope = CoroutineScope(Dispatchers.Default + Job())

    @Volatile
    private var cachedLlmInference: LlmInference? = null
    private var cachedModelPath: String? = null

    private var generationJob: Job? = null
    private val generationToken = AtomicLong(0L)

    private val _uiState = MutableStateFlow<AiReportUiState>(AiReportUiState.Idle)
    val uiState: StateFlow<AiReportUiState> = _uiState.asStateFlow()

    init {
        loadCachedReportIfAvailable()
    }

    companion object {
        private const val TAG = "LocalAiCoachManager"
        private const val MIN_VALID_MODEL_BYTES = 1_000_000L

        @Volatile
        private var INSTANCE: LocalAiCoachManager? = null

        fun getInstance(context: Context): LocalAiCoachManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalAiCoachManager(context).also { INSTANCE = it }
            }
        }
    }

    fun loadCachedReportIfAvailable() {
        if (generationJob?.isActive == true) return
        val summary = prefs.cachedAiReportSummary
        val updatedAt = prefs.cachedAiReportUpdatedAtMs
        val modelName = prefs.cachedAiReportModelName ?: "Local AI"

        if (!summary.isNullOrBlank() && updatedAt > 0L) {
            val goodList: List<ReportItem> = try {
                val json = prefs.cachedAiReportGoodJson
                if (!json.isNullOrBlank()) {
                    val type = object : TypeToken<List<ReportItem>>() {}.type
                    gson.fromJson<List<ReportItem>>(json, type).map { item ->
                        item.copy(subtitle = VitalsPromptBuilder.sanitizeItemDescription(item.subtitle))
                    }
                } else emptyList()
            } catch (_: Exception) {
                emptyList()
            }

            val improveList: List<ReportItem> = try {
                val json = prefs.cachedAiReportImproveJson
                if (!json.isNullOrBlank()) {
                    val type = object : TypeToken<List<ReportItem>>() {}.type
                    gson.fromJson<List<ReportItem>>(json, type).map { item ->
                        item.copy(subtitle = VitalsPromptBuilder.sanitizeItemDescription(item.subtitle))
                    }
                } else emptyList()
            } catch (_: Exception) {
                emptyList()
            }

            val baseReport = ParsedAiReport(
                summary = summary,
                doingWell = goodList,
                needsImprovement = improveList
            )

            val cachedReport = if (goodList.isEmpty() || improveList.isEmpty()) {
                VitalsPromptBuilder.parseAiReport(rawText = summary)
            } else {
                baseReport
            }

            _uiState.value = AiReportUiState.Success(
                report = cachedReport,
                modelName = modelName,
                updatedAtMs = updatedAt
            )
        } else {
            val searched = getSearchedDirectories().map { it.absolutePath }
            val modelFile = findModelFile()
            if (modelFile == null) {
                _uiState.value = AiReportUiState.MissingModel(searched)
            }
        }
    }

    fun getSearchedDirectories(): List<File> {
        val list = mutableListOf<File>()
        appCtx.filesDir?.resolve("models")?.let { list.add(it) }
        appCtx.getExternalFilesDir("models")?.let { list.add(it) }
        appCtx.filesDir?.let { list.add(it) }
        appCtx.getExternalFilesDir(null)?.let { list.add(it) }
        return list.distinctBy { it.absolutePath }
    }

    private fun hasSupportedModelExtension(fileName: String): Boolean {
        return fileName.endsWith(".task", ignoreCase = true) ||
                fileName.endsWith(".bin", ignoreCase = true) ||
                fileName.endsWith(".litertlm", ignoreCase = true)
    }

    fun findModelFile(): File? {
        val overrideName = prefs.aiModelFilename
        val dirs = getSearchedDirectories()

        if (overrideName.isNotBlank()) {
            for (dir in dirs) {
                val target = dir.resolve(overrideName)
                if (target.exists() && target.isFile) {
                    if (isValidModelFile(target)) return target
                    purgeIfBrokenInternalCopy(target)
                }
            }
            // Clear stale/invalid override so discovery can fall back to another valid model
            prefs.aiModelFilename = ""
        }

        for (dir in dirs) {
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles() ?: continue
                for (file in files) {
                    if (!file.isFile || !hasSupportedModelExtension(file.name)) continue

                    if (isValidModelFile(file)) {
                        return file
                    } else {
                        purgeIfBrokenInternalCopy(file)
                    }
                }
            }
        }

        return null
    }

    suspend fun importModelFromUri(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            // Remove any FUSE-corrupted external Android/data copies so they never shadow internal storage
            appCtx.getExternalFilesDir("models")?.listFiles()?.forEach { it.delete() }

            val internalDir = appCtx.filesDir.resolve("models").apply { mkdirs() }
            val fileName = queryDisplayName(uri)
                ?.takeIf { hasSupportedModelExtension(it) }
                ?: "gemma3-1b.task"

            val tempFile = internalDir.resolve("$fileName.tmp")
            val targetFile = internalDir.resolve(fileName)

            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            } ?: throw IllegalStateException("Unable to open selected model file.")

            if (!isValidModelFile(tempFile)) {
                val reason = describeInvalidModelFile(tempFile)
                tempFile.delete()
                throw IllegalStateException(reason)
            }

            if (targetFile.exists()) targetFile.delete()
            check(tempFile.renameTo(targetFile)) { "Failed to move model into internal storage." }

            prefs.aiModelFilename = targetFile.name
            resetLlmInference()
            loadCachedReportIfAvailable()
            targetFile
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return appCtx.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun findFirstInvalidModelFile(): File? {
        for (dir in getSearchedDirectories()) {
            if (!dir.exists() || !dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            val invalid = files.firstOrNull { file ->
                file.isFile && hasSupportedModelExtension(file.name) && !isValidModelFile(file)
            }
            if (invalid != null) return invalid
        }
        return null
    }

    private fun isInsideInternalFilesDir(file: File): Boolean {
        val internalRoot = appCtx.filesDir?.canonicalPath ?: return false
        return try {
            file.canonicalPath.startsWith(internalRoot)
        } catch (_: Exception) {
            false
        }
    }

    private fun purgeIfBrokenInternalCopy(file: File) {
        if (isInsideInternalFilesDir(file)) {
            Log.w(TAG, "Deleting corrupted/incomplete internal model copy: ${file.absolutePath} (${file.length()} bytes)")
            file.delete()
        }
    }

    private fun isValidModelFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || !file.canRead() || file.length() < MIN_VALID_MODEL_BYTES) {
            return false
        }
        return try {
            file.inputStream().use { input ->
                val header = ByteArray(16)
                val read = input.read(header)
                if (read < 8) return false

                // Reject HTML/JSON error pages (e.g., failed Hugging Face auth redirects)
                val prefix = String(header, 0, read, Charsets.US_ASCII)
                if (prefix.startsWith("<!DOCTYPE", ignoreCase = true) ||
                    prefix.startsWith("<html", ignoreCase = true) ||
                    prefix.trimStart().startsWith("{")
                ) {
                    return false
                }

                // Accept uncompressed ZIP-based .task (PK\x03\x04 with STORED entries),
                // LiteRT-LM (.litertlm / LITERTLM), or raw flatbuffer/binary bundles
                val isZip = isZipHeader(header)
                if (isZip) {
                    return hasOnlyStoredZipEntries(file)
                }

                val isLiteRtLm = prefix.startsWith("LITERTLM") ||
                        (header[4] == 0x50.toByte() && header[5] == 0x4B.toByte()) // 4-byte length/offset prefix + PK

                isLiteRtLm || file.extension.equals("bin", ignoreCase = true) || file.extension.equals("litertlm", ignoreCase = true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to inspect model header for ${file.absolutePath}", e)
            false
        }
    }

    private fun isZipHeader(header: ByteArray): Boolean {
        return header.size >= 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
    }

    private fun hasOnlyStoredZipEntries(file: File): Boolean {
        return try {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                var hasEntries = false
                while (entries.hasMoreElements()) {
                    hasEntries = true
                    if (entries.nextElement().method != ZipEntry.STORED) {
                        Log.w(TAG, "Rejecting compressed ZIP model '${file.name}': MediaPipe requires STORED (uncompressed) entries.")
                        return false
                    }
                }
                hasEntries
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect ZIP entries for ${file.absolutePath}", e)
            false
        }
    }

    private fun describeInvalidModelFile(file: File): String {
        val sizeBytes = file.length()
        if (sizeBytes == 0L) {
            return "Model file '${file.name}' is 0 bytes (empty). Re-copy the model file."
        }
        if (sizeBytes < MIN_VALID_MODEL_BYTES) {
            return "Model file '${file.name}' is only ${sizeBytes / 1024} KB (incomplete copy)."
        }

        val headerBytes = try {
            file.inputStream().use { input ->
                val buf = ByteArray(16)
                val count = input.read(buf)
                if (count > 0) buf.copyOf(count) else ByteArray(0)
            }
        } catch (e: Exception) {
            return "Cannot read '${file.name}' (${e.javaClass.simpleName}: ${e.message}). Push it to app internal files/models via ADB instead of USB MTP."
        }

        if (isZipHeader(headerBytes)) {
            return "'${file.name}' is a compressed or corrupted ZIP archive. MediaPipe LiteRT-LM requires an uncompressed (STORED) .task archive."
        }

        val headerStr = String(headerBytes, Charsets.US_ASCII)
        val hexPreview = headerBytes.take(8).joinToString(" ") { "%02X".format(it) }
        return if (
            headerStr.startsWith("<!DOCTYPE", ignoreCase = true) ||
            headerStr.startsWith("<html", ignoreCase = true) ||
            headerStr.trimStart().startsWith("{")
        ) {
            "'${file.name}' appears to be an HTML/JSON error page rather than a binary model file."
        } else {
            "'${file.name}' has unexpected header [$hexPreview] (${sizeBytes / (1024 * 1024)} MB). Expected a valid .task, .litertlm, or .bin model."
        }
    }

    private suspend fun getOrInitializeLlmInference(
        modelFile: File,
        token: Long
    ): LlmInference? {
        synchronized(this) {
            if (cachedLlmInference != null && cachedModelPath == modelFile.absolutePath) {
                return cachedLlmInference
            }
        }

        if (generationToken.get() != token) return null
        _uiState.value = AiReportUiState.LoadingModel(modelFile.name)

        return withContext(Dispatchers.Default) {
            synchronized(this@LocalAiCoachManager) {
                if (cachedLlmInference != null && cachedModelPath == modelFile.absolutePath) {
                    return@synchronized cachedLlmInference
                }

                resetLlmInference()

                val inference = try {
                    Log.d(TAG, "Initializing MediaPipe LlmInference with Backend.CPU from ${modelFile.absolutePath}")
                    val cpuOptions = buildLlmInferenceOptions(modelFile.absolutePath, LlmInference.Backend.CPU)
                    LlmInference.createFromOptions(appCtx, cpuOptions)
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to create LlmInference instance with Backend.CPU", e)
                    throw e
                }

                if (inference != null) {
                    cachedLlmInference = inference
                    cachedModelPath = modelFile.absolutePath
                }

                inference
            }
        }
    }

    private fun resetLlmInference() {
        synchronized(this) {
            try {
                cachedLlmInference?.close()
            } catch (e: Throwable) {
                Log.w(TAG, "Error closing cached LlmInference instance", e)
            } finally {
                cachedLlmInference = null
                cachedModelPath = null
            }
        }
    }

    private suspend fun executeInferenceWithRetry(
        modelFile: File,
        fullPrompt: String,
        modelName: String,
        token: Long
    ): String {
        suspend fun runAttempt(): String {
            if (generationToken.get() != token) throw CancellationException("Superseded by newer refresh")
            val llmInference = getOrInitializeLlmInference(modelFile, token)
                ?: throw IllegalStateException("Unable to initialize local AI model.")

            val deferredResult = CompletableDeferred<String>()
            val partialTextBuilder = StringBuilder()
            var lastUiUpdateMs = 0L

            val progressListener = ProgressListener<String> { partialResult, done ->
                if (generationToken.get() != token) {
                    deferredResult.cancel()
                    return@ProgressListener
                }
                if (partialResult != null) {
                    partialTextBuilder.append(partialResult)
                }
                val now = System.currentTimeMillis()
                if (done || now - lastUiUpdateMs >= 100L) {
                    lastUiUpdateMs = now
                    if (generationToken.get() == token) {
                        _uiState.value = AiReportUiState.Generating(
                            partialText = partialTextBuilder.toString(),
                            modelName = modelName
                        )
                    }
                }
                if (done) {
                    deferredResult.complete(partialTextBuilder.toString())
                }
            }

            withContext(Dispatchers.Default) {
                if (generationToken.get() != token || !isActive) {
                    throw CancellationException("Superseded by newer refresh")
                }
                Log.d("VitalsPromptAudit", "Full Assembled Prompt sent to Gemma 3 1B:\n$fullPrompt")
                llmInference.generateResponseAsync(fullPrompt, progressListener)
            }

            return deferredResult.await()
        }

        return try {
            runAttempt()
        } catch (firstError: Throwable) {
            if (firstError is CancellationException) throw firstError
            Log.w(
                TAG,
                "Inference attempt 1 failed (${firstError.javaClass.simpleName}: ${firstError.localizedMessage ?: "Unknown error"}). " +
                        "Stale session/engine detected. Nullifying engine, re-initializing, and retrying...",
                firstError
            )
            resetLlmInference()

            try {
                runAttempt()
            } catch (secondError: Throwable) {
                if (secondError is CancellationException) throw secondError
                Log.e(TAG, "Inference attempt 2 (retry) also failed", secondError)
                throw secondError
            }
        }
    }

    fun generateReport(
        snapshot: VitalsSnapshot?,
        watchState: WatchVitalsState?,
        energyScore: EnergyScoreUiState?
    ) {
        val myToken = generationToken.incrementAndGet()
        generationJob?.cancel()
        prefs.clearCachedAiReport()

        val initialModelName = prefs.aiModelFilename.ifBlank {
            cachedModelPath?.let { File(it).name } ?: "Local AI"
        }
        _uiState.value = AiReportUiState.Generating(partialText = "", modelName = initialModelName)

        generationJob = scope.launch(Dispatchers.Default) {
            val candidateModelFile = withContext(Dispatchers.IO) { findModelFile() }
            if (generationToken.get() != myToken || !isActive) return@launch

            if (candidateModelFile == null || !candidateModelFile.exists()) {
                val searchedPaths = withContext(Dispatchers.IO) {
                    getSearchedDirectories().map { it.absolutePath }
                }
                val invalidFile = withContext(Dispatchers.IO) { findFirstInvalidModelFile() }
                if (generationToken.get() != myToken || !isActive) return@launch

                if (invalidFile != null) {
                    val reason = describeInvalidModelFile(invalidFile)
                    Log.e(TAG, "Invalid model file detected at ${invalidFile.absolutePath}: $reason")
                    _uiState.value = AiReportUiState.Error(
                        message = reason,
                        detailError = "Invalid archive at ${invalidFile.absolutePath}"
                    )
                } else {
                    _uiState.value = AiReportUiState.MissingModel(searchedPaths)
                }
                return@launch
            }

            val modelName = candidateModelFile.name
            if (modelName != initialModelName && generationToken.get() == myToken) {
                _uiState.value = AiReportUiState.Generating(partialText = "", modelName = modelName)
            }

            val modelFile = withContext(Dispatchers.IO) {
                ensureInternalModel(candidateModelFile)
            }
            if (generationToken.get() != myToken || !isActive) return@launch

            try {
                val freshSnapshot = try {
                    withContext(Dispatchers.IO) {
                        HealthDataRepository(appCtx).fetchSnapshot(previous = snapshot)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to re-fetch snapshot during AI report generation, using provided snapshot", e)
                    snapshot
                }
                if (generationToken.get() != myToken || !isActive) return@launch

                val userProfile = try {
                    withContext(Dispatchers.IO) {
                        UserProfileRepository.getInstance(appCtx).getUserProfile()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load user profile during AI report generation", e)
                    null
                }
                if (generationToken.get() != myToken || !isActive) return@launch

                val userProfileContext = VitalsPromptBuilder.buildUserProfileContext(userProfile)
                val telemetryContext = VitalsPromptBuilder.buildVitalsContext(
                    snapshot = freshSnapshot,
                    watchState = watchState,
                    energyScore = energyScore,
                    prefs = prefs
                )
                val fullPrompt = VitalsPromptBuilder.buildFullPromptWithSafeguard(
                    contextText = telemetryContext,
                    profileContext = userProfileContext,
                    maxPromptTokens = 750
                )

                _uiState.value = AiReportUiState.Generating(partialText = "", modelName = modelName)

                val rawResult = executeInferenceWithRetry(
                    modelFile = modelFile,
                    fullPrompt = fullPrompt,
                    modelName = modelName,
                    token = myToken
                )
                if (generationToken.get() != myToken || !isActive) return@launch

                val parsedReport = VitalsPromptBuilder.parseAiReport(
                    rawText = rawResult,
                    snapshot = freshSnapshot,
                    watchState = watchState,
                    energyScore = energyScore,
                    prefs = prefs
                )
                val updatedAtMs = System.currentTimeMillis()

                if (generationToken.get() != myToken || !isActive) return@launch

                prefs.cachedAiReportSummary = parsedReport.summary
                prefs.cachedAiReportGoodJson = gson.toJson(parsedReport.doingWell)
                prefs.cachedAiReportImproveJson = gson.toJson(parsedReport.needsImprovement)
                prefs.cachedAiReportModelName = modelName
                prefs.cachedAiReportUpdatedAtMs = updatedAtMs

                _uiState.value = AiReportUiState.Success(
                    report = parsedReport,
                    modelName = modelName,
                    updatedAtMs = updatedAtMs
                )

            } catch (t: Throwable) {
                if (t is CancellationException) {
                    Log.d(TAG, "AI generation job was cancelled")
                    throw t
                }
                if (generationToken.get() != myToken) {
                    Log.d(TAG, "Ignoring error from superseded AI generation job")
                    return@launch
                }
                Log.e(TAG, "Error during local AI inference", t)
                resetLlmInference()

                val realError = t.javaClass.simpleName + ": " + (t.localizedMessage ?: "Unknown error")
                val traceStr = Log.getStackTraceString(t)
                val combinedStr = "${t.localizedMessage ?: t.message ?: t.toString()}\n$traceStr"

                val isOpenClDelegateError = combinedStr.contains("llm_litert_opencl_executor", ignoreCase = true) ||
                        combinedStr.contains("ModifyGraphWithDelegate", ignoreCase = true)
                val isCompressedZipError = combinedStr.contains("Expected uncompressed zip archive", ignoreCase = true)

                if (isCompressedZipError) {
                    purgeIfBrokenInternalCopy(modelFile)
                    if (prefs.aiModelFilename == modelFile.name) {
                        prefs.aiModelFilename = ""
                    }
                }

                val displayErrorMessage = when {
                    isOpenClDelegateError ->
                        "The selected AI model is incompatible with this device's GPU driver. Please select a compatible CPU or GPU model."
                    isCompressedZipError ->
                        "Model '${modelFile.name}' is a compressed ZIP archive. MediaPipe requires an uncompressed (STORED) .task model."
                    else ->
                        "Unable to generate AI report at this time. Please tap Refresh to try again."
                }

                _uiState.value = AiReportUiState.Error(
                    message = displayErrorMessage,
                    detailError = realError
                )
            }
        }
    }

    private fun ensureInternalModel(sourceFile: File): File {
        val internalDir = appCtx.filesDir.resolve("models")
        if (!internalDir.exists()) {
            internalDir.mkdirs()
        }
        val targetFile = internalDir.resolve(sourceFile.name)
        if (sourceFile.canonicalPath == targetFile.canonicalPath) {
            return sourceFile
        }

        if (!isValidModelFile(targetFile) || targetFile.length() != sourceFile.length()) {
            Log.d(TAG, "Copying model from ${sourceFile.absolutePath} to internal storage: ${targetFile.absolutePath}")
            try {
                if (targetFile.exists()) targetFile.delete()
                val tempFile = internalDir.resolve("${sourceFile.name}.tmp")
                sourceFile.copyTo(tempFile, overwrite = true)
                if (!tempFile.renameTo(targetFile)) {
                    sourceFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                Log.d(TAG, "Successfully copied model to internal storage: ${targetFile.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy model to internal storage, using original path", e)
                return sourceFile
            }
        }
        return targetFile
    }

    private fun buildLlmInferenceOptions(
        modelPath: String,
        backend: LlmInference.Backend = LlmInference.Backend.CPU
    ): LlmInference.LlmInferenceOptions {
        return LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelPath)
            .setMaxTokens(1280)
            .setMaxTopK(20)
            .setPreferredBackend(backend)
            .build()
    }
}