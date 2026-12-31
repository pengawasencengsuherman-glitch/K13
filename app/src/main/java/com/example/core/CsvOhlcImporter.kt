package com.example.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class ImportedOhlcDataset(
    val fileName: String,
    val candlesM15: List<Candle>,
    val candlesH1: List<Candle>,
    val timeframeLabel: String,
    val skippedRows: Int,
    val startTsMs: Long,
    val endTsMs: Long,
    val has2023To2025Coverage: Boolean
) {
    val summaryLabel: String
        get() = "$fileName · ${candlesM15.size} M15 / ${candlesH1.size} H1 ($timeframeLabel)" +
            if (has2023To2025Coverage) " · 2023–2025 ✓" else ""
}

data class FamilyCorrelationSummary(
    val familyPair: String,
    val pairCount: Int,
    val avgJaccard: Double,
    val maxJaccard: Double,
    val avgAbsPearsonDir: Double,
    val maxAbsPearsonDir: Double
)

data class ForensicUiSummary(
    val verdict: CandidateVerdict,
    val verificationTag: VerificationTag,
    val datasetLabel: String,
    val stress2xNetR: Double,
    val top3RemainingNetR: Double,
    val rawTotalNetR: Double,
    val beTotalNetR: Double,
    val beDeltaR: Double,
    val beDivergedTrades: Int,
    val avgCostR: Double,
    val roleAssessments: List<EngineRoleDecision>,
    val familyCorrelations: List<FamilyCorrelationSummary>,
    val topCorrelatedPairs: List<String>,
    val redundantPairCount: Int
)

/**
 * Pure deterministic CSV OHLCV parser (MT4/MT5/TradingView/Dukascopy-compatible)
 * with zero storage permission requirements (fed via Android SAF OpenDocument).
 */
object CsvOhlcImporter {
    const val MAX_CSV_BYTES = 5 * 1024 * 1024 // 5 MB hard cap
    const val MAX_CSV_ROWS = 50_000
    private const val H1_MS = 3_600_000L
    private const val M15_MS = 15L * 60_000L
    private val UTC_TZ = TimeZone.getTimeZone("UTC")

