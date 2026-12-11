package org.daftardayn.app.core

/**
 * تحويل الأرقام المكتوبة بالحروف (فصحى ولهجة) لأرقام، قبل تحليل الأمر — مهم للإملاء الصوتي
 * اللي بيكتب «عشر دولار» بدل «10 دولار».
 *
 * القاعدة المحافظة: ما منحوّل إلا سلسلة كلمات أرقام متبوعة مباشرة بوحدة أو عملة
 * (الف/آلاف/مليون/ملايين/دولار/$/ليرة/يورو…). هيك أسماء الناس اللي فيها كلمة رقم
 * («أبو سبع»، «الست»، «مية» بمعنى ماء) ما بتنلمس. واللي بين قوسين (الملاحظات) ما بينلمس أبداً.
 * أي صيغة مو مفهومة بتضل متل ما هي، فالمحلل بيرفضها وبيطلب توضيح (ما في تخمين).
 */
object NumWords {
    private fun nk(w: String): String =
        Text.key(w).replace("ة", "ه").replace("ئ", "ي").replace("ؤ", "و").replace("ث", "ت")

    private val units: Map<String, Int> = buildMap {
        fun put(v: Int, vararg ws: String) { for (w in ws) put(nk(w), v) }
        put(1, "واحد", "واحدة", "وحدة")
        put(2, "اثنين", "اتنين", "تنين", "اثنان", "اثنتين", "تنتين")
        put(3, "ثلاث", "ثلاثة", "تلات", "تلاتة")
        put(4, "اربع", "اربعة")
        put(5, "خمس", "خمسة")
        put(6, "ست", "ستة")
        put(7, "سبع", "سبعة")
        put(8, "ثمان", "ثماني", "ثمانية", "تمان", "تماني", "تمانية", "تمن", "تمنية")
        put(9, "تسع", "تسعة")
    }
    private val teens: Map<String, Int> = buildMap {
        fun put(v: Int, vararg ws: String) { for (w in ws) { put(nk(w), v); put(nk(w) + "ر", v) } }
        this[nk("عشر")] = 10; this[nk("عشرة")] = 10
        put(11, "حدعش", "احدعش", "حداعش", "احداعش")
        put(12, "اتنعش", "تنعش", "طنعش", "اطنعش", "اثنعش")
        put(13, "تلتعش", "تلطعش", "تلاتعش", "تلاتطعش", "تلتطعش")
        put(14, "اربعتعش", "اربعطعش", "اربطعش")
        put(15, "خمستعش", "خمسطعش", "خمصطعش")
        put(16, "ستعش", "سطعش", "ستطعش")
        put(17, "سبعتعش", "سبعطعش")
        put(18, "تمنتعش", "تمنطعش", "تمانتعش", "تمانطعش")
        put(19, "تسعتعش", "تسعطعش")
    }
    private val tens: Map<String, Int> = buildMap {
        fun put(v: Int, vararg ws: String) { for (w in ws) put(nk(w), v) }
        put(20, "عشرين", "عشرون"); put(30, "ثلاثين", "تلاتين", "ثلاثون")
        put(40, "اربعين", "اربعون"); put(50, "خمسين", "خمسون"); put(60, "ستين", "ستون")
        put(70, "سبعين", "سبعون"); put(80, "ثمانين", "تمانين", "ثمانون"); put(90, "تسعين", "تسعون")
    }
    private val hundredWord = setOf(nk("مية"), nk("مئة"), nk("مائة"), nk("ماية"))
    private val hundreds: Map<String, Int> = buildMap {
        fun put(v: Int, vararg ws: String) { for (w in ws) put(nk(w), v) }
        for (h in hundredWord) this[h] = 100
        put(200, "ميتين", "مئتين", "مائتين", "مايتين", "مئتان", "ميتان")
        val stems = listOf(3 to listOf("ثلاث", "تلات", "تلت"), 4 to listOf("اربع"), 5 to listOf("خمس"), 6 to listOf("ست"),
            7 to listOf("سبع"), 8 to listOf("ثمان", "تمان", "تمن", "ثماني"), 9 to listOf("تسع"))
        for ((v, ss) in stems) for (s in ss) for (h in listOf("مية", "مئة", "مائة", "ماية")) put(v * 100, s + h)
    }
    private val thousandKeys = setOf("الف", "ألف", "آلاف", "الاف", "ألاف", "الفين", "ألفين").map { Text.key(it) }.toSet()
    private val millionKeys = setOf("مليون", "ملايين", "ملاين", "مليونين").map { Text.key(it) }.toSet()

