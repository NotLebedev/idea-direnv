package com.notlebedev.direnv.core

private val ANSI_ESCAPE = Regex("\u001B\\[[0-9;]*[A-Za-z]")

/** Extract a short reason from direnv/nix stderr, without ANSI escapes or caret art. */
fun stderrDetail(stderrTail: String): String {
    val lines = stderrTail
        .replace(ANSI_ESCAPE, "")
        .split("\n")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val errors = lines.filter { it.contains("error:", ignoreCase = true) }
    return (if (errors.isNotEmpty()) errors.takeLast(2) else lines.takeLast(3)).joinToString(" ")
}
fun formatTimeout(timeoutMs: Long): String {
    if (timeoutMs < 1000) return "$timeoutMs milliseconds"
    val seconds = timeoutMs / 1000.0
    if (seconds >= 60 && seconds % 60.0 == 0.0) {
        val minutes = (seconds / 60).toLong()
        return "$minutes minute" + if (minutes == 1L) "" else "s"
    }
    val shown = if (seconds % 1.0 == 0.0) seconds.toLong().toString() else seconds.toString()
    return "$shown second" + if (seconds == 1.0) "" else "s"
}
