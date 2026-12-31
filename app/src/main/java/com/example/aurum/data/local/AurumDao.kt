package com.example.aurum.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AurumDao {
    @Query("SELECT * FROM checklist_states")
    fun observeChecklist(): Flow<List<ChecklistStateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChecklist(state: ChecklistStateEntity)

    @Query("DELETE FROM checklist_states")
    suspend fun resetChecklist()

    @Query("SELECT * FROM workflow_states")
    fun observeWorkflow(): Flow<List<WorkflowStateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflow(state: WorkflowStateEntity)

    @Query("DELETE FROM workflow_states")
    suspend fun resetWorkflow()

    @Query("SELECT * FROM kill_switch_config WHERE id = 1")
    fun observeKillSwitch(): Flow<KillSwitchConfigEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertKillSwitch(config: KillSwitchConfigEntity)

    @Query("SELECT * FROM experiment_logs ORDER BY timestampMs DESC")
    fun observeExperiments(): Flow<List<ExperimentLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExperiment(log: ExperimentLogEntity)

    @Query("DELETE FROM experiment_logs WHERE id = :id")
    suspend fun deleteExperiment(id: Long)
}
