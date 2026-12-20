package com.lifelens.app.guard

import android.app.job.JobParameters
import android.app.job.JobService

/** The periodic restriction check scheduled by [RestrictionGuard]. */
class RestrictionCheckJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        RestrictionGuard.from(this).checkAsync("periodic") { jobFinished(params, false) }
        return true // work continues on a coroutine
    }

    /** Stopped early by the system: ask to be run again. */
    override fun onStopJob(params: JobParameters): Boolean = true
}
