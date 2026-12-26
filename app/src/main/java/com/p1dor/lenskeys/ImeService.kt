package com.p1dor.lenskeys

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.util.concurrent.Executors

class ImeService : InputMethodService(), KeyHost, Voice.Callback {
    private lateinit var prefs: Prefs
    private lateinit var engine: Engine
    private lateinit var voice: Voice
    private var view: KeyboardView? = null
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var generation = 0
    private var swipeHold = 0L

    private class Chip(val text: String, val replace: Int, val insert: String)
    private var chips = listOf<Chip>()
    private var undo: Pair<String, String>? = null // (вставлено, было)
    private var autoSpace = false
    private var private_ = false
    private var noSuggest = false
    private var dictSeen = 0
    private var forgetSeen = 0

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { captureClip() }
    private val clipboard get() = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this); engine = Engine(this); voice = Voice(this, prefs, this)
        dictSeen = prefs.int("dict", 0); forgetSeen = prefs.int("forget", 0)
        clipboard.addPrimaryClipChangedListener(clipListener)
    }

    override fun onDestroy() {
        clipboard.removePrimaryClipChangedListener(clipListener)
        voice.stop(); io.shutdown()
        super.onDestroy()
    }

    override fun onCreateInputView(): View = KeyboardView(this, prefs, this).also { view = it }
    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val v = view ?: return
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val password = (cls == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        private_ = password || info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        noSuggest = password || (cls == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI))
        v.enterLabel = when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> "🔍"
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_GO -> "→"
            else -> "⏎"
        }
        v.panel = Panel.KEYS
        v.reload()
        v.symbols = if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) 1 else 0
        undo = null; autoSpace = false
        // изменения из настроек: новый словарь или сброс обучения
        if (prefs.int("dict", 0) != dictSeen) { dictSeen = prefs.int("dict", 0); engine.reload() }
        if (prefs.int("forget", 0) != forgetSeen) { forgetSeen = prefs.int("forget", 0); engine.forget() }
        val langs = prefs.langs
        io.execute { langs.forEach(engine::load) }
        applyBlur()
        captureClip()
        autoCaps(); refresh()
    }

    private fun applyBlur() {
        if (Build.VERSION.SDK_INT < 31) return
        val w = window?.window ?: return
        w.setBackgroundDrawable(ColorDrawable(0))
        w.setBackgroundBlurRadius(if (prefs.bool("blur", true)) 80 else 0)
    }

    override fun onFinishInputView(finishing: Boolean) {
        voice.stop()
        currentInputConnection?.finishComposingText()
        view?.listening = false
        io.execute { engine.save() }
        super.onFinishInputView(finishing)
    }

    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce)
        if (!voice.active && System.currentTimeMillis() > swipeHold) refresh()
    }

    // ---------- текст ----------

    private fun before(n: Int = 64) = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString().orEmpty()
    private fun isWordChar(c: Char) = c.isLetter() || c == '\'' || c == '-'
    private fun currentWord(s: String) = s.takeLastWhile(::isWordChar)
    private fun prevWord(s: String) = s.dropLast(currentWord(s).length).trimEnd(' ').takeLastWhile(::isWordChar)

    private fun autoCaps() {
        val v = view ?: return
        if (v.shift == 2 || !prefs.bool("autocaps", true)) return
        val type = currentInputEditorInfo?.inputType ?: return
        v.shift = if (currentInputConnection?.getCursorCapsMode(type) ?: 0 != 0) 1 else 0
    }

    private fun refresh() {
        val v = view ?: return
        val gen = ++generation
        if (noSuggest || !prefs.bool("suggest", true)) { chips = emptyList(); v.suggestions = emptyList(); return }
        val text = before()
        val word = currentWord(text)
        val prev = prevWord(text)
        val lang = v.lang
        val snippets = prefs.snippets()
        val others = prefs.langs.filter { it != lang }
        io.execute {
            val out = ArrayList<Chip>()
            val calc = Calc.eval(text)
            if (calc != null) out += Chip("= $calc", 0, if (text.trimEnd().endsWith("=")) calc else "=$calc")
            snippets[word.lowercase()]?.let { out += Chip(it, word.length, it) }
            if (word.isNotEmpty() && !engine.known(word, lang)) {
                LayoutFix.convert(word)?.let { f ->
                    if (others.any { engine.known(f, it) }) out += Chip("⇄ $f", word.length, "$f ")
                }
            }
            val r = engine.suggest(word, prev, lang)
            val words = ArrayList<String>()
            if (r.correction != null) { words += r.correction; words += word }
            words += r.words
            words.distinct().forEach { out += Chip(if (it == word) "«$it»" else it, word.length, "$it ") }
            ui.post {
                if (gen != generation) return@post
                chips = out.take(3)
                view?.suggestions = chips.map { it.text }
            }
        }
    }

    /** автокоррекция и обучение перед разделителем */
    private fun finishWord(): Boolean {
        val ic = currentInputConnection ?: return false
        val v = view ?: return false
        if (noSuggest) return false
        val text = before()
        val word = currentWord(text)
        if (word.isEmpty()) return false
        var final = word
        if (prefs.bool("autocorrect", true)) engine.suggest(word, prevWord(text), v.lang).correction?.let { final = it }
        if (final != word) { ic.deleteSurroundingText(word.length, 0); ic.commitText(final, 1) }
        if (!private_) engine.learn(final, prevWord(text))
        return final != word
    }

    override fun onText(s: String) {
        val ic = currentInputConnection ?: return
        stopVoice()
        undo = null
        if (s.length == 1 && s[0] in ".,!?;:") {
            ic.beginBatchEdit()
            if (autoSpace && before(1) == " ") { ic.deleteSurroundingText(1, 0); ic.commitText("$s ", 1) }
            else { finishWord(); ic.commitText(s, 1) }
            ic.endBatchEdit()
        } else ic.commitText(s, 1)
        autoSpace = false
        autoCaps(); refresh()
    }

    override fun onSpace() {
        val ic = currentInputConnection ?: return
        stopVoice()
        val text = before(3)
        ic.beginBatchEdit()
        if (prefs.bool("doublespace", true) && text.length >= 2 && text.last() == ' ' && text[text.length - 2].isLetterOrDigit()) {
            ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1); undo = null
        } else {
            val word = currentWord(before())
            val changed = finishWord()
            undo = if (changed) (currentWord(before()) + " ") to word else null
            ic.commitText(" ", 1)
        }
        ic.endBatchEdit()
        autoSpace = false
        if (view?.symbols != 0 && currentInputEditorInfo?.inputType?.and(InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) view?.symbols = 0
        autoCaps(); refresh()
    }

    override fun onDelete(word: Boolean) {
        val ic = currentInputConnection ?: return
        stopVoice()
        val u = undo
        undo = null; autoSpace = false
        if (u != null && !word && before().endsWith(u.first)) {
            // backspace сразу после автозамены возвращает исходное слово
            ic.deleteSurroundingText(u.first.length, 0)
            ic.commitText(u.second, 1)
            if (!private_) repeat(2) { engine.learn(u.second, "") }
        } else if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
        } else if (word) {
            val t = before(100)
            val trimmed = t.trimEnd()
            var n = t.length - trimmed.length + trimmed.takeLastWhile { !it.isWhitespace() }.length
            if (n == 0) n = 1
            ic.deleteSurroundingText(n, 0)
        } else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        autoCaps(); refresh()
    }

    override fun onEnter() {
        stopVoice()
        finishWord()
        undo = null
        val info = currentInputEditorInfo
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        ) currentInputConnection?.performEditorAction(action)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        autoCaps()
    }

    override fun onCursor(dir: Int) {
        undo = null
        sendDownUpKeyEvents(if (dir > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
    }

    override fun onSwipe(path: List<Pair<Float, Float>>, centers: Map<Char, Pair<Float, Float>>, keyW: Float) {
        val ic = currentInputConnection ?: return
        val v = view ?: return
        stopVoice()
        val lang = v.lang
        val shift = v.shift
        val words = engine.swipe(path, centers, keyW, lang)
        if (words.isEmpty()) return
        fun cased(w: String) = when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercase() }; else -> w }
        val text = before()
        val space = if (text.isNotEmpty() && !text.last().isWhitespace() && text.last() !in "([{\"«") " " else ""
        val main = cased(words[0])
        ic.commitText("$space$main ", 1)
        if (!private_) engine.learn(main, prevWord(text))
        autoSpace = true; undo = null
        if (v.shift == 1) v.shift = 0
        // альтернативы заменяют вставленное слово
        generation++
        chips = words.take(3).map { Chip(cased(it), main.length + 1, cased(it) + " ") }
        v.suggestions = chips.map { it.text }
        swipeHold = System.currentTimeMillis() + 400
    }

    override fun onSuggestion(i: Int) {
        val ic = currentInputConnection ?: return
        val chip = chips.getOrNull(i) ?: return
        val text = before()
        ic.beginBatchEdit()
        if (chip.replace > 0) ic.deleteSurroundingText(chip.replace, 0)
        ic.commitText(chip.insert, 1)
        ic.endBatchEdit()
        if (!private_ && chip.insert.endsWith(" ")) {
            val w = chip.insert.trim()
            engine.learn(w, prevWord(text))
            if (chip.text.startsWith("«")) engine.learn(w, "")
        }
        autoSpace = chip.insert.endsWith(" "); undo = null
        refresh()
    }

    override fun onPaste(s: String) {
        stopVoice()
        currentInputConnection?.commitText(s, 1)
        undo = null; autoSpace = false
    }

    // ---------- инструменты ----------

    override fun onTool(id: String) {
        val v = view ?: return
        when (id) {
            "settings" -> { requestHideSelf(0); startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "clip" -> v.panel = Panel.CLIP
            "emoji" -> v.panel = Panel.EMOJI
            "picker" -> (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            "lang" -> {
                val l = prefs.langs
                v.lang = l[(l.indexOf(v.lang) + 1) % l.size]
                refresh()
            }
            "fix" -> fixLayout()
            "voice" -> { v.panel = Panel.VOICE; startVoice() }
            "mic" -> if (voice.active) voice.finish() else startVoice()
            "abc" -> { stopVoice(); refresh() }
            "ai" -> polish()
        }
    }

    /** «ghbdtn» -> «привет» для выделенного или последнего слова */
    private fun fixLayout() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val source = selected.ifEmpty { before(200).takeLastWhile { !it.isWhitespace() } }
        if (source.isEmpty()) return
        val fixed = source.split(" ").joinToString(" ") { if (it.isEmpty()) it else LayoutFix.convert(it) ?: it }
        if (selected.isEmpty()) ic.deleteSurroundingText(source.length, 0)
        ic.commitText(fixed, 1)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun polish() {
        val ic = currentInputConnection ?: return
        if (private_) { toast("В приватных полях ИИ отключён"); return }
        stopVoice()
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val source = selected.ifEmpty { before(2000) }
        if (source.isBlank()) return
        toast("Улучшаю…")
        Ai.polish(prefs, source) { result, error ->
            ui.post {
                val now = currentInputConnection ?: return@post
                if (result == null) { toast("ИИ: $error"); return@post }
                // не трогаем, если пользователь уже что-то изменил
                val same = if (selected.isEmpty()) before(2000) == source else now.getSelectedText(0)?.toString() == selected
                if (!same) { toast("Текст изменился — не заменяю"); return@post }
                now.beginBatchEdit()
                if (selected.isEmpty()) now.deleteSurroundingText(source.length, 0)
                now.commitText(result, 1)
                now.endBatchEdit()
            }
        }
    }

    // ---------- буфер ----------

    private fun captureClip() {
        if (!prefs.bool("cliphistory", true) || private_) return
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return
        if (clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
        val s = clip.getItemAt(0)?.text?.toString()?.take(4000) ?: return
        if (s.isBlank()) return
        prefs.saveList("clips", (listOf(s) + prefs.list("clips").filter { it != s }).take(30))
        view?.invalidate()
    }

    // ---------- голос ----------

    private fun startVoice() {
        val v = view ?: return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            v.voiceStatus = "Нужен доступ к микрофону"
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("mic", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        v.voiceText = ""
        v.voiceStatus = "Запускаю микрофон…"
        voice.start(LAYOUTS[v.lang]!!.locale)
    }

    private fun stopVoice() {
        if (!voice.active && view?.listening != true) return
        voice.stop()
        currentInputConnection?.finishComposingText()
        view?.listening = false
        view?.voiceStatus = "Нажми и говори"
    }

    override fun onState(status: String, listening: Boolean) {
        view?.voiceStatus = status
        view?.listening = listening
        if (!listening) currentInputConnection?.finishComposingText()
    }

    override fun onPartial(text: String) {
        view?.voiceText = text
        currentInputConnection?.setComposingText(spaced(text), 1)
    }

    override fun onLevel(level: Float) { view?.voiceLevel = level }

    override fun onFinal(text: String) {
        val ic = currentInputConnection ?: return
        ic.setComposingText("", 1)
        ic.finishComposingText()
        val command = text.lowercase().trim(' ', '.', '!')
        if (command == "удали последнее" || command == "отмени") {
            val last = prefs.str("last_voice", "")
            if (last.isNotEmpty() && before(last.length) == last) ic.deleteSurroundingText(last.length, 0)
            view?.voiceText = "удалено"
            return
        }
        val t = before().trimEnd(' ')
        val cap = t.isEmpty() || t.last() in ".!?\n"
        var out = SpeechText.process(text, prefs.bool("voicecmd", true), cap)
        if (out.isEmpty()) return
        out = spaced(out)
        ic.commitText(out, 1)
        if (!private_) prefs.put("last_voice", out)
        view?.voiceText = out.trim()
    }

    private fun spaced(s: String): String {
        val b = before(1)
        return if (b.isEmpty() || b.last().isWhitespace() || s.isEmpty() || s[0] in ",.!?:;\n") s else " $s"
    }
}
