package com.example.mycompose.hello.ui

import java.util.concurrent.CopyOnWriteArrayList

object KotlinBugTracker {
    private val activeBugs = CopyOnWriteArrayList<String>()

    fun report(tag: String, err: Throwable?) {
        if (err == null) return
        val frame = err.stackTrace.firstOrNull { it.className.contains("com.example.mycompose.hello") }
            ?: err.stackTrace.firstOrNull()
        val loc = if (frame != null) "${frame.fileName ?: frame.className.substringAfterLast('.')}:${frame.lineNumber}" else tag
        val msg = "Kotlin: $loc -> ${(err.message ?: err.javaClass.simpleName).take(75)}"
        if (!activeBugs.contains(msg)) {
            if (activeBugs.size >= 8) activeBugs.removeAt(0)
            activeBugs.add(msg)
        }
    }

    fun clearResolved(tagOrFile: String) {
        activeBugs.removeAll { it.contains(tagOrFile, ignoreCase = true) }
    }

    fun clearAll() {
        activeBugs.clear()
    }

    fun list(): List<String> = activeBugs.toList()
}
