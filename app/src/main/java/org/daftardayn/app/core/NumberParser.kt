package org.daftardayn.app.core

/**
 * تفسير المبالغ المكتوبة بالعامية. مبني على قواعد H1B المعتمدة مع تشديد حالات الالتباس:
 *  - النقطة المتبوعة بـ3 أرقام بالضبط = فاصل آلاف، غير ذلك = كسر عشري.
 *  - (أ) «A و B» بدون أي وحدة و B < 1000 → A×1000 + B.
 *  - (ب) إذا انتهى المركّب بـ«الف» تنطبق «الف» على كل جزء بلا وحدة.
 *  - جزء بلا وحدة بجانب جزء له وحدة: يُقبل كليرة فقط إذا كان ≥ 1000، وإلا يُسأل (لا تخمين).
 *  - أي كلمة غير معروفة أو صيغة غير واضحة → لا تسجيل، يُطلب إعادة الكتابة.
 *  - أي مبلغ ≥ 500,000,000 ل.ل يحتاج تأكيد.
 */
object NumberParser {
    data class Result(
        val lira: Long?,
        val message: String,
        val needsConfirmation: Boolean = false,
        /** هل المبلغ مركّب أو بالدولار (لعرض التفصيل للمستخدم). */
        val detail: String = "",
        /** رقم بدون أي وحدة وأقل من 1000 (مثلاً «50»): غالباً المقصود آلاف، فبيتسأل قبل التسجيل. */
        val small: Boolean = false,
        /** «1.500 مليون» / «1.500 دولار»: قراءتين ممكنتين (الرقم كما كُتب ← بديل عشري، بديل آلاف). المحرّك بيسأل بزرّين. */
        val alts: List<Pair<String, String>> = emptyList()
    ) {
        /** سطر التأكيد: مبلغ كبير أو مبلغ صغير بدون وحدة. */
        fun warn(): String = when {
            lira == null -> ""
            small -> "⚠️ مبلغ صغير بدون وحدة: ${Money.both(lira)} — إذا قصدك آلاف اكتبه مثلاً «$lira الف». متأكد إنو $lira ليرة بس؟"
            else -> "⚠️ مبلغ كبير: ${Money.both(lira)} — متأكد؟"
        }
    }

    /** حد التأكيد للعملة الأساسية الحالية (ليرة لبنانية: 500,000,000). */
    val CONFIRM_THRESHOLD: Long get() = Money.main.confirmMinor
    /** سقف أعلى معقول (ترليون وحدة صغرى): أكبر منه بيُرفض بدل ما تلتف المجاميع. */
    const val MAX_AMOUNT = 1_000_000_000_000L

    private enum class Unit { NONE, K, M, SEC }
    private data class Seg(val num: String?, val unit: Unit, val sec: Boolean = false)

    private val thousandWords = setOf("الف", "ألف", "آلاف", "الاف", "ألاف")
    private val twoThousandWords = setOf("الفين", "ألفين")
    private val millionWords = setOf("مليون", "ملايين", "ملاين")
    private val twoMillionWords = setOf("مليونين")
    private val vocabKeys: Set<String> by lazy {
        (thousandWords + twoThousandWords + millionWords + twoMillionWords + setOf("و")).map { Text.key(it) }.toSet() +
            Cur.values().flatMap { c -> c.words.map { Text.key(it) } }
    }

    /** هل الكلمة جزء من كتابة مبلغ (رقم، وحدة، «و»، اسم عملة…)؟ أي كلمة غيرها بعد المبلغ = ملاحظة. */
    fun isAmountToken(w: String): Boolean = w.any { it.isDigit() || it == '$' || it == '€' || it == '₺' } || Text.key(w) in vocabKeys

