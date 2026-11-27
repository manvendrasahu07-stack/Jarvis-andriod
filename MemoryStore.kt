package com.jarvis.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Facts JARVIS may keep. Only written after the user taps Allow. Stored in app-private storage. */
class MemoryStore(context: Context) {
    private val file = File(context.filesDir, "memory.json")

    fun all(): List<String> = try {
        val a = JSONArray(file.readText())
        List(a.length()) { a.getString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    fun add(fact: String) {
        val list = all().toMutableList()
        if (fact.isNotBlank() && fact !in list) {
            list.add(fact.trim())
            file.writeText(JSONArray(list).toString())
        }
    }

    fun remove(fact: String) {
        file.writeText(JSONArray(all().filter { it != fact }).toString())
    }

    /** Removes every entry containing [text] (case-insensitive). Returns how many were removed. */
    fun removeMatching(text: String): Int {
        val before = all()
        val after = before.filter { !it.contains(text, ignoreCase = true) }
        file.writeText(JSONArray(after).toString())
        return before.size - after.size
    }
}

/** Recent conversation turns (role "user" or "assistant", plain text), kept so context survives restarts. */
class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "history.json")

    fun load(): List<Pair<String, String>> = try {
        val a = JSONArray(file.readText())
        List(a.length()) {
            val o = a.getJSONObject(it)
            o.getString("r") to o.getString("t")
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(turns: List<Pair<String, String>>) {
        val a = JSONArray()
        turns.forEach { a.put(JSONObject().put("r", it.first).put("t", it.second)) }
        file.writeText(a.toString())
    }
}
