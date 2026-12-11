package org.daftardayn.app.core

/** أدوات النص: التطبيع يُستعمل لمفتاح المقارنة فقط، والاسم المعروض يبقى كما كتبه المستخدم. */
object Text {
    private val diacritics = Regex("[\\u064B-\\u065F\\u0670]")
    private val spaces = Regex("\\s+")
    /** محارف تنسيق مخفية (اتجاه النص، مسافة صفرية، BOM، شرطة ناعمة) بتجي من النسخ واللصق أو الإملاء. */
    private val invisible = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF\\u061C\\u00AD]")

    /** تنظيف العرض: مسافات زائدة، وحذف أي فاصل سطر أو Tab من الأسماء. */
    fun clean(s: String): String = s.replace(spaces, " ").trim()

    /**
     * شيل المحارف المخفية من نص جديد كتبه المستخدم. بينطبّق عند الإدخال بس (مو عند إعادة بناء اليوم من السجل)،
     * حتى يضل يوم مفتوح من نسخة قديمة ينبني بنفس أرقامه تماماً.
     */
    fun stripInvisible(s: String): String = s.replace(invisible, "")

    /** مفتاح مقارنة «ليّن» للأسماء المتشابهة: ة=ه، والألف/الياء بآخر الكلمة (مها/مهى، رنا/رنى). للسؤال فقط، مو للدمج. */
    fun softKey(s: String): String = key(s).split(" ").joinToString(" ") { w ->
        var t = w.replace("ة", "ه")
        if (t.length >= 4 && t.endsWith("اء")) t = t.dropLast(1)   // v2.4: علاء/علي، رجاء/رجا
        if (t.length >= 2 && (t.last() == 'ا' || t.last() == 'ي')) t.dropLast(1) + "ا" else t
    }

    fun key(s: String): String {
        var t = clean(s)
        t = t.replace("أ", "ا").replace("إ", "ا").replace("آ", "ا").replace("ٱ", "ا")
        t = t.replace("ى", "ي")
        t = t.replace("ـ", "")
        t = t.replace(diacritics, "")
        return t.lowercase()
    }

    fun keyNoSpace(s: String): String = key(s).replace(" ", "")

    /** تحويل الأرقام العربية/الفارسية إلى لاتينية، وفاصلة/نقطة الكسور العربية. */
    fun latinDigits(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
                in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
                '٫' -> sb.append('.')
                '٬' -> sb.append(',')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** مسافة تحرير بسيطة (Levenshtein) لاكتشاف الأخطاء الإملائية في الأسماء. */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }
}
