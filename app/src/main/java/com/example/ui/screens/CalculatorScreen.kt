package com.example.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.BacktestEngine
import com.example.core.BacktestHypothesisRecord
import com.example.core.BacktestPreset
import com.example.core.BacktestReport
import com.example.core.EngineConfig
import com.example.core.EngineSnapshot
import com.example.core.ForensicUiSummary
import com.example.core.ImportedOhlcDataset
import com.example.core.LotCalculationResult
import com.example.core.MonteCarloResult
import com.example.core.ResonanceMismatchResult
import com.example.core.SignalDirection
import com.example.ui.components.WalkForwardQuartileCard
import com.example.ui.screens.calculator.BacktestLabCard
import com.example.ui.screens.calculator.HypothesisRegistryCard
import com.example.ui.screens.calculator.LotCalculatorCard
import com.example.ui.screens.calculator.MonteCarloLabCard
import com.example.ui.screens.calculator.ResonanceMismatchCard
import com.example.core.CsvOhlcImporter
import com.example.ui.screens.control.readBoundedUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min

@Composable
fun CalculatorScreen(
    snapshot: EngineSnapshot,
    config: EngineConfig,
    monteCarloResult: MonteCarloResult?,
    isRunningMc: Boolean,
    backtestReport: BacktestReport?,
    selectedBacktestPreset: BacktestPreset = BacktestPreset.ALL_ENGINES_RECAP,
    useAtrTrailForBacktest: Boolean = true,
    isRunningBacktest: Boolean,
    hypothesisHistory: List<BacktestHypothesisRecord> = emptyList(),
    resonance: ResonanceMismatchResult,
    onComputeLot: (Double, Double, Double, Double, Double, Double, Double, Double, Double, Double, Double) -> LotCalculationResult,
    onRunMonteCarlo: (Double, Double, Double, Double, Int) -> Unit,
    onSelectBacktestPreset: (BacktestPreset) -> Unit = {},
    onToggleAtrTrailForBacktest: (Boolean) -> Unit = {},
    onRunBacktest: () -> Unit,
    onClearHypotheses: () -> Unit = {},
    forensicSummary: ForensicUiSummary? = null,
    importedDataset: ImportedOhlcDataset? = null,
    selectiveBeV1Enabled: Boolean = false,
    onToggleSelectiveBeV1: (Boolean) -> Unit = {},
    fullHistoryForBacktest: Boolean = false,
    onToggleFullHistoryBacktest: (Boolean) -> Unit = {},
    costMultiplierForBacktest: Double = 1.0,
    onSelectBacktestCostMultiplier: (Double) -> Unit = {},
    onImportOhlcCsv: (String, String) -> Result<ImportedOhlcDataset> = { _, _ -> Result.failure(IllegalStateException("Import unavailable")) },
    onClearImportedOhlc: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backtestExportMsg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var csvImportMsg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    val csvPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    } ?: "ohlc_import.csv"
                    val content = readBoundedUtf8(context, uri, CsvOhlcImporter.MAX_CSV_BYTES, "CSV").getOrThrow()
                    name to content
                }
            }
            outcome.onSuccess { (name, content) ->
                val parsed = onImportOhlcCsv(name, content)
                parsed.onSuccess { ds ->
                    csvImportMsg = "Berhasil impor ${ds.candlesM15.size} bar (${ds.timeframeLabel}). Tekan Jalankan Backtest." to true
                }.onFailure { err ->
                    csvImportMsg = "Gagal parse CSV: ${err.message}" to false
                }
            }.onFailure { err ->
                csvImportMsg = "Gagal membaca file: ${err.message}" to false
            }
        }
    }

    val hasLiveRef = snapshot.activeSignal != null || snapshot.quote != null
    val liveEntryDefault = snapshot.activeSignal?.entryPrice ?: snapshot.quote?.mid ?: 2900.0
    val isLiveSell = (snapshot.activeSignal?.direction ?: snapshot.confluence.direction) == SignalDirection.SELL
    val liveSlDist = maxOf(snapshot.indicators.atrM15 * 1.2, 4.0)
    val liveSlDefault = snapshot.activeSignal?.stopLoss ?: if (isLiveSell) liveEntryDefault + liveSlDist else liveEntryDefault - liveSlDist

    var hasUserEditedPrice by remember { mutableStateOf(false) }
    var equityText by remember(config.equityUsd) { mutableStateOf(String.format(Locale.US, "%.0f", config.equityUsd)) }
    var riskText by remember(config.baseRiskPct) { mutableStateOf(String.format(Locale.US, "%.2f", config.baseRiskPct)) }
    var entryText by remember { mutableStateOf(String.format(Locale.US, "%.2f", liveEntryDefault)) }
    var slText by remember { mutableStateOf(String.format(Locale.US, "%.2f", liveSlDefault)) }
    var openCorrText by remember(config.openCorrelatedRiskPct) { mutableStateOf(String.format(Locale.US, "%.2f", config.openCorrelatedRiskPct)) }
    var isMiniContract by remember(config.contractSizeOz) { mutableStateOf(config.contractSizeOz <= 20.0) }

    LaunchedEffect(hasLiveRef, liveEntryDefault, liveSlDefault) {
        if (hasLiveRef && !hasUserEditedPrice) {
            entryText = String.format(Locale.US, "%.2f", liveEntryDefault)
            slText = String.format(Locale.US, "%.2f", liveSlDefault)
        }
    }

    var mcWrText by remember(config.oosBenchmarkWrPct) { mutableStateOf(String.format(Locale.US, "%.0f", config.oosBenchmarkWrPct)) }
    var mcRrText by remember { mutableStateOf("1.65") }
    var mcCostText by remember { mutableStateOf("0.08") }

    val equity = equityText.toDoubleOrNull() ?: config.equityUsd
    val rawRisk = riskText.toDoubleOrNull() ?: config.baseRiskPct
    val cappedRisk = min(rawRisk, snapshot.stress.tier.riskCapPct)
    val entry = entryText.toDoubleOrNull() ?: liveEntryDefault
    val sl = slText.toDoubleOrNull() ?: liveSlDefault
    val openCorr = openCorrText.toDoubleOrNull() ?: 0.0
    val contractSize = if (isMiniContract) (config.contractSizeOz.takeIf { it in 1.0..20.0 } ?: 10.0) else 100.0
    val scaledCommission = config.commissionRtPerLot * (contractSize / config.contractSizeOz.coerceAtLeast(1.0))

    val currentSpreadUsd = (snapshot.quote?.spreadPrice ?: 0.0).coerceAtLeast(0.0) +
        config.brokerSpreadOffsetUsd.coerceAtLeast(0.0)
    val lotRes = onComputeLot(
        equity, cappedRisk, entry, sl,
        config.slippageBufferUsd, contractSize, scaledCommission,
        config.lotStep, config.minLot, openCorr, currentSpreadUsd
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTwoColumn = maxWidth >= 720.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("calculator_screen_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val lotCard: @Composable () -> Unit = {
                LotCalculatorCard(
                    snapshot = snapshot,
                    config = config,
                    equityText = equityText,
                    riskText = riskText,
                    entryText = entryText,
                    slText = slText,
                    openCorrText = openCorrText,
                    isMiniContract = isMiniContract,
                    hasUserEditedPrice = hasUserEditedPrice,
                    lotRes = lotRes,
                    onEquityChange = { equityText = it },
                    onRiskChange = { riskText = it },
                    onEntryChange = { hasUserEditedPrice = true; entryText = it },
                    onSlChange = { hasUserEditedPrice = true; slText = it },
                    onOpenCorrChange = { openCorrText = it },
                    onSelectMiniContract = { isMiniContract = it },
                    onResetToLivePrice = {
                        val p = snapshot.quote?.mid ?: return@LotCalculatorCard
                        val atr = maxOf(snapshot.indicators.atrM15 * 1.2, 4.0)
                        val isSell = (snapshot.activeSignal?.direction ?: snapshot.confluence.direction) == SignalDirection.SELL
                        hasUserEditedPrice = false
                        entryText = String.format(Locale.US, "%.2f", p)
                        slText = String.format(Locale.US, "%.2f", if (isSell) p + atr else p - atr)
                    }
                )
            }
            val mcCard: @Composable () -> Unit = {
                MonteCarloLabCard(
                    mcWrText = mcWrText,
                    mcRrText = mcRrText,
                    mcCostText = mcCostText,
                    cappedRisk = cappedRisk,
                    monteCarloResult = monteCarloResult,
                    isRunningMc = isRunningMc,
                    onWrChange = { mcWrText = it },
                    onRrChange = { mcRrText = it },
                    onCostChange = { mcCostText = it },
                    onRunMonteCarlo = onRunMonteCarlo,
                    isFracture = snapshot.stress.tier == com.example.core.StressTier.FRACTURE
                )
            }

            if (isTwoColumn) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.weight(1f)) { lotCard() }
                        Box(modifier = Modifier.weight(1f)) { ResonanceMismatchCard(resonance = resonance) }
                    }
                }
            } else {
                item { lotCard() }
                item { ResonanceMismatchCard(resonance = resonance) }
            }

            val wfSummary = backtestReport?.walkForwardQuartile
            if (isTwoColumn && wfSummary != null) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(modifier = Modifier.weight(1f)) { mcCard() }
                        Box(modifier = Modifier.weight(1f)) { WalkForwardQuartileCard(summary = wfSummary) }
                    }
                }
            } else {
                item { mcCard() }
            }

            item {
                BacktestLabCard(
                    backtestReport = backtestReport,
                    selectedBacktestPreset = selectedBacktestPreset,
                    useAtrTrailForBacktest = useAtrTrailForBacktest,
                    fullHistoryForBacktest = fullHistoryForBacktest,
                    costMultiplierForBacktest = costMultiplierForBacktest,
                    isRunningBacktest = isRunningBacktest,
                    backtestExportMsg = backtestExportMsg,
                    onSelectBacktestPreset = onSelectBacktestPreset,
                    onToggleAtrTrailForBacktest = onToggleAtrTrailForBacktest,
                    onToggleFullHistoryBacktest = onToggleFullHistoryBacktest,
                    onSelectBacktestCostMultiplier = onSelectBacktestCostMultiplier,
                    onRunBacktest = onRunBacktest,
                    onExportTradesCsv = {
                        val report = backtestReport ?: return@BacktestLabCard
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                val csv = BacktestEngine.toTradesCsv(report)
                                writeTempExportFile(context, "trades.csv", csv)
                            }
                            result.onSuccess { file ->
                                shareExportViaFileProvider(
                                    context = context,
                                    file = file,
                                    mimeType = "text/csv",
                                    subject = "GoldNote XAU — Backtest trades.csv",
                                    chooserTitle = "Bagikan trades.csv"
                                ).onSuccess {
                                    backtestExportMsg = "trades.csv (${report.trades.size} baris) siap dibagikan." to true
                                }.onFailure { err ->
                                    backtestExportMsg = "Gagal membagikan trades.csv: ${err.message}" to false
                                }
                            }.onFailure { err ->
                                backtestExportMsg = "Gagal membuat trades.csv: ${err.message}" to false
                            }
                        }
                    },
                    onExportMetricsJson = {
                        val report = backtestReport ?: return@BacktestLabCard
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                val json = BacktestEngine.toMetricsJson(report)
                                writeTempExportFile(context, "metrics.json", json)
                            }
                            result.onSuccess { file ->
                                shareExportViaFileProvider(
                                    context = context,
                                    file = file,
                                    mimeType = "application/json",
                                    subject = "GoldNote XAU — Backtest metrics.json",
                                    chooserTitle = "Bagikan metrics.json"
                                ).onSuccess {
                                    backtestExportMsg = "metrics.json siap dibagikan." to true
                                }.onFailure { err ->
                                    backtestExportMsg = "Gagal membagikan metrics.json: ${err.message}" to false
                                }
                            }.onFailure { err ->
                                backtestExportMsg = "Gagal membuat metrics.json: ${err.message}" to false
                            }
                        }
                    }
                )
            }

            if (!isTwoColumn && wfSummary != null) {
                item {
                    WalkForwardQuartileCard(summary = wfSummary)
                }
            }

            item {
                ForensicDiagnosticsCard(
                    forensicSummary = forensicSummary,
                    importedDataset = importedDataset,
                    selectiveBeV1Enabled = selectiveBeV1Enabled,
                    importStatusMsg = csvImportMsg,
                    onToggleSelectiveBeV1 = onToggleSelectiveBeV1,
                    onPickCsvClick = {
                        csvPickerLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
                    },
                    onClearCsvClick = {
                        onClearImportedOhlc()
                        csvImportMsg = "Dataset CSV impor dihapus; kembali ke data live/cache." to true
                    }
                )
            }

            if (hypothesisHistory.isNotEmpty()) {
                item {
                    HypothesisRegistryCard(
                        hypothesisHistory = hypothesisHistory,
                        onClearHypotheses = onClearHypotheses
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}