package com.notlebedev.direnv.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@State(name = "DirenvSettings", storages = [Storage("direnv.xml")])
@Service(Service.Level.APP)
class DirenvSettings : PersistentStateComponent<DirenvSettings.State> {
    data class State(
        var searchParents: Boolean = false,
        var syncToolSettings: Boolean = true,
        var direnvExecutable: String = "",
    )

    private var current = State()

    override fun getState(): State = current

    override fun loadState(state: State) {
        current = state
    }

    var searchParents: Boolean
        get() = current.searchParents
        set(value) {
            current.searchParents = value
        }

    var syncToolSettings: Boolean
        get() = current.syncToolSettings
        set(value) {
            current.syncToolSettings = value
        }

    var direnvExecutable: String
        get() = current.direnvExecutable
        set(value) {
            current.direnvExecutable = value
        }

    companion object {
        fun getInstance(): DirenvSettings =
            ApplicationManager.getApplication().getService(DirenvSettings::class.java)
    }
}
