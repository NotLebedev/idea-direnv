package com.notlebedev.direnv.service

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.execution.ExecutionManager
import com.notlebedev.direnv.core.CommandRunner
import com.notlebedev.direnv.core.DirenvCommandRunner
import com.notlebedev.direnv.core.DirenvLoadStatus
import com.notlebedev.direnv.core.DirenvLoader
import com.notlebedev.direnv.core.DirenvSnapshot
import com.notlebedev.direnv.core.Discovery
import com.notlebedev.direnv.core.LoadOutcome
import com.notlebedev.direnv.core.WatchChecker
import com.notlebedev.direnv.settings.DirenvSettings
import com.notlebedev.direnv.tools.ToolSettingsSync
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicBoolean

@Service(Service.Level.PROJECT)
class DirenvEnvironmentService(private val project: Project) : Disposable {
    init {
        project.messageBus.connect(this).subscribe(ExecutionManager.EXECUTION_TOPIC, DirenvRunListener(project))
    }

    private val lock = Any()
    private var generation = 0L
    private var activeCancel: AtomicBoolean? = null
    private var lastNotifiedKey: String? = null
    private var staleNotified = false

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

    fun cancelActiveReload() {
        val cancel = synchronized(lock) { activeCancel }
        cancel?.set(true)
    }

    fun checkStaleness() {
        val currentSnapshot: DirenvSnapshot?
        val currentStatus: DirenvLoadStatus
        synchronized(lock) {
            currentSnapshot = snapshot
            currentStatus = status
        }
        if (currentSnapshot == null || (currentStatus != DirenvLoadStatus.LOADED && currentStatus != DirenvLoadStatus.STALE)) {
            return
        }
        val isStale = WatchChecker.changedWatches(currentSnapshot).isNotEmpty()
        var changed = false
        var notifyStale = false
        synchronized(lock) {
            if (snapshot !== currentSnapshot) return
            if (status != DirenvLoadStatus.LOADED && status != DirenvLoadStatus.STALE) return
            val newStatus = if (isStale) DirenvLoadStatus.STALE else DirenvLoadStatus.LOADED
            if (newStatus != status) {
                status = newStatus
                changed = true
                if (newStatus == DirenvLoadStatus.STALE && !staleNotified) {
                    staleNotified = true
                    notifyStale = true
                } else if (newStatus == DirenvLoadStatus.LOADED) {
                    staleNotified = false
                }
            }
        }
        if (changed) publishStateChanged()
        if (notifyStale) {
            notifyOnce(
                key = "STALE",
                title = "Direnv",
                message = "Watched files changed. Reload the Direnv environment to pick up updates.",
                type = NotificationType.INFORMATION,
            )
        }
    }

