package com.chritter.healthvitals.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chritter.healthvitals.ai.AiReportUiState
import com.chritter.healthvitals.ai.LocalAiCoachManager
import com.chritter.healthvitals.ai.ParsedAiReport
import com.chritter.healthvitals.ai.ReportItem
import com.chritter.healthvitals.ai.VitalsPromptBuilder
import com.chritter.healthvitals.data.AppPrefs
import com.chritter.healthvitals.data.WatchVitalsState
import com.chritter.healthvitals.model.VitalsSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun AiInsightsScreen(
    displaySnapshot: VitalsSnapshot?,
    dashboardViewModel: DashboardViewModel,
    prefs: AppPrefs,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val aiManager = remember { LocalAiCoachManager.getInstance(context) }
    val uiState by aiManager.uiState.collectAsState()
    val watchState by dashboardViewModel.uiState.collectAsState()
    val energyScoreState by dashboardViewModel.energyScoreState.collectAsState()

    val scrollState = rememberScrollState()

    val watchVitalsState = remember(watchState) {
        WatchVitalsState(
            liveHr = watchState.liveHeartRate,
            isOnWrist = watchState.isWatchOnWrist,
            isCharging = watchState.isCharging,
            lastUpdated = watchState.watchLastUpdated,
            hrvRmssdMs = watchState.hrvRmssdMs,
            stressLevel = watchState.stressLevel,
            skinTempF = watchState.skinTempF,
            skinTempBaselineDeltaF = watchState.skinTempBaselineDeltaF
        )
    }

    val telemetryBullets = remember(displaySnapshot, watchVitalsState, energyScoreState) {
        VitalsPromptBuilder.buildVitalsTelemetryBullets(
            snapshot = displaySnapshot,
            watchState = watchVitalsState,
            energyScore = energyScoreState,
            prefs = prefs
        )
    }

    fun triggerRefresh() {
        aiManager.generateReport(
            snapshot = displaySnapshot,
            watchState = watchVitalsState,
            energyScore = energyScoreState
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF000000))
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Spacer(modifier = Modifier.height(4.dp))

        // Outer Report Container (#141414 with subtle 1.dp border)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color(0xFF141414),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, Color(0xFF242426))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Section Header Row inside outer container
                SectionHeaderRow(
                    uiState = uiState,
                    onRefreshClick = { triggerRefresh() }
                )

                when (val state = uiState) {
                    is AiReportUiState.MissingModel -> {
                        MissingModelCard(
                            searchedPaths = state.searchedPaths,
                            onRescanClick = {
                                aiManager.loadCachedReportIfAvailable()
                            },
                            onModelImported = {
                                triggerRefresh()
                            }
                        )
                    }

                    is AiReportUiState.LoadingModel -> {
                        GeneratingReportCard()
                    }

                    is AiReportUiState.Generating -> {
                        val partialReport = remember(
                            state.partialText,
                            displaySnapshot,
                            watchVitalsState,
                            energyScoreState,
                            prefs
                        ) {
                            VitalsPromptBuilder.parseAiReport(
                                rawText = state.partialText,
                                snapshot = displaySnapshot,
                                watchState = watchVitalsState,
                                energyScore = energyScoreState,
                                prefs = prefs,
                                allowFallback = false
                            )
                        }
                        val hasContent = partialReport.summary.isNotBlank() ||
                            partialReport.doingWell.isNotEmpty() ||
                            partialReport.needsImprovement.isNotEmpty()
                        if (!hasContent) {
                            GeneratingReportCard()
                        } else {
                            ReportContent(
                                report = partialReport,
                                telemetryBullets = telemetryBullets,
                                isGenerating = true
                            )
                        }
                    }

                    is AiReportUiState.Success -> {
                        ReportContent(
                            report = state.report,
                            telemetryBullets = telemetryBullets,
                            isGenerating = false
                        )
                    }

                    is AiReportUiState.Error -> {
                        ErrorCard(
                            message = state.message,
                            detailError = state.detailError,
                            onRetryClick = { triggerRefresh() },
                            onModelImported = { triggerRefresh() }
                        )
                    }

                    is AiReportUiState.Idle -> {
                        IdleCard(
                            onGenerateClick = { triggerRefresh() }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun SectionHeaderRow(
    uiState: AiReportUiState,
    onRefreshClick: () -> Unit
) {
    val (rawModelName, updatedAtMs) = when (uiState) {
        is AiReportUiState.Success -> Pair(uiState.modelName, uiState.updatedAtMs)
        is AiReportUiState.Generating -> Pair(uiState.modelName, 0L)
        is AiReportUiState.LoadingModel -> Pair(uiState.modelName, 0L)
        else -> Pair("Gemma 3 1B", 0L)
    }

    val cleanModelName = VitalsPromptBuilder.formatModelDisplayName(rawModelName)

    val updatedTimeStr = if (updatedAtMs > 0L) {
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        "LIVE DATA (updated ${sdf.format(Date(updatedAtMs))})"
    } else {
        "LIVE DATA"
    }

    val isRefreshing = uiState is AiReportUiState.Generating || uiState is AiReportUiState.LoadingModel

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            // Left side: Title stacked cleanly on 2 lines
            Text(
                text = "AI Health\nReport",
                color = Palette.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 28.sp,
                letterSpacing = (-0.5).sp
            )

            // Right side: Stack pill badge on top and Refresh button underneath
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Compact, single-line rounded pill badge
                Surface(
                    color = Palette.SurfacePill,
                    shape = Palette.PillShape,
                    border = BorderStroke(1.dp, Color(0xFF2C2C32))
                ) {
                    Text(
                        text = "7-Day Analysis • $cleanModelName",
                        color = Palette.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                // Refresh Button directly underneath pill badge
                Button(
                    onClick = onRefreshClick,
                    enabled = !isRefreshing,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.SurfacePill,
                        contentColor = Palette.TextPrimary,
                        disabledContainerColor = Palette.SurfacePill.copy(alpha = 0.5f),
                        disabledContentColor = Palette.TextSecondary.copy(alpha = 0.5f)
                    ),
                    shape = Palette.PillShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = Palette.TextSecondary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh",
                                modifier = Modifier.size(14.dp),
                                tint = Palette.TextPrimary
                            )
                        }
                        Text(
                            text = if (isRefreshing) "Refreshing..." else "Refresh",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Single row right below the header block
        Text(
            text = updatedTimeStr,
            color = Palette.TextTertiary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ReportContent(
    report: ParsedAiReport,
    telemetryBullets: List<Pair<String, String>>,
    isGenerating: Boolean
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Card 1 — Overall Summary (Narrative + Bulleted Metrics)
        OverallSummaryCard(
            summaryText = report.summary,
            telemetryBullets = telemetryBullets,
            isGenerating = isGenerating
        )

        // Card 2 — Doing Well
        if (report.doingWell.isNotEmpty() || !isGenerating) {
            DoingWellCard(items = report.doingWell)
        }

        // Card 3 — Needs Improvement
        if (report.needsImprovement.isNotEmpty() || !isGenerating) {
            NeedsImprovementCard(items = report.needsImprovement)
        }
    }
}

@Composable
private fun OverallSummaryCard(
    summaryText: String,
    telemetryBullets: List<Pair<String, String>>,
    isGenerating: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF202020),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF2C2C32))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Overall Summary",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (isGenerating) {
                    Spacer(modifier = Modifier.width(6.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = Color(0xFFAB47BC),
                        strokeWidth = 2.dp
                    )
                }
            }

            // AI Natural Language Summary in high-contrast white #F2F2F2
            Text(
                text = summaryText.ifBlank { "Generating personalized AI health summary..." },
                color = Color(0xFFF2F2F2),
                fontSize = 14.5.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Normal
            )

            // Subtle Horizontal Divider (1.dp, #2E2E2E)
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 2.dp),
                thickness = 1.dp,
                color = Color(0xFF2E2E2E)
            )

            // Clean bulleted list of live metrics with 6.dp vertical spacing
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                telemetryBullets.forEach { (label, value) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "• ",
                            color = Color(0xFFF2F2F2),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = Color(0xFFF2F2F2), fontWeight = FontWeight.Bold)) {
                                    append("$label: ")
                                }
                                withStyle(SpanStyle(color = Color(0xFFB8BCC2), fontWeight = FontWeight.Normal)) {
                                    append(value)
                                }
                            },
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DoingWellCard(items: List<ReportItem>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF202020),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF2C2C32))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            // 4.dp wide Green Accent Bar (#34C759)
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF34C759))
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Doing Well",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                if (items.isEmpty()) {
                    ReportItemRow(
                        icon = { CheckmarkCircleIcon(color = Color(0xFF34C759), modifier = Modifier.size(20.dp)) },
                        title = "Physiological Baseline",
                        subtitle = "Monitored channels within target baseline range"
                    )
                } else {
                    items.forEach { item ->
                        ReportItemRow(
                            icon = { CheckmarkCircleIcon(color = Color(0xFF34C759), modifier = Modifier.size(20.dp)) },
                            title = item.title,
                            subtitle = item.subtitle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NeedsImprovementCard(items: List<ReportItem>) {
    val hasWarnings = items.isNotEmpty()
    val cardBg = if (hasWarnings) Color(0xFF2B2112) else Color(0xFF202020)
    val borderStroke = if (hasWarnings) BorderStroke(1.dp, Color(0xFF5C431C)) else BorderStroke(1.dp, Color(0xFF2C2C32))

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = cardBg,
        shape = RoundedCornerShape(16.dp),
        border = borderStroke
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            // 4.dp wide Amber Accent Bar (#E09F3E)
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(Color(0xFFE09F3E))
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Needs Improvement",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                if (items.isEmpty()) {
                    ReportItemRow(
                        icon = { WarningTriangleIcon(color = Color(0xFFE09F3E), modifier = Modifier.size(20.dp)) },
                        title = "Sleep & Movement Target",
                        subtitle = "Maintain regular sleep schedule and daily step target"
                    )
                } else {
                    items.forEach { item ->
                        ReportItemRow(
                            icon = { WarningTriangleIcon(color = Color(0xFFE09F3E), modifier = Modifier.size(20.dp)) },
                            title = item.title,
                            subtitle = item.subtitle
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportItemRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String
) {
    val sanitizedSubtitle = remember(subtitle) {
        VitalsPromptBuilder.sanitizeItemDescription(subtitle)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(modifier = Modifier.padding(top = 2.dp)) {
            icon()
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            if (sanitizedSubtitle.isNotBlank()) {
                Text(
                    text = sanitizedSubtitle,
                    color = Color(0xFFB8BCC2),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun MissingModelCard(
    searchedPaths: List<String>,
    onRescanClick: () -> Unit,
    onModelImported: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importStatus by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isImporting = true
            importStatus = "Importing model..."
            scope.launch {
                LocalAiCoachManager.getInstance(context).importModelFromUri(uri)
                    .onSuccess {
                        isImporting = false
                        importStatus = null
                        onModelImported()
                    }
                    .onFailure { err ->
                        isImporting = false
                        importStatus = err.message ?: "Model import failed"
                    }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF202020),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF2C2C32))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SparkleIcon(color = Palette.TextSecondary, modifier = Modifier.size(22.dp))
                Text(
                    text = "No Offline AI Model Found",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "To enable 100% on-device AI health analysis, select a MediaPipe LLM model file (.task or .bin, e.g. Gemma 3 1B) or place it into either folder below:",
                color = Color(0xFFB8BCC2),
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF141416), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Searched Model Folder Locations:",
                    color = Palette.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                searchedPaths.forEach { path ->
                    Text(
                        text = "• $path",
                        color = Color(0xFF2196F3),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            importStatus?.let { status ->
                Text(
                    text = status,
                    color = if (isImporting) Color(0xFFB8BCC2) else Palette.ZoneRed,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onRescanClick,
                    enabled = !isImporting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2C2C32),
                        contentColor = Color.White
                    ),
                    shape = Palette.PillShape
                ) {
                    Text(text = "Re-scan Folders")
                }

                Button(
                    onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                    enabled = !isImporting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFAB47BC),
                        contentColor = Color.White
                    ),
                    shape = Palette.PillShape
                ) {
                    Text(
                        text = if (isImporting) "Importing..." else "Select .task Model",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneratingReportCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF202020),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF2C2C32))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                color = Color(0xFFAB47BC),
                strokeWidth = 2.5.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "AI is generating a report...",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Analyzing your 7-day vitals locally on device",
                    color = Color(0xFFB8BCC2),
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun IdleCard(onGenerateClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF202020),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF2C2C32))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SparkleIcon(color = Color(0xFFAB47BC), modifier = Modifier.size(36.dp))
            Text(
                text = "Ready for On-Device Health Analysis",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Generate a private, 100% offline 7-day health telemetry report using your on-device AI model.",
                color = Color(0xFFB8BCC2),
                fontSize = 13.5.sp,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onGenerateClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFAB47BC),
                    contentColor = Color.White
                ),
                shape = Palette.PillShape
            ) {
                Text(text = "Generate AI Report", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ErrorCard(
    message: String,
    detailError: String? = null,
    onRetryClick: () -> Unit,
    onModelImported: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importStatus by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isImporting = true
            importStatus = "Importing model..."
            scope.launch {
                LocalAiCoachManager.getInstance(context).importModelFromUri(uri)
                    .onSuccess {
                        isImporting = false
                        importStatus = null
                        onModelImported()
                    }
                    .onFailure { err ->
                        isImporting = false
                        importStatus = err.message ?: "Model import failed"
                    }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF291415),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFF5A2224))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "AI Generation Failed",
                color = Palette.ZoneRed,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = message,
                color = Palette.TextPrimary,
                fontSize = 13.5.sp
            )
            if (!detailError.isNullOrBlank()) {
                Text(
                    text = detailError,
                    color = Color(0xFFB8BCC2),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Normal
                )
            }
            importStatus?.let { status ->
                Text(
                    text = status,
                    color = if (isImporting) Color(0xFFB8BCC2) else Palette.ZoneRed,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                    enabled = !isImporting,
                    border = BorderStroke(1.dp, Color(0xFF5A2224)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = Palette.TextPrimary
                    ),
                    shape = Palette.PillShape
                ) {
                    Text(
                        text = if (isImporting) "Importing..." else "Select Different .task Model",
                        fontSize = 12.5.sp
                    )
                }
                Button(
                    onClick = onRetryClick,
                    enabled = !isImporting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF3B1B1E),
                        contentColor = Palette.ZoneRed
                    ),
                    shape = Palette.PillShape
                ) {
                    Text(text = "Try Again")
                }
            }
        }
    }
}