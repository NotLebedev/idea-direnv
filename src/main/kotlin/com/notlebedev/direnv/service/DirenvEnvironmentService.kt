package com.notlebedev.direnv.service

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.notlebedev.direnv.core.CommandRunner
import com.notlebedev.direnv.core.DirenvCommandRunner
import com.notlebedev.direnv.core.DirenvLoadStatus
import com.notlebedev.direnv.core.DirenvLoader
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.core.Discovery
import com.notlebedev.direnv.core.LoadOutcome
import com.notlebedev.direnv.settings.DirenvSettings
import java.nio.file.Path
import java.nio.file.Paths

@Service(Service.Level.PROJECT)
class DirenvEnvironmentService(private val project: Project) {
    private val lock = Any()

    @Volatile
    var snapshot: DirenvSnapshot? = null
        private set

    @Volatile
    var status: DirenvLoadStatus = DirenvLoadStatus.DISABLED
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var explicitEnvrcFile: Path? = null
        private set

    @Volatile
    var baseEnvOverride: Map<String, String>? = null

    fun projectBasePath(): Path? {
        val basePath = project.basePath ?: return null
        return try {
            Paths.get(basePath).toAbsolutePath().normalize()
        } catch (_: Exception) {
            null
        }
    }

    fun selectedEnvrcDir(): Path? {
        explicitEnvrcFile?.let { file ->
            return file.toAbsolutePath().normalize().parent
        }
        val base = projectBasePath() ?: return null
        return Discovery.findAutomatic(base, DirenvSettings.getInstance().searchParents)
    }

    fun selectEnvrcFile(file: Path?) {
        explicitEnvrcFile = file?.toAbsolutePath()?.normalize()
        refreshAsync()
    }

    fun applyToEnvironment(
        environment: MutableMap<String, String>,
        workDir: Path,
        explicitEnv: Map<String, String> = emptyMap(),
    ) {
        val current = snapshot ?: return
        if (!current.covers(workDir)) return
        val merged = current.apply(environment.toMap(), workDir, explicitEnv)
        environment.clear()
        environment.putAll(merged)
    }

    fun baseEnv(): Map<String, String> = baseEnvOverride ?: System.getenv().toMap()

    fun reloadBlocking(
        runner: CommandRunner = DirenvCommandRunner,
        timeoutMs: Long = DirenvLoader.DEFAULT_TIMEOUT_MS,
        cancellation: () -> Boolean = { false },
    ): LoadOutcome = synchronized(lock) {
        val dir = selectedEnvrcDir()
        if (dir == null) {
            snapshot = null
            status = DirenvLoadStatus.DISABLED
            lastError = ""
            return LoadOutcome.Disabled
        }
        val outcome = DirenvLoader.load(
            envrcDir = dir,
            baseEnv = baseEnv(),
            previous = snapshot,
            timeoutMs = timeoutMs,
            cancellation = cancellation,
            runner = runner,
        )
        when (outcome) {
            is LoadOutcome.Success -> {
                snapshot = outcome.snapshot
                status = DirenvLoadStatus.LOADED
                lastError = ""
            }

            is LoadOutcome.Failure -> {
                status = outcome.status
                lastError = outcome.message
            }

            LoadOutcome.Disabled -> {
                snapshot = null
                status = DirenvLoadStatus.DISABLED
                lastError = ""
            }
        }
        outcome
    }

    fun refreshAsync() {
        object : Task.Backgroundable(project, "Loading Direnv environment", true) {
            override fun run(indicator: ProgressIndicator) {
                reloadBlocking(cancellation = { indicator.isCanceled })
            }
        }.queue()
    }

    fun setSnapshotForTest(newSnapshot: DirenvSnapshot?) {
        synchronized(lock) {
            snapshot = newSnapshot
            status = if (newSnapshot == null) DirenvLoadStatus.DISABLED else DirenvLoadStatus.LOADED
            lastError = ""
        }
    }
}
