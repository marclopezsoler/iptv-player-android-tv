package xyz.marclopez.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps track of what is being refreshed, so that all of it can be ended. A forced one takes the place of an earlier one of the same profile. */
class Scans(private val scope: CoroutineScope) {
    private val jobs = HashMap<Long, Job>()
    @Synchronized fun start(profile: Long, force: Boolean, block: suspend () -> Unit) {
        if (!force && jobs.values.any { it.isActive }) return
        jobs[profile]?.cancel()
        jobs[profile] = scope.launch { block() }
    }
    @Synchronized fun stop() { jobs.values.forEach { it.cancel() }; jobs.clear() }
}
