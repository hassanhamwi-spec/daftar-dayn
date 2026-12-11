package org.daftardayn.app.core

/**
 * قاموس التعلّم: كلمات أوامر بديلة بيتعلّمها التطبيق من تأكيدات المستخدم.
 * - بيتعلّم كلمات الأوامر بس (سدد/واصل/كشف/مبيع/الغي/دين) — مش الأرقام ولا الأسماء، ولا «اغلق» أبداً.
 * - الكلمة بتتعتمد بعد 3 تأكيدات؛ الكلمات اللي بتقلب الاتجاه (سدد/واصل/الغي) بعد 5.
 * - كلمة تأكّدت بمعنيين مختلفين ما بتتعلّم (بيضل يسأل).
 * - ملف منفصل (append-only) عن سجل الحسابات، وقلب الحسابات ما بيتغيّر.
 * أسطر الملف: C|كلمة|أمر  (تأكيد)   —   F|كلمة  (نسيان)
 */
class Vocab {
    private val confirmations = LinkedHashMap<String, LinkedHashMap<String, Int>>()

    fun load(lines: List<String>) {
        confirmations.clear()
        for (l in lines) {
            val p = l.split("|")
            when {
                p.size == 3 && p[0] == "C" && p[2] in LEARNABLE -> bump(p[1], p[2])
                p.size == 2 && p[0] == "F" -> confirmations.remove(p[1])
            }
        }
    }

    private fun bump(wordKey: String, canon: String): Int {
        val m = confirmations.getOrPut(wordKey) { LinkedHashMap() }
        val n = (m[canon] ?: 0) + 1
        m[canon] = n
        return n
    }

    private fun k(word: String) = Text.key(word).replace("|", "").replace("\n", " ")

    /** يسجّل تأكيداً ويرجع (العدد الحالي، سطر الملف). null إذا الأمر غير قابل للتعلّم. */
    fun confirm(word: String, canon: String): Pair<Int, String>? {
        if (canon !in LEARNABLE) return null
        val key = k(word)
        if (key.isEmpty()) return null
        val n = bump(key, canon)
        return n to "C|$key|$canon"
    }

    /** الأمر المتعلَّم لهالكلمة، أو null إذا لسا ما اكتمل التعلّم أو في تعارض. */
    fun canonicalFor(word: String): String? {
        val m = confirmations[k(word)] ?: return null
        val live = m.filter { it.value > 0 }
        if (live.size != 1) return null
        val (c, n) = live.entries.first()
        return if (n >= threshold(c)) c else null
    }

    fun forget(word: String): String? {
        val key = k(word)
        return if (confirmations.remove(key) != null) "F|$key" else null
    }

    fun hasAny(word: String) = confirmations.containsKey(k(word))

    /** (كلمة، أمر، عدد، عتبة) — كل الكلمات بتقدّمها. */
    fun entries(): List<Entry> = confirmations.flatMap { (w, m) -> m.map { (c, n) -> Entry(w, c, n, threshold(c), canonicalFor(w) == c) } }

    class Entry(val word: String, val canon: String, val count: Int, val threshold: Int, val learned: Boolean)

    companion object {
        val LEARNABLE = setOf("سدد", "واصل", "كشف", "مبيع", "الغي", "دين")
        private val DIRECTION = setOf("سدد", "واصل", "الغي", "دين")
        fun threshold(canon: String) = if (canon in DIRECTION) 5 else 3
        fun label(canon: String) = when (canon) { "مبيع" -> "مبيع زيت"; "دين" -> "دين على"; else -> canon }
    }
}

/**
 * قاموس تصحيح الإملاء: غلطات بتتكرر من الإملاء الصوتي («صاد» بدل «باسل») بتتصحّح تلقائياً قبل تنفيذ الأمر.
 * نفس ملف learned.txt (append-only): R|مفتاح الغلط|الغلط|الصح  (إضافة/تعديل) — X|مفتاح الغلط (حذف).
 * التطابق بكلمات كاملة بس (مو جزء من كلمة)، والأطول بيفوز.
 */
class Corrections {
    private val map = LinkedHashMap<String, Pair<String, String>>()

    fun load(lines: List<String>) {
        map.clear()
        for (l in lines) {
            val p = l.split("|")
            when {
                p.size == 4 && p[0] == "R" && p[1].isNotEmpty() && p[3].isNotEmpty() -> { map.remove(p[1]); map[p[1]] = p[2] to p[3] }
                p.size == 2 && p[0] == "X" -> map.remove(p[1])
            }
        }
    }

    private fun k(w: String) = Text.key(w).replace("|", "")

    /** سطر الملف للإضافة (المحرّك بيكتبه وبيعيد التحميل). */
    fun add(wrong: String, right: String): String {
        val c = Text.clean(right).replace("|", "")
        map.remove(k(wrong)); map[k(wrong)] = Text.clean(wrong).replace("|", "") to c
        return "R|${k(wrong)}|${Text.clean(wrong).replace("|", "")}|$c"
    }

    fun remove(wrong: String): String? = if (map.remove(k(wrong)) != null) "X|${k(wrong)}" else null

    fun entries(): List<Pair<String, String>> = map.values.toList()

    /** بيرجّع (النص بعد التصحيح، قائمة التصحيحات اللي صارت). */
    fun apply(text: String): Pair<String, List<Pair<String, String>>> {
        if (map.isEmpty() || text.isBlank()) return text to emptyList()
        val toks = text.split(" ").filter { it.isNotEmpty() }
        val keys = toks.map { Text.key(it) }
        val maxLen = map.keys.maxOf { it.split(" ").size }
        val out = mutableListOf<String>()
        val fixes = mutableListOf<Pair<String, String>>()
        var i = 0
        var inParen = false
        while (i < toks.size) {
            var hit = false
            if (!inParen) for (n in minOf(maxLen, toks.size - i) downTo 1) {
                val e = map[keys.subList(i, i + n).joinToString(" ")] ?: continue
                out.add(e.second); fixes.add(toks.subList(i, i + n).joinToString(" ") to e.second)
                i += n; hit = true; break
            }
            if (hit) continue
            val t = toks[i]
            if (t.contains('(')) inParen = true
            if (t.contains(')')) inParen = false
            out.add(t); i++
        }
        return (if (fixes.isEmpty()) text else out.joinToString(" ")) to fixes
    }
}
