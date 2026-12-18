package com.lifelens.core.security.testing

import com.lifelens.core.common.log.LifeLensLog
import org.junit.rules.ExternalResource

/** Routes LifeLensLog to memory (android.util.Log does not exist on the JVM) for assertions. */
class CapturedLog : ExternalResource() {
    val lines = mutableListOf<String>()
    private var previous: LifeLensLog.Sink? = null

    override fun before() {
        previous = LifeLensLog.sink
        LifeLensLog.sink = LifeLensLog.Sink { level, tag, message, throwable ->
            synchronized(lines) { lines += "$level $tag $message ${throwable ?: ""}" }
        }
    }

    override fun after() {
        previous?.let { LifeLensLog.sink = it }
    }

    fun text(): String = synchronized(lines) { lines.joinToString("\n") }
}
