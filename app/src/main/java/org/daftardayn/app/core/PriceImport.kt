package org.daftardayn.app.core

/**
 * استيراد قائمة أسعار زيت (نص ملصوق أو مقروء من صورة).
 * المبدأ: النص المقروء مش مصدر الحقيقة — قائمة الأصناف الموجودة هي المصدر. كل سطر بينطابق مع الأسماء والمرادفات
 * المعروفة، وأي شي مش مضمون بينعلّم «راجع». ما في أي حفظ هون: هالملف بيحلّل ويصنّف بس.
 */
object PriceImport {
    /** سطر مفهوم: اسم + سعر بالليرة. line = رقم السطر بالنص الأصلي (للربط مع صورة الصف). */
    data class Row(val name: String, val price: Long, val line: Int)

    enum class Kind { SAME, CHANGE, CHECK, NEW, DUP }

    /** score = نسبة التطابق 0..1 · item = الصنف المقترح (null للجديد بلا اقتراح) · alts = اقتراحات إضافية للمراجعة. */
    data class Match(val row: Row, val kind: Kind, val item: OilItem?, val score: Double, val alts: List<OilItem> = emptyList(), val reason: String = "")

    class Parsed(val rows: List<Row>, val skipped: List<String>)

    const val OK_SCORE = 0.85
    const val OK_MARGIN = 0.10
    const val NEW_BELOW = 0.62
    const val MAX_ROWS = 150
    private const val MIN_PRICE = 1_000L
    private const val MAX_PRICE = 100_000_000L

    private val priceShape = Regex("^\\d{1,3}([,.،٬']\\d{3})+$|^\\d{4,9}$")
    /** رموز العملة اللي بتطلع جنب السعر (أو بقراءة الصورة غلط: J.J بدل ل.ل). */
    private val junk = Regex("^(ل\\.?ل\\.?|ل|lbp|l\\.?l\\.?|j\\.?j\\.?|ll|jj|ليره|ليرة|[^\\p{L}\\p{N}]+)$", RegexOption.IGNORE_CASE)
    /** سطر فيه عملة غير الليرة (رمز أو كلمة لحالها) ما منفهمه كسعر ليرة. «يورو» لحالها ما بتنحسب لأنها اسم ماركة (يورو جلف). */
    private val foreignTok = setOf("$", "usd", "دولار", "دولارات", "€", "eur")
    private val headerWords = setOf("الصنف", "الاصناف", "السعر", "الاسعار", "اسعار", "item", "price", "name", "النوع", "المبلغ")

