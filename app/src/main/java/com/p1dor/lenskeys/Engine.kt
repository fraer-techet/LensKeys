package com.p1dor.lenskeys

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min

/** Словари, подсказки, автокоррекция, свайп. Всё локально. */
class Engine(private val c: Context) {
    private val dicts = ConcurrentHashMap<String, Map<String, Int>>()
    private val userFile = File(c.filesDir, "user.tsv")
    private val bigramFile = File(c.filesDir, "bigrams.tsv")
    private val user = ConcurrentHashMap<String, Int>()
    private val bigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    init {
        if (userFile.exists()) userFile.forEachLine {
            val p = it.split('\t'); if (p.size == 2) user[p[0]] = p[1].toIntOrNull() ?: 1
        }
        if (bigramFile.exists()) bigramFile.forEachLine {
            val p = it.split('\t')
            if (p.size == 3) bigrams.getOrPut(p[0]) { ConcurrentHashMap() }[p[1]] = p[2].toIntOrNull() ?: 1
        }
    }

    /** Вызывать из фонового потока */
    fun load(lang: String) {
        if (dicts.containsKey(lang)) return
        val map = HashMap<String, Int>()
        fun add(line: String) {
            val p = line.trim().split(' ', '\t')
            val w = p[0].lowercase()
            if (w.isNotEmpty() && !w.startsWith("#")) map[w] = maxOf(map[w] ?: 0, p.getOrNull(1)?.toIntOrNull() ?: 2)
        }
        // ранжированный список: чем выше в файле, тем частотнее
        runCatching {
            val top = c.assets.open("$lang.txt").bufferedReader().readText().split(Regex("\\s+")).filter { it.isNotEmpty() }
            top.forEachIndexed { i, w -> add("$w ${10 + (top.size - i) * 2}") }
        }
        runCatching { c.assets.open("${lang}_full.txt").bufferedReader().forEachLine(action = ::add) }
        File(c.filesDir, "import_$lang.txt").takeIf { it.exists() }?.forEachLine(action = ::add)
        dicts[lang] = map
    }

    fun reload() = dicts.clear()

    fun known(w: String, lang: String) = w.lowercase().let { user[it] != null && user[it]!! > 1 || dicts[lang]?.containsKey(it) == true }

    private fun freq(w: String, lang: String) = (dicts[lang]?.get(w) ?: 0) + (user[w] ?: 0) * 40

    private fun alphabet(lang: String) = LAYOUTS[lang]!!.rows.joinToString("") + "ёъ'-"

    private fun words(lang: String): Sequence<String> {
        val a = alphabet(lang)
        return (dicts[lang]?.keys.orEmpty().asSequence() + user.keys.asSequence().filter { k -> (user[k] ?: 0) > 1 && dicts[lang]?.containsKey(k) != true && k.all { it in a } })
    }

    /** Позиции клавиш: строка*100 + столбец */
    private val positions = ConcurrentHashMap<String, Map<Char, Int>>()

    /** Соседние клавиши стоят дешевле при замене */
    private fun near(a: Char, b: Char, lang: String): Boolean {
        val m = positions.getOrPut(lang) {
            LAYOUTS[lang]!!.rows.flatMapIndexed { r, s -> s.mapIndexed { i, ch -> ch to r * 100 + i } }.toMap()
        }
        val x = m[a] ?: return false
        val y = m[b] ?: return false
        return abs(x / 100 - y / 100) <= 1 && abs(x % 100 - y % 100) <= 1
    }

