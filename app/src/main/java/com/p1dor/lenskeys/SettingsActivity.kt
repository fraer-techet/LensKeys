package com.p1dor.lenskeys

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.io.File

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var preview: KeyboardView
    private lateinit var box: LinearLayout
    private var importLang = "ru"

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        importLang = state?.getString("lang") ?: "ru"
        preview = KeyboardView(this, prefs, object : KeyHost {})
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(24), dp(16), dp(24)) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(preview, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        build()
        if (intent.getBooleanExtra("mic", false)) askMic()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("lang", importLang)
    }

    private fun card(title: String): LinearLayout {
        box.addView(TextView(this).apply {
            text = title; textSize = 13f; setTextColor(0xFF8E8E93.toInt()); setPadding(dp(16), dp(14), 0, dp(6))
        })
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(0xFF1C1C1E.toInt()) }
        }
        box.addView(c, LinearLayout.LayoutParams(-1, -2))
        return c
    }

    private fun pill(color: Int) = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(color) }

    private fun LinearLayout.button(title: String, action: () -> Unit) =
        addView(TextView(context).apply {
            text = title; textSize = 16f; setTextColor(prefs.accent); gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(46); setOnClickListener { action() }
        })

    private fun LinearLayout.toggle(title: String, key: String, def: Boolean) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52) }
        row.addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(Color.WHITE) },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(GlassSwitch(context, prefs.bool(key, def), prefs.accent) { prefs.put(key, it); preview.reload() })
        addView(row)
    }

    private fun LinearLayout.slider(title: String, key: String, def: Int, min: Int, max: Int) {
        val label = TextView(context).apply {
            text = "$title  ${prefs.int(key, def)}"; textSize = 14f; setTextColor(Color.WHITE); setPadding(0, dp(8), 0, 0)
        }
        addView(label)
        addView(GlassSlider(context, min, max, prefs.int(key, def).coerceIn(min, max), prefs.accent) {
            prefs.put(key, it); label.text = "$title  $it"; preview.reload()
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** ряд «таблеток» вместо диалога */
    private fun LinearLayout.choice(title: String, key: String, names: List<String>) {
        addView(TextView(context).apply { text = title; textSize = 14f; setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(8)) })
        val row = LinearLayout(context)
        fun paint() {
            for (i in 0 until row.childCount) {
                val on = i == prefs.int(key, 0)
                row.getChildAt(i).background = pill(if (on) prefs.accent else 0xFF2C2C2E.toInt())
            }
        }
        names.forEachIndexed { i, name ->
            row.addView(TextView(context).apply {
                text = name; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(dp(16), dp(9), dp(16), dp(9))
                setOnClickListener {
                    prefs.put(key, i)
                    if (key == "accent") build() else paint()
                    preview.reload()
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        paint()
        addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }

    private fun LinearLayout.field(hint: String, key: String, secret: Boolean = false) =
        addView(EditText(context).apply {
            this.hint = hint; setText(prefs.str(key, "")); setSingleLine()
            setTextColor(Color.WHITE); setHintTextColor(0xFF8E8E93.toInt())
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setOnFocusChangeListener { _, focus -> preview.visibility = if (focus) View.GONE else View.VISIBLE }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) { prefs.put(key, s.toString().trim()) }
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            })
        })

    private fun askMic() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun bump(key: String) = prefs.put(key, prefs.int(key, 0) + 1)

    private fun build() {
        box.removeAllViews()
        box.addView(TextView(this).apply { text = "LensKeys"; textSize = 34f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; setPadding(dp(8), dp(16), 0, 0) })

        card("Запуск").apply {
            button("1. Включить клавиатуру") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            button("2. Выбрать LensKeys") {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }
            button("3. Разрешить микрофон") { askMic() }
            addView(EditText(context).apply {
                hint = "Поле для проверки"; setTextColor(Color.WHITE); setHintTextColor(0xFF8E8E93.toInt())
                setOnFocusChangeListener { _, f -> preview.visibility = if (f) View.GONE else View.VISIBLE }
            })
        }

        card("Liquid Glass").apply {
            addView(TextView(context).apply { text = Glass.status; textSize = 12f; setTextColor(0xFF8E8E93.toInt()) })
            slider("Преломление", "refr", 18, 0, 40)
            slider("Толщина кромки", "bevel", 14, 4, 28)
            slider("Дисперсия (радужный край)", "disp", 35, 0, 100)
            slider("Матовость", "frost", 30, 0, 100)
            slider("Белизна стекла", "tint", 18, 0, 60)
            slider("Блики", "spec", 60, 0, 100)
            toggle("Жидкая капля при нажатии", "popup", true)
            slider("Размер капли", "lenssize", 100, 70, 140)
            slider("Увеличение капли", "zoom", 135, 100, 180)
        }

        card("Внешний вид").apply {
            choice("Подложка", "theme", STYLES.map { it.name })
            button("Выбрать своё фото") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 3)
            }
            slider("Затемнение фото, %", "dim", 25, 0, 70)
            choice("Акцент", "accent", Prefs.ACCENTS.map { it.first })
            slider("Скругление", "radius", 14, 4, 30)
            slider("Высота клавиш", "height", 52, 40, 68)
            slider("Отступ снизу", "bottom", 6, 0, 48)
        }

        card("Набор").apply {
            toggle("Подсказки", "suggest", true)
            toggle("Автокоррекция", "autocorrect", true)
            toggle("Свайп-ввод", "swipe", true)
            toggle("Заглавные автоматически", "autocaps", true)
            toggle("Два пробела = точка", "doublespace", true)
            toggle("Цифровой ряд", "numbers", false)
            toggle("История буфера", "cliphistory", true)
            slider("Долгое нажатие, мс", "longpress", 320, 180, 600)
        }

        card("Отклик").apply {
            slider("Вибрация, мс (0 — выкл)", "vibro", 12, 0, 50)
            slider("Громкость звука (0 — выкл)", "sound", 0, 0, 100)
        }

        card("Языки").apply {
            LAYOUTS.forEach { (code, layout) ->
                addView(CheckBox(context).apply {
                    text = layout.label; setTextColor(Color.WHITE); isChecked = code in prefs.langs
                    setOnClickListener {
                        val set = prefs.langs.toMutableList()
                        if (isChecked) set += code else set -= code
                        if (set.isEmpty()) { set += code; isChecked = true }
                        prefs.langs = set.distinct(); preview.reload()
                    }
                })
            }
            button("Импортировать словарь (слово частота)") {
                val codes = LAYOUTS.keys.toList()
                AlertDialog.Builder(context).setTitle("Для какого языка?")
                    .setItems(LAYOUTS.values.map { it.label }.toTypedArray()) { _, i ->
                        importLang = codes[i]
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2)
                    }.show()
            }
        }

        card("Голос").apply {
            toggle("Команды «запятая», «точка», «новая строка»", "voicecmd", true)
            toggle("Предпочитать офлайн-распознавание", "offline", false)
            addView(TextView(context).apply { text = "«Удали последнее» — стирает прошлую фразу."; setTextColor(0xFF8E8E93.toInt()) })
        }

        card("Сниппеты").apply {
            prefs.snippets().forEach { (k, v) -> addView(TextView(context).apply { text = "$k → $v"; setTextColor(Color.WHITE) }) }
            button("Добавить") {
                val a = EditText(context).apply { hint = "сокращение (одно слово)" }
                val b = EditText(context).apply { hint = "полный текст" }
                val l = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(a); addView(b) }
                AlertDialog.Builder(context).setView(l).setPositiveButton("Сохранить") { _, _ ->
                    if (a.text.isNotBlank() && b.text.isNotBlank()) { prefs.addSnippet(a.text.toString().trim(), b.text.toString()); build() }
                }.show()
            }
            button("Сбросить все") { prefs.put("snippets", "{}"); build() }
        }

        card("ИИ-улучшение (по желанию)").apply {
            addView(TextView(context).apply {
                setTextColor(0xFF8E8E93.toInt())
                text = "OpenAI-совместимый API. Текст отправляется только по нажатию «AI». Ключ хранится в приватных данных приложения без шифрования."
            })
            toggle("Включить кнопку AI", "ai", false)
            field("https://…/v1", "ai_url")
            field("API-ключ", "ai_key", true)
            field("Модель", "ai_model")
        }

        card("Данные").apply {
            button("Забыть выученные слова") {
                File(filesDir, "user.tsv").delete(); File(filesDir, "bigrams.tsv").delete()
                bump("forget"); toast("Готово")
            }
            button("Очистить буфер") { prefs.put("clips", "[]"); prefs.put("pinned", "[]"); toast("Готово") }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 3) {
            runCatching {
                contentResolver.openInputStream(uri)!!.use { input -> Backdrop.file(this).outputStream().use { input.copyTo(it) } }
            }.onSuccess {
                prefs.put("theme", STYLES.indexOfFirst { it.photo }); bump("bg"); build(); preview.reload()
            }.onFailure { toast("Не удалось открыть фото") }
            return
        }
        if (request != 2) return
        runCatching {
            contentResolver.openInputStream(uri)!!.use { input ->
                File(filesDir, "import_$importLang.txt").outputStream().use { input.copyTo(it) }
            }
        }.onSuccess { bump("dict"); toast("Словарь загружен") }.onFailure { toast("Не удалось прочитать файл") }
    }
}