    fun reloadBlocking(
        runner: CommandRunner = DirenvCommandRunner,
        timeoutMs: Long = DirenvLoader.DEFAULT_TIMEOUT_MS,
        cancellation: () -> Boolean = { false },
    ): LoadOutcome {
        val requestCancel = AtomicBoolean(false)
        var dir: Path? = null
        var previousSnapshot: DirenvSnapshot? = null
        var previousStatus = DirenvLoadStatus.DISABLED
        var previousError = ""
        val myGeneration: Long

        synchronized(lock) {
            activeCancel?.set(true)
            activeCancel = requestCancel
            myGeneration = ++generation
            dir = selectedEnvrcDir()
            if (dir == null) {
                snapshot = null
                status = DirenvLoadStatus.DISABLED
                lastError = ""
                lastNotifiedKey = null
                staleNotified = false
                activeCancel = null
            } else {
                previousSnapshot = snapshot
                previousStatus = status
                previousError = lastError
                status = DirenvLoadStatus.LOADING
            }
        }

        if (dir == null) {
            publishStateChanged()
            return LoadOutcome.Disabled
        }
        publishStateChanged()

        val settings = DirenvSettings.getInstance()
        val effectiveRunner = if (runner === DirenvCommandRunner) {
            DirenvCommandRunner.forExecutable(settings.direnvExecutable)
        } else {
            runner
        }
        val outcome = try {
            DirenvLoader.load(
                envrcDir = dir,
                baseEnv = baseEnv(),
                previous = previousSnapshot,
                timeoutMs = timeoutMs,
                cancellation = { requestCancel.get() || cancellation() },
                runner = effectiveRunner,
            )
        } catch (t: Throwable) {
            LoadOutcome.Failure(DirenvLoadStatus.ERROR, t.message ?: "direnv export failed")
        }

        var failureToNotify: Pair<DirenvLoadStatus, String>? = null
        synchronized(lock) {
            if (myGeneration != generation) {
                return LoadOutcome.Cancelled
            }
            if (activeCancel === requestCancel) activeCancel = null
            when (outcome) {
                is LoadOutcome.Success -> {
                    snapshot = outcome.snapshot
                    status = DirenvLoadStatus.LOADED
                    lastError = ""
                    lastNotifiedKey = null
                    staleNotified = false
                }

                is LoadOutcome.Failure -> {
                    status = outcome.status
                    lastError = outcome.message
                    failureToNotify = outcome.status to outcome.message
                }

                LoadOutcome.Cancelled -> {
                    status = when {
                        snapshot != null && previousStatus != DirenvLoadStatus.LOADING -> previousStatus
                        snapshot != null -> DirenvLoadStatus.LOADED
                        else -> DirenvLoadStatus.CANCELLED
                    }
                    lastError = if (snapshot != null) previousError else ""
                }

                LoadOutcome.Disabled -> {
                    snapshot = null
                    status = DirenvLoadStatus.DISABLED
                    lastError = ""
                    lastNotifiedKey = null
                    staleNotified = false
                }
            }
        }
        publishStateChanged()
        if (outcome is LoadOutcome.Success) {
            ToolSettingsSync.schedule(project, outcome.snapshot)
        }
        failureToNotify?.let { (failureStatus, message) ->
            val type = if (failureStatus == DirenvLoadStatus.BLOCKED) {
                NotificationType.WARNING
            } else {
                NotificationType.ERROR
            }
            notifyOnce("${failureStatus.name}:$message", "Direnv", message, type)
        }
        return outcome
    }

    private fun notifyOnce(key: String, title: String, message: String, type: NotificationType) {
        synchronized(lock) {
            if (lastNotifiedKey == key) return
            lastNotifiedKey = key
        }
        if (project.isDisposed) return
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Direnv")
            .createNotification(title, message, type)
            .notify(project)
    }

    private fun publishStateChanged() {
        if (project.isDisposed) return
        project.messageBus.syncPublisher(DIRENV_ENVIRONMENT_TOPIC).stateChanged()
    }

    /**
     * Refreshes the environment before a Run/Debug configuration starts.
     * On the EDT this shows a modal, cancellable progress dialog; cancellation
     * or failure keeps the previous snapshot (or no snapshot if none exists).
     */
    fun reloadBeforeRun(): LoadOutcome {
        if (selectedEnvrcDir() == null) return reloadBlocking()
        val application = ApplicationManager.getApplication()
        if (!application.isUnitTestMode && application.isDispatchThread) {
            return ProgressManager.getInstance().runProcessWithProgressSynchronously(
                ThrowableComputable<LoadOutcome, RuntimeException> {
                    val indicator = ProgressManager.getInstance().progressIndicator
                    reloadBlocking(cancellation = { indicator?.isCanceled == true })
                },
                "Reloading Direnv Environment",
                true,
                project,
            ) ?: LoadOutcome.Cancelled
        }
        return reloadBlocking()
    }

    fun refreshAsync() {
        object : Task.Backgroundable(project, "Loading Direnv environment", true) {
            override fun run(indicator: ProgressIndicator) {
                reloadBlocking(cancellation = { indicator.isCanceled })
            }
        }.queue()
    }

    override fun dispose() {
        cancelActiveReload()
        synchronized(lock) {
            generation++
            activeCancel = null
            snapshot = null
            status = DirenvLoadStatus.DISABLED
            lastError = ""
            lastNotifiedKey = null
            staleNotified = false
        }
    }

    fun setSnapshotForTest(newSnapshot: DirenvSnapshot?) {
        synchronized(lock) {
            snapshot = newSnapshot
            status = if (newSnapshot == null) DirenvLoadStatus.DISABLED else DirenvLoadStatus.LOADED
            lastError = ""
            staleNotified = false
            lastNotifiedKey = null
        }
    }
}
