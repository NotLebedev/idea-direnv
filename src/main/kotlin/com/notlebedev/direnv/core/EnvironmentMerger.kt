package com.notlebedev.direnv.core

import java.io.File
import java.nio.file.Path

data class EnvDiff(
    val added: List<String>,
    val changed: List<String>,
    val removed: List<String>,
)

data class PathDiff(
    val added: List<String>,
    val removed: List<String>,
)

sealed interface SnapshotBuildResult {
    data class Success(val snapshot: DirenvSnapshot, val report: LoadReport) : SnapshotBuildResult
    data class Failure(val message: String) : SnapshotBuildResult
}

object EnvironmentMerger {
    const val NIX_FALLBACK_MARKER = "NIX_DIRENV_DID_FALLBACK"

    /**
     * Variables passed to the `direnv export` process. Everything else from the
     * IDE's environment is intentionally hidden so IDE-specific variables do not
     * become part of the imported environment.
     */
    val ENV_ALLOWLIST = listOf(
        "HOME",
        "USER",
        "SHELL",
        "TERM",
        "LANG",
        "PATH",
        "TMPDIR",
        "XDG_DATA_HOME",
        "XDG_CONFIG_HOME",
        "XDG_CACHE_HOME",
        "NIX_REMOTE",
        "NIX_SSL_CERT_FILE",
    )

    fun pathEntries(path: String?): List<String> =
        (path ?: "").split(File.pathSeparatorChar).filter { it.isNotEmpty() }

    /**
     * Removes direnv's launch-time PATH additions so running `direnv export`
     * again does not stack the same PATH entries over and over.
     */
    fun scrubbedEnv(baseEnv: Map<String, String>, launchDiff: LaunchDiff?): Map<String, String> {
        val env = LinkedHashMap<String, String>()
        for (key in ENV_ALLOWLIST) {
            val value = baseEnv[key]
            if (value != null) env[key] = value
        }
        if (launchDiff == null) return env
        val basePath = env["PATH"] ?: return env

        val pristinePath = launchDiff.pristine["PATH"] as? String ?: ""
        val launchPath = launchDiff.launch["PATH"] as? String ?: ""
        val pristine = pathEntries(pristinePath).toSet()
        val added = pathEntries(launchPath).filter { it !in pristine }.toSet()
        env["PATH"] = pathEntries(basePath)
            .filter { it !in added }
            .joinToString(File.pathSeparator)
        return env
    }

    fun diffEnv(oldEnv: Map<String, String>, newEnv: Map<String, String>): EnvDiff {
        val added = newEnv.keys.filter { it !in oldEnv }.sorted()
        val changed = newEnv.keys.filter { it in oldEnv && oldEnv[it] != newEnv[it] }.sorted()
        val removed = oldEnv.keys.filter { it !in newEnv }.sorted()
        return EnvDiff(added, changed, removed)
    }

    fun diffPaths(oldPath: String?, newPath: String?): PathDiff {
        val oldEntries = pathEntries(oldPath).toSet()
        val newEntries = pathEntries(newPath).toSet()
        return PathDiff(
            added = newEntries.filter { it !in oldEntries },
            removed = oldEntries.filter { it !in newEntries },
        )
    }

    fun buildSnapshot(
        exportJson: String,
        envrcDir: Path,
        previous: DirenvSnapshot?,
        baseEnv: Map<String, String>,
        launchDiff: LaunchDiff?,
        stderrTail: String = "",
    ): SnapshotBuildResult {
        val trimmed = exportJson.trim()
        val root = if (trimmed.isEmpty()) {
            null
        } else {
            try {
                Json.parse(trimmed)
            } catch (_: Exception) {
                return SnapshotBuildResult.Failure("could not parse `direnv export json` output")
            }
        }
        if (root != null && !root.isObject) {
            return SnapshotBuildResult.Failure("`direnv export json` returned a non-object")
        }

        val fallback = root?.get(NIX_FALLBACK_MARKER)
        if (fallback?.isTextual == true && fallback.textValue() == "1") {
            val detail = stderrDetail(stderrTail)
            return SnapshotBuildResult.Failure(
                if (detail.isNotEmpty()) {
                    "dev shell failed to evaluate: $detail"
                } else {
                    "dev shell failed to evaluate; nix-direnv fell back to the previous environment"
                },
            )
        }

        val watchesRaw = root?.get("DIRENV_WATCHES")?.takeIf { it.isTextual }?.textValue()
        val watches = DirenvEncoding.decodeWatches(watchesRaw)

        val newOverlay = LinkedHashMap<String, String>()
        val unset = LinkedHashSet<String>()
        if (root != null) {
            for ((key, value) in root.properties()) {
                if (key.startsWith("DIRENV_") || key == NIX_FALLBACK_MARKER) continue
                when {
                    value.isNull -> unset.add(key)
                    value.isTextual -> newOverlay[key] = value.textValue()
                }
            }
        }

        val oldOverlay = previous?.variables ?: emptyMap()
        val firstLoad = previous == null
        val variables = diffEnv(oldOverlay, newOverlay)
        val previousPath = if (firstLoad) baseEnv["PATH"] else oldOverlay["PATH"]
        val paths = diffPaths(previousPath, newOverlay["PATH"])

        val removed = LinkedHashSet<String>(variables.removed)
        removed.addAll(unset)

        val restore = LinkedHashMap<String, String>()
        if (launchDiff != null) {
            for ((key, value) in launchDiff.launch) {
                if (key == "PATH" || value !is String || baseEnv[key] != value) continue
                if (newOverlay.containsKey(key)) continue
                val pristine = launchDiff.pristine[key]
                if (pristine is String) restore[key] = pristine else removed.add(key)
            }
            if (!newOverlay.containsKey("PATH")) {
                val cleanPath = scrubbedEnv(baseEnv, launchDiff)["PATH"]
                if (cleanPath != null) restore["PATH"] = cleanPath
            }
        }

        val resolvedDir = envrcDir.toAbsolutePath().normalize()
        val snapshot = DirenvSnapshot(
            envrcDir = resolvedDir,
            variables = newOverlay,
            removedKeys = removed,
            launchRestore = restore,
            watches = watches,
        )
        val report = LoadReport(
            variablesAdded = variables.added,
            variablesChanged = variables.changed,
            variablesRemoved = variables.removed,
            pathAdded = paths.added,
            pathRemoved = paths.removed,
            firstLoad = firstLoad,
            totalVars = newOverlay.size,
            watches = watches,
        )
        return SnapshotBuildResult.Success(snapshot, report)
    }
}