    fun parse(text: String): Result {
        if (text.isBlank()) return fail("ما في مبلغ")
        val main = Money.main
        val sec = Money.second
        val scale = main.scale
        var s = Cur.normalizePhrases(Text.latinDigits(text).trim())
        s = s.replace(Regex("\\$\\s*(\\d[\\d.,]*)"), "$1 دولار ")
        s = s.replace("$", " دولار ")
        s = s.replace(Regex("€\\s*(\\d[\\d.,]*)"), "$1 يورو ")
        s = s.replace("€", " يورو ")
        s = s.replace(Regex("₺\\s*(\\d[\\d.,]*)"), "$1 ₺ ")
        // فصل الوحدة الملتصقة بالرقم: 30الف → 30 الف ، و500 → و 500
        s = s.replace(Regex("(\\d)([^\\d\\s.,])"), "$1 $2")
        s = s.replace(Regex("(^|\\s)و(\\d)"), "$1و $2")
        // كلمات العملة الأساسية = حشو (بتتشال)، والثانية = مبلغ بعملة تانية (بيتحوّل)، وأي عملة تانية = رفض واضح
        val tokens = mutableListOf<String>()
        for (t in s.split(Regex("\\s+"))) {
            if (t.isEmpty()) continue
            val cw = Cur.byWord(t)
            if (cw != null && cw == main) continue
            tokens.add(t)
        }
        if (tokens.isEmpty()) return fail("ما في مبلغ")

        // تقسيم إلى أجزاء بحسب «و» ثم مقاطع داخل كل جزء
        val parts = mutableListOf<MutableList<Seg>>(mutableListOf())
        var pendingNum: String? = null
        fun flushNum() {
            if (pendingNum != null) { parts.last().add(Seg(pendingNum, Unit.NONE)); pendingNum = null }
        }
        for (tok in tokens) {
            when {
                tok == "و" -> { flushNum(); parts.add(mutableListOf()) }
                isNumberToken(tok) -> { flushNum(); pendingNum = tok }
                tok in thousandWords -> { parts.last().add(Seg(pendingNum, Unit.K)); pendingNum = null }
                tok in millionWords -> { parts.last().add(Seg(pendingNum, Unit.M)); pendingNum = null }
                Cur.byWord(tok) != null -> {
                    val cw = Cur.byWord(tok)!!
                    if (cw != sec) return fail("عملة اليوم ${main.nameAr}" + (if (sec != null) " والثانية ${sec.nameAr}" else " بس") + " — ما بقبل مبلغ بـ${cw.nameAr}. غيّر العملة من الإعدادات قبل ما تفتح اليوم.")
                    if (!Money.hasSecond) return fail("سعر ${cw.nameAr} مقابل ${main.nameAr} مو محدّد — اكتب مثلاً: سعر الصرف 1.1")
                    if (pendingNum != null) { parts.last().add(Seg(pendingNum, Unit.SEC)); pendingNum = null }
                    else {
                        // «500 الف ليرة» / «الفين ليرة»: الوحدة (الف/مليون) صارت بعملة الثانية
                        val last = parts.last().lastOrNull()
                        if (last != null && (last.unit == Unit.K || last.unit == Unit.M) && !last.sec) parts.last()[parts.last().lastIndex] = last.copy(sec = true)
                        else return fail("كلمة «${cw.nameAr}» بدون رقم")
                    }
                }
                tok in twoThousandWords -> {
                    if (pendingNum != null) return fail("صيغة غير واضحة: $text")
                    parts.last().add(Seg("2", Unit.K))
                }
                tok in twoMillionWords -> {
                    if (pendingNum != null) return fail("صيغة غير واضحة: $text")
                    parts.last().add(Seg("2", Unit.M))
                }
                else -> return fail("كلمة غير مفهومة بالمبلغ: «$tok»")
            }
        }
        flushNum()
        if (parts.any { it.isEmpty() }) return fail("صيغة غير واضحة: $text")
        // «8 مليون و 500 الف» = رقم واحد مركّب (مليون ثم الف، كل مقطع له وحدته)، مو جزأين. «و» بين مليون وألف
        // كلام عادي بالعربي، وما بتغيّر المجموع؛ بس بتخلّينا نقبل «8 مليون و 500 الف و 175 دولار» (جزء ليرة + جزء دولار).
        var merged: MutableList<Seg>? = null
        run {
            var i = 0
            while (i < parts.size - 1) {
                val a = parts[i]; val b = parts[i + 1]
                // بنندمج بس ليرة (عملة اليوم الأساسية) مع ليرة: «مليون و 500 الف دولار» مو منّا (كانت جزأين ومنضل عليها)
                val aUnits = a.all { (it.unit == Unit.M || it.unit == Unit.K) && !it.sec }
                if (merged == null && aUnits && a.last().unit == Unit.M && b.all { it.unit == Unit.K && !it.sec }) { a.addAll(b); parts.removeAt(i + 1); merged = a } else i++
            }
        }
        // احتياط: بعد الدمج ما منقبل جزء تاني بلا وحدة («و 1500») ولا ألف/مليون إضافية بنفس عملة الأول («و 3 الف»)؛
        // كانت مرفوضة قبل (أكثر من جزأين) وبتضل مرفوضة. الجزء الثاني المسموح هو بعملة تانية (دولار...).
        // بعد الدمج: مسموح جزء واحد بس زيادة، وبعملة تانية صريحة (175 دولار). غير هيك ملتبس.
        val mg = merged
        if (mg != null) {
            val others = parts.filter { it !== mg }
            if (others.size > 1 || others.any { p -> !p.all { it.unit == Unit.SEC || it.sec } }) return ambiguous(text)
        }
        if (parts.size > 2) return fail("المبلغ فيه أكثر من جزأين — اكتبه بشكل أوضح")
        val segs = parts.flatten()
        if (segs.size > 3) return fail("المبلغ طويل وغير واضح — اكتبه بشكل أوضح")
        // داخل الجزء الواحد: أكثر من مقطع مسموح فقط إذا لكل مقطع وحدة (مثل 10 مليون 135 الف)
        for (p in parts) if (p.size > 1 && p.any { it.unit == Unit.NONE }) return ambiguous(text)

        // نقطة + 3 أرقام مع «مليون» أو مع عملة فيها سنتات (دولار/يورو…): ممكن تكون كسر (1.5) أو فاصل آلاف (1,500) — منسأل
        for (sg in segs) {
            val n = sg.num ?: continue
            if (!Regex("[1-9]\\d{0,2}\\.\\d{3}").matches(n)) continue
            val withCents = when {
                sg.unit == Unit.M -> true
                sg.unit == Unit.K -> true   // v2.4: «1.500 الف» = 1,500 الف ولا 1.5 الف؟ منسأل
                sg.unit == Unit.SEC || sg.sec -> (sec?.decimals ?: 0) > 0
                sg.unit == Unit.NONE -> main.decimals > 0
                else -> false
            }
            if (!withCents) continue
            val whole = n.substringBefore('.')
            val frac = n.substringAfter('.').trimEnd('0')
            // بالسنتات (خانتين): «1.125 دولار» ما بتنقرأ كسر أصلاً، فما في التباس
            val maxDec = if (sg.unit == Unit.M) 6 else if (sg.unit == Unit.K) 3 else if (sg.unit == Unit.NONE) main.decimals else (sec?.decimals ?: 0)
            if (frac.length > maxDec) continue
            val dec = when {
                frac.isEmpty() -> whole
                frac.length == 3 -> "$whole.${frac}0"   // 4 خانات = كسر أكيد (ما بينقرأ فاصل آلاف)
                else -> "$whole.$frac"
            }
            val thou = whole + n.substringAfter('.')
            val unitWord = when { sg.unit == Unit.M -> " مليون"; sg.unit == Unit.K -> " الف"; sg.unit == Unit.SEC || sg.sec -> " " + (sec?.nameAr ?: ""); else -> "" }
            return Result(null, "الرقم «$n$unitWord» ممكن يعني $dec$unitWord أو $thou$unitWord — اختار.", alts = listOf(n to dec, n to thou))
        }

        val total: Long
        var detail = ""
        try {
            if (segs.all { it.unit == Unit.NONE }) {
                total = when (segs.size) {
                    1 -> unitless(segs[0].num!!, scale) ?: return fail("رقم غير واضح: ${segs[0].num}")
                    2 -> {
                        // القاعدة (أ)
                        val a = integerLira(segs[0].num!!) ?: return ambiguous(text)
                        val b = integerLira(segs[1].num!!) ?: return ambiguous(text)
                        if (parts.size == 2 && b < 1000) {
                            // v2.4: رقم أول 6 خانات وأكتر (100000 و 500): غالباً مجموع عادي مش «A.B» بالآلاف → منسأل
                            if (a >= 100_000L && scale == 1L) {
                                fun fmt(n: Long) = n.toString().reversed().chunked(3).joinToString(",").reversed()
                                val lit = Math.addExact(a, b); val sh = Math.addExact(Math.multiplyExact(a, 1000L), b)
                                val tok = Text.latinDigits(text.trim())
                                return Result(null, "المبلغ «$tok» ممكن يعني ${fmt(lit)} (مجموع عادي) أو ${fmt(sh)} (الأول بالآلاف) — اختار.", alts = listOf(tok to fmt(lit), tok to fmt(sh)))
                            }
                            detail = "$a و $b = ${a}×1000 + $b"
                            Math.multiplyExact(Math.addExact(Math.multiplyExact(a, 1000L), b), scale)
                        } else return ambiguous(text)
                    }
                    else -> return ambiguous(text)
                }
            } else {
                var effective = segs
                // القاعدة (ب): المركّب ينتهي بـ«الف»
                if (segs.size > 1 && segs.last().unit == Unit.K && tokens.last() in thousandWords) {
                    effective = segs.map { if (it.unit == Unit.NONE) it.copy(unit = Unit.K) else it }
                }
                // v2.4: رقم أول كامل (6 خانات وأكتر، مثل 8115000) بجانب «و X الف»: قاعدة (ب) بتضربو بألف بصمت (8 مليار!)
                // أو القصد جمع عادي (8,115,000 + 150 الف). منسأل بقراءتين، وما بنخمّن.
                if (effective !== segs && segs.none { it.sec || it.unit == Unit.SEC }) {
                    val bigBare = segs.any { it.unit == Unit.NONE && (integerLira(it.num!!) ?: 0L) >= 10_000L }
                    if (bigBare) {
                        try {
                            fun total(list: List<Seg>, literalBare: Boolean): Long? {
                                var t = 0L
                                for ((i, sg) in list.withIndex()) {
                                    val orig = segs[i]
                                    val v = if (orig.unit == Unit.NONE && literalBare) integerLira(orig.num!!)?.let { Math.multiplyExact(it, scale) }
                                    else when (sg.unit) {
                                        Unit.NONE -> integerLira(sg.num!!)?.let { Math.multiplyExact(it, scale) }
                                        Unit.K -> scaled(sg.num, 1_000L * scale, 3 + main.decimals)
                                        Unit.M -> scaled(sg.num, 1_000_000L * scale, 6 + main.decimals)
                                        else -> null
                                    }
                                    t = Math.addExact(t, v ?: return null)
                                }
                                return t
                            }
                            val a = total(effective, true); val b = total(effective, false)
                            if (a != null && b != null && a != b && a % scale == 0L && b % scale == 0L) {
                                // الأرقام بالوحدة الكبيرة (ليرة/يورو/دولار…) مو بالوحدة الصغرى — وإلا بتنعرض 100× أكبر بالعملات اللي إلها سنتات
                                fun fmt(n: Long) = (n / scale).toString().reversed().chunked(3).joinToString(",").reversed()
                                val tok = Text.latinDigits(text.trim())
                                return Result(null, "المبلغ «$tok» ممكن يعني ${fmt(a)} (الرقم الأول كما هو + الباقي بالألوف) أو ${fmt(b)} (كل الأجزاء بالألوف) — اختار.",
                                    alts = listOf(tok to fmt(a), tok to fmt(b)))
                            }
                        } catch (_: ArithmeticException) { return ambiguous(text) }
                    }
                }
                var sum = 0L
                val pieces = mutableListOf<String>()
                for (sg in effective) {
                    val v: Long = when (sg.unit) {
                        Unit.NONE -> {
                            val n = integerLira(sg.num!!)?.let { Math.multiplyExact(it, scale) } ?: return fail("رقم غير واضح: ${sg.num}")
                            if (n < 1000 * scale) return ambiguous(text)
                            pieces.add(Money.lira(n)); n
                        }
                        Unit.K, Unit.M -> {
                            val k = if (sg.unit == Unit.K) 1_000L else 1_000_000L
                            val lbl = if (sg.unit == Unit.K) "الف" else "مليون"
                            if (sg.sec) {
                                val secMinor = scaled(sg.num, k * sec!!.scale, (if (sg.unit == Unit.K) 3 else 6) + sec.decimals) ?: return fail("رقم غير واضح مع «$lbl»")
                                val l = Money.fromSecond(secMinor)
                                pieces.add("${sec.fmt(secMinor)} = ${Money.lira(l)}"); l
                            } else scaled(sg.num, k * scale, (if (sg.unit == Unit.K) 3 else 6) + main.decimals)?.also { pieces.add(Money.lira(it)) } ?: return fail("رقم غير واضح مع «$lbl»")
                        }
                        Unit.SEC -> {
                            val secMinor = scaled(sg.num, sec!!.scale, sec.decimals) ?: return fail("رقم ${sec.nameAr} غير واضح")
                            val l = Money.fromSecond(secMinor)
                            pieces.add("${sec.fmt(secMinor)} = ${Money.lira(l)}"); l
                        }
                    }
                    sum = Math.addExact(sum, v)
                }
                total = sum
                if (effective.size > 1 || effective.any { it.unit == Unit.SEC || it.sec }) detail = pieces.joinToString(" + ")
            }
        } catch (e: ArithmeticException) {
            return fail("المبلغ كبير جداً")
        }
        if (total <= 0) return fail("المبلغ لازم يكون أكبر من صفر")
        if (total > MAX_AMOUNT) return fail("المبلغ كبير جداً — اكتبه بشكل أوضح")
        // سؤال «مبلغ صغير بدون وحدة» خاص بالليرة اللبنانية (باسل 50 = 50 ولا 50 ألف؟)
        val small = main == Cur.LBP && segs.size == 1 && segs[0].unit == Unit.NONE && total < 1000
        val needs = total >= CONFIRM_THRESHOLD || small
        return Result(total, if (small) "مبلغ صغير بدون وحدة — يحتاج تأكيد" else if (needs) "مبلغ كبير — يحتاج تأكيد" else "تم", needs, detail, small)
    }

