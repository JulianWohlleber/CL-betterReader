package com.julianwohlleber.betterreader.eink

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlin.concurrent.thread

/**
 * Fetches new articles every half hour, with the app closed.
 *
 * The framework's own scheduler and not WorkManager: it is one class, it has
 * been in Android since API 21, and it batches the radio with everything else.
 */
class SyncJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            Articles.of(this).sync()
            // Not rescheduled on failure: the next half hour comes by itself.
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val ID = 1

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(ID, ComponentName(context, SyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(30 * 60_000L)
                    .setPersisted(true)
                    .build()
            )
        }
    }
}
