package it.pontesalute

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

private val NETWORK = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/**
 * Esegue una sincronizzazione in background. Quando Strava blocca le richieste (circa 100 ogni
 * 15 minuti e 1000 al giorno) si rimette in coda da sola per quando il limite si azzera.
 */
class JobWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_JOB) ?: return Result.failure()
        val prefs = Prefs(applicationContext)
        val job = prefs.jobs.firstOrNull { it.id == id } ?: return Result.success()
        prefs.setNextRunAt(id, 0)
        val r = JobRunner.run(applicationContext, job)
        when {
            r.waitSec > 0 -> scheduleNext(applicationContext, id, r.waitSec)
            r.retry -> scheduleNext(applicationContext, id, 15 * 60)
            r.error == null -> {
                prefs.setLastSync(id, System.currentTimeMillis())
                if (r.remaining <= 0 && !job.auto) prefs.appendLog("[${job.title}] Completata ✓")
                historyStep(prefs, job)
            }
        }
        return Result.success()
    }

    /**
     * Dati storici a blocchi: a ogni giro, dopo i dati recenti, si va indietro di [HISTORY_DAYS] giorni
     * fino al giorno scelto. Il blocco avanza solo se è stato completato.
     */
    private suspend fun historyStep(prefs: Prefs, job: SyncJob) {
        val target = job.historyFromDay ?: return
        val start = job.fromDay ?: return
        val cursor = prefs.historyCursor(job.id) ?: start
        if (cursor <= target) return
        val from = maxOf(target, cursor - HISTORY_DAYS)
        val r = JobRunner.run(applicationContext, job.copy(fromDay = from, untilDay = cursor - 1, auto = false))
        if (r.error == null && r.waitSec == 0L && r.remaining <= 0) {
            prefs.setHistoryCursor(job.id, from)
            if (from == target) prefs.appendLog("[${job.title}] Dati storici completati ✓")
        } else if (r.waitSec > 0) {
            scheduleNext(applicationContext, job.id, r.waitSec)
        }
    }

    companion object {
        const val TAG = "sync-job"
        private const val KEY_JOB = "job"
        /** Giorni di dati storici per ogni giro. */
        const val HISTORY_DAYS = 7L

        fun tagFor(id: String) = "job-$id"

        /** Avvia subito (sostituisce un'eventuale ripresa in attesa). */
        fun start(context: Context, id: String) = enqueue(context, id, 0, ExistingWorkPolicy.REPLACE)

        /** Avvia solo se non è già in corso o in attesa. */
        fun startIfIdle(context: Context, id: String) = enqueue(context, id, 0, ExistingWorkPolicy.KEEP)

        fun stop(context: Context, id: String) {
            WorkManager.getInstance(context).cancelUniqueWork(tagFor(id))
            Prefs(context).setNextRunAt(id, 0)
        }

        private fun scheduleNext(context: Context, id: String, delaySec: Long) {
            Prefs(context).setNextRunAt(id, System.currentTimeMillis() + delaySec * 1000)
            // Accodato dopo il giro in corso: parte quando questo finisce, dopo l'attesa
            enqueue(context, id, delaySec, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }

        private fun enqueue(context: Context, id: String, delaySec: Long, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<JobWorker>()
                .setInputData(workDataOf(KEY_JOB to id))
                .setInitialDelay(delaySec, TimeUnit.SECONDS)
                .setConstraints(NETWORK)
                .addTag(TAG)
                .addTag(tagFor(id))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(tagFor(id), policy, request)
        }
    }
}

/** Ogni ora avvia le sincronizzazioni automatiche (quelle che seguono anche i nuovi allenamenti). */
class AutoSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        Prefs(applicationContext).jobs.filter { it.auto }.forEach { JobWorker.startIfIdle(applicationContext, it.id) }
        return Result.success()
    }

    companion object {
        private const val NAME = "auto-sync"

        /** Attiva o spegne il controllo orario in base alle sincronizzazioni salvate. */
        fun update(context: Context) {
            val wm = WorkManager.getInstance(context)
            if (Prefs(context).jobs.any { it.auto }) {
                // 15 minuti è il minimo che Android concede al lavoro periodico. UPDATE porta al nuovo
                // intervallo anche chi aveva la versione che sincronizzava ogni ora.
                val request = PeriodicWorkRequestBuilder<AutoSyncWorker>(15, TimeUnit.MINUTES).setConstraints(NETWORK).build()
                wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            } else {
                wm.cancelUniqueWork(NAME)
            }
        }
    }
}
