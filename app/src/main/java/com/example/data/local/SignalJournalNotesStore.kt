package com.example.data.local

import android.content.Context

/**
 * Lightweight local store for short manual journal notes attached to closed signals.
 *
 * Kept intentionally separate from Room [VaultDatabase] (v1) so adding notes never
 * requires a database schema bump or risks migrating existing user trade journals.
 */
object SignalJournalNotesStore {
    private const val PREFS_NAME = "signal_journal_notes_v1"
    const val MAX_NOTE_LENGTH = 240

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun sanitize(raw: String): String =
        raw.replace(Regex("[\\r\\n]+"), " ")
            .trim()
            .take(MAX_NOTE_LENGTH)

    fun getNote(context: Context, idempotencyKey: String): String {
        if (idempotencyKey.isBlank()) return ""
        return prefs(context).getString(idempotencyKey, "").orEmpty()
    }

    fun getAllNotes(context: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        prefs(context).all.forEach { (k, v) ->
            if (k.isNotBlank() && v is String && v.isNotBlank()) {
                out[k] = v
            }
        }
        return out
    }

    fun saveNote(context: Context, idempotencyKey: String, note: String): String {
        if (idempotencyKey.isBlank()) return ""
        val clean = sanitize(note)
        val editor = prefs(context).edit()
        if (clean.isEmpty()) {
            editor.remove(idempotencyKey)
        } else {
            editor.putString(idempotencyKey, clean)
        }
        editor.apply()
        return clean
    }

    fun deleteNote(context: Context, idempotencyKey: String) {
        if (idempotencyKey.isBlank()) return
        prefs(context).edit().remove(idempotencyKey).apply()
    }

    fun exportNotesJson(context: Context): String {
        val all = getAllNotes(context)
        if (all.isEmpty()) return ""
        val obj = org.json.JSONObject()
        all.forEach { (k, v) -> obj.put(k, sanitize(v)) }
        return obj.toString()
    }

    fun importNotesJson(context: Context, rawJson: String): Int {
        if (rawJson.isBlank()) return 0
        return runCatching {
            val obj = org.json.JSONObject(rawJson)
            val editor = prefs(context).edit()
            var imported = 0
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.isBlank() || key.length > 128) continue
                val clean = sanitize(obj.optString(key, ""))
                if (clean.isNotEmpty()) {
                    editor.putString(key, clean)
                    imported++
                }
            }
            editor.apply()
            imported
        }.getOrDefault(0)
    }

    fun pruneOrphanNotes(context: Context, validKeys: Set<String>): Int {
        val sp = prefs(context)
        val orphanKeys = sp.all.keys.filter { it.isNotBlank() && it !in validKeys }
        if (orphanKeys.isEmpty()) return 0
        val editor = sp.edit()
        orphanKeys.forEach { editor.remove(it) }
        editor.apply()
        return orphanKeys.size
    }
}