    private fun isKM(t: String) = Text.key(t) in thousandKeys || Text.key(t) in millionKeys
    private fun isCurrency(t: String) = t.startsWith("$") || t.startsWith("€") || t.startsWith("₺") || Cur.byWord(t) != null
    private fun isNumWord(k: String) = k in units || k in teens || k in tens || k in hundreds
    private val tenWord = setOf(nk("عشر"), nk("عشرة"))
    /** رؤوس أعداد مركّبة ما بتيجي لحالها: «إحدى/أحد عشر»، «اثنا/اثني عشر»، «تلت/ثلث مية». */
    private val elevenHeads = setOf(nk("احدى"), nk("احد"), nk("حد"))
    private val twelveHeads = setOf(nk("اثنا"), nk("اثني"), nk("اتنا"), nk("اتني"))
    private val threeHundredHeads = setOf(nk("ثلث"), nk("تلت"))
    private fun isHead(k: String) = k in elevenHeads || k in twelveHeads || k in threeHundredHeads
    private val halfWords = setOf(nk("نص"), nk("نصف"))
    private val quarterWords = setOf(nk("ربع"))

    /** بيحاول يقرأ سلسلة أرقام بالحروف بتبدأ عند [i]؛ بيرجّع (القيمة، أول فهرس بعد السلسلة) أو null. */
    private fun run(toks: List<String>, i: Int): Pair<Int, Int>? {
        var j = i
        var total = 0
        var usedH = false; var usedT = false; var usedU = false; var usedX = false
        var first = true
        while (j < toks.size) {
            var k = nk(toks[j])
            var adv = 1
            if (!first) {
                // لازم «و» بين الأجزاء: يا كلمة لحالها يا ملصوقة
                if (k == "و" && j + 1 < toks.size && isNumWord(nk(toks[j + 1]))) { k = nk(toks[j + 1]); adv = 2 }
                else if (k.length > 1 && k.startsWith("و") && isNumWord(k.substring(1))) k = k.substring(1)
                else break
            }
            val nxt = toks.getOrNull(j + adv)?.let { nk(it) }
            when {
                // «خمسة عشر» / «إحدى عشر» / «اثنا عشر» = 11..19 (بدون «و»)
                (k in units || k in elevenHeads || k in twelveHeads) && nxt != null && nxt in tenWord -> {
                    if (usedT || usedU || usedX) break
                    total += 10 + (if (k in elevenHeads) 1 else if (k in twelveHeads) 2 else units.getValue(k)); usedX = true; adv += 1
                }
                // «تلت مية» = 300
                k in threeHundredHeads && nxt != null && nxt in hundredWord -> {
                    if (usedH || usedT || usedU || usedX) break
                    total += 300; usedH = true; adv += 1
                }
                k in hundreds -> { if (usedH || usedT || usedU || usedX) break; total += hundreds.getValue(k); usedH = true }
                k in tens -> { if (usedT || usedX) break; total += tens.getValue(k); usedT = true }
                k in teens -> { if (usedT || usedU || usedX) break; total += teens.getValue(k); usedX = true }
                k in units -> {
                    val u = units.getValue(k)
                    // «تلات مية» = 300
                    if (!usedH && !usedT && !usedU && !usedX && u in 3..9 && j + adv < toks.size && nk(toks[j + adv]) in hundredWord) {
                        total += u * 100; usedH = true; adv += 1
                    } else {
                        if (usedT || usedU || usedX) break
                        total += u; usedU = true
                    }
                }
                else -> break
            }
            j += adv
            first = false
        }
        return if (first) null else total to j
    }