    /** يحوّل النص لسطور (اسم، سعر). الأسطر بلا سعر واضح بتنحط بـ skipped (ما بتنتجاهل بصمت). */
    fun parse(text: String): Parsed {
        val rows = mutableListOf<Row>()
        val skipped = mutableListOf<String>()
        text.split('\n', '\r').forEachIndexed { idx, raw0 ->
            val raw = Text.clean(Text.stripInvisible(raw0).replace('\t', ' ').replace('|', ' '))
            if (raw.isEmpty()) return@forEachIndexed
            val toks = Text.latinDigits(raw).split(" ").filter { it.isNotEmpty() }
            val keys = toks.map { Text.key(it).trim('.', ':', '؛', '-', '–', '—', '=') }
            if (keys.all { it in headerWords || junk.matches(it) }) return@forEachIndexed
            if (keys.any { it in foreignTok || (it.length > 1 && it.any { c -> c.isDigit() } && (it.startsWith("$") || it.endsWith("$"))) }) {
                skipped.add("$raw (عملة غير الليرة)"); return@forEachIndexed
            }
            // السعر، بالترتيب: (1) رقم بفواصل آلاف (297,000) — إذا في أكتر من واحد السطر ملتبس؛
            // (2) ذيل مكتوب بكلمة وحدة (905 الف)؛ (3) رقم وحيد بلا فواصل (297000). أرقام الاسم (10w40، 3000) بتضل من الاسم.
            class Cand(val i: Int, val v: Long, val sep: Boolean)
            val cands = toks.indices.mapNotNull { i ->
                val t = toks[i].trim('.', ',', '،', ':', '؛', '-', '–', '—', '=', '(', ')')
                if (!priceShape.matches(t)) return@mapNotNull null
                val v = t.replace(Regex("[,.،٬']"), "").toLongOrNull() ?: return@mapNotNull null
                if (v in MIN_PRICE..MAX_PRICE) Cand(i, v, t.any { !it.isDigit() }) else null
            }
            val sepC = cands.filter { it.sep }
            val worded = splitTrailingAmount(toks)?.takeIf { (n, _) -> toks.drop(n.size).any { t -> t.none { it.isDigit() } } }
            val nameToks: List<String>
            val price: Long
            when {
                sepC.size == 1 -> { price = sepC[0].v; nameToks = toks.filterIndexed { i, _ -> i != sepC[0].i } }
                sepC.size > 1 -> { skipped.add("$raw (أكتر من سعر بالسطر)"); return@forEachIndexed }
                worded != null -> { price = worded.second; nameToks = worded.first }
                cands.size == 1 -> { price = cands[0].v; nameToks = toks.filterIndexed { i, _ -> i != cands[0].i } }
                cands.size > 1 -> { skipped.add("$raw (أكتر من رقم — اكتب السعر بفواصل: 905,000)"); return@forEachIndexed }
                else -> { skipped.add(raw); return@forEachIndexed }
            }
            val name = Text.clean(nameToks.filter { !junk.matches(Text.key(it)) }.joinToString(" ").trim(':', '-', '–', '—', '=', '.', '،', ','))
            if (name.isEmpty() || name.none { it.isLetter() }) { skipped.add(raw); return@forEachIndexed }
            if (rows.size >= MAX_ROWS) { skipped.add("$raw (أكتر من $MAX_ROWS سطر)"); return@forEachIndexed }
            rows.add(Row(name, price, idx))
        }
        return Parsed(rows, skipped)
    }

    /** «اسم … 297 الف» → (كلمات الاسم، المبلغ). الذيل لازم يبدأ برقم ويكون مبلغ واضح بقراءة وحدة. */
    fun splitTrailingAmount(toks: List<String>): Pair<List<String>, Long>? {
        for (i in toks.size - 1 downTo 1) {
            if (toks[i].none { it.isDigit() }) continue
            val r = NumberParser.parse(toks.drop(i).joinToString(" "))
            val v = r.lira ?: continue
            if (r.alts.isNotEmpty() || v !in MIN_PRICE..MAX_PRICE) return null
            return toks.take(i) to v
        }
        return null
    }

    // ───────── المطابقة الضبابية ─────────

    /** مفتاح مقارنة: مفتاح النص + توحيد حروف بتنقرا غلط بالصور (ة/ه، ؤ/و، ئ/ي) + أرقام لاتينية، بلا مسافات ولا رموز. */
    fun norm(s: String): String =
        Text.latinDigits(Text.key(s)).replace("ة", "ه").replace("ؤ", "و").replace("ئ", "ي").replace(Regex("[\\s\\-_/().,:;|\\\\×*'\"،؛]+"), "")

    /** نفس المفتاح بس الكلمات مرتّبة (ترتيب الكلمات بالصور العربية بيتلخبط). */
    fun normSorted(s: String): String =
        Text.latinDigits(Text.key(s)).split(Regex("[\\s\\-_/().,:;|\\\\'\"،؛]+")).map { norm(it) }.filter { it.isNotEmpty() }.sorted().joinToString("")

