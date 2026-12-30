package app.poa.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.MediaStore
import app.poa.appScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Notices notes that Syncthing changed while the app wasn't running, without a permanent service.
 * Android indexes every file on shared storage, so a job can be woken by changes to that index;
 * a check every 15 minutes covers whatever that misses. Each run only compares timestamps.
 */
class WidgetRefreshJob : JobService() {
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = appScope.launch {
            try {
                NoteWidget.refreshStale(applicationContext)
            } finally {
                running.remove(params.jobId)
                // Content triggers fire once; the next one has to be asked for.
                if (params.jobId == ON_CHANGE) scheduleOnChange(applicationContext)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    companion object {
        private const val PERIODIC = 1
        private const val ON_CHANGE = 2
        private const val PERIOD_MS = 15 * 60 * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(PERIODIC) == null) {
                scheduler.schedule(JobInfo.Builder(PERIODIC, component(context)).setPeriodic(PERIOD_MS).build())
            }
            if (scheduler.getPendingJob(ON_CHANGE) == null) scheduleOnChange(context)
        }

        private fun scheduleOnChange(context: Context) {
            val builder = JobInfo.Builder(ON_CHANGE, component(context))
                .setTriggerContentUpdateDelay(1_000)
                .setTriggerContentMaxDelay(10_000)
            for (volume in listOf(MediaStore.VOLUME_EXTERNAL, MediaStore.VOLUME_EXTERNAL_PRIMARY)) {
                builder.addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        MediaStore.Files.getContentUri(volume), JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS,
                    ),
                )
            }
            context.getSystemService(JobScheduler::class.java).schedule(builder.build())
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).run {
            cancel(PERIODIC)
            cancel(ON_CHANGE)
        }

        private fun component(context: Context) = ComponentName(context, WidgetRefreshJob::class.java)
    }
}
