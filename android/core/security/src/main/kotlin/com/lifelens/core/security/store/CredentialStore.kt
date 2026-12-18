package com.lifelens.core.security.store

import com.lifelens.core.security.pin.SecretVerifier
import com.lifelens.core.security.seal.SealException
import com.lifelens.core.security.seal.SecretSealer
import java.io.File

/** Result of loading a stored verifier. */
sealed interface StoredVerifier {
    data class Present(val verifier: SecretVerifier) : StoredVerifier
    data object Absent : StoredVerifier

    /** The record exists but can never be used: its key is gone, or it was damaged or altered. */
    data class Unusable(val reason: Reason) : StoredVerifier

    enum class Reason { KEY_UNAVAILABLE, CORRUPT }
}

/**
 * The parent's stored verifiers, each in its own atomically written file under [dir]
 * (an app-private, never-backed-up directory such as `noBackupFilesDir/parent_auth`).
 *
 * - PIN verifier: sealed with [pinSealer] (Android Keystore), purpose-bound.
 * - Recovery-code verifier: NOT sealed. The code has ~100 bits of entropy, so offline guessing
 *   is infeasible, and recovery must keep working if the Keystore key is lost.
 *
 * Neither file ever contains a PIN or recovery code, only PBKDF2 output.
 */
class CredentialStore(private val dir: File, private val pinSealer: SecretSealer) {

    private val pinFile = File(dir, "pin.sealed")
    private val recoveryFile = File(dir, "recovery.verifier")

    val pinAttemptsFile: File get() = File(dir, "pin.attempts")
    val recoveryAttemptsFile: File get() = File(dir, "recovery.attempts")

    @Synchronized
    fun hasPin(): Boolean = pinFile.isFile

    @Synchronized
    fun loadPin(): StoredVerifier {
        val sealed = AtomicFiles.readOrNull(pinFile) ?: return StoredVerifier.Absent
        val plain = try {
            pinSealer.open(sealed, PIN_AAD)
        } catch (e: SealException) {
            return StoredVerifier.Unusable(
                if (e.reason == SealException.Reason.KEY_UNAVAILABLE) StoredVerifier.Reason.KEY_UNAVAILABLE else StoredVerifier.Reason.CORRUPT,
            )
        }
        return decode(plain)
    }

    @Synchronized
    fun loadRecovery(): StoredVerifier = AtomicFiles.readOrNull(recoveryFile)?.let(::decode) ?: StoredVerifier.Absent

    @Synchronized
    fun savePin(verifier: SecretVerifier) = AtomicFiles.write(pinFile, pinSealer.seal(Codecs.encodeVerifier(verifier), PIN_AAD))

    @Synchronized
    fun saveRecovery(verifier: SecretVerifier) = AtomicFiles.write(recoveryFile, Codecs.encodeVerifier(verifier))

    private fun decode(bytes: ByteArray): StoredVerifier = try {
        StoredVerifier.Present(Codecs.decodeVerifier(bytes))
    } catch (e: CorruptRecordException) {
        StoredVerifier.Unusable(StoredVerifier.Reason.CORRUPT)
    }

    private companion object {
        /** Associated data: binds the sealed record to its purpose and format version. */
        val PIN_AAD = "lifelens.parent-pin.verifier.v1".toByteArray(Charsets.US_ASCII)
    }
}