    private fun fail(msg: String) = Result(null, msg)
    private fun ambiguous(text: String) =
        Result(null, "المبلغ «${text.trim()}» ملتبس — اكتبه بشكل أوضح، مثلاً: 1,500,000 أو مليون و 500 الف أو 1345 و 500")

    private fun isNumberToken(t: String) = Regex("\\d[\\d.,]*").matches(t) && t.last().isDigit()

    /** تطبيع الرقم: فواصل الآلاف بالفاصلة، والنقطة+3 أرقام بالضبط = فاصل آلاف. يرجع "123" أو "12.5". */
    private fun normalizeNumber(raw: String): String? {
        var t = raw
        // «0.250» = كسر عشري مو فاصل آلاف (وإلا «0.250 مليون» بتتضخّم ×1000 بصمت)
        if (Regex("0\\.\\d+").matches(t)) return t
        if (t.contains(',')) {
            if (!Regex("\\d{1,3}(,\\d{3})+(\\.\\d+)?").matches(t)) return null
            t = t.replace(",", "")
        }
        // النقطة المتبوعة بـ3 أرقام بالضبط (ولا يليها رقم) = فاصل آلاف — يُطبّق حتى الثبات
        while (true) {
            val n = t.replace(Regex("(\\d)\\.(\\d{3})(?!\\d)"), "$1$2")
            if (n == t) break
            t = n
        }
        if (!Regex("\\d+(\\.\\d+)?").matches(t)) return null
        return t
    }

    /** رقم بدون وحدة بأصغر وحدة: ليرة = صحيح بدون كسور، وعملة بسنتات = حتى خانتين عشريتين. */
    private fun unitless(raw: String, scale: Long): Long? =
        if (scale == 1L) integerLira(raw) else scaled(raw, scale, 2)

    private fun integerLira(raw: String): Long? {
        val t = normalizeNumber(raw) ?: return null
        if (t.contains('.')) return null
        return t.toLongOrNull()
    }

    /** رقم (قد يكون عشرياً) × مضاعف، بحد أقصى [maxFrac] خانات عشرية. num=null يعني 1. */
    private fun scaled(raw: String?, mult: Long, maxFrac: Int): Long? {
        if (raw == null) return mult
        val t = normalizeNumber(raw) ?: return null
        val whole = t.substringBefore('.')
        val frac = if (t.contains('.')) t.substringAfter('.') else ""
        if (frac.length > maxFrac) return null
        val w = whole.toLongOrNull() ?: return null
        var f = 0L
        if (frac.isNotEmpty()) {
            var unit = mult
            repeat(frac.length) { unit /= 10 }
            f = frac.toLong() * unit
        }
        return Math.addExact(Math.multiplyExact(w, mult), f)
    }
}
