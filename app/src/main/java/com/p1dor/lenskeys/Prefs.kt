package com.p1dor.lenskeys

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Style(val name: String, val light: Boolean, val top: Int, val bottom: Int, val line: Int, val orb: Int, val photo: Boolean = false)

private fun c(v: Long) = v.toInt()

val STYLES = listOf(
    Style("Графит", false, c(0xFF23262E), c(0xFF0B0C10), c(0x30FFFFFF), c(0xFF3A6EA8)),
    Style("Жемчуг", true, c(0xFFF4F5F8), c(0xFFC9CED9), c(0x99FFFFFF), c(0xFF9DB7E8)),
    Style("Океан", false, c(0xFF0D3B66), c(0xFF061423), c(0x3864D8FF), c(0xFF0FA3B1)),
    Style("Чёрный", false, c(0xFF050506), c(0xFF000000), c(0x26FFFFFF), c(0xFF202738)),
    Style("Моё фото", false, c(0xFF23262E), c(0xFF0B0C10), c(0x30FFFFFF), c(0xFF3A6EA8), true),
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

    val style get() = STYLES[int("theme", 0).coerceIn(0, STYLES.size - 1)]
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
