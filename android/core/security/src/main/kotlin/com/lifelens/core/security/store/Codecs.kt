package com.lifelens.core.security.store

import com.lifelens.core.security.attempts.AttemptState
import com.lifelens.core.security.pin.SecretHasher
import com.lifelens.core.security.pin.SecretVerifier
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Thrown when stored bytes are not a valid record. */
internal class CorruptRecordException(message: String) : IOException(message)

/** Fixed binary layouts with a magic number and version, so a wrong or damaged file is detected. */
internal object Codecs {
    private const val VERIFIER_MAGIC = 0x4C4C5356 // "LLSV"
    private const val ATTEMPTS_MAGIC = 0x4C4C4153 // "LLAS"
    private const val VERSION = 1

    fun encodeVerifier(v: SecretVerifier): ByteArray = write { out ->
        out.writeInt(VERIFIER_MAGIC)
        out.writeByte(VERSION)
        out.writeInt(v.iterations)
        v.salt.let { out.writeByte(it.size); out.write(it) }
        v.hash.let { out.writeByte(it.size); out.write(it) }
    }

    fun decodeVerifier(bytes: ByteArray): SecretVerifier = read(bytes) { input ->
        check(input.readInt() == VERIFIER_MAGIC && input.readUnsignedByte() == VERSION)
        val iterations = input.readInt()
        val salt = ByteArray(input.readUnsignedByte()).also(input::readFully)
        val hash = ByteArray(input.readUnsignedByte()).also(input::readFully)
        check(iterations > 0 && salt.size == SecretHasher.SALT_BYTES && hash.size == SecretHasher.HASH_BYTES)
        SecretVerifier(salt, iterations, hash)
    }

    fun encodeAttempts(s: AttemptState): ByteArray = write { out ->
        out.writeInt(ATTEMPTS_MAGIC)
        out.writeByte(VERSION)
        out.writeInt(s.failures)
        out.writeLong(s.lockoutMillis)
        out.writeLong(s.anchorElapsedMillis)
        out.writeBoolean(s.anchorBoot != null)
        out.writeInt(s.anchorBoot ?: 0)
    }

    fun decodeAttempts(bytes: ByteArray): AttemptState = read(bytes) { input ->
        check(input.readInt() == ATTEMPTS_MAGIC && input.readUnsignedByte() == VERSION)
        val failures = input.readInt()
        val lockout = input.readLong()
        val anchor = input.readLong()
        val hasBoot = input.readBoolean()
        val boot = input.readInt()
        check(failures >= 0 && lockout >= 0)
        AttemptState(failures, lockout, anchor, if (hasBoot) boot else null)
    }

    private fun write(block: (DataOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().also { bytes -> DataOutputStream(bytes).use(block) }.toByteArray()

    private fun <T> read(bytes: ByteArray, block: (DataInputStream) -> T): T {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val value = try {
            block(input)
        } catch (e: IOException) {
            throw CorruptRecordException("truncated record")
        } catch (e: IllegalStateException) {
            throw CorruptRecordException("invalid record")
        }
        if (input.available() != 0) throw CorruptRecordException("trailing bytes")
        return value
    }
}
