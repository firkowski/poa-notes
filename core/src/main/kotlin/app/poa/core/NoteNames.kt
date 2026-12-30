package app.poa.core

/** File naming rules that work on Android, Linux and inside Obsidian links. */
object NoteNames {
    const val EXTENSION = ".md"
    private const val MAX_BYTES = 180
    private val forbidden = Regex("[\\\\/:*?\"<>|#^\\[\\]\\p{Cntrl}]")
    private val syncConflict = Regex("\\.sync-conflict-\\d{8}-\\d{6}(-[A-Z0-9]{7})?")

    /** Turns whatever was typed into a safe file name without extension, or null if nothing is left. */
    fun sanitize(title: String): String? {
        var name = title.replace(forbidden, " ").replace(Regex("\\s+"), " ")
            .trim().trimStart('.').trimEnd('.', ' ').trim()
        while (name.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            val end = if (name.last().isLowSurrogate()) 2 else 1
            name = name.dropLast(end)
        }
        return name.trim().ifEmpty { null }
    }

    /** Adds " 2", " 3"… until the name is free. Case-insensitive, as Android's storage is. */
    fun unique(name: String, existing: Collection<String>): String {
        val taken = existing.mapTo(HashSet()) { it.lowercase() }
        if ((name + EXTENSION).lowercase() !in taken) return name
        var n = 2
        while (("$name $n$EXTENSION").lowercase() in taken) n++
        return "$name $n"
    }

    fun isNote(fileName: String) =
        !fileName.startsWith(".") && fileName.endsWith(EXTENSION, ignoreCase = true)

    fun isSyncConflict(fileName: String) = syncConflict.containsMatchIn(fileName)

    fun title(path: String): String {
        val file = path.substringAfterLast('/')
        val bare = if (file.endsWith(EXTENSION, ignoreCase = true)) file.dropLast(EXTENSION.length) else file
        return bare.replace(syncConflict, "")
    }

    fun folder(path: String): String = path.substringBeforeLast('/', "")

    fun join(folder: String, file: String) = if (folder.isEmpty()) file else "$folder/$file"

    /**
     * Finds the note a `[[wikilink]]` points at: exact path first, then file name anywhere in the
     * vault, preferring the linking note's own folder and then the shallowest match.
     */
    fun resolveLink(target: String, from: String, all: Collection<String>): String? {
        val wanted = target.substringBefore('#').substringBefore('^').trim().removePrefix("/")
        if (wanted.isEmpty()) return null
        val file = if (wanted.endsWith(EXTENSION, ignoreCase = true)) wanted else wanted + EXTENSION
        all.firstOrNull { it.equals(file, ignoreCase = true) }?.let { return it }
        return all.filter { it.endsWith("/$file", ignoreCase = true) }
            .minWithOrNull(compareBy({ folder(it) != folder(from) }, { path -> path.count { it == '/' } }, { it }))
    }
}
