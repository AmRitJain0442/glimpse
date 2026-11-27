package ai.glimpse.agent

/** One action, in speakable form, with an optional undo inside its window (PRD §5.1). */
data class JournalEntry(
    val id: Long,
    val atMs: Long,
    val spoken: String,
    val undoWindowMs: Long = 0,
    val undo: (suspend () -> Boolean)? = null,
)

/**
 * Undo journal: "What did I just do?" replays it; "undo" works within the entry's window
 * wherever the target app supports it. Spends are never undoable here (they are T2).
 */
class UndoJournal(private val clockMs: () -> Long = System::currentTimeMillis, private val capacity: Int = 50) {
    private val entries = ArrayDeque<JournalEntry>()
    private var nextId = 1L

    @Synchronized
    fun record(spoken: String, undoWindowMs: Long = 0, undo: (suspend () -> Boolean)? = null): JournalEntry {
        val e = JournalEntry(nextId++, clockMs(), spoken, undoWindowMs, undo)
        entries.addLast(e)
        while (entries.size > capacity) entries.removeFirst()
        return e
    }

    @Synchronized
    fun recent(n: Int = 3): List<JournalEntry> = entries.toList().takeLast(n).asReversed()

    fun whatDidIJustDo(): String {
        val r = recent(3)
        if (r.isEmpty()) return "Nothing yet."
        return r.joinToString(". Before that, ") { it.spoken.trimEnd('.') } + "."
    }

    suspend fun undoLast(): String {
        val last = synchronized(this) { entries.lastOrNull() } ?: return "There's nothing to undo."
        val undo = last.undo ?: return "I can't undo \"${last.spoken.trimEnd('.')}\" from here."
        if (clockMs() - last.atMs > last.undoWindowMs) return "It's too late to undo that. ${last.spoken}"
        return if (undo()) {
            synchronized(this) { entries.remove(last) }
            "Undone: ${last.spoken.trimEnd('.')}."
        } else "The app didn't let me undo that."
    }
}
