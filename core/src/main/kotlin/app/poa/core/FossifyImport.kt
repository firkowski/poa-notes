package app.poa.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class ImportedNote(val title: String, val markdown: String)

/** [locked] notes are skipped: the export carries their text, but silently unlocking them would be rude. */
data class ImportResult(val notes: List<ImportedNote>, val locked: Int, val linkedFiles: Int)

/** Reads the JSON written by "Export notes" in Fossify Notes (and Simple Notes, its ancestor). */
object FossifyImport {
    fun parse(json: String): ImportResult? {
        val root = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return null
        var locked = 0
        var linked = 0
        val notes = ArrayList<ImportedNote>()
        for (element in root) {
            val note = element as? JsonObject ?: return null
            val title = note.string("title") ?: return null
            val value = note.string("value").orEmpty()
            when {
                (note.string("protectionType")?.toIntOrNull() ?: -1) >= 0 -> locked++
                // The text of these lives in a separate file, not in the export.
                !note.string("path").isNullOrEmpty() && value.isEmpty() -> linked++
                else -> {
                    val type = note.string("type")
                    val checklist = type == "TYPE_CHECKLIST" || type == "1"
                    notes += ImportedNote(title, if (checklist) checklist(value) ?: value else value)
                }
            }
        }
        return ImportResult(notes, locked, linked)
    }

    private fun checklist(value: String): String? {
        if (value.isBlank()) return ""
        val tasks = runCatching { Json.parseToJsonElement(value) as? JsonArray }.getOrNull() ?: return null
        return tasks.filterIsInstance<JsonObject>().joinToString("") { task ->
            val done = task["isDone"]?.jsonPrimitive?.booleanOrNull == true
            "- [${if (done) "x" else " "}] ${task.string("title").orEmpty().replace('\n', ' ')}\n"
        }
    }

    private fun JsonObject.string(key: String) = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
}
