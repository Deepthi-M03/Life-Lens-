package com.lifelens.core.security.session

/**
 * What the policy layer asks before any change: "is a parent session active right now?".
 * Read-only on purpose; a session can only be started by a successful PIN check inside
 * :core:security. Implemented by [ParentSessionManager].
 */
fun interface ParentSessionGate {
    fun isActive(): Boolean
}