    private fun convertSegment(seg: String): String {
        val toks = seg.split(" ").filter { it.isNotEmpty() }
        if (toks.none { isNumWord(nk(it)) || isHead(nk(it)) || (nk(it).length > 1 && nk(it).startsWith("و") && isNumWord(nk(it).substring(1))) }) {
            return if (toks.any { val k = nk(it); k in halfWords || k in quarterWords || (k.length > 1 && k.startsWith("و") && (k.substring(1) in halfWords || k.substring(1) in quarterWords)) })
                fractions(toks).joinToString(" ") else seg
        }
        val out = mutableListOf<String>()
        var i = 0
        while (i < toks.size) {
            val k = nk(toks[i])
            val glued = k.length > 1 && k.startsWith("و") && !isNumWord(k) && isNumWord(k.substring(1))
            if (!isNumWord(k) && !isHead(k) && !glued) { out.add(toks[i]); i++; continue }
            // هل السلسلة تكملة مبلغ قبلها («مليون وخمسمية الف»)؟
            val afterAnd = glued || (out.isNotEmpty() && nk(out.last()) == "و")
            val probe = if (glued) toks.toMutableList().also { it[i] = toks[i].trim().substring(toks[i].indexOf('و') + 1) } else toks
            val r = run(probe, i)
            if (r == null) { out.add(toks[i]); i++; continue }
            val value = r.first
            var end = r.second
            // «خمسة ونص الف» = 5.5 الف ، «مليون»… (النص/الربع بس قبل الف/مليون)
            var frac = ""
            run {
                val a = toks.getOrNull(end)?.let { nk(it) } ?: return@run
                val (fw, used) = when {
                    a == "و" && toks.getOrNull(end + 1) != null -> nk(toks[end + 1]) to 2
                    a.length > 1 && a.startsWith("و") -> a.substring(1) to 1
                    else -> return@run
                }
                val f = if (fw in halfWords) ".5" else if (fw in quarterWords) ".25" else return@run
                val after = toks.getOrNull(end + used) ?: return@run
                if (isKM(after)) { frac = f; end += used }
            }
            val next = toks.getOrNull(end)
            // كلمة رقم ملزوقة قبل السلسلة بدون «و» («عشر عشرين»، «مية مية») = صيغة مو مفهومة: ما منحوّل شي
            val prevTok = out.lastOrNull()?.let { nk(it) }
            val prevIsNum = !glued && prevTok != null && prevTok != "و" && (isNumWord(prevTok) || isHead(prevTok))
            val nextIsNum = next != null && (isNumWord(nk(next)) || isHead(nk(next)))
            val ok = when {
                next == null -> false
                prevIsNum || nextIsNum -> false
                afterAnd -> {
                    // تكملة مبلغ: مقبولة بس إذا اللي قبل «و» وحدة (الف/مليون) أو رقم، واللي بعدها الف/مليون
                    val prev = if (glued) out.lastOrNull() else out.getOrNull(out.size - 2)
                    prev != null && (isKM(prev) || prev.any { it.isDigit() }) && isKM(next)
                }
                else -> isKM(next) || isCurrency(next)
            }
            if (!ok) { out.add(toks[i]); i++; continue }
            if (glued) out.add("و")
            out.add(value.toString() + frac)
            i = end
        }
        return fractions(out).joinToString(" ")
    }

    private fun isDigitNum(t: String) = Regex("\\d[\\d.,]*").matches(Text.latinDigits(t))
    /** رقم صحيح بدون نقطة ولا فاصلة: بس هاد اللي منجمع معه «ونص» (النقطة بالتطبيق فاصل آلاف، فما منخمّن). */
    private fun isWholeNum(t: String) = Regex("\\d+").matches(Text.latinDigits(t))
    private fun fracOf(k: String): String? = when (k) { in halfWords -> "0.5"; in quarterWords -> "0.25"; else -> null }
    /** «ونص» ملزوقة أو «و نص» منفصلة عند [i]: (الكسر، عدد الكلمات). */
    private fun andFrac(t: List<String>, i: Int): Pair<String, Int>? {
        val a = t.getOrNull(i)?.let { nk(it) } ?: return null
        if (a == "و") return t.getOrNull(i + 1)?.let { fracOf(nk(it)) }?.let { it to 2 }
        if (a.length > 1 && a.startsWith("و")) return fracOf(a.substring(1))?.let { it to 1 }
        return null
    }
    private fun plus(a: String, f: String): String =
        java.math.BigDecimal(Text.latinDigits(a)).add(java.math.BigDecimal(f)).stripTrailingZeros().toPlainString()

