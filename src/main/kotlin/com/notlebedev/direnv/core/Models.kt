package com.notlebedev.direnv.core

import java.nio.file.Path

data class WatchEntry(
    val path: String,
    val modtime: Long,
    val exists: Boolean,
)

/**
 * Decoded `DIRENV_DIFF`: the environment before (`pristine`) and after (`launch`)
 * direnv ran in the shell that launched the IDE.
 */
data class LaunchDiff(
    val pristine: Map<String, Any?>,
    val launch: Map<String, Any?>,
)

enum class DirenvLoadStatus {
    LOADED,
    LOADING,
    STALE,
    BLOCKED,
    ERROR,
    CANCELLED,
    DISABLED,
}

/**
 * One successful `direnv export json` result.
 *
 * [variables] is the exported delta (without `DIRENV_*` variables). [removedKeys]
 * are variables that must be removed from the process environment, including
 * explicit `null` exports and variables dropped since the previous snapshot.
 * [launchRestore] restores variables that were changed by direnv in the shell
 * that launched the IDE, so importing again does not double-apply them.
 */
data class DirenvSnapshot(
    val envrcDir: Path,
    val variables: Map<String, String>,
    val removedKeys: Set<String>,
    val launchRestore: Map<String, String> = emptyMap(),
    val watches: List<WatchEntry>? = null,
) {
    fun covers(workDir: Path): Boolean {
        val root = envrcDir.toAbsolutePath().normalize()
        val candidate = workDir.toAbsolutePath().normalize()
        return candidate == root || candidate.startsWith(root)
    }

    /**
     * Applies this snapshot to [base]. Snapshot values win over [base], but
     * [explicit] entries (for example Run Configuration environment variables)
     * win over everything from direnv.
     */
    fun apply(
        base: Map<String, String>,
        workDir: Path,
        explicit: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        if (!covers(workDir)) return base
        val next = LinkedHashMap(base)
        for (key in removedKeys) next.remove(key)
        next.putAll(launchRestore)
        next.putAll(variables)
        next.putAll(explicit)
        return next
    }
}

data class LoadReport(
    val variablesAdded: List<String>,
    val variablesChanged: List<String>,
    val variablesRemoved: List<String>,
    val pathAdded: List<String>,
    val pathRemoved: List<String>,
    val firstLoad: Boolean,
    val totalVars: Int,
    val watches: List<WatchEntry>?,
)
