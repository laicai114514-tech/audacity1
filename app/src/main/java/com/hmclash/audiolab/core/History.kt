package com.hmclash.audiolab.core

import java.util.IdentityHashMap

/** Undo/redo of whole-project snapshots. Projects are immutable and share Pcm buffers, so a snapshot is cheap. */
class History(private val maxBytes: Long = 384L * 1024 * 1024, private val maxCount: Int = 60) {
    class Entry(val project: Project, val selStart: Int, val selEnd: Int)

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Call with the state as it was BEFORE an edit. */
    fun push(before: Entry) {
        undoStack.addLast(before)
        redoStack.clear()
        trim()
    }

    fun undo(current: Entry): Entry? {
        val e = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return e
    }

    fun redo(current: Entry): Entry? {
        val e = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return e
    }

    fun clear() { undoStack.clear(); redoStack.clear() }

    /** Distinct buffers only: unchanged tracks are shared between snapshots and must be counted once. */
    private fun bytes(): Long {
        val seen = IdentityHashMap<Pcm, Boolean>()
        var total = 0L
        for (e in undoStack) for (t in e.project.tracks) if (seen.put(t.pcm, true) == null) total += t.pcm.byteSize
        for (e in redoStack) for (t in e.project.tracks) if (seen.put(t.pcm, true) == null) total += t.pcm.byteSize
        return total
    }

    private fun trim() {
        while (undoStack.size > maxCount) undoStack.removeFirstOrNull()
        while (undoStack.size > 1 && bytes() > maxBytes) undoStack.removeFirstOrNull()
    }
}
