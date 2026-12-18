package com.lifelens.core.security.store

import com.lifelens.core.common.log.LifeLensLog
import com.lifelens.core.security.attempts.AttemptState
import com.lifelens.core.security.attempts.AttemptStateStore
import java.io.File

/**
 * [AttemptStateStore] in one file, written atomically.
 *
 * Damaged or unreadable data fails CLOSED but not forever: it is read as a penalty state
 * (many failures, a one-hour lockout that starts now), which the limiter then saves over the
 * damaged file. So deleting or corrupting the file never grants extra guesses, and a parent is
 * never locked out permanently by a bad write.
 */
class FileAttemptStateStore(private val file: File) : AttemptStateStore {

    @Synchronized
    override fun read(): AttemptState? {
        val bytes = try {
            AtomicFiles.readOrNull(file)
        } catch (e: Exception) {
            LifeLensLog.w(TAG, "Attempt state unreadable (${file.name}); applying penalty lockout")
            return PENALTY
        } ?: return null
        return try {
            Codecs.decodeAttempts(bytes)
        } catch (e: CorruptRecordException) {
            LifeLensLog.w(TAG, "Attempt state corrupt (${file.name}); applying penalty lockout")
            PENALTY
        }
    }

    @Synchronized
    override fun write(state: AttemptState) = AtomicFiles.write(file, Codecs.encodeAttempts(state))

    companion object {
        private const val TAG = "AttemptStore"

        /**
         * anchorElapsedMillis = Long.MAX_VALUE is always "in the future", so the limiter treats
         * it like a reboot: the full lockout restarts from the current time and is saved.
         */
        val PENALTY = AttemptState(failures = 10, lockoutMillis = 60 * 60_000L, anchorElapsedMillis = Long.MAX_VALUE, anchorBoot = null)
    }
}
