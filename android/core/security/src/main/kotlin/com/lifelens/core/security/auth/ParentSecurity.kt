package com.lifelens.core.security.auth

import android.content.Context
import com.lifelens.core.common.time.BootCounter
import com.lifelens.core.common.time.ElapsedClock
import com.lifelens.core.common.time.SystemBootCounter
import com.lifelens.core.security.attempts.AttemptLimiter
import com.lifelens.core.security.pin.IterationCalibrator
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.seal.AndroidKeystoreSealer
import com.lifelens.core.security.seal.SecretSealer
import com.lifelens.core.security.session.ParentSessionManager
import com.lifelens.core.security.store.CredentialStore
import com.lifelens.core.security.store.FileAttemptStateStore
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The production object graph for parent authentication. Create once per process. */
class ParentSecurity private constructor(
    val authenticator: ParentAuthenticator,
    val sessions: ParentSessionManager,
) {
    companion object {
        const val KEY_ALIAS = "lifelens_parent_pin_v1"

        fun create(context: Context): ParentSecurity {
            val app = context.applicationContext
            return create(
                dir = File(app.noBackupFilesDir, "parent_auth"),
                sealer = AndroidKeystoreSealer(KEY_ALIAS),
                elapsedClock = ElapsedClock.SYSTEM,
                bootCounter = SystemBootCounter(app),
            )
        }

        /** Same graph with injectable parts, for instrumented tests. */
        fun create(dir: File, sealer: SecretSealer, elapsedClock: ElapsedClock, bootCounter: BootCounter): ParentSecurity {
            val random = SecureRandom()
            val store = CredentialStore(dir, sealer)
            val sessions = ParentSessionManager(elapsedClock)
            val calibrator = IterationCalibrator(timeOneRun = ::timePbkdf2)
            val authenticator = ParentAuthenticator(
                credentials = store,
                hasher = SecretHasher(random),
                iterations = calibrator::calibrate,
                pinLimiter = AttemptLimiter(FileAttemptStateStore(store.pinAttemptsFile), elapsedClock, bootCounter),
                recoveryLimiter = AttemptLimiter(FileAttemptStateStore(store.recoveryAttemptsFile), elapsedClock, bootCounter),
                sessions = sessions,
                elapsedClock = elapsedClock,
                random = random,
            )
            return ParentSecurity(authenticator, sessions)
        }

        /** Wall time of one PBKDF2 run, for calibration only. Uses a throwaway input. */
        private fun timePbkdf2(iterations: Int): Long {
            val spec = PBEKeySpec(CharArray(8) { '0' }, ByteArray(SecretHasher.SALT_BYTES), iterations, SecretHasher.HASH_BYTES * 8)
            val start = System.nanoTime()
            SecretKeyFactory.getInstance(SecretHasher.ALGORITHM).generateSecret(spec)
            spec.clearPassword()
            return (System.nanoTime() - start) / 1_000_000
        }
    }
}
