package com.example.core

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Properties
import java.util.Locale
import kotlin.math.abs

class RealBacktestAuditTest {

    private companion object {
        const val BASELINE_M15_SHA256 = "4ad36011222eb06cd420be89552cd08471237e367349a47b17b19efb5dfa7723"
        const val BASELINE_H1_SHA256 = "3c556464aee94022b40b4328fc0456341a7156b7d8fffea23418c7d47bd7db6f"
    }

    private data class Metrics(
        val count: Int,
        val wins: Int,
        val winRate: Double,
        val profitFactor: Double,
        val netR: Double,
        val expectancy: Double,
        val maxDrawdown: Double
    )

    @Test
    fun auditRealYahooDataWithProductionEngines() {
        val dir = System.getenv("REAL_BACKTEST_DIR")
        assumeTrue("REAL_BACKTEST_DIR is required for this audit.", !dir.isNullOrBlank())
        val root = File(requireNotNull(dir))
        val m15 = readCandles(File(root, "GC=F_M15.csv"))
        val h1 = readCandles(File(root, "GC=F_H1.csv"))
        val metadata = Properties().apply {
            File(root, "data-metadata.properties").inputStream().use(::load)
        }
        check(m15.size == metadata.int("M15.bars") && m15.size >= 500)
        check(h1.size == metadata.int("H1.bars") && h1.size >= 550)

        val spread = metadata.double("spread_usd")
        val slippage = metadata.double("slippage_usd")
        val commission = metadata.double("commission_usd")
        val swap = metadata.double("swap_usd")
        val baselineDataMatches = sha256(File(root, "GC=F_M15.csv")) == BASELINE_M15_SHA256 &&
            sha256(File(root, "GC=F_H1.csv")) == BASELINE_H1_SHA256
        fun runM15(rolloverFilter: Boolean) = BacktestEngine.runRollingWalkForward(
            candlesM15 = m15,
            candlesH1 = emptyList(),
            foldCount = 4,
            trainFraction = 0.50,
            spreadUsd = spread,
            slippageUsd = slippage,
            commissionPerOzUsd = commission,
            enforceRolloverVeto = rolloverFilter,
            dailySwapUsdPerOz = swap,
            fullHistory = true
        )

        val m15Filtered = runM15(true)
        val m15Unfiltered = runM15(false)
        val (coreTrades, coreWf) = H1CoreEngine.backtestCoreQuad(
            candlesH1 = h1,
            spreadUsd = spread,
            slippageUsd = slippage,
            commissionPerOzUsd = commission,
            dailySwapUsdPerOz = swap
        )
        val chopConfig = H1CoreGateConfig(minAdxForTrend = 25.0, minEr20ForTrend = 0.25)
        val (chopFilteredTrades, _) = H1CoreEngine.backtestCoreQuad(
            candlesH1 = h1,
            spreadUsd = spread,
            slippageUsd = slippage,
            commissionPerOzUsd = commission,
            dailySwapUsdPerOz = swap,
            gateConfig = chopConfig
        )
        val meta = MetaEdgeBacktestEngine.run(
            candlesH1 = h1,
            spreadUsd = spread,
            slippageUsd = slippage,
            commissionPerOzUsd = commission,
            dailySwapUsdPerOz = swap,
            datasetLabel = "Yahoo GC=F H1 ${h1.size} closed bars"
        )

        val report = buildString {
            appendLine("# GC=F real-data backtest audit")
            appendLine()
            appendLine("Fetched: ${metadata.getProperty("fetched_at_utc")}")
            appendLine()
            appendLine("| Data | Range | Bars | First open UTC | Last close UTC | Timestamp gaps | Unobserved intervals* | Largest gap |")
            appendLine("|---|---:|---:|---|---|---:|---:|---:|")
            appendLine(metadataRow("M15", metadata))
            appendLine(metadataRow("H1", metadata))
            appendLine()
            appendLine("* Unobserved intervals include ordinary exchange closures/weekends; Yahoo alone cannot distinguish these from missing provider bars.")
            appendLine()
            appendLine("## Costs and scope")
            appendLine()
            appendLine("- Full round-trip spread **$${money(spread)}/oz**, slippage **$${money(slippage)}/oz**, round-trip commission **$${money(commission)}/oz**, swap **$${money(swap)}/oz/day**.")
            appendLine("- Yahoo does not provide historical bid/ask spreads in this feed. These explicit fixed assumptions are not measured historical execution costs. GC=F is futures; spot swap is excluded.")
            appendLine("- No synthetic bars or strategy-weight/formula changes. BacktestEngine receives M15 only; both H1 engines use the distinct one-year H1 series. Engine trades may overlap; pooled Core-4 is not a single-position portfolio.")
            appendLine()
            appendLine("## Existing engine results")
            appendLine()
            appendLine("| Engine / scope | Trades | Win rate | PF | Net R | Expectancy R/trade | Max DD R |")
            appendLine("|---|---:|---:|---:|---:|---:|---:|")
            appendLine(wfRow("BacktestEngine M15 rolling WF, rollover ON", m15Filtered))
            appendLine(wfRow("BacktestEngine M15 rolling WF, rollover OFF", m15Unfiltered))
            appendLine(coreRow("H1CoreEngine Core-4 pooled, default filters", coreTrades))
            appendLine(coreRow("H1CoreEngine Core-4 pooled, ADX/ER chop filter ON", chopFilteredTrades))
            appendLine(metaRow(meta.stats1x, "MetaEdgeBacktest H1, 1x costs"))
            appendLine(metaRow(meta.stats2x, "MetaEdgeBacktest H1, 2x costs"))
            appendLine()
            appendLine("BacktestEngine is a four-fold rolling OOS evaluation; only the rollover veto differs between its rows. Core-4 comparison changes only its existing optional ADX/ER chop gate (ADX 25, ER20 0.25).")
            appendLine()
            appendLine("## Execution-correction comparison")
            appendLine()
            appendLine("BEFORE is the merged PR #3 artifact from Actions run `53095333362`; AFTER is this run on the freshly downloaded Yahoo sample below. The M15/H1 CSVs ${if (baselineDataMatches) "match the baseline exactly by SHA-256, so observed differences isolate code changes." else "do not both match the baseline SHA-256; Yahoo revisions may contribute to observed differences."}")
            appendLine()
            appendLine("| Engine / scope | Version | Trades | PF | Net R | Max DD R |")
            appendLine("|---|---|---:|---:|---:|---:|")
            appendLine("| BacktestEngine M15 rolling OOS | BEFORE | 53 | 0.57 | -12.441 | 13.53 |")
            appendLine("| BacktestEngine M15 rolling OOS | AFTER (unchanged engine) | ${m15Filtered.totalOosTrades} | ${num(m15Filtered.oosProfitFactor)} | ${signed(m15Filtered.oosNetR)} | ${num(m15Filtered.oosMaxDrawdownR)} |")
            appendLine("| Core-4 H1 pooled | BEFORE | 193 | 1.08 | +7.279 | 17.05 |")
            appendLine("| Core-4 H1 pooled | AFTER (entry spread included) | ${coreTrades.size} | ${num(metrics(coreTrades).profitFactor)} | ${signed(metrics(coreTrades).netR)} | ${num(metrics(coreTrades).maxDrawdown)} |")
            appendLine("| MetaEdge H1, 1x costs | BEFORE | 56 | 1.41 | +12.885 | 6.14 |")
            appendLine("| MetaEdge H1, 1x costs | AFTER (gap-through-stop) | ${meta.stats1x.trades} | ${num(meta.stats1x.profitFactor)} | ${signed(meta.stats1x.netR)} | ${num(meta.stats1x.maxDrawdownR)} |")
            appendLine("| MetaEdge H1, 2x costs | BEFORE | 56 | 1.36 | +11.636 | 6.28 |")
            appendLine("| MetaEdge H1, 2x costs | AFTER (gap-through-stop) | ${meta.stats2x.trades} | ${num(meta.stats2x.profitFactor)} | ${signed(meta.stats2x.netR)} | ${num(meta.stats2x.maxDrawdownR)} |")
            appendLine()
            appendLine("MetaEdge AFTER gap-through-stop fills: ${meta.stats1x.gapThroughStops} at 1x costs and ${meta.stats2x.gapThroughStops} at 2x costs. The baseline run used the stop price even when the bar opened beyond it.")
            appendLine()
            appendLine("## Core-4 by engine")
            appendLine()
            appendLine("| Engine | Trades | Win rate | PF | Net R | Expectancy R/trade | Max DD R |")
            appendLine("|---|---:|---:|---:|---:|---:|---:|")
            H1CoreEngine.CORE_QUAD_NAMES.forEach { name ->
                appendLine(coreRow(name, coreTrades.filter { it.engineName == name }))
            }
            appendLine()
            appendLine("## Core-4 by regime and direction")
            appendLine()
            appendLine("| Signal-close regime | Direction | Trades | Win rate | PF | Net R | Expectancy R/trade | Max DD R |")
            appendLine("|---|---|---:|---:|---:|---:|---:|---:|")
            val slices = coreTrades.groupBy { regimeAtSignal(h1, it) to it.direction }
                .toSortedMap(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            slices.forEach { (key, trades) ->
                appendLine("| ${key.first} | ${key.second} | ${metricCells(metrics(trades))}")
            }
            if (slices.isEmpty()) appendLine("| No trades | — | 0 | — | — | 0.000 | 0.000 | 0.00 |")
            appendLine()
            appendLine("Regimes use only H1 data available at signal close: existing macro-bear condition first, then EMA200 side and ADX(14) >=25 (trend) / <25 (range).")
            appendLine()
            appendLine("## Audit notes")
            appendLine()
            appendLine("- **Closed bars/repainting:** ZuhriRepository applies `BasisCalibrator.closedBarsOnly` to M15/H1 before signal evaluation and forwards data-quality blockers to the alert gate. H1 Core/MetaEdge evaluate bar i and fill at i+1 open.")
            appendLine("- **Timeframes/data:** live checks validate M15/H1/M5 freshness, duplicates, gaps and source mismatch; live basis calibration aligns spot and futures. `BacktestEngine.run` can prefer H1 if supplied enough H1 bars, so this audit passes M15 only.")
            appendLine("- **SL/TP/spread:** Core-4 fills at ask/bid, anchors SL/TP and risk to that fill, and separately charges slippage/commission. MetaEdge settles stop gaps at the bar open, then deducts modeled costs.")
            appendLine("- **Open positions:** MetaEdge's loop requires a next bar for entries and does not force-close a position still open at the final downloaded bar; its trade count can omit that terminal position.")
            appendLine("- Core-4 engines can trade concurrently; the pooled row summarizes overlapping independent engine trades, not a portfolio constrained to one position.")
            appendLine()
            appendLine("MetaEdge verdict: **${meta.verdict}**. Core-4 quartile walk-forward: ${coreWf.totalTrades} trades, ${coreWf.positiveFolds}/4 positive quartiles; strict gate ${if (coreWf.passesStrictGate) "passed" else "not passed"}.")
        }
        File(root, "report.md").writeText(report)
        File(root, "h1-core-trades.csv").writeText(coreTradesCsv(h1, coreTrades))
        println(report)
    }

    private fun readCandles(file: File): List<Candle> {
        check(file.isFile) { "Missing real-data file: ${file.absolutePath}" }
        return file.readLines().drop(1).filter(String::isNotBlank).map { line ->
            val columns = line.split(',')
            require(columns.size == 6) { "Malformed CSV row in ${file.name}." }
            Candle(columns[0].toLong(), columns[1].toDouble(), columns[2].toDouble(),
                columns[3].toDouble(), columns[4].toDouble(), columns[5].toDouble())
        }.also { bars ->
            require(bars.zipWithNext().all { (a, b) -> a.timestampMs < b.timestampMs }) {
                "Candles in ${file.name} must be timestamp-unique and ascending."
            }

            private fun sha256(file: File): String =
                MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
        }
    }

    private fun metrics(trades: List<BacktestTradeRecord>): Metrics {
        var equity = 0.0
        var peak = 0.0
        var drawdown = 0.0
        var grossWin = 0.0
        var grossLoss = 0.0
        var wins = 0
        trades.sortedBy { it.closeTsMs }.forEach { trade ->
            val result = trade.rawNetR
            equity += result
            peak = maxOf(peak, equity)
            drawdown = maxOf(drawdown, peak - equity)
            if (result > 0.0) {
                wins++
                grossWin += result
            } else {
                grossLoss += abs(result)
            }
        }
        val net = trades.sumOf { it.rawNetR }
        return Metrics(
            count = trades.size,
            wins = wins,
            winRate = if (trades.isEmpty()) 0.0 else wins * 100.0 / trades.size,
            profitFactor = when {
                grossLoss > 1e-9 -> grossWin / grossLoss
                grossWin > 0.0 -> 9.99
                else -> 0.0
            },
            netR = net,
            expectancy = if (trades.isEmpty()) 0.0 else net / trades.size,
            maxDrawdown = drawdown
        )
    }

    private fun regimeAtSignal(bars: List<Candle>, trade: BacktestTradeRecord): String {
        val entryIndex = bars.binarySearchBy(trade.openTsMs) { it.timestampMs }
        require(entryIndex > 0) { "Trade entry timestamp must match a non-initial H1 bar." }
        val history = bars.take(entryIndex)
        val regime = H1RegimeGate.computeMetrics(
            closedH1 = history,
            cost1xUsd = trade.spreadUsd + trade.slippageUsd + trade.commissionPerOzUsd,
            slDistanceUsd = abs(trade.entryPrice - trade.stopLoss)
        )
        if (regime.isMacroBearConfirmed) return "MACRO_BEAR"
        return "${if (regime.isAboveEma200) "BULL" else "BEAR"}_${if (regime.adx14 >= 25.0) "TREND" else "RANGE"}"
    }

    private fun metricCells(m: Metrics): String =
        "${m.count} | ${pct(m.winRate)} | ${num(m.profitFactor)} | ${signed(m.netR)} | ${signed(m.expectancy)} | ${num(m.maxDrawdown)} |"

    private fun coreRow(name: String, trades: List<BacktestTradeRecord>): String =
        "| $name | ${metricCells(metrics(trades))}"

    private fun wfRow(name: String, report: RollingWalkForwardReport): String =
        "| $name | ${report.totalOosTrades} | ${pct(report.oosWinRatePct)} | ${num(report.oosProfitFactor)} | " +
            "${signed(report.oosNetR)} | ${signed(report.oosExpectancyR)} | ${num(report.oosMaxDrawdownR)} |"

    private fun metaRow(stats: MetaEdgeBacktestStats, name: String): String =
        "| $name | ${stats.trades} | ${pct(stats.winRatePct)} | ${num(stats.profitFactor)} | " +
            "${signed(stats.netR)} | ${signed(stats.expectancyR)} | ${num(stats.maxDrawdownR)} |"

    private fun metadataRow(name: String, data: Properties): String =
        "| $name | ${data.getProperty("$name.requested_range")} | ${data.int("$name.bars")} | " +
            "${data.getProperty("$name.first_bar_open_utc")} | ${data.getProperty("$name.last_bar_close_utc")} | " +
            "${data.int("$name.timestamp_gap_count")} | ${data.int("$name.unobserved_intervals_between_bars")} | " +
            "${num(data.double("$name.largest_timestamp_gap_hours"))}h |"

    private fun coreTradesCsv(bars: List<Candle>, trades: List<BacktestTradeRecord>): String =
        buildString {
            appendLine("engine,signal_regime,direction,open_ts_ms,close_ts_ms,entry,stop_loss,tp1,net_r,cost_r,exit_reason,bars_held")
            trades.forEach { t ->
                appendLine(String.format(Locale.US, "%s,%s,%s,%d,%d,%.4f,%.4f,%.4f,%.5f,%.5f,%s,%d",
                    t.engineName, regimeAtSignal(bars, t), t.direction, t.openTsMs, t.closeTsMs,
                    t.entryPrice, t.stopLoss, t.tp1Price, t.rawNetR, t.costR, t.exitReason, t.barsHeld))
            }
        }

    private fun money(value: Double) = String.format(Locale.US, "%.2f", value)
    private fun num(value: Double) = String.format(Locale.US, "%.2f", value)
    private fun signed(value: Double) = String.format(Locale.US, "%+.3f", value)
    private fun pct(value: Double) = String.format(Locale.US, "%.1f%%", value)

    private fun Properties.int(key: String): Int =
        getProperty(key)?.toIntOrNull() ?: error("Missing or invalid metadata field: $key")

    private fun Properties.double(key: String): Double =
        getProperty(key)?.toDoubleOrNull() ?: error("Missing or invalid metadata field: $key")
}
