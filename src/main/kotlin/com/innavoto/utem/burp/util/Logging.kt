/*
 * Logging.kt — Burp logger shim.
 *
 * Burp's Montoya API exposes `Logging` via `MontoyaApi.logging()`. We
 * wrap that behind a tiny adapter so non-Montoya callers (tests,
 * internal helpers) can log without dragging in the Burp runtime.
 */
package com.innavoto.utem.burp.util

interface UtemLogger {
    fun info(message: String)
    fun warn(message: String)
    fun error(message: String, throwable: Throwable? = null)
}

/** No-op logger — used in tests + as the default before MontoyaApi loads. */
object NoopLogger : UtemLogger {
    override fun info(message: String) = Unit
    override fun warn(message: String) = Unit
    override fun error(message: String, throwable: Throwable?) = Unit
}

/**
 * Process-wide singleton. The extension entrypoint swaps in a
 * MontoyaLogger once `initialize()` runs; tests leave it at NoopLogger.
 */
object Log {
    @Volatile
    var delegate: UtemLogger = NoopLogger

    fun info(message: String) = delegate.info(message)
    fun warn(message: String) = delegate.warn(message)
    fun error(message: String, throwable: Throwable? = null) = delegate.error(message, throwable)
}
