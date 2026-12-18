package com.lifelens.app.data

import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One lock for every change to OS restrictions: policy changes, reconcile and recovery.
 * Recovery marks itself IN_PROGRESS while holding it, so a policy change or reconcile that was
 * waiting sees the marker and does nothing.
 */
@Singleton
class PolicyLock @Inject constructor() {
    val mutex = Mutex()
}