    /** نسبة تشابه بأسلوب Ratcliff/Obershelp (متل difflib): 2×المطابق ÷ مجموع الطولين. */
    fun ratio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 2.0 * matched(a, 0, a.length, b, 0, b.length) / (a.length + b.length)
    }

    private fun matched(a: String, a0: Int, a1: Int, b: String, b0: Int, b1: Int): Int {
        if (a0 >= a1 || b0 >= b1) return 0
        // أطول جزء مشترك متصل (أول واحد بـ a عند التساوي)
        var bestI = a0; var bestJ = b0; var bestK = 0
        val prev = IntArray(b1 - b0 + 1); val cur = IntArray(b1 - b0 + 1)
        for (i in a0 until a1) {
            for (j in b0 until b1) {
                val k = if (a[i] == b[j]) prev[j - b0] + 1 else 0
                cur[j - b0 + 1] = k
                if (k > bestK) { bestK = k; bestI = i - k + 1; bestJ = j - k + 1 }
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
            cur.fill(0)
        }
        if (bestK == 0) return 0
        return bestK + matched(a, a0, bestI, b, b0, bestJ) + matched(a, bestI + bestK, a1, b, bestJ + bestK, b1)
    }

    /** أرقام الاسم (10، 40، 3000…) مرتّبة: «5w40» و«10w40» أسماء متشابهة بس أصناف مختلفة. */
    fun digitGroups(s: String): List<String> = Regex("\\d+").findAll(Text.latinDigits(Text.key(s))).map { it.value.trimStart('0').ifEmpty { "0" } }.toList().sorted()

    /** أرقام السطر هي نفسها أرقام الاسم الرسمي أو واحد من الأسماء التانية. */
    fun digitsAgree(text: String, item: OilItem): Boolean = digitGroups(text).let { d -> (listOf(item.name) + item.synonyms).any { digitGroups(it) == d } }

    fun similarity(a: String, b: String): Double = maxOf(ratio(norm(a), norm(b)), ratio(normSorted(a), normSorted(b)))

    /** أفضل نسبة تطابق بين نص وصنف (الاسم الرسمي وكل المرادفات). */
    fun score(text: String, item: OilItem): Double = (listOf(item.name) + item.synonyms).maxOf { similarity(text, it) }

    /** يصنّف كل سطر مقابل القائمة الحالية. */
    fun classify(rows: List<Row>, items: List<OilItem>): List<Match> {
        val seen = HashSet<String>()
        val firstPrice = HashMap<String, Long>()
        return rows.map { row ->
            val ranked = items.map { it to score(row.name, it) }.sortedByDescending { it.second }
            val top = ranked.firstOrNull()
            val s1 = top?.second ?: 0.0
            val it1 = top?.first
            val s2 = ranked.getOrNull(1)?.second ?: 0.0
            val alts = ranked.drop(1).filter { it.second >= 0.5 }.take(2).map { it.first }
            when {
                it1 == null || s1 < NEW_BELOW -> Match(row, Kind.NEW, it1?.takeIf { s1 >= 0.45 }, s1, alts)
                else -> {
                    val jump = row.price.toDouble() / it1.priceLira.toDouble()
                    val reason = when {
                        !digitsAgree(row.name, it1) -> "الأرقام بالاسم مختلفة (${digitGroups(row.name).joinToString("/").ifEmpty { "بلا أرقام" }})"
                        s1 < OK_SCORE -> "الاسم مش واضح كفاية"
                        s1 - s2 < OK_MARGIN -> "الاسم قريب من أكتر من صنف"
                        it1.isAmbiguous -> "الصنف إلو أكتر من نوع"
                        jump > 1.5 || jump < 0.5 -> "السعر تغيّر كتير"
                        else -> ""
                    }
                    when {
                        reason.isNotEmpty() -> Match(row, Kind.CHECK, it1, s1, alts, reason)
                        !seen.add(Text.key(it1.name)) -> {
                            val first = firstPrice[Text.key(it1.name)]
                            if (first != null && first != row.price) Match(row, Kind.CHECK, it1, s1, alts, "الصنف مكرّر بالقائمة بسعر تاني")
                            else Match(row, Kind.DUP, it1, s1, alts, "الصنف مكرّر بالقائمة")
                        }
                        row.price == it1.priceLira -> Match(row, Kind.SAME, it1, s1).also { _ -> firstPrice[Text.key(it1.name)] = row.price }
                        else -> Match(row, Kind.CHANGE, it1, s1).also { _ -> firstPrice[Text.key(it1.name)] = row.price }
                    }
                }
            }
        }
    }
}
