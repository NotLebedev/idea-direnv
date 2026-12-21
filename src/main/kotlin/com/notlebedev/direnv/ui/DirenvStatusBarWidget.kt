package com.notlebedev.direnv.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.JBPopupMenu
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.Alarm
import com.intellij.util.Consumer
import com.intellij.util.messages.MessageBusConnection
import com.notlebedev.direnv.core.DirenvLoadStatus
import com.notlebedev.direnv.service.DIRENV_ENVIRONMENT_TOPIC
import com.notlebedev.direnv.service.DirenvEnvironmentListener
import com.notlebedev.direnv.service.DirenvEnvironmentService
import java.awt.Component
import java.awt.event.MouseEvent
import javax.swing.JMenuItem

class DirenvStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId(): String = DirenvStatusBarWidget.ID

    override fun getDisplayName(): String = "Direnv"

    override fun isAvailable(project: Project): Boolean = true

    override fun createWidget(project: Project): StatusBarWidget = DirenvStatusBarWidget(project)

    override fun disposeWidget(widget: StatusBarWidget) = Unit

    override fun canBeEnabledOn(statusBar: StatusBar): Boolean = true
}

class DirenvStatusBarWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.TextPresentation {
    companion object {
        const val ID = "DirenvStatus"
    }

    private val alarm = Alarm(Alarm.ThreadToUse.POOLED_THREAD, this)
    private var statusBar: StatusBar? = null
    private var connection: MessageBusConnection? = null

    @Volatile
    private var disposed = false

    override fun ID(): String = ID

    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
        connection = project.messageBus.connect(this).also { connection ->
            connection.subscribe(
                DIRENV_ENVIRONMENT_TOPIC,
                DirenvEnvironmentListener { scheduleUpdate() },
            )
        }
        scheduleStalenessCheck()
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

    override fun getText(): String {
        val service = project.service<DirenvEnvironmentService>()
        return when (service.status) {
            DirenvLoadStatus.LOADING -> "Direnv: loading..."
            DirenvLoadStatus.LOADED -> "Direnv: loaded (${service.snapshot?.variables?.size ?: 0} vars)"
            DirenvLoadStatus.STALE -> "Direnv: stale"
            DirenvLoadStatus.BLOCKED -> "Direnv: blocked"
            DirenvLoadStatus.ERROR -> "Direnv: error"
            DirenvLoadStatus.CANCELLED -> "Direnv: cancelled"
            DirenvLoadStatus.DISABLED -> "Direnv: no .envrc"
        }
    }

    override fun getTooltipText(): String {
        val service = project.service<DirenvEnvironmentService>()
        if (service.lastError.isNotEmpty()) return "Direnv: ${service.lastError}"
        return when (service.status) {
            DirenvLoadStatus.LOADING -> "Loading the Direnv environment. Click to cancel."
            DirenvLoadStatus.LOADED, DirenvLoadStatus.STALE ->
                "Environment from ${service.snapshot?.envrcDir}. Click to reload."
            DirenvLoadStatus.BLOCKED -> "Direnv environment is blocked. Run `direnv allow` and reload."
            DirenvLoadStatus.ERROR -> "Direnv failed to load. Click to retry."
            DirenvLoadStatus.CANCELLED -> "Direnv load was cancelled. Click to reload."
            DirenvLoadStatus.DISABLED -> "No .envrc found for this project."
        }
    }

    override fun getAlignment(): Float = Component.CENTER_ALIGNMENT

    override fun getClickConsumer(): Consumer<MouseEvent> = Consumer { event ->
        val component = event.component ?: return@Consumer
        val service = project.service<DirenvEnvironmentService>()
        val popup = JBPopupMenu()
        if (service.status == DirenvLoadStatus.LOADING) {
            popup.add(JMenuItem("Cancel Direnv Loading").apply {
                addActionListener { service.cancelActiveReload() }
            })
        } else {
            popup.add(JMenuItem("Reload Direnv Environment").apply {
                addActionListener { service.refreshAsync() }
            })
        }
        popup.show(component, event.x, event.y)
    }

    private fun scheduleStalenessCheck() {
        if (disposed) return
        alarm.addRequest({
            if (!disposed) {
                project.service<DirenvEnvironmentService>().checkStaleness()
                scheduleStalenessCheck()
            }
        }, 1000)
    }

    private fun scheduleUpdate() {
        if (disposed || project.isDisposed) return
        ApplicationManager.getApplication().invokeLater {
            if (!disposed) statusBar?.updateWidget(ID)
        }
    }

    override fun dispose() {
        disposed = true
        connection?.disconnect()
        connection = null
        alarm.cancelAllRequests()
        statusBar = null
    }
}
