package org.daftardayn.app.core

/**
 * تحضير نص الرد للقراءة بصوت عالي (TextToSpeech الجاهز بالجوال، بدون إنترنت ولا مكتبات).
 * بيشيل الرموز والإيموجي والفواصل، وبيحوّل «ل.ل» لـ«ليرة» و«(2.23$)» لـ«أي 2.23 دولار»،
 * وبيشيل فواصل الآلاف، و«#12» لـ«رقم 12». الأرقام نفسها ما بتتغيّر.
 */
object Speech {
    private val thousands = Regex("(?<=\\d),(?=\\d{3})")
    private val usdParen = Regex("\\(\\s*(-?[\\d.]+)\\s*\\$\\s*\\)")
    private val usdBare = Regex("(-?[\\d.]+)\\s*\\$")
    private val ll = Regex("ل\\s*\\.\\s*ل\\.?")
    private val hashNum = Regex("#\\s*(\\d+)")
    private val separators = Regex("[━─═_\\-]{3,}")
    private val junk = Regex("[^\\p{L}\\p{N}\\p{Zs}\\n.,:;!?،؛؟]")
    private val spaces = Regex("[ \\t]+")

    fun prepare(text: String): String {
        var t = text
        t = t.replace(separators, "\n")
        t = t.replace(hashNum, "رقم $1")
        // فواصل الآلاف لازم تنشال قبل ما نلمس النقطة العشرية (مرات: 1,234,567)
        var prev: String
        do { prev = t; t = t.replace(thousands, "") } while (t != prev)
        // «10.00» بتنقرا «عشرة» مو «عشرة فاصلة صفر صفر»
        t = t.replace(Regex("(\\d)\\.00(?!\\d)"), "$1")
        t = t.replace(usdParen, "، أي $1 دولار")
        t = t.replace(usdBare, "$1 دولار")
        t = t.replace(ll, "ليرة")
        t = t.replace("€", " يورو").replace("₺", " ليرة تركية")
        t = t.replace("←", " إلى ").replace("→", " إلى ").replace("×", " عدد ")
        t = t.replace("—", "،").replace("·", "،").replace("|", "،").replace("•", "\n").replace("🔹", "\n")
        t = t.replace(junk, " ")
        // سطر جديد = وقفة
        t = t.lines().map { it.replace(spaces, " ").trim() }.filter { it.isNotEmpty() }.joinToString(". ")
        t = t.replace(Regex("[،,]\\s*[،,]+"), "،").replace(Regex("\\.\\s*\\.+"), ".").replace(Regex("\\s+([،.])"), "$1")
        return t.trim()
    }
}
