package com.amresalehin.emregallery.intelligence.research

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import java.util.concurrent.TimeUnit

/**
 * Schedules and manages Android WorkManager periodic polling for Khoj-ported Emre Automations.
 */
object EmreAutomationScheduler {

    const val UNIQUE_WORK_NAME = "emre_research_automations_poll"

    fun syncSchedule(context: Context) {
        val appCtx = context.applicationContext
        val store = EmreKhojStore.getInstance(appCtx)
        val hasEnabled = store.listAutomations().any { it.enabled }
        val workManager = runCatching { WorkManager.getInstance(appCtx) }.getOrNull() ?: return

        if (!hasEnabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val request = PeriodicWorkRequestBuilder<EmreAutomationWorker>(1, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    suspend fun runAutomationNow(
        context: Context,
        automation: EmreScheduledAutomation
    ): Result<EmreResearchReport> {
        val appCtx = context.applicationContext
        val store = EmreKhojStore.getInstance(appCtx)
        val agent = store.getAgent(automation.agentId)
            ?: store.listAgents().firstOrNull()
            ?: EmreKhojStore.builtInAgents().first()

        return runCatching {
            val report = EmreDeepResearchEngine.runResearch(
                context = appCtx,
                rawQuery = automation.prompt,
                agent = agent,
                maxIterations = if (agent.deepResearchDefault) 2 else 1
            )
            val savedFile = if (automation.saveToVault) {
                EmreDeepResearchEngine.saveReportToVault(appCtx, report, subFolder = "automations")?.also { file ->
                    UnifiedKnowledgeIndexer.indexSingleFileAsync(appCtx, file)
                }
            } else null

            store.recordAutomationRun(
                id = automation.id,
                status = "OK (${report.citations.size} sources)",
                summary = report.answerMarkdown.replace(Regex("\\s+"), " ").trim().take(220),
                savedPath = savedFile?.absolutePath
            )
            report
        }.onFailure { err ->
            store.recordAutomationRun(
                id = automation.id,
                status = "Error: ${err.message?.take(60) ?: "failed"}",
                summary = err.message ?: "Automation run failed",
                savedPath = null
            )
        }
    }
}

class EmreAutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = EmreKhojStore.getInstance(applicationContext)
        val due = store.listDueAutomations()
        if (due.isEmpty()) return Result.success()

        for (automation in due) {
            EmreAutomationScheduler.runAutomationNow(applicationContext, automation)
        }
        return Result.success()
    }
}
