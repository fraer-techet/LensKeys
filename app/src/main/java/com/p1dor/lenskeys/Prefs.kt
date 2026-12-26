package com.p1dor.lenskeys

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

data class Theme(val name: String, val bg: Int, val blobs: IntArray, val key: Int, val text: Int)

val THEMES = listOf(
    Theme("Полночь", Color.rgb(14, 18, 36), intArrayOf(0xFF5B6CFF.toInt(), 0xFF00C2FF.toInt(), 0xFFB455FF.toInt()), Color.WHITE, Color.WHITE),
    Theme("Аврора", Color.rgb(6, 30, 34), intArrayOf(0xFF00E6A8.toInt(), 0xFF2A7BFF.toInt(), 0xFF7CFFCB.toInt()), Color.WHITE, Color.WHITE),
    Theme("Закат", Color.rgb(40, 14, 30), intArrayOf(0xFFFF5E8A.toInt(), 0xFFFFA24C.toInt(), 0xFF8E4BFF.toInt()), Color.WHITE, Color.WHITE),
    Theme("Иней", Color.rgb(224, 231, 242), intArrayOf(0xFF9EC5FF.toInt(), 0xFFFFC4DD.toInt(), 0xFFB8F1E0.toInt()), Color.WHITE, Color.rgb(20, 24, 38)),
    Theme("AMOLED", Color.BLACK, intArrayOf(0xFF1B2A55.toInt(), 0xFF101018.toInt(), 0xFF2B1245.toInt()), Color.WHITE, Color.WHITE),
)

class Prefs(c: Context) {
    val sp = c.getSharedPreferences("lk", Context.MODE_PRIVATE)
    fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    fun int(k: String, d: Int) = sp.getInt(k, d)
    fun str(k: String, d: String) = sp.getString(k, d) ?: d
    fun put(k: String, v: Any) {
        val e = sp.edit()
        when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); else -> e.putString(k, v.toString()) }
        e.apply()
    }

    val theme get() = THEMES[int("theme", 0).coerceIn(0, THEMES.size - 1)]
    val accent get() = ACCENTS[int("accent", 0).coerceIn(0, ACCENTS.size - 1)].second
    var langs: List<String>
        get() = str("langs", "ru,en").split(",").filter { it in LAYOUTS }.ifEmpty { listOf("ru") }
        set(v) = put("langs", v.joinToString(","))

    fun list(k: String): MutableList<String> {
        val a = JSONArray(str(k, "[]"))
        return MutableList(a.length()) { a.getString(it) }
    }
    fun saveList(k: String, l: List<String>) = put(k, JSONArray(l).toString())

    fun snippets(): Map<String, String> {
        val o = JSONObject(str("snippets", """{"спс":"Спасибо!","омв":"On my way"}"""))
        return o.keys().asSequence().associateWith { o.getString(it) }
    }
    fun addSnippet(k: String, v: String) =
        put("snippets", JSONObject(snippets() + (k.lowercase() to v)).toString())

    companion object {
        val ACCENTS = listOf(
            "Голубой" to 0xFF4DC3FF.toInt(), "Фиолетовый" to 0xFF9B7BFF.toInt(), "Розовый" to 0xFFFF6FA5.toInt(),
            "Мятный" to 0xFF3DDFB0.toInt(), "Янтарный" to 0xFFFFB84D.toInt(),
        )
    }
}