    /** Дамерау–Левенштейн с весами */
    private fun distance(a: String, b: String, lang: String): Float {
        val d = Array(a.length + 1) { FloatArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i.toFloat()
        for (j in 0..b.length) d[0][j] = j.toFloat()
        for (i in 1..a.length) for (j in 1..b.length) {
            val x = a[i - 1]; val y = b[j - 1]
            val sub = when {
                x == y -> 0f
                x == 'е' && y == 'ё' -> 0.1f
                near(x, y, lang) -> 0.6f
                else -> 1f
            }
            d[i][j] = minOf(d[i - 1][j] + 1f, d[i][j - 1] + 1f, d[i - 1][j - 1] + sub)
            if (i > 1 && j > 1 && x == b[j - 2] && a[i - 2] == y) d[i][j] = min(d[i][j], d[i - 2][j - 2] + 0.7f)
        }
        return d[a.length][b.length]
    }

    data class Result(val words: List<String>, val correction: String?)

    fun suggest(typed: String, prev: String, lang: String): Result {
        if (typed.isEmpty()) {
            val next = bigrams[prev.lowercase()]?.entries?.sortedByDescending { it.value }?.take(3)?.map { it.key }.orEmpty()
            return Result(next, null)
        }
        val low = typed.lowercase()
        val context = bigrams[prev.lowercase()]
        val scored = ArrayList<Pair<String, Float>>()
        var best: String? = null
        var bestScore = -99f
        for (w in words(lang)) {
            val boost = ln(freq(w, lang) + 1f) * 0.12f + (context?.get(w) ?: 0).coerceAtMost(5) * 0.15f
            if (w != low && w.startsWith(low)) scored += w to boost - 0.15f * (w.length - low.length).coerceAtMost(6)
            if (low.length < 3 || abs(w.length - low.length) > 2) continue
            if (w[0] != low[0] && !near(w[0], low[0], lang) && w.getOrNull(1) != low[0]) continue
            val dist = distance(low, w, lang)
            val limit = if (low.length < 5) 1.0f else 1.7f
            if (w == low || dist > limit) continue
            val s = boost - dist
            scored += w to s
            if (s > bestScore) { bestScore = s; best = w }
        }
        val list = scored.sortedByDescending { it.second }.map { it.first }.distinct().take(3).map { matchCase(typed, it) }
        // маленький словарь исправлял бы нормальные слова, поэтому только с большим
        val correction = if (known(low, lang) || (dicts[lang]?.size ?: 0) < 20_000) null else best?.let { matchCase(typed, it) }
        return Result(list, correction)
    }

    fun matchCase(src: String, w: String) = when {
        src.length > 1 && src.all { !it.isLetter() || it.isUpperCase() } -> w.uppercase()
        src.firstOrNull()?.isUpperCase() == true -> w.replaceFirstChar { it.uppercase() }
        else -> w
    }

    private fun resample(p: List<Pair<Float, Float>>, n: Int = 32): List<Pair<Float, Float>> {
        val len = FloatArray(p.size)
        for (i in 1 until p.size) len[i] = len[i - 1] + hypot(p[i].first - p[i - 1].first, p[i].second - p[i - 1].second)
        var j = 1
        return List(n) { k ->
            val t = len.last() * k / (n - 1)
            while (j < p.size - 1 && len[j] < t) j++
            val seg = (len[j] - len[j - 1]).coerceAtLeast(0.001f)
            val f = ((t - len[j - 1]) / seg).coerceIn(0f, 1f)
            (p[j - 1].first + (p[j].first - p[j - 1].first) * f) to (p[j - 1].second + (p[j].second - p[j - 1].second) * f)
        }
    }

    /** path и centers в пикселях, keyW — ширина клавиши */
    fun swipe(path: List<Pair<Float, Float>>, centers: Map<Char, Pair<Float, Float>>, keyW: Float, lang: String): List<String> {
        if (path.size < 3) return emptyList()
        fun d(a: Pair<Float, Float>, b: Pair<Float, Float>) = hypot(a.first - b.first, a.second - b.second)
        val drawn = resample(path)
        val starts = centers.filter { d(it.value, path.first()) < keyW * 1.3f }.keys
        val ends = centers.filter { d(it.value, path.last()) < keyW * 1.5f }.keys
        val out = ArrayList<Pair<String, Float>>()
        fun key(c: Char) = if (c == 'ё') 'е' else if (c == 'ъ') 'ь' else c
        for (w in words(lang)) {
            if (w.length < 2 || key(w.first()) !in starts || key(w.last()) !in ends) continue
            val ideal = ArrayList<Pair<Float, Float>>()
            var prev = ' '
            var ok = true
            for (ch in w) {
                val k = key(ch)
                if (k == prev) continue
                prev = k
                val pt = centers[k]
                if (pt == null) { ok = false; break }
                ideal += pt
            }
            if (!ok || ideal.size < 2) continue
            val r = resample(ideal)
            var sum = 0f
            for (i in r.indices) sum += d(r[i], drawn[i])
            val score = sum / r.size / keyW - ln(freq(w, lang) + 1f) * 0.09f
            if (sum / r.size < keyW * 1.3f) out += w to score
        }
        return out.sortedBy { it.second }.take(4).map { it.first }
    }

    fun learn(word: String, prev: String) {
        val w = word.lowercase()
        if (w.length < 2 || !w.all { it.isLetter() || it == '-' || it == '\'' }) return
        user[w] = (user[w] ?: 0) + 1
        if (prev.isNotEmpty()) {
            val m = bigrams.getOrPut(prev.lowercase()) { ConcurrentHashMap() }
            m[w] = (m[w] ?: 0) + 1
        }
    }

    fun save() {
        userFile.writeText(user.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        bigramFile.writeText(bigrams.entries.flatMap { a -> a.value.map { "${a.key}\t${it.key}\t${it.value}" } }.joinToString("\n"))
    }

    fun forget() { user.clear(); bigrams.clear(); userFile.delete(); bigramFile.delete() }
}

/** Калькулятор в строке подсказок: "2+2*3" -> "8" */
object Calc {
    private val tail = Regex("""(\d+(?:[.,]\d+)?(?:\s*[-+*/×÷]\s*\d+(?:[.,]\d+)?)+)\s*=?$""")
    fun eval(text: String): String? {
        val e = tail.find(text)?.groupValues?.get(1) ?: return null
        val tokens = Regex("""\d+(?:[.,]\d+)?|[-+*/×÷]""").findAll(e).map { it.value }.toList()
        val nums = ArrayList<Double>()
        nums += tokens[0].replace(',', '.').toDouble()
        val ops = ArrayList<String>()
        var i = 1
        while (i + 1 < tokens.size) {
            val op = tokens[i]; val n = tokens[i + 1].replace(',', '.').toDouble()
            when (op) {
                "*", "×" -> nums[nums.lastIndex] = nums.last() * n
                "/", "÷" -> nums[nums.lastIndex] = nums.last() / n
                else -> { ops += op; nums += n }
            }
            i += 2
        }
        var r = nums[0]
        ops.forEachIndexed { k, o -> if (o == "+") r += nums[k + 1] else r -= nums[k + 1] }
        if (!r.isFinite()) return null
        return if (r == Math.rint(r) && abs(r) < 1e15) r.toLong().toString()
        else "%.6f".format(java.util.Locale.US, r).trimEnd('0').trimEnd('.')
    }
}
