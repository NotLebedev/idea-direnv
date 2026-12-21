package com.notlebedev.direnv.service

import com.intellij.util.messages.Topic

fun interface DirenvEnvironmentListener {
    fun stateChanged()
}

val DIRENV_ENVIRONMENT_TOPIC: Topic<DirenvEnvironmentListener> =
    Topic.create("DirenvEnvironment", DirenvEnvironmentListener::class.java)