    /**
     * الكسور المحكية مع الف/مليون: «نص مليون» = 0.5 مليون، «ربع مليون» = 0.25 مليون، «مليون ونص» = 1.5 مليون،
     * «2 مليون ونص» = 2.5 مليون، «2 ونص مليون» = 2.5 مليون. بدون الف/مليون بعدها ما منلمس شي.
     * («500 الف ونص» ما بتتحوّل — الرقم قبلها كبير والمعنى مو أكيد، فالمحلل بيرفضها ويسأل.)
     */
    private fun fractions(t0: List<String>): List<String> {
        val t = t0.toMutableList()
        var i = 0
        while (i < t.size) {
            val k = nk(t[i])
            val prev = t.getOrNull(i - 1)
            // «نص مليون» / «ربع الف» (مو بعد رقم ولا بعد «و»)
            val f = fracOf(k)
            if (f != null && t.getOrNull(i + 1)?.let { isKM(it) } == true && (prev == null || (!isDigitNum(prev) && nk(prev) != "و" && !isKM(prev)))) {
                t[i] = f; i++; continue
            }
            // «2 ونص مليون»
            if (isWholeNum(t[i])) {
                val af = andFrac(t, i + 1)
                if (af != null && t.getOrNull(i + 1 + af.second)?.let { isKM(it) } == true && (prev == null || nk(prev) != "و")) {
                    t[i] = plus(t[i], af.first); repeat(af.second) { t.removeAt(i + 1) }; i++; continue
                }
            }
            // «مليون ونص» / «5 مليون ونص» (بس إذا ما بعدها الف/مليون تانية أو رقم)
            if (isKM(t[i])) {
                val af = andFrac(t, i + 1)
                val after = af?.let { t.getOrNull(i + 1 + it.second) }
                if (af != null && (after == null || (!isKM(after) && !isDigitNum(after) && !isNumWord(nk(after))))) {
                    if (prev != null && isDigitNum(prev)) {
                        val v = if (isWholeNum(prev)) java.math.BigDecimal(Text.latinDigits(prev)) else java.math.BigDecimal(1000)
                        if (v <= java.math.BigDecimal(20) && nk(t.getOrNull(i - 2) ?: "") != "و") {
                            t[i - 1] = plus(prev, af.first); repeat(af.second) { t.removeAt(i + 1) }; i++; continue
                        }
                    } else if (prev == null || (nk(prev) != "و" && !isKM(prev))) {
                        // كلمة «الفين/مليونين» = 2، غيرها = 1
                        val base = if (nk(t[i]).let { it == nk("الفين") || it == nk("ألفين") || it == nk("مليونين") }) "2" else "1"
                        val unit = if (Text.key(t[i]) in millionKeys) "مليون" else "الف"
                        t[i] = unit; t.add(i, plus(base, af.first)); repeat(af.second) { t.removeAt(i + 2) }; i += 2; continue
                    }
                }
            }
            i++
        }
        return t
    }

    /** للتحقق من الأسماء: هل الكلمة رقم مكتوب بالحروف (أو بداية رقم مركّب)؟ */
    fun isNumberWord(w: String): Boolean { val k = nk(w); return isNumWord(k) || isHead(k) }

    /** قيمة رقم صغير مكتوب بالحروف أو بالأرقام («سبعة» = 7، «12» = 12) — لرقم العملية. null إذا مو رقم كامل. */
    fun valueOf(text: String): Int? {
        val t = Text.latinDigits(Text.clean(text)).removePrefix("#").trim()
        t.toIntOrNull()?.let { return it }
        val toks = t.split(" ").filter { it.isNotEmpty() }
        if (toks.isEmpty()) return null
        val r = run(toks, 0) ?: return null
        return if (r.second == toks.size) r.first else null
    }

    /** بيرجّع النص بعد تحويل الأرقام المكتوبة بالحروف (خارج الأقواس فقط). */
    fun normalize(text: String): String {
        if (text.isBlank()) return text
        val pieces = mutableListOf<String>()
        var last = 0
        for (m in Regex("\\([^)]*\\)?").findAll(text)) {
            val before = text.substring(last, m.range.first).trim()
            if (before.isNotEmpty()) pieces.add(convertSegment(before))
            pieces.add(m.value)
            last = m.range.last + 1
        }
        val tail = text.substring(last).trim()
        if (tail.isNotEmpty()) pieces.add(convertSegment(tail))
        return pieces.joinToString(" ")
    }
}
