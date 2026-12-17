package com.lifelens.core.common.log

import android.util.Log

/**
 * Single logging entry point for every LifeLens module.
 *
 * Rules (see docs/adr/0004-privacy-and-on-device-inference.md):
 *  - Never log image data, face crops, embeddings, or age estimates tied to an identity.
 *  - Package names and policy outcomes are fine: they are needed for the audit trail.
 *
 * The sink is swappable so JVM unit tests can capture output without Android.
 */
object LifeLensLog {

    enum class Level(val priority: Int) { VERBOSE(2), DEBUG(3), INFO(4), WARN(5), ERROR(6) }

    fun interface Sink {
        fun write(level: Level, tag: String, message: String, throwable: Throwable?)
    }

    private const val TAG_PREFIX = "LifeLens/"

    @Volatile
    var minLevel: Level = Level.DEBUG

    @Volatile
    var sink: Sink = AndroidSink

    fun d(tag: String, message: String) = log(Level.DEBUG, tag, message, null)
    fun i(tag: String, message: String) = log(Level.INFO, tag, message, null)
    fun w(tag: String, message: String, throwable: Throwable? = null) = log(Level.WARN, tag, message, throwable)
    fun e(tag: String, message: String, throwable: Throwable? = null) = log(Level.ERROR, tag, message, throwable)

    private fun log(level: Level, tag: String, message: String, throwable: Throwable?) {
        if (level.priority < minLevel.priority) return
        sink.write(level, TAG_PREFIX + tag, message, throwable)
    }

    private object AndroidSink : Sink {
        override fun write(level: Level, tag: String, message: String, throwable: Throwable?) {
            val text = if (throwable == null) message else message + '\n' + Log.getStackTraceString(throwable)
            Log.println(level.priority, tag, text)
        }
    }
}
