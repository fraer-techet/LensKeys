package com.p1dor.lenskeys

class Layout(val label: String, val locale: String, val rows: List<String>)

val LAYOUTS = linkedMapOf(
    "ru" to Layout("Русский", "ru-RU", listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")),
    "en" to Layout("English", "en-US", listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")),
    "uk" to Layout("Українська", "uk-UA", listOf("йцукенгшщзх", "фівапролджє", "ячсмитьбю")),
    "be" to Layout("Беларуская", "be-BY", listOf("йцукенгшўзх", "фывапролджэ", "ячсмітьбю")),
    "kk" to Layout("Қазақша", "kk-KZ", listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")),
    "de" to Layout("Deutsch", "de-DE", listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm")),
    "es" to Layout("Español", "es-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm")),
    "fr" to Layout("Français", "fr-FR", listOf("azertyuiop", "qsdfghjklm", "wxcvbn")),
)

val SYMBOLS = listOf("1234567890", "@#₽_&-+()/", "*\"':;!?")
val SYMBOLS2 = listOf("~`|•√π÷×¶∆", "£€$¢^°={}\\", "%©®™✓[]")

val ALTS = mapOf(
    "е" to "ё", "ь" to "ъ", "у" to "ў", "и" to "і", "г" to "ґғ", "к" to "қ", "н" to "ң", "о" to "ө", "а" to "ә", "х" to "һ",
    "e" to "éèêë", "a" to "àáâæ", "o" to "óôõœ", "u" to "úùû", "i" to "íîï", "c" to "ç", "s" to "ß", "n" to "ñ",
    "." to ",?!…:;", "-" to "—–", "₽" to "$€₸₴", "?" to "¿", "!" to "¡",
)

/** ghbdtn <-> привет */
object LayoutFix {
    private const val EN = "qwertyuiop[]asdfghjkl;'zxcvbnm,."
    private const val RU = "йцукенгшщзхъфывапролджэячсмитьбю"
    fun convert(w: String): String? {
        val from = if (w.first().lowercaseChar() in 'a'..'z') EN else RU
        val to = if (from == EN) RU else EN
        return w.map { c ->
            val i = from.indexOf(c.lowercaseChar())
            if (i < 0) return null
            if (c.isUpperCase()) to[i].uppercaseChar() else to[i]
        }.joinToString("")
    }
}

val EMOJI = linkedMapOf(
    "😀" to "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 🤯 🤠 🥳 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 💀 💩 🤡 👻 👽 🤖",
    "👍" to "👍 👎 👌 🤌 🤏 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐 🖖 👋 💪 🖕 ✍️ 🙏 🤝 👏 🙌 👐 🤲 ✊ 👊 🤛 🤜 👀 👁 👅 👄 🧠 🫡 🫠 🫶 🤷 🤦 🙋 🙇",
    "❤️" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 🔥 ✨ ⭐ 🌟 💫 💥 💢 💦 💨 💯 ✅ ❌ ❓ ❗ ⚠️ 🚀 🎉 🎊 🎁 🏆",
    "🐱" to "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 🐦 🐤 🦆 🦅 🦉 🐺 🐗 🐴 🦄 🐝 🦋 🐌 🐞 🐢 🐍 🐙 🐠 🐬 🐳 🦈 🌵 🎄 🌲 🌴 🌱 🍀 🌸 🌹 🌻 🌙 ☀️ ⛄ ❄️ 🌈",
    "🍕" to "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🍒 🍑 🥭 🍍 🥝 🍅 🥑 🥦 🥒 🌶 🌽 🥕 🥔 🍞 🧀 🍳 🥞 🍗 🍖 🌭 🍔 🍟 🍕 🌮 🌯 🥗 🍝 🍜 🍣 🍤 🍙 🍰 🎂 🍫 🍬 🍭 🍩 🍪 ☕ 🍵 🥤 🍺 🍻 🥂 🍷",
    "⚽" to "⚽ 🏀 🏈 ⚾ 🎾 🏐 🎱 🏓 🏸 🥊 🎮 🕹 🎲 🎯 🎳 🎸 🎹 🥁 🎧 🎤 🎬 🎨 🚗 🚕 🚌 🏎 🚓 🚑 🚒 🚲 🛵 ✈️ 🚁 🚢 🏠 🏢 💻 📱 ⌨️ 🖥 💾 📷 💡 🔧 🔨 🔒 🔑 💰 💳 📌 📎 ✂️ 📝 📅",
).mapValues { it.value.split(" ") }
