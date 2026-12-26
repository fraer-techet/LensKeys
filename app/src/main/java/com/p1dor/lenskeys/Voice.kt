package com.p1dor.lenskeys

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Voice(private val c: Context, private val prefs: Prefs, private val cb: Callback) {
    interface Callback {
        fun onState(status: String, listening: Boolean)
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onLevel(level: Float)
    }

    private var rec: SpeechRecognizer? = null
    var active = false
        private set

    fun start(locale: String) {
        if (!SpeechRecognizer.isRecognitionAvailable(c)) {
            cb.onState("Нет службы распознавания речи на устройстве", false); return
        }
        stop()
        active = true
        val r = SpeechRecognizer.createSpeechRecognizer(c)
        rec = r
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, prefs.bool("offline", false))
        if (Build.VERSION.SDK_INT >= 33) intent.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)

        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) = cb.onState("Говори… нажми, чтобы закончить", true)
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) = cb.onLevel(((v + 2f) / 12f).coerceIn(0f, 1f))
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() = cb.onState("Обрабатываю…", true)
            override fun onError(e: Int) {
                if (rec !== r) return
                active = false
                cb.onState(when (e) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет доступа к микрофону — выдай в настройках LensKeys"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Нет сети для распознавания"
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Ничего не услышал — нажми ещё раз"
                    else -> "Ошибка распознавания ($e) — нажми ещё раз"
                }, false)
            }
            override fun onResults(b: Bundle?) {
                if (rec !== r) return
                val s = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                cb.onFinal(s)
                // непрерывная диктовка
                if (active && s.isNotEmpty()) r.startListening(intent) else { active = false; cb.onState("Нажми и говори", false) }
            }
            override fun onPartialResults(b: Bundle?) {
                if (rec !== r) return
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotEmpty() }?.let(cb::onPartial)
            }
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        r.startListening(intent)
    }

    /** доделать текущую фразу и остановиться */
    fun finish() { active = false; rec?.stopListening() }

    fun stop() {
        active = false
        val r = rec
        rec = null
        r?.destroy()
    }
}

/** Локальная «умная обработка» продиктованного */
object SpeechText {
    private val fillers = setOf("э", "ээ", "эээ", "эм", "эмм", "мм", "ммм", "um", "uh", "erm", "hmm")
    private val commands = listOf(
        "вопросительный знак" to "?", "восклицательный знак" to "!", "точка с запятой" to ";",
        "новый абзац" to "\n\n", "новая строка" to "\n", "с новой строки" to "\n",
        "двоеточие" to ":", "многоточие" to "…", "запятая" to ",", "точка" to ".", "тире" to " —",
        "question mark" to "?", "exclamation mark" to "!", "new line" to "\n", "comma" to ",", "period" to ".",
    )

    fun process(raw: String, useCommands: Boolean, capitalize: Boolean): String {
        var words = raw.trim().split(' ').filter { it.isNotEmpty() && it.lowercase().trim(',', '.') !in fillers }
        // убрать заикания "я я пошёл"
        words = words.filterIndexed { i, w -> i == 0 || !w.equals(words[i - 1], true) || w.length > 3 }
        var s = words.joinToString(" ")
        if (useCommands) for ((cmd, mark) in commands) {
            s = s.replace(Regex("(?<![\\p{L}])${Regex.escape(cmd)}(?![\\p{L}])", RegexOption.IGNORE_CASE), Regex.escapeReplacement(mark))
        }
        s = s.replace(Regex(" +([,.!?:;…])"), "$1").replace(Regex(" *\n *"), "\n")
        val out = StringBuilder()
        var cap = capitalize
        for (ch in s) {
            out.append(if (cap && ch.isLetter()) ch.uppercaseChar() else ch)
            if (ch.isLetterOrDigit()) cap = false
            if (ch in ".!?\n") cap = true
        }
        return out.toString()
    }
}

/** Необязательная правка через любой OpenAI-совместимый API */
object Ai {
    fun polish(prefs: Prefs, text: String, done: (String?, String?) -> Unit) {
        Thread {
            try {
                val url = prefs.str("ai_url", "").trimEnd('/')
                require(url.startsWith("https://")) { "Нужен https:// адрес API" }
                val con = URL("$url/chat/completions").openConnection() as HttpURLConnection
                con.connectTimeout = 10_000; con.readTimeout = 30_000; con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json")
                con.setRequestProperty("Authorization", "Bearer ${prefs.str("ai_key", "")}")
                val msg = JSONArray()
                    .put(JSONObject().put("role", "system").put("content",
                        "Исправь орфографию и пунктуацию, убери слова-паразиты. Сохрани смысл, стиль и язык. Верни только исправленный текст."))
                    .put(JSONObject().put("role", "user").put("content", text))
                con.outputStream.use { it.write(JSONObject().put("model", prefs.str("ai_model", "")).put("messages", msg).toString().toByteArray()) }
                check(con.responseCode in 200..299) { "HTTP ${con.responseCode}" }
                val body = con.inputStream.bufferedReader().use { it.readText() }
                val res = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
                done(res, null)
            } catch (e: Exception) {
                done(null, e.message ?: "ошибка сети")
            }
        }.start()
    }
}
