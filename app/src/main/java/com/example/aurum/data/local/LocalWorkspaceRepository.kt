package com.example.aurum.data.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalWorkspaceRepository(private val dao: AurumDao) {
    val checklistState: Flow<Map<String, Boolean>> = dao.observeChecklist()
        .map { list -> list.associate { it.id to it.checked } }

    val workflowState: Flow<Map<Int, Boolean>> = dao.observeWorkflow()
        .map { list -> list.associate { it.stepNumber to it.completed } }

    val killSwitchConfig: Flow<KillSwitchConfigEntity> = dao.observeKillSwitch()
        .map { it ?: KillSwitchConfigEntity() }

    val experiments: Flow<List<ExperimentLogEntity>> = dao.observeExperiments()

    suspend fun toggleChecklist(id: String, checked: Boolean) {
        dao.upsertChecklist(ChecklistStateEntity(id = id, checked = checked))
    }

    suspend fun resetChecklist() {
        dao.resetChecklist()
    }

    suspend fun toggleWorkflowStep(stepNumber: Int, completed: Boolean) {
        dao.upsertWorkflow(WorkflowStateEntity(stepNumber = stepNumber, completed = completed))
    }

    suspend fun resetWorkflow() {
        dao.resetWorkflow()
    }

    suspend fun saveKillSwitchConfig(config: KillSwitchConfigEntity) {
        dao.upsertKillSwitch(config.copy(id = 1))
    }

    suspend fun addExperiment(log: ExperimentLogEntity) {
        dao.insertExperiment(log)
    }

    suspend fun deleteExperiment(id: Long) {
        dao.deleteExperiment(id)
    }
}
