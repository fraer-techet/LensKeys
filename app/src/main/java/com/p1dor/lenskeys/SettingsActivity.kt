package com.p1dor.lenskeys

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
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
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(11, 13, 24)) }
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
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat(); setColor(0x14FFFFFF); setStroke(dp(1), 0x30FFFFFF)
            }
        }
        c.addView(TextView(this).apply { text = title; textSize = 18f; setTextColor(prefs.accent) })
        box.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return c
    }

    private fun LinearLayout.button(title: String, action: () -> Unit) =
        addView(Button(context).apply { text = title; isAllCaps = false; setOnClickListener { action() } })

    private fun LinearLayout.toggle(title: String, key: String, def: Boolean) =
        addView(Switch(context).apply {
            text = title; isChecked = prefs.bool(key, def); setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, v -> prefs.put(key, v); preview.reload() }
        })

    private fun LinearLayout.slider(title: String, key: String, def: Int, min: Int, max: Int) {
        val label = TextView(context).apply { text = "$title: ${prefs.int(key, def)}" }
        addView(label)
        addView(SeekBar(context).apply {
            this.max = max - min
            progress = prefs.int(key, def) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    prefs.put(key, p + min); label.text = "$title: ${p + min}"; preview.reload()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })
    }

    private fun LinearLayout.choice(title: String, key: String, names: List<String>) {
        lateinit var b: Button
        b = Button(context).apply { isAllCaps = false; text = "$title: ${names[prefs.int(key, 0)]}" }
        b.setOnClickListener {
            AlertDialog.Builder(context).setTitle(title).setItems(names.toTypedArray()) { _, i ->
                prefs.put(key, i); b.text = "$title: ${names[i]}"; preview.reload()
            }.show()
        }
        addView(b)
    }

    private fun LinearLayout.field(hint: String, key: String, secret: Boolean = false) =
        addView(EditText(context).apply {
            this.hint = hint; setText(prefs.str(key, "")); setSingleLine()
            if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setOnFocusChangeListener { _, focus ->
                preview.visibility = if (focus) View.GONE else View.VISIBLE
                if (!focus) prefs.put(key, text.toString().trim())
            }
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
        box.addView(TextView(this).apply { text = "LensKeys"; textSize = 30f; setPadding(0, 0, 0, dp(12)) })

        card("Запуск").apply {
            button("1. Включить клавиатуру") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
            button("2. Выбрать LensKeys") {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }
            button("3. Разрешить микрофон") { askMic() }
            addView(EditText(context).apply {
                hint = "Поле для проверки"
                setOnFocusChangeListener { _, f -> preview.visibility = if (f) View.GONE else View.VISIBLE }
            })
        }

        card("Внешний вид").apply {
            choice("Тема", "theme", THEMES.map { it.name })
            choice("Акцент", "accent", Prefs.ACCENTS.map { it.first })
            slider("Непрозрачность фона, %", "opacity", 88, 40, 100)
            slider("Плотность стекла", "glass", 30, 12, 90)
            slider("Скругление", "radius", 13, 4, 26)
            slider("Высота клавиш", "height", 52, 40, 68)
            slider("Отступ снизу", "bottom", 6, 0, 48)
            toggle("Системное размытие (Android 12+, если поддерживается)", "blur", true)
            toggle("Живой фон", "animate", true)
            toggle("Волны от касаний", "ripple", true)
            toggle("Увеличение нажатой буквы", "popup", true)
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
                    text = layout.label; isChecked = code in prefs.langs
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
            addView(TextView(context).apply { text = "«Удали последнее» — стирает прошлую фразу." })
        }

        card("Сниппеты").apply {
            prefs.snippets().forEach { (k, v) -> addView(TextView(context).apply { text = "$k → $v" }) }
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
        if (request != 2 || result != RESULT_OK) return
        runCatching {
            contentResolver.openInputStream(uri)!!.use { input ->
                File(filesDir, "import_$importLang.txt").outputStream().use { input.copyTo(it) }
            }
        }.onSuccess { bump("dict"); toast("Словарь загружен") }.onFailure { toast("Не удалось прочитать файл") }
    }
}