    private val DATE_FORMATS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy.MM.dd HH:mm:ss",
        "yyyy.MM.dd HH:mm",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm"
    )

    fun parse(fileName: String, rawCsv: String): Result<ImportedOhlcDataset> = runCatching {
        require(rawCsv.toByteArray(Charsets.UTF_8).size <= MAX_CSV_BYTES) {
            "Ukuran file CSV melebihi batas maksimum ${MAX_CSV_BYTES / (1024 * 1024)} MB."
        }
        val lines = rawCsv.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_CSV_ROWS + 1)
            .toList()
        require(lines.size <= MAX_CSV_ROWS) {
            "Jumlah baris CSV melebihi batas maksimum $MAX_CSV_ROWS baris."
        }
        require(lines.size >= 2) { "File CSV terlalu pendek (minimal header + data)." }

        val firstLine = lines.first()
        val delimiter = when {
            firstLine.count { it == ';' } >= 4 -> ';'
            firstLine.count { it == '\t' } >= 4 -> '\t'
            else -> ','
        }

        val hasHeader = firstLine.any { it.isLetter() } && !firstLine.matches(Regex("^\\d{4}[-./].*"))
        val headerCols = if (hasHeader) {
            firstLine.split(delimiter).map { it.trim().lowercase(Locale.US).replace("\"", "") }
        } else emptyList()

        val timeIdx = findIndex(headerCols, listOf("timestamp", "time", "datetime", "date", "ts")) ?: 0
        val dateTimeExtraIdx = if (hasHeader && headerCols.contains("date") && headerCols.contains("time")) {
            headerCols.indexOf("time")
        } else -1
        val openIdx = findIndex(headerCols, listOf("open", "o")) ?: (if (dateTimeExtraIdx >= 0) 2 else 1)
        val highIdx = findIndex(headerCols, listOf("high", "h")) ?: (if (dateTimeExtraIdx >= 0) 3 else 2)
        val lowIdx = findIndex(headerCols, listOf("low", "l")) ?: (if (dateTimeExtraIdx >= 0) 4 else 3)
        val closeIdx = findIndex(headerCols, listOf("close", "c")) ?: (if (dateTimeExtraIdx >= 0) 5 else 4)
        val volIdx = findIndex(headerCols, listOf("volume", "tickvol", "tick_volume", "vol", "v"))
            ?: (if (dateTimeExtraIdx >= 0) 6 else 5)

        val parsers = DATE_FORMATS.map { fmt ->
            SimpleDateFormat(fmt, Locale.US).apply {
                timeZone = UTC_TZ
                isLenient = false
            }
        }

        val startLine = if (hasHeader) 1 else 0
        val parsed = LinkedHashMap<Long, Candle>(lines.size)
        var skipped = 0

        for (i in startLine until lines.size) {
            val cols = lines[i].split(delimiter).map { it.trim().replace("\"", "") }
            val maxNeeded = maxOf(timeIdx, openIdx, highIdx, lowIdx, closeIdx)
            if (cols.size <= maxNeeded) {
                skipped++
                continue
            }
            val rawTs = if (dateTimeExtraIdx >= 0 && dateTimeExtraIdx < cols.size && dateTimeExtraIdx != timeIdx) {
                "${cols[timeIdx]} ${cols[dateTimeExtraIdx]}"
            } else {
                cols[timeIdx]
            }
            val tsMs = parseTimestampMs(rawTs, parsers)
            val o = cols.getOrNull(openIdx)?.toDoubleOrNull()
            val h = cols.getOrNull(highIdx)?.toDoubleOrNull()
            val l = cols.getOrNull(lowIdx)?.toDoubleOrNull()
            val c = cols.getOrNull(closeIdx)?.toDoubleOrNull()
            val v = cols.getOrNull(volIdx)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

            val valid = tsMs != null && tsMs > 0L &&
                o != null && h != null && l != null && c != null &&
                o.isFinite() && h.isFinite() && l.isFinite() && c.isFinite() &&
                o > 0.0 && h > 0.0 && l > 0.0 && c > 0.0 &&
                h >= l
            if (!valid) {
                skipped++
                continue
            }
            parsed[tsMs] = Candle(
                timestampMs = tsMs,
                open = o,
                high = maxOf(h, o, c),
                low = minOf(l, o, c),
                close = c,
                volume = v
            )
        }

        val sorted = parsed.values.sortedBy { it.timestampMs }
        require(sorted.size >= 65) {
            "Data valid terlalu sedikit (${sorted.size} bar; minimal 65 bar, dilewati $skipped baris)."
        }

        val diffs = sorted.zipWithNext { a, b -> b.timestampMs - a.timestampMs }
            .filter { it > 0L }
            .sorted()
        val medianMs = if (diffs.isNotEmpty()) diffs[diffs.size / 2] else M15_MS
        val isH1OrHigher = medianMs >= 45L * 60_000L

        val m15Candles = sorted
        val h1Candles = if (isH1OrHigher) {
            sorted
        } else {
            sorted.groupBy { it.timestampMs / H1_MS }
                .toSortedMap()
                .values
                .filter { it.isNotEmpty() }
                .map { chunk ->
                    Candle(
                        timestampMs = (chunk.first().timestampMs / H1_MS) * H1_MS,
                        open = chunk.first().open,
                        high = chunk.maxOf { it.high },
                        low = chunk.minOf { it.low },
                        close = chunk.last().close,
                        volume = chunk.sumOf { it.volume }
                    )
                }
        }

        val startTs = sorted.first().timestampMs
        val endTs = sorted.last().timestampMs
        val calStart = Calendar.getInstance(UTC_TZ).apply { set(2023, Calendar.JANUARY, 15, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
        val calEnd = Calendar.getInstance(UTC_TZ).apply { set(2025, Calendar.DECEMBER, 15, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
        val hasMultiRegime = startTs <= calStart.timeInMillis && endTs >= calEnd.timeInMillis

        ImportedOhlcDataset(
            fileName = fileName.ifBlank { "ohlc_import.csv" },
            candlesM15 = m15Candles,
            candlesH1 = h1Candles,
            timeframeLabel = if (isH1OrHigher) "H1" else "M15+H1",
            skippedRows = skipped,
            startTsMs = startTs,
            endTsMs = endTs,
            has2023To2025Coverage = hasMultiRegime
        )
    }

    fun buildForensicSummary(
        report: BacktestReport,
        datasetLabel: String,
        has2023To2025Data: Boolean
    ): ForensicUiSummary {
        val engineNames = report.rows.map { it.engineName }.distinct()
        val tradesByEngine = report.trades.groupBy { it.engineName }
        val bucketMs = H1_MS
        val buckets = report.trades.map { it.openTsMs / bucketMs }.distinct().sorted()
        val bucketIdx = buckets.withIndex().associate { (i, b) -> b to i }

        val dirIntMap = HashMap<String, IntArray>(engineNames.size)
        val dirDblMap = HashMap<String, DoubleArray>(engineNames.size)
        engineNames.forEach { name ->
            val di = IntArray(buckets.size)
            val dd = DoubleArray(buckets.size)
            tradesByEngine[name].orEmpty().forEach { t ->
                val bi = bucketIdx[t.openTsMs / bucketMs]
                if (bi != null) {
                    val s = if (t.direction == "BUY") 1 else -1
                    di[bi] = s
                    dd[bi] = s.toDouble()
                }
            }
            dirIntMap[name] = di
            dirDblMap[name] = dd
        }

        fun familyOf(name: String): String = when {
            name in AcademicQuantEngines.ALL_NAMES -> "V3"
            name in OrthogonalQuantEngines.ALL_NAMES -> "V2"
            else -> "V1"
        }

        data class PairInfo(val famPair: String, val a: String, val b: String, val jac: Double, val rDir: Double)
        val pairList = ArrayList<PairInfo>()
        for (i in engineNames.indices) {
            for (j in i + 1 until engineNames.size) {
                val a = engineNames[i]
                val b = engineNames[j]
                val fp = listOf(familyOf(a), familyOf(b)).sorted().joinToString("-")
                val jac = QuantDiagnostics.directionalOverlap(dirIntMap[a] ?: IntArray(0), dirIntMap[b] ?: IntArray(0))
                val rDir = QuantDiagnostics.pearsonCorrelation(dirDblMap[a] ?: DoubleArray(0), dirDblMap[b] ?: DoubleArray(0))
                pairList.add(PairInfo(fp, a, b, jac, rDir))
            }
        }

        val famSummaries = listOf("V1-V1", "V1-V2", "V1-V3", "V2-V2", "V2-V3", "V3-V3").mapNotNull { key ->
            val sub = pairList.filter { it.famPair == key }
            if (sub.isEmpty()) null else FamilyCorrelationSummary(
                familyPair = key,
                pairCount = sub.size,
                avgJaccard = sub.map { it.jac }.average(),
                maxJaccard = sub.maxOf { it.jac },
                avgAbsPearsonDir = sub.map { abs(it.rDir) }.average(),
                maxAbsPearsonDir = sub.maxOf { abs(it.rDir) }
            )
        }
        val redundantCount = pairList.count { it.jac >= 0.35 || abs(it.rDir) >= 0.40 }
        val topPairs = pairList.sortedByDescending { it.jac }.take(5).map {
            String.format(Locale.US, "%s ↔ %s (%s): Jac %.2f · r %+.2f", it.a, it.b, it.famPair, it.jac, it.rDir)
        }

        val accepted = ArrayList<String>()
        val roles = report.rows.sortedByDescending { it.totalNetR }.map { row ->
            val tr = tradesByEngine[row.engineName].orEmpty()
            val avgCost = if (tr.isNotEmpty()) tr.map { it.costR }.average() else 0.0
            val maxOv = accepted.maxOfOrNull { other ->
                QuantDiagnostics.directionalOverlap(dirIntMap[row.engineName] ?: IntArray(0), dirIntMap[other] ?: IntArray(0))
            } ?: 0.0
            val assessment = QuantDiagnostics.classifyEngineRole(
                engineName = row.engineName,
                totalTrades = row.totalTrades,
                profitFactor = row.profitFactor,
                totalNetR = row.totalNetR,
                avgCostR = avgCost,
                maxOverlapWithBetter = maxOv
            )
            if (assessment.role == EngineRole.ACTIVE) accepted.add(row.engineName)
            assessment
        }

        val scopeTrades = report.trades.filter { it.segment == "OOS" }.ifEmpty { report.trades }
        val stress2x = QuantDiagnostics.evaluateCostStress(scopeTrades, 2.0)
        val top3 = QuantDiagnostics.evaluateTopNRemoval(scopeTrades, 3)
        val rawSum = report.rows.sumOf { it.totalNetR }
        val beSum = report.rows.sumOf { it.beProtectedNetR }
        val divCount = report.trades.count { abs(it.beProtectedNetR - it.rawNetR) > 1e-6 }
        val avgCostAll = if (scopeTrades.isNotEmpty()) scopeTrades.map { it.costR }.average() else 0.0

        val verdict = when {
            !has2023To2025Data || scopeTrades.size < 20 -> CandidateVerdict.HOLD_DATA
            stress2x.netR > 0.0 && top3.remainingNetR > 0.0 && report.oosGatePassed -> CandidateVerdict.PROMOTE_SHADOW
            else -> CandidateVerdict.KEEP_BASELINE
        }
        val tag = if (has2023To2025Data && scopeTrades.size >= 20) {
            VerificationTag.VERIFIED_ON_DATA
        } else {
            VerificationTag.HYPOTHESIS_UNVERIFIED
        }

        return ForensicUiSummary(
            verdict = verdict,
            verificationTag = tag,
            datasetLabel = datasetLabel,
            stress2xNetR = stress2x.netR,
            top3RemainingNetR = top3.remainingNetR,
            rawTotalNetR = rawSum,
            beTotalNetR = beSum,
            beDeltaR = beSum - rawSum,
            beDivergedTrades = divCount,
            avgCostR = avgCostAll,
            roleAssessments = roles,
            familyCorrelations = famSummaries,
            topCorrelatedPairs = topPairs,
            redundantPairCount = redundantCount
        )
    }

    private fun findIndex(headers: List<String>, candidates: List<String>): Int? {
        if (headers.isEmpty()) return null
        for (c in candidates) {
            val idx = headers.indexOfFirst { it == c || it.startsWith(c) }
            if (idx >= 0) return idx
        }
        return null
    }

    private fun parseTimestampMs(raw: String, parsers: List<SimpleDateFormat>): Long? {
        val cleaned = raw.trim()
        val num = cleaned.toLongOrNull()
        if (num != null) {
            return if (num in 1_000_000_000L..9_999_999_999L) num * 1000L else num
        }
        for (p in parsers) {
            try {
                val parsed = p.parse(cleaned)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // try next format
            }
        }
        return null
    }
}
