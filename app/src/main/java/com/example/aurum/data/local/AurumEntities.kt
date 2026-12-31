package com.example.aurum.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "checklist_states")
data class ChecklistStateEntity(
    @PrimaryKey val id: String,
    val checked: Boolean,
)

@Entity(tableName = "workflow_states")
data class WorkflowStateEntity(
    @PrimaryKey val stepNumber: Int,
    val completed: Boolean,
)

@Entity(tableName = "kill_switch_config")
data class KillSwitchConfigEntity(
    @PrimaryKey val id: Int = 1,
    val equityUsd: Double = 10_000.0,
    val riskPerTradePct: Double = 0.75,
    val dailyLossPct: Double = 0.0,
    val dailyLimitPct: Double = 2.5,
    val currentDrawdownPct: Double = 0.0,
    val mcP95DrawdownPct: Double = 14.0,
    val slippageRatio: Double = 1.0,
)

@Entity(tableName = "experiment_logs")
data class ExperimentLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val strategyName: String,
    val modelName: String,
    val tacticName: String,
    val winRatePct: Double,
    val avgWinR: Double,
    val expectancyR: Double,
    val maxDrawdownP95Pct: Double,
    val riskOfRuinPct: Double,
    val topNRemoved: Int,
    val notes: String,
    val timestampMs: Long = System.currentTimeMillis(),
)
