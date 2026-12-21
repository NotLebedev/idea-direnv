package com.notlebedev.direnv.core

import java.nio.file.Path

sealed interface LoadOutcome {
    data class Success(val snapshot: DirenvSnapshot, val report: LoadReport) : LoadOutcome
    data class Failure(val status: DirenvLoadStatus, val message: String) : LoadOutcome
    data object Disabled : LoadOutcome
}

object DirenvLoader {
    const val DEFAULT_TIMEOUT_MS = 60_000L

    fun load(
        envrcDir: Path,
        baseEnv: Map<String, String>,
        previous: DirenvSnapshot?,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        cancellation: () -> Boolean = { false },
        runner: CommandRunner = DirenvCommandRunner,
    ): LoadOutcome {
        val launchDiff = DirenvEncoding.decodeLaunchDiff(baseEnv["DIRENV_DIFF"])
        val env = EnvironmentMerger.scrubbedEnv(baseEnv, launchDiff)
        val result = runner.run(envrcDir, env, timeoutMs, cancellation)

        if (result.notFound) return LoadOutcome.Failure(DirenvLoadStatus.ERROR, "direnv not found in PATH")
        if (result.aborted) return LoadOutcome.Failure(DirenvLoadStatus.ERROR, "direnv export was cancelled")
        if (result.timedOut) {
            return LoadOutcome.Failure(
                DirenvLoadStatus.ERROR,
                "direnv export timed out after ${formatTimeout(timeoutMs)}",
            )
        }
        if (result.truncated) {
            return LoadOutcome.Failure(DirenvLoadStatus.ERROR, "`direnv export json` output exceeded 16 MiB")
        }
        if (result.exitCode != 0) {
            if (Regex("is blocked", RegexOption.IGNORE_CASE).containsMatchIn(result.stderrTail)) {
                return LoadOutcome.Failure(DirenvLoadStatus.BLOCKED, ".envrc needs `direnv allow`")
            }
            val detail = stderrDetail(result.stderrTail)
            return LoadOutcome.Failure(
                DirenvLoadStatus.ERROR,
                detail.ifEmpty { "direnv exited with ${result.exitCode ?: "unknown"}" },
            )
        }

        return when (
            val built = EnvironmentMerger.buildSnapshot(
                exportJson = result.stdout,
                envrcDir = envrcDir,
                previous = previous,
                baseEnv = baseEnv,
                launchDiff = launchDiff,
                stderrTail = result.stderrTail,
            )
        ) {
            is SnapshotBuildResult.Success -> LoadOutcome.Success(built.snapshot, built.report)
            is SnapshotBuildResult.Failure -> LoadOutcome.Failure(DirenvLoadStatus.ERROR, built.message)
        }
    }
}
