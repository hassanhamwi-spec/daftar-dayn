package org.daftardayn.app.core

import java.time.LocalDateTime

/** رد التطبيق: رسائل + أزرار اختيار (عند وجود سؤال تأكيد). */
/** formal = نص القالب الرسمي لكشف (للنسخ/المشاركة/الطباعة)؛ null إذا الرد مو كشف. */
/** image = مفتاح صورة تنعرض مع الرد (مثلاً «scan:3» = صورة الصف 3 من آخر جدول انصوّر)؛ الواجهة بتعرضها إذا عندها. */
data class Reply(val texts: List<String>, val options: List<String> = emptyList(), val formal: String? = null, val exported: Boolean = false, val image: String? = null)

/**
 * محرّك المحادثة: يفهم الأمر، يسأل عند أي التباس، ينفّذ على اليوم، ويحفظ كل عملية ناجحة فوراً.
 * لا يسجّل شيئاً بالتخمين: أي اسم شبيه، مبلغ كبير، سداد زائد، دمج، إلغاء، أو إغلاق → سؤال تأكيد.
 */
class Engine(
    private val store: FileStore,
    private val exporter: Exporter,
    private val config: Config,
    private val clock: () -> LocalDateTime
) {
    private class Opt(val label: String, val cancel: Boolean = false, val run: () -> Reply)
    /** abandon = الرسالة إذا انكتب أمر جديد بدل الجواب (لازم تبدأ بـ «(ألغيت السؤال السابق»). */
    private class Pending(val options: List<Opt>, val alias: Map<String, Opt> = emptyMap(), val abandon: String = ABANDON)

    var day: Day? = null
        private set
    private var pending: Pending? = null
    /** الأمر الحالي بعد التطبيع (لإعادة تنفيذه بقراءة مختلفة للمبلغ). */
    private var curRaw: String? = null
    /** نفس الأمر قبل تحويل الأرقام المكتوبة بالحروف. */
    private var curPre: String? = null
    private val vocab = Vocab()
    private val corrections = Corrections()
    /** آخر تاريخ نبّهنا فيه إنو اليوم المفتوح من تاريخ سابق (مرة وحدة لكل تاريخ). */
    private var staleWarned: java.time.LocalDate? = null
    private val settings = Settings()
    private var oilItems: List<OilItem> = config.items
    private var carryDecided = false
    /** صار خطأ بأرشفة سجل اليوم بعد تسجيل الإغلاق: ممنوع أي حركة جديدة حتى ما تضيع بعد إعادة التشغيل. */
    private var closeFailed = false
    private val known = LinkedHashMap<String, String>() // مفتاح → اسم معروض (أسماء الديون من الأيام السابقة)
    var startupWarnings: List<String> = emptyList()
        private set

    init { Money.resetDefault(config.rate) }

    /** عملة اليوم وسعرها: بتنضبط من إعدادات الأيام الجاية، أو من سطر OPEN لليوم المفتوح. */
    private fun applyProfile(m: Cur, s: Cur?) {
        val sec = if (s == m) null else s
        val r: Pair<java.math.BigInteger, java.math.BigInteger>? = when {
            sec == null -> null
            m == Cur.LBP && sec == Cur.USD -> java.math.BigInteger.valueOf(settings.rate ?: config.rate) to java.math.BigInteger.ONE
            else -> settings.rateFor(m, sec)
        }
        Money.setProfile(m, sec, r?.first ?: java.math.BigInteger.ZERO, r?.second ?: java.math.BigInteger.ONE)
    }
    private fun applySelectedProfile() = applyProfile(settings.mainCur, settings.secondCur)
    private fun applyOpenProfile(e: Event) {
        val m = Cur.byCode(e.arg(0)) ?: Cur.LBP
        val s = when (val v = e.arg(1)) { "" -> Cur.USD; "NONE" -> null; else -> Cur.byCode(v) }
        applyProfile(m, s)
    }

    // ════════════════ التشغيل وإعادة البناء ════════════════

    /** يقرأ السجل ويعيد بناء اليوم المفتوح. يرجع نص الحالة لعرضه (بدون حفظ بالمحادثة). */
    fun start(): String {
        queue.clear()
        known.clear()
        try { val vl = store.readVocab(); vocab.load(vl); corrections.load(vl) } catch (_: Exception) {}
        var settingsWarn: String? = null
        try {
            settings.load(store.readSettings(), store.settingsTailUnterminated())
            if (settings.rejected > 0) settingsWarn = "⚠️ ${settings.rejected} سطر تالف أو ناقص بملف الإعدادات (سعر صرف/أسعار/صناديق) وتجاهلته — راجع «اعدادات» وأسعار الزيت وسعر الصرف قبل ما تكمّل."
        } catch (_: Exception) { settings.clear() }
        refreshItems()
        applySelectedProfile()
        store.readNames().forEach { known.putIfAbsent(Text.key(it), it) }
        val warnings = mutableListOf<String>()
        day = null
        pending = null
        carryDecided = false
        closeFailed = false
        var lines = store.readJournal()
        var tornTail = 0
        try {
            if (lines.isNotEmpty() && store.journalTailUnterminated() && Event.decode(lines.last()) == null) {
                store.quarantineTornTail(); lines = lines.dropLast(1); tornTail = 1
            }
        } catch (_: Exception) {}
        var bad = 0
        var validAfterBad = 0
        var mismatched = 0
        var closeBase: String? = null
        var pos = 0; var seqGaps = 0; var seqOdd = 0; var seqOffset = 0
        for (line in lines) {
            pos++
            val e = Event.decode(line)
            if (e == null) { bad++; continue }
            if (e.seq != null && e.seq != pos + seqOffset) {
                if (e.seq > pos + seqOffset) seqGaps += e.seq - (pos + seqOffset) else seqOdd++
                seqOffset = e.seq - pos
            }
            if (bad > 0) validAfterBad++
            when (e.op) {
                Event.OPEN -> if (day == null) { day = Day(e.time); applyOpenProfile(e) }
                Event.CLOSE -> closeBase = e.arg(0)
                else -> {
                    val d = day ?: Day(e.time).also { day = it; applyProfile(Cur.LBP, Cur.USD) }
                    // سطر بصمته سليمة بس محتواه غير متوقع (مثلاً من نسخة أحدث/أقدم): ما منوقّف التشغيل، منعدّه «ما انطبق»
                    val ok = try { d.apply(e) is Outcome.Ok } catch (_: Exception) { false }
                    if (!ok) mismatched++
                }
            }
        }
        settingsWarn?.let { warnings.add(it) }
        if (bad + tornTail > 0) warnings.add("⚠️ لقيت ${bad + tornTail} سطر تالف بسجل اليوم (غالباً من انقطاع مفاجئ) وتجاهلته.")
        if (bad > 0 && validAfterBad > 0) warnings.add("⚠️ السطر التالف مو بآخر السجل — أرقام الحركات اللي بعده ممكن تكون انزاحت. راجع الكشف قبل ما تكمّل، وابعت «صدر الملف».")
        if (seqGaps > 0) warnings.add("⚠️ ناقص $seqGaps سطر من سجل اليوم (انمسح من النص بالكامل، مو بس تالف) — أرقام الحركات اللي بعده ممكن تكون انزاحت. راجع الكشف قبل ما تكمّل، وابعت «صدر الملف».")
        if (seqOdd > 0) warnings.add("⚠️ ترتيب أسطر سجل اليوم مو متوقع (سطر مكرر أو منقول) — راجع الكشف قبل ما تكمّل.")
        if (mismatched > 0) warnings.add("⚠️ $mismatched عملية ما انطبقت عند إعادة البناء — راجع الكشف.")
        if (closeBase != null) {
            // انقطع التطبيق بعد تسجيل الإغلاق وقبل الأرشفة: نكمل الأرشفة
            try { store.rotate(closeBase) } catch (e: Exception) {
                // الأرشفة فشلت: ممنوع أي حركة جديدة (كانت بتنلصق بالسجل المغلق وتضيع) لحد ما تنحل المشكلة
                closeFailed = true
                warnings.add("⚠️ ${e.message} — ما بسجّل حركات جديدة لحد ما ينحل (سكّر التطبيق وافتحه، وإذا ضلّ الخطأ ابعتلي).")
            }
            day = null
        }
        if (closeBase != null && !closeFailed) { jSeq = 0; seqBias = 0 } else { seqBias = seqOffset; jSeq = lines.size + seqOffset }
        if (day == null) applySelectedProfile()
        reconcile(warnings)
        startupWarnings = warnings
        val d = day
        val status = if (d == null) "ما في يوم مفتوح — أول حركة بتفتح يوم جديد من الصفر."
        else "اليوم ${Reports.date(d)} مفتوح من ${Reports.hm(d.openedAt)} — ${d.movements.size} حركة."
        if (day != null) { val now = clock().toLocalDate(); staleText(now)?.let { warnings.add(it); staleWarned = now } }
        return (listOf(status) + warnings).joinToString("\n")
    }

    fun transcript(): List<Pair<Boolean, String>> = store.readChat().mapNotNull {
        when {
            it.startsWith("U|") -> true to unesc(it.substring(2))
            it.startsWith("A|") -> false to unesc(it.substring(2))
            else -> null
        }
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n")
    private fun unesc(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                sb.append(if (s[i + 1] == 'n') '\n' else s[i + 1]); i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    val pendingOptions: List<String> get() = pending?.options?.map { it.label } ?: emptyList()

    // ════════════════ استقبال رسالة ════════════════

    // أوامر متعددة برسالة وحدة (سطر لكل أمر): تنفّذ بالترتيب، وتوقف عند أي سؤال وتكمل بعد الجواب.
    private val queue = ArrayDeque<String>()
    private var batchTotal = 0
    private var batchIndex = 0

    private fun lineHeader(i: Int, total: Int, line: String) = "🔹 $i/$total — $line"

    /** ينفّذ أسطر الطابور واحداً واحداً حتى يطلع سؤال أو يخلص. */
    private fun drain(texts: MutableList<String>) {
        while (queue.isNotEmpty() && pending == null) {
            val line = queue.removeFirst()
            batchIndex++
            val r = handleOne(line)
            texts.add(lineHeader(batchIndex, batchTotal, line) + "\n" + r.texts.joinToString("\n"))
        }
        if (pending != null && queue.isNotEmpty()) texts.add("⏸ وقفت عند هالسؤال. بعد جوابك بكمّل باقي ${queue.size} أمر تلقائياً.")
    }

    fun handle(input: String): Reply {
        val lines = Text.stripInvisible(input).split('\n', '\r').map { Text.clean(it) }.filter { it.isNotEmpty() }
        // «استيراد اصناف» + قائمة: الرسالة كلها أمر واحد (مش أمر لكل سطر)
        if (lines.isNotEmpty() && isImportHead(lines[0])) return importEntry(input)
        if (lines.size <= 1 && queue.isEmpty()) return handleOne(lines.firstOrNull() ?: "")
        val texts = mutableListOf<String>()
        if (lines.size > 1) {
            // رسالة جديدة متعددة الأسطر: أي طابور قديم بيتلغى
            if (queue.isNotEmpty()) { texts.add("(ألغيت ${queue.size} أمر قديم كانوا ناطرين)"); queue.clear() }
            pending?.let { texts.add(it.abandon); pending = null }
            queue.addAll(lines); batchTotal = lines.size; batchIndex = 0
            drain(texts)
            return Reply(texts, pendingOptions)
        }
        // سطر واحد والطابور فيه أوامر ناطرة = غالباً جواب على السؤال
        val line = lines[0]
        val hadPending = pending != null
        val r = handleOne(line)
        if (!hadPending) { queue.clear(); return r }
        if (r.texts.firstOrNull()?.startsWith("(ألغيت السؤال السابق") == true) {
            val n = queue.size; queue.clear()
            return Reply(r.texts + "ما نفّذت الـ $n أمر الباقيين لأنك كتبت أمر جديد — ابعتهم من جديد إذا بدك.", r.options)
        }
        texts.addAll(r.texts)
        drain(texts)
        return Reply(texts, pendingOptions)
    }

    private fun handleOne(input: String): Reply {
        val raw0 = Text.clean(Text.stripInvisible(input))
        if (raw0.isEmpty()) return Reply(emptyList(), pendingOptions)
        safeChat("U|" + esc(raw0))
        // قاموس التصحيح (غلطات الإملاء المحفوظة) — ما بينطبق على أوامر القاموس نفسه ولا على أزرار السؤال
        val isButton = pending?.options?.any { it.label == raw0 } == true
        val (fixedText, fixes) = if (isButton || isCorrectionCommand(raw0)) raw0 to emptyList() else corrections.apply(raw0)
        // زر سؤال: بيوصل متل ما هو (بدون تحويل أرقام) حتى يطابق الخيار
        val pre = if (isButton) raw0 else Cur.normalizePhrases(fixedText)
        val raw = if (isButton) raw0 else NumWords.normalize(pre)
        curRaw = raw
        curPre = pre
        val reply = try {
            (if (pending == null) nameNumberClash(pre, raw) else null) ?: process(raw)
        } catch (e: Exception) {
            pending = null
            val note = try { start(); "" } catch (x: Exception) { " (${x.message})" }
            Reply(listOf("⚠️ صار خطأ غير متوقع: ${e.message}$note\nما انسجّل شي من هالأمر."))
        }
        var texts = reply.texts
        if (fixes.isNotEmpty()) texts = listOf("↪ صحّحت: " + fixes.joinToString("، ") { "«${it.first}» ← «${it.second}»" }) + texts
        // تنبيه اليوم القديم: بعد أول حركة بتاريخ أحدث من تاريخ فتح اليوم (مرة وحدة لكل تاريخ)
        day?.movements?.lastOrNull()?.time?.toLocalDate()?.let { lt ->
            if (staleWarned != lt) staleText(lt)?.let { texts = texts + it; staleWarned = lt }
        }
        val r = reply.copy(texts = texts, options = pendingOptions)
        r.texts.forEach { safeChat("A|" + esc(it)) }
        return r
    }

    private fun safeChat(line: String) { try { store.appendChat(line) } catch (_: Exception) {} }

    /** تنبيه غير مانع: اليوم المفتوح بدأ بتاريخ قبل اليوم (يمكن نسيت تسكّره). */
    private fun staleText(today: java.time.LocalDate): String? {
        val d = day ?: return null
        val opened = d.openedAt.toLocalDate()
        if (!opened.isBefore(today)) return null
        val n = java.time.temporal.ChronoUnit.DAYS.between(opened, today)
        return "⚠️ انتبه: اليوم المفتوح بلّش بتاريخ ${Reports.date(d)} (من $n ${if (n == 1L) "يوم" else "أيام"}). إذا خلص شغل هداك اليوم اكتب «اغلق اليوم» ليبدأ يوم جديد — هلّق الحركات عم تنضاف عليه."
    }

    private fun isCorrectionCommand(t: String): Boolean {
        val k = Text.key(t)
        return k.startsWith("صحح ") || k.startsWith("تصحيح ") || k == "التصحيحات" || k == "تصحيحات" || k.startsWith("قاموس التصحيح") ||
            k.startsWith("انس تصحيح") || k.startsWith("انسي تصحيح") || k.contains("التصحيحات")
    }

    /**
     * «ام خمسة مليون» وفي حساب اسمه «ام خمسة»: كلمة الرقم ممكن تكون من الاسم — ما منخمّن، منسأل.
     * [pre] = النص قبل تحويل الأرقام بالحروف، [raw] = بعده.
     */
    private fun nameNumberClash(pre: String, raw: String): Reply? {
        val toks = pre.split(" ").filter { it.isNotEmpty() }
        val keys = toks.map { Text.key(it) }
        val d = day
        val pool = LinkedHashSet<String>()
        d?.let { pool.addAll(it.debtNames()); pool.addAll(it.waselNames()); for (b in it.customBoxes()) pool.addAll(it.ledgerNames(b)) }
        pool.addAll(known.values)
        for (n in pool.sortedByDescending { it.length }) {
            val nt = Text.key(n).split(" ").filter { it.isNotEmpty() }
            if (nt.isEmpty() || nt.none { NumWords.isNumberWord(it) }) continue
            for (i in 0..(keys.size - nt.size)) {
                if (keys.subList(i, i + nt.size) != nt) continue
                val after = toks.drop(i + nt.size)
                if (after.isEmpty()) break
                val asName = (toks.take(i + nt.size) + NumWords.normalize(after.joinToString(" "))).joinToString(" ")
                if (Text.key(asName) == Text.key(raw)) break
                val opts = mutableListOf(Opt("👤 $asName") { curRaw = asName; allowNumName = true; try { command(asName) } finally { allowNumName = false } })
                if (looseNumber(raw) == null) opts.add(Opt("🔢 $raw") { curRaw = raw; command(raw) })
                return ask("«${toks.subList(i, i + nt.size).joinToString(" ")}» اسم حساب موجود، بس فيه كلمة بتنقرا رقم. شو قصدك؟", opts)
            }
        }
        return null
    }

    /** خيار «👤 الاسم» بسؤال الاسم/الرقم: مسموح كلمة رقم قبل الوحدة لأنها من اسم الحساب. */
    private var allowNumName = false

    /**
     * كلمة رقم بالحروف ما انفهمت (متل «خمسة خمسين الف») مباشرة قبل الف/مليون/عملة: بدونها بتنحسب من الاسم
     * والمبلغ بيصير «الف» بس. منرجّع نص الكلمات أو null.
     */
    private fun looseNumber(raw: String): String? {
        val toks = raw.split(" ").filter { it.isNotEmpty() }
        val unit = setOf("الف", "ألف", "آلاف", "الاف", "ألاف", "الفين", "ألفين", "مليون", "ملايين", "ملاين", "مليونين").map { Text.key(it) }.toSet()
        var inParen = false
        for (i in toks.indices) {
            if (toks[i].contains('(')) inParen = true
            if (!inParen && i > 0 && (Text.key(toks[i]) in unit || Cur.byWord(toks[i]) != null)) {
                val p = toks[i - 1]
                val pk = Text.key(p)
                val numish = NumWords.isNumberWord(p) || (pk.length > 1 && pk.startsWith("و") && NumWords.isNumberWord(pk.substring(1)))
                if (numish) {
                    var j = i - 1
                    while (j > 0 && (NumWords.isNumberWord(toks[j - 1]) || Text.key(toks[j - 1]) == "و" || Text.key(toks[j - 1]).let { it.length > 1 && it.startsWith("و") && NumWords.isNumberWord(it.substring(1)) })) j--
                    return toks.subList(j, i + 1).joinToString(" ")
                }
            }
            if (toks[i].contains(')')) inParen = false
        }
        return null
    }

    // ═════ قاموس تصحيح الإملاء ═════
    private fun correctCmd(c: Cmd.Correct): Reply {
        val wrong = Text.clean(c.wrong)
        val right = Text.clean(c.right)
        val wk = Text.key(wrong)
        val ws = wk.split(" ").filter { it.isNotEmpty() }
        val problem = when {
            ws.isEmpty() || right.isEmpty() -> "صيغة التصحيح: صحح صاد الى باسل"
            ws.size > 3 -> "الغلط لازم يكون كلمة أو 3 كلمات بالكتير"
            wrong.any { it.isDigit() } || right.any { it.isDigit() } || NumWords.isNumberWord(wrong) -> "ما بصحّح أرقام — الأرقام لازم تنكتب صح"
            wrong.contains('|') || right.contains('|') || right.length > 40 -> "النص غير صالح"
            ws.any { CommandParser.isVerbWord(it) } || CommandParser.isYes(wrong) || CommandParser.isNo(wrong) -> "«$wrong» كلمة أمر — ما بقدر حوّلها لتصحيح"
            (wrong.split(" ") + right.split(" ")).any { t -> NumberParser.isAmountToken(t) || Text.key(t) in reservedFixWords || NumWords.isNumberWord(t) } ->
                "ما بصحّح كلمات المبالغ والعملات (الف، مليون، دولار، نص، كامل…) — هدول لازم يضلّوا متل ما هنّي"
            wk == Text.key(right) -> "الغلط والصح نفس الشي"
            else -> null
        }
        if (problem != null) return Reply(listOf("❌ $problem\nما حفظت شي."))
        // «الغلط» اسم حساب موجود؟ بعد التصحيح ما بيعود ينوصل له بالكتابة — تنبيه واضح قبل الحفظ
        val d = day
        val accounts = (d?.debtNames() ?: emptyList()) + (d?.waselNames() ?: emptyList()) + known.values + (d?.customBoxes()?.flatMap { d.ledgerNames(it) } ?: emptyList())
        val clash = accounts.firstOrNull { Text.key(it) == wk }
        val nameWarn = if (clash != null) "\n⚠️ انتبه: «$clash» اسم حساب موجود. بعد التصحيح أي أمر باسم «$clash» بيروح على «$right»، وما بتعود توصل لحساب «$clash» بالكتابة." else ""
        return ask("📝 من هلّق، كل ما يجي «$wrong» بالأمر بصحّحها لـ«$right» قبل ما نفّذ (وبكتبلك إني صحّحت).$nameWarn\nمتأكد؟",
            listOf(yes("✅ نعم، احفظ التصحيح") {
                val line = corrections.add(wrong, right)
                try { store.appendVocab(line); corrections.load(store.readVocab()); Reply(listOf("✅ انحفظ: «$wrong» ← «$right»\nلتشوف القاموس: التصحيحات — لتشيله: انسَ تصحيح $wrong")) }
                catch (e: Exception) { corrections.load(try { store.readVocab() } catch (_: Exception) { emptyList() }); Reply(listOf("❌ ما قدرت احفظ: ${e.message}")) }
            }))
    }

    private val reservedFixWords = setOf("كامل", "كله", "الكل", "بالكامل", "نص", "نصف", "ربع", "ثلث", "تلت", "و", "الي", "عدد", "رئيسي").map { Text.key(it) }.toSet()

    private fun correctionsList(): Reply {
        val es = corrections.entries()
        if (es.isEmpty()) return Reply(listOf("ما في تصحيحات محفوظة. لتضيف: صحح صاد الى باسل"))
        return Reply(listOf("📝 قاموس التصحيح:\n" + es.joinToString("\n") { "• ${it.first} ← ${it.second}" } + "\nلتشيل واحد: انسَ تصحيح ..."))
    }

    private fun forgetCorrection(w: String): Reply {
        val line = corrections.remove(w) ?: return Reply(listOf("ما عندي تصحيح لـ«${Text.clean(w)}»."))
        try { store.appendVocab(line) } catch (e: Exception) {
            try { corrections.load(store.readVocab()) } catch (_: Exception) {}   // الملف هو المرجع: منرجّع القاموس متل ما هو محفوظ
            return Reply(listOf("❌ ما قدرت احفظ: ${e.message}"))
        }
        return Reply(listOf("تمام، شلت تصحيح «${Text.clean(w)}»."))
    }

    // ═════ التحويل بين الحسابات ═════
    private fun transferCmd(c: Cmd.Transfer): Reply {
        val d = day ?: return Reply(listOf("ما في حركات اليوم لسا."))
        val chk = d.checkTransfer(c.id)
        if (chk is Outcome.Rejected) return Reply(listOf("❌ ${chk.message}"))
        val m = (chk as Outcome.Ok).movement
        val rem = d.transferRemaining(m)
        var amtWarn = ""
        val amount: Long = if (c.amountText == null) rem else {
            val (a, err) = amountOrError(c.amountText)
            if (err != null) return err
            if (a!!.needsConfirmation) amtWarn = a.warn()
            a.lira!!
        }
        if (amount > rem) return Reply(listOf("❌ المبلغ ${Money.both(amount)} أكبر من الباقي بالعملية #${m.id} (${Money.both(rem)}).\nما سجّلت شي."))
        val typed = Text.clean(c.target)
        if (m.book == Book.DEBT && Text.key(typed) == Text.key(m.name)) return Reply(listOf("❌ العملية #${m.id} أصلاً على حساب ${m.name}."))
        val go = { name: String -> transferConfirm(m.id, name, amount, c.note, amtWarn) }
        return when (val res = resolveDebtName(typed)) {
            is NameRes.Exact -> go(res.name)
            is NameRes.Similar -> ask("فهمت: تحويل ${Money.both(amount)} من #${m.id} — في اسم قريب من «$typed». مين قصدك؟",
                res.names.map { n -> Opt(n) { go(n) } } + Opt("اسم جديد: $typed") { guardNew(typed) { go(typed) } })
            is NameRes.New -> go(res.name)
        }
    }

    private fun transferConfirm(id: Int, target: String, amount: Long, note: String, amtWarn: String = ""): Reply {
        val d = day ?: return Reply(listOf("ما في يوم مفتوح."))
        val m = d.find(id) ?: return Reply(listOf("❌ ما في عملية رقم $id اليوم"))
        val tName = d.findDebtName(target) ?: target
        val isNew = d.findDebtName(target) == null
        val tb = d.balance(tName)
        val lines = mutableListOf<String>()
        var credit = false
        if (m.book == Book.WASEL) {
            val tot = d.waselTotal(m.name)
            lines.add("• واصل ${m.name}: ${Money.both(tot)} ← ${Money.both(tot - amount)}")
        } else {
            val sb = d.balance(m.name)
            lines.add("• حساب ${m.name}: ${Money.both(sb)} ← ${Money.both(sb - amount)}")
            if (sb - amount < 0) credit = true
        }
        lines.add("• حساب $tName${if (isNew) " (حساب جديد)" else ""}: ${Money.both(tb)} ← ${Money.both(tb + amount)}")
        val part = if (amount == m.amount && d.transfersFrom(m.id).isEmpty()) "العملية كاملة" else "جزء من العملية"
        val nt = if (note.isEmpty()) "" else " ($note)"
        val warn = (if (amtWarn.isNotEmpty()) "\n$amtWarn" else "") + (if (credit) "\n⚠️ رصيد ${m.name} بيصير دائن (إلو مصاري) لأنه سدّد قسم من قبل." else "") +
            (if (isNew) commandLike(tName)?.let { "\n⚠️ $it" } ?: "" else "")
        return ask(
            "🔁 تحويل $part #${m.id}:\n${Reports.moveLine(m, withBook = true)}\nالمبلغ: ${Money.both(amount)} ← دين على «$tName»$nt\n\nقبل ← بعد:\n${lines.joinToString("\n")}$warn\nمتأكد؟",
            listOf(yes("✅ نعم، حوّل") { doTransfer(id, tName, amount, note, credit) })
        )
    }

    private fun doTransfer(id: Int, target: String, amount: Long, note: String, confirmed: Boolean): Reply {
        val m = day?.find(id) ?: return Reply(listOf("❌ ما في عملية رقم $id اليوم"))
        return when (val o = commit(Event(clock(), Event.XFER, listOf(id.toString(), target, amount.toString(), note, Event.b(confirmed), m.name, m.amount.toString())))) {
            is Outcome.Ok -> {
                val d = day!!
                val out = o.movement
                val inn = d.xferPair(out)?.second
                remember(inn?.name ?: target)
                val src = if (m.book == Book.WASEL) "مجموع واصل ${m.name}: ${Money.both(d.waselTotal(m.name))} — ${Reports.waselResult(d, m.name)}"
                    else "${m.name}: ${Reports.balancePhrase(d.balance(m.name))}"
                Reply(listOf("✅ انحوّل ${Money.both(amount)} من #$id ← دين على ${inn?.name ?: target}${if (note.isEmpty()) "" else " ($note)"}\n$src\n${inn?.name ?: target}: ${Reports.balancePhrase(d.balance(inn?.name ?: target))}\n#${out.id} و #${inn?.id} · ${Reports.hm(out.time)}\n(للتراجع: الغي ${out.id})"))
            }
            is Outcome.NeedsConfirm -> ask(o.message, listOf(yes("✅ نعم، حوّل") { doTransfer(id, target, amount, note, true) }))
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
        }
    }

    private fun process(raw: String): Reply {
        val p = pending
        if (p != null) {
            p.options.firstOrNull { it.label == raw }?.let { pending = null; return it.run() }
            p.alias[Text.key(raw)]?.let { pending = null; return it.run() }
            val real = p.options.filter { !it.cancel }
            if (CommandParser.isYes(raw)) {
                if (real.size == 1) { pending = null; return real[0].run() }
                return Reply(listOf("في أكثر من خيار — اختار من الأزرار 👇"))
            }
            if (CommandParser.isNo(raw)) { pending = null; return p.options.firstOrNull { it.cancel }?.run() ?: Reply(listOf("تمام، ما سجّلت شي.")) }
            Text.latinDigits(raw).toIntOrNull()?.let { n ->
                if (n in 1..real.size) { pending = null; return real[n - 1].run() }
            }
            pending = null
            // أمر جديد بدل الجواب: نفس فحص «اسم فيه كلمة رقم» قبل التنفيذ
            val r = nameNumberClash(curPre ?: raw, raw) ?: command(raw)
            return r.copy(texts = listOf(p.abandon) + r.texts)
        }
        return command(raw)
    }

    private fun ask(prompt: String, options: List<Opt>, alias: Map<String, Opt> = emptyMap()): Reply {
        pending = Pending(options + Opt("❌ إلغاء", cancel = true) { Reply(listOf("تمام، ما سجّلت شي.")) }, alias)
        return Reply(listOf(prompt))
    }

    private fun yes(label: String = "✅ نعم، سجّل", run: () -> Reply) = Opt(label, run = run)

    // ════════════════ التنفيذ والحفظ ════════════════

    /** رقم آخر سطر مكتوب بسجل اليوم؛ كل سطر جديد بياخد رقم بعده (يكشف سطر ناقص عند إعادة البناء). */
    private var jSeq = 0
    /** فرق الترقيم المسجّل بالسجل (بعد سطر ناقص/مكرر)، حتى الأسطر الجديدة تكمّل على نفس الترقيم بدون تحذير تاني. */
    private var seqBias = 0
    private fun jappend(e: Event) {
        try { store.appendJournal(Event.encode(e, jSeq + 1)); jSeq++ }
        catch (x: Exception) {
            // الكتابة ممكن تكون وصلت للملف جزئياً أو كاملة قبل الاستثناء: منرجع منزامن الرقم مع عدد الأسطر الفعلي
            jSeq = try { store.readJournal().size + seqBias } catch (_: Exception) { jSeq }
            throw x
        }
    }

    private fun ensureDay(t: LocalDateTime): Day {
        day?.let { return it }
        jappend(Event(t, Event.OPEN, listOf(Money.main.code, Money.second?.code ?: "NONE")))
        val d = Day(t)
        // صناديق مدمجة محذوفة من أيام سابقة: بنسجّل حذفها بأول اليوم (علامة «من يوم سابق») ليعرفها اليوم
        for (tag in settings.hidden) {
            val e = Event(t, Event.BDEL, listOf(tag, "", Event.b(true)))
            if (d.apply(e) is Outcome.Ok) jappend(e)
        }
        day = d
        return d
    }

    /** يوفّق حالة الحذف بين سجل اليوم وملف الإعدادات (لو انقطع التطبيق بين الكتابتين). السجل هو المرجع. */
    private fun reconcile(warnings: MutableList<String>) {
        val d = day ?: return
        try {
            for (b in listOf(Book.DEBT, Book.WASEL, Book.OIL)) {
                val dayDel = d.isDeleted(b)
                val setDel = b.name in settings.hidden
                val at = d.movements.lastOrNull { (it.type == MType.BOXDEL || it.type == MType.BOXNEW) && it.book == b }?.time ?: clock()
                if (dayDel && !setDel) saveSetting(settings.encodeDelete(at, "@${b.name}"))
                if (!dayDel && setDel) {
                    if (d.movements.any { it.type == MType.BOXNEW && it.book == b }) saveSetting(settings.encodeRestore(at, "@${b.name}"))
                    else { // انقطع التطبيق بعد فتح اليوم وقبل تسجيل الحذف المرحَّل: منكمّله بدل ما نرجّع الصندوق
                        val e = Event(d.openedAt, Event.BDEL, listOf(b.name, "", Event.b(true)))
                        if (d.apply(e) is Outcome.Ok) jappend(e)
                    }
                }
            }
            for (box in d.customBoxes()) {
                if (d.customDeleted(box) && settings.findBox(box) != null) {
                    val at = d.customAll(box).lastOrNull { it.type == MType.BOXDEL }?.time ?: clock()
                    saveSetting(settings.encodeDelete(at, box))
                }
            }
        } catch (x: Exception) { warnings.add("⚠️ ما قدرت وفّق حالة الصناديق المحذوفة: ${x.message}") }
    }

    /** ينفّذ الحدث على اليوم، ويحفظه فوراً إذا نجح. عند فشل الحفظ يُعاد بناء اليوم من السجل. */
    private fun commit(e: Event): Outcome {
        if (closeFailed) return Outcome.Rejected("صار خطأ بإغلاق اليوم قبل شوي — سكّر التطبيق وافتحه من جديد ليكتمل الإغلاق، وبعدها سجّل (ما بسجّل شي هلق حتى ما يضيع).")
        // قاعدة أمان: ما بينفتح يوم جديد وفي أرصدة مرحّلة بانتظار قرارك (ترحيل أو صفر) — حتى ما تضيع بصمت
        if (day == null && e.op != Event.CARRY && !carryDecided && readCarry().any { it[0] != "CREDIT" })
            return Outcome.Rejected("في أرصدة من آخر يوم مغلق بانتظار قرارك (ترحيل أو صفر) — أعد كتابة الأمر وبسألك.")
        val d = try { ensureDay(e.time) } catch (x: Exception) { return Outcome.Rejected("ما قدرت احفظ: ${x.message}") }
        val o = d.apply(e)
        if (o is Outcome.Ok) {
            try {
                jappend(e)
            } catch (x: Exception) {
                start()
                return Outcome.Rejected("ما قدرت احفظ العملية على الجهاز: ${x.message} — ما انسجّلت.")
            }
        }
        return o
    }

    private fun remember(name: String) {
        val k = Text.key(name)
        if (k !in known) {
            known[k] = name
            try { store.addName(name) } catch (_: Exception) {}
        }
    }

    // ════════════════ مطابقة الأسماء ════════════════

    private sealed class NameRes {
        data class Exact(val name: String) : NameRes()
        data class Similar(val names: List<String>) : NameRes()
        data class New(val name: String, val warning: String?) : NameRes()
    }

    private fun similar(input: String, pool: Collection<String>): List<String> {
        val k = Text.key(input)
        val ns = k.replace(" ", "")
        val out = LinkedHashMap<String, String>()
        for (n in pool) {
            val nk = Text.key(n)
            if (nk == k) continue
            val nns = nk.replace(" ", "")
            val shorter = minOf(ns.length, nns.length)
            val hit = nns == ns ||
                Text.softKey(nk).replace(" ", "") == Text.softKey(k).replace(" ", "") ||
                (shorter >= 3 && (nns.contains(ns) || ns.contains(nns))) ||
                (shorter >= 3 && Text.distance(nns, ns) <= 1) ||   // v2.4: كمان الأسماء القصيرة (حسن/حسين، عمر/عمار) بتنسأل
                (shorter >= 7 && Text.distance(nns, ns) <= 2)
            if (hit) out.putIfAbsent(nk, n)
        }
        return out.values.take(5)
    }

    /** الكلمة التانية بتخلّي أول كلمة جزء من اسم مركّب (فتح الله، صدر الدين) مو أمر. */
    private val nameCompoundSecond = setOf("الله", "الدين", "الرحمن", "الاسلام", "الحق", "العابدين")

    /**
     * v2.4: كلمة أمر بأول الاسم الجديد أو آخره (امسح زيد، زيد امسح) = غالباً أمر مكتوب غلط → سؤال.
     * fuzzy=false (دفاتر الأسماء): بس التطابق التام، بدون التشابه مع الصناديق ولا كلمات الأوامر التقريبي (وائل/حسام ما بينسألوا).
     */
    private fun commandLike(name: String, fuzzy: Boolean = true): String? {
        val ws = Text.key(name).split(" ").filter { it.isNotEmpty() }
        if (ws.isEmpty()) return null
        val first = ws.first()
        if (fuzzy) {
            settings.boxes.values.firstOrNull { b ->
                val h = Text.key(name).split(" ").take(b.key.split(" ").size).joinToString(" ")
                h.length >= 4 && Text.distance(h, b.key) <= 1
            }?.let { return "الاسم قريب من صندوق «${it.name}» — يمكن قصدك الصندوق (غلطة كتابة)؟ إذا إي اكتب «لا» وعيد الأمر باسم الصندوق." }
        }
        val compound = ws.size >= 2 && ws[1] in nameCompoundSecond
        val exact = if (!compound && (first in CommandParser.commandWords || (CommandParser.isNameGuardWord(first) && !startsAName(first)))) first else null
        val fuzzyHit = if (fuzzy) CommandParser.commandWords.firstOrNull { first == it || (first.length >= 4 && it.length >= 4 && Text.distance(first, it) <= 1) } else null
        val w = exact ?: fuzzyHit
        if (w != null) return "الاسم بيبدأ بـ«${name.split(" ").first()}» — يمكن قصدك أمر «$w»؟"
        val last = ws.last()
        if (ws.size >= 2 && CommandParser.isNameGuardWord(last) && !startsAName(last))
            return "الاسم بيخلص بـ«${name.split(" ").last()}» — يمكن قصدك أمر «$last»؟"
        return null
    }

    /** اسم جديد اختاره المستخدم من قائمة الأسماء المشابهة: نفس حارس كلمات الأوامر قبل التسجيل. */
    private fun guardNew(typed: String, fuzzy: Boolean = true, then: () -> Reply): Reply {
        val w = commandLike(typed, fuzzy) ?: return then()
        return ask("اسم جديد «$typed»\n⚠️ $w", listOf(yes { then() }))
    }

    /** اسم دين: اليوم أولاً، ثم أسماء الأيام السابقة للتنبيه على التشابه. */
    private fun resolveDebtName(input: String): NameRes {
        val d = day
        val today = d?.debtNames() ?: emptyList()
        today.firstOrNull { Text.key(it) == Text.key(input) }?.let { return NameRes.Exact(it) }
        known[Text.key(input)]?.let { return NameRes.Exact(it) }
        val sim = similar(input, today + known.values)
        if (sim.isNotEmpty()) return NameRes.Similar(sim)
        val typed = Text.clean(input)
        val warn = commandLike(typed) ?: if (Text.key(typed).startsWith("دين ")) "الاسم بيبدأ بكلمة «دين»" else null
        return NameRes.New(typed, warn)
    }

    private fun resolveWaselName(input: String): NameRes {
        val today = day?.waselNames() ?: emptyList()
        today.firstOrNull { Text.key(it) == Text.key(input) }?.let { return NameRes.Exact(it) }
        val sim = similar(input, today)
        if (sim.isNotEmpty()) return NameRes.Similar(sim)
        val typed = Text.clean(input)
        return NameRes.New(typed, commandLike(typed))
    }

    /** للسداد والكشف والتعديل: الاسم لازم يكون موجود اليوم. */
    private fun findTodayDebt(input: String, onFound: (String) -> Reply, what: String, detail: String = ""): Reply {
        val d = day
        val today = d?.debtNames() ?: emptyList()
        today.firstOrNull { Text.key(it) == Text.key(input) }?.let { return onFound(it) }
        val sim = similar(input, today)
        if (sim.isNotEmpty()) return ask(
            "ما في حساب اسمه «${Text.clean(input)}» اليوم$detail. قصدك:",
            sim.map { n -> Opt(n) { onFound(n) } }
        )
        val hint = if (today.isEmpty()) "ما في ديون مسجّلة اليوم." else "الحسابات اليوم: ${today.joinToString("، ")}"
        return Reply(listOf("ما في حساب دين باسم «${Text.clean(input)}» اليوم ($what).\n$hint"))
    }

    // ════════════════ الأوامر ════════════════

    // ═════ قاموس التعلّم ═════

    /** كلمة بتبدأ فيها أسماء معروفة (اليوم أو سابقاً) ما بنعتبرها أمر أبداً. */
    private fun startsAName(wordKey: String): Boolean {
        val d = day
        val pool = (d?.debtNames() ?: emptyList()) + (d?.waselNames() ?: emptyList()) + known.values
        return pool.any { Text.key(it).split(" ").firstOrNull() == wordKey }
    }

    private fun command(raw: String): Reply {
        deleteRoute(raw)?.let { return it }
        settleRoute(raw)?.let { return it }
        settingsRoute(raw)?.let { return it }
        customRoute(raw)?.let { return it }
        val words = raw.split(" ").filter { it.isNotEmpty() }
        if (words.size >= 2) {
            // كلمة متعلَّمة بأول الأمر: «دفع باسل 50 الف» → «سدد باسل 50 الف»
            val fk = Text.key(words[0])
            if (!CommandParser.isVerbWord(fk) && !startsAName(fk)) {
                val canon = vocab.canonicalFor(words[0])
                if (canon != null) {
                    val rest = words.drop(1).joinToString(" ")
                    val r = commandCore(if (canon == "دين") rest else "$canon $rest")
                    return r.copy(texts = listOf("↪ فهمت «${words[0]}» كـ «${Vocab.label(canon)}» (تعلّمتها)") + r.texts)
                }
            }
            // كلمة متعلَّمة قبل المبلغ مباشرة: «ابو حلب دفع 25 الف»
            val (nm, am) = CommandParser.splitNameAmount(words)
            val nw = nm.split(" ").filter { it.isNotEmpty() }
            if (am.isNotEmpty() && nw.size >= 2) {
                val last = nw.last()
                val lk = Text.key(last)
                if (!CommandParser.isVerbWord(lk) && !startsAName(lk)) {
                    val canon = vocab.canonicalFor(last)
                    if (canon == "سدد" || canon == "واصل" || canon == "دين") {
                        val base = nw.dropLast(1).joinToString(" ")
                        val line = (if (canon == "دين") "" else "$canon ") + base + " " + am
                        val r = commandCore(line)
                        return r.copy(texts = listOf("↪ فهمت «$last» كـ «${Vocab.label(canon)}» (تعلّمتها)") + r.texts)
                    }
                }
            }
        }
        return commandCore(raw)
    }

    private fun teachNote(word: String, canon: String, n: Int): String? {
        val t = Vocab.threshold(canon)
        return when {
            n < t -> "📚 «$word» = «${Vocab.label(canon)}»: تأكيد $n من $t — بعدها بتتعلّمها وما بسأل."
            n == t -> "📚 تعلّمت: «$word» = «${Vocab.label(canon)}» من هلّق وطالع. (لتنساها: انسَ كلمة $word)"
            else -> null
        }
    }

    private fun confirmWord(word: String, canon: String): Int {
        val r = vocab.confirm(word, canon) ?: return 0
        try { store.appendVocab(r.second) } catch (_: Exception) {}
        return r.first
    }

    /** كلمة أول الأمر مجهولة والأمر ما انفهم: بنسأل شو قصدك، وبنتعلّم من الجواب. */
    private fun askVerb(raw: String): Reply? {
        val words = raw.split(" ").filter { it.isNotEmpty() }
        if (words.size < 2) return null
        val first = words[0]
        val fk = Text.key(first)
        if (CommandParser.isVerbWord(fk) || startsAName(fk) || vocab.canonicalFor(first) != null) return null
        val rest = words.drop(1).joinToString(" ")
        val options = (Vocab.LEARNABLE - "دين").toList().map { canon ->
            Opt("🔤 قصدت: ${Vocab.label(canon)}") {
                val line = canon + " " + rest
                if (CommandParser.parse(line) is Cmd.Unknown) Reply(listOf("حتى بـ«${Vocab.label(canon)}» ما انفهم الأمر — ما تعلّمت شي وما سجّلت شي."))
                else {
                    val n = confirmWord(first, canon)
                    val r = commandCore(line)
                    r.copy(texts = listOfNotNull(teachNote(first, canon, n)) + r.texts)
                }
            }
        }
        return ask("ما عرفت كلمة «$first». شو قصدك فيها؟", options)
    }

    /**
     * «دفع باسل 50 الف» أو «ابو حلب سدد 25 الف»: كلمة زايدة بأول الاسم أو آخره، وباقي الاسم حساب موجود اليوم
     * → ما منسجّل شي لحاله: بنسأل (سداد؟ واصل؟ دين على الحساب؟ أو اسم جديد؟) وبنتعلّم من الجواب.
     * كلمات الأوامر المعروفة (سدد، عدل…) بتنسأل بنفس الطريقة بس ما بتنتعلّم كبدائل.
     */
    private fun verbGuessForDebt(nameIn: String, amountText: String, userNote: String, doNew: () -> Reply): Reply? {
        val words = nameIn.split(" ").filter { it.isNotEmpty() }
        if (words.size < 2) return null
        val d = day
        for ((w, restWords) in listOf(words.first() to words.drop(1), words.last() to words.dropLast(1))) {
            val restName = restWords.joinToString(" ")
            if (restName.isEmpty()) continue
            val rk = Text.key(restName)
            val debtMatch = d?.debtNames()?.firstOrNull { Text.key(it) == rk }
            val waselMatch = d?.waselNames()?.firstOrNull { Text.key(it) == rk }
            if (debtMatch == null && waselMatch == null) continue
            val teach = !CommandParser.isVerbWord(Text.key(w))
            fun learn(canon: String): List<String> {
                if (!teach) return emptyList()
                return listOfNotNull(teachNote(w, canon, confirmWord(w, canon)))
            }
            val opts = mutableListOf<Opt>()
            if (debtMatch != null) opts.add(Opt("🔤 سداد من $debtMatch") {
                val t = learn("سدد"); val r = pay(Cmd.Pay(debtMatch, amountText, false, userNote)); r.copy(texts = t + r.texts)
            })
            if (waselMatch != null) opts.add(Opt("🔤 واصل من $waselMatch") {
                val t = learn("واصل"); val r = wasel(waselMatch, amountText, userNote); r.copy(texts = t + r.texts)
            })
            if (debtMatch != null) opts.add(Opt("🔤 دين على $debtMatch") {
                val t = learn("دين"); val r = debt(debtMatch, amountText, userNote); r.copy(texts = t + r.texts)
            })
            opts.add(Opt("اسم جديد: $nameIn") { doNew() })
            return ask("ما عرفت كلمة «$w». قصدك أمر على «$restName»؟ أو اسم جديد «$nameIn»؟", opts)
        }
        return null
    }

    private fun forgetCmd(word: String): Reply {
        val line = vocab.forget(word) ?: return Reply(listOf("ما عندي كلمة «$word» بالمتعلَّمات."))
        try { store.appendVocab(line) } catch (_: Exception) {}
        return Reply(listOf("تمام، نسيت كلمة «$word»."))
    }

    private fun vocabList(): Reply {
        val es = vocab.entries()
        if (es.isEmpty()) return Reply(listOf("ما في كلمات متعلَّمة لسا."))
        val sb = StringBuilder("📚 الكلمات المتعلَّمة:\n")
        for (e in es) sb.append("• ${e.word} = ${Vocab.label(e.canon)} — ${if (e.learned) "معتمدة" else "تأكيد ${e.count} من ${e.threshold}"}\n")
        sb.append("لنسيان كلمة: انسَ كلمة ...")
        return Reply(listOf(sb.toString()))
    }

    // ═════ الأسعار وسعر الصرف (تعديل من داخل التطبيق، بتأكيد، وبتنسجّل بوقتها) ═════

    private fun refreshItems() {
        oilItems = settings.oilCatalog(config.items)
    }

    /** يحفظ سطر إعدادات ثم يطبّقه. يرجع نص الخطأ أو null. */
    private fun saveSetting(line: String): String? =
        try { store.appendSettings(line); settings.apply(line); null } catch (x: Exception) { "ما قدرت احفظ التعديل: ${x.message}" }

    /** يفصل «RX 2T 400 الف» إلى (الاسم، المبلغ): أطول اسم يطابق صنف ويتبعه مبلغ مفهوم. null = ما في مبلغ. */
    private fun splitItemAmount(text: String, items: List<OilItem>): Pair<String, String>? {
        val ws = text.split(" ").filter { it.isNotEmpty() }
        var fallback: Pair<String, String>? = null
        for (i in ws.size - 1 downTo 1) {
            val name = ws.take(i).joinToString(" ")
            val amt = ws.drop(i).joinToString(" ")
            if (NumberParser.parse(amt).let { it.lira == null && it.alts.isEmpty() }) continue
            if (ProductMatcher.match(name, items).matched != null) return name to amt
            if (fallback == null) fallback = name to amt
        }
        return fallback
    }

    private fun withItem(itemText: String, items: List<OilItem>, then: (OilItem) -> Reply): Reply {
        val m = ProductMatcher.match(itemText, items)
        m.matched?.let { return then(it) }
        if (m.candidates.isNotEmpty()) return ask(
            "${m.message} — أي صنف قصدك؟",
            m.candidates.map { c -> Opt("${c.name} — ${Money.lira(c.priceLira)}") { then(c) } }
        )
        return Reply(listOf("❌ ${m.message}. ما غيّرت شي."))
    }

    /** «سعر RX 2T 400 الف» (تعديل بتأكيد) أو «سعر RX 2T» (عرض السعر الحالي). */
    private fun priceFor(scope: String, text: String, items: List<OilItem>): Reply {
        // النص كله اسم صنف (مثل «RX 2T» بدون مبلغ) → عرض السعر، ما منفصل منه مبلغ
        val split = if (ProductMatcher.match(text, items).matched != null) null else splitItemAmount(text, items)
        if (split == null) return withItem(text, items) { it ->
            val base = if (scope == Settings.OIL) config.items.firstOrNull { b -> b.name == it.name }?.priceLira else null
            Reply(listOf("💲 سعر ${it.name}: ${Money.both(it.priceLira)}" + (if (base != null && base != it.priceLira) "\n✏️ معدّل (الأساسي ${Money.lira(base)})" else "") +
                "\nلتعديله: سعر ${it.name} <المبلغ>"))
        }
        val (amt, err) = amountOrError(split.second)
        if (err != null) return err
        val newP = amt!!.lira!!
        return withItem(split.first, items) { confirmPrice(scope, it, newP, amt.needsConfirmation) }
    }

    private fun confirmPrice(scope: String, item: OilItem, newP: Long, bigAmount: Boolean): Reply {
        val old = item.priceLira
        if (newP == old) return Reply(listOf("سعر ${item.name} هو نفسه أصلاً ${Money.both(old)} — ما غيّرت شي."))
        val ratio = newP.toDouble() / old.toDouble()
        val pct = String.format(java.util.Locale.US, "%+.0f%%", (ratio - 1) * 100)
        val warn = if (ratio >= 2.0 || ratio <= 0.5 || bigAmount) "\n⚠️ تغيير كبير ($pct) — تأكد من الرقم!" else ""
        return ask(
            "رح أغيّر سعر ${item.name}:\nمن ${Money.both(old)}\nإلى ${Money.both(newP)} ($pct)\n" +
                "بينطبق على المبيعات الجديدة بس — اللي انباع قبل بيضل بسعره.$warn\nمتأكد؟",
            listOf(yes("✅ نعم، غيّر السعر") { doSetPrice(scope, item, newP) })
        )
    }

    private fun doSetPrice(scope: String, item: OilItem, newP: Long): Reply {
        val old = item.priceLira
        saveSetting(settings.encodePrice(clock(), scope, item.name, old, newP))?.let { return Reply(listOf("❌ $it — السعر ما تغيّر.")) }
        if (scope == Settings.OIL) refreshItems()
        val cmd = if (scope == Settings.OIL) "سعر ${item.name} $old" else "$scope سعر ${item.name} $old"
        return Reply(listOf("✅ تغيّر سعر ${item.name}:\nمن ${Money.both(old)} ← إلى ${Money.both(newP)}\nبينطبق على المبيعات الجديدة بس. بيتسجّل بوقته بتقرير آخر اليوم.\nللتراجع: $cmd"))
    }

    // ═════ قائمة أصناف الزيت: إضافة / أرشفة / تغيير اسم (كلها بتأكيد، وبتنسجّل بملف الإعدادات بوقتها) ═════

    private fun oilNameProblem(name: String): String? = when {
        name.isBlank() -> "اسم الصنف فاضي"
        name.length > 40 -> "اسم الصنف طويل كتير (40 حرف بالكتير)"
        name.contains('|') || name.contains(';') -> "اسم الصنف فيه رمز ممنوع (| أو ;)"
        name.none { it.isLetter() } -> "اسم الصنف لازم يكون فيه أحرف"
        CommandParser.isYes(name) || CommandParser.isNo(name) -> "«$name» كلمة جواب، مش اسم صنف"
        else -> null
    }

    /** الصنف الظاهر اللي اسمه أو واحد من أسمائه التانية هو نفس النص. */
    private fun oilOwner(name: String, except: OilItem? = null): OilItem? {
        val k = Text.key(name); val kn = Text.keyNoSpace(name)
        return oilItems.firstOrNull { it !== except && (listOf(it.name) + it.synonyms).any { s -> Text.key(s) == k || Text.keyNoSpace(s) == kn } }
    }

    private fun archivedOilName(name: String): String? = settings.archivedOil(config.items).firstOrNull { Text.key(it) == Text.key(name) }

    /** «Mobil 10w40 905 الف» → (الاسم، نص المبلغ): المبلغ = أقصر ذيل بيبدأ برقم وبينقرا مبلغ (أسماء الأصناف فيها أرقام). */
    private fun splitNewItem(text: String): Pair<String, String>? {
        val ws = text.split(" ").filter { it.isNotEmpty() }
        for (i in ws.size - 1 downTo 1) {
            if (Text.latinDigits(ws[i]).none { it.isDigit() }) continue
            val r = NumberParser.parse(ws.drop(i).joinToString(" "))
            if (r.lira != null || r.alts.isNotEmpty()) return Text.clean(ws.take(i).joinToString(" ")) to ws.drop(i).joinToString(" ")
        }
        return null
    }

    private fun oilAddCmd(text: String, synText: String): Reply {
        val (name, amtText) = splitNewItem(text) ?: return Reply(listOf("ناقص السعر.\n${CommandParser.OIL_ADD_USAGE}"))
        oilNameProblem(name)?.let { return Reply(listOf("❌ $it. ما سجّلت شي.")) }
        val (amt, err) = amountOrError(amtText)
        if (err != null) return err
        val price = amt!!.lira!!
        if (price <= 0) return Reply(listOf("❌ السعر لازم يكون أكبر من صفر. ما سجّلت شي."))
        oilOwner(name)?.let { o ->
            val alias = if (Text.key(o.name) != Text.key(name)) " («$name» من أسمائه التانية)" else ""
            return Reply(listOf("الصنف «${o.name}» موجود أصلاً بسعر ${Money.both(o.priceLira)}$alias.\nلتغيير السعر: سعر ${o.name} ${Money.lira(price)}"))
        }
        val syns = mutableListOf<String>(); val dropped = mutableListOf<String>()
        for (raw in synText.split(Regex("[،,;؛]"))) {
            val sy = Text.clean(raw)
            if (sy.isEmpty() || Text.key(sy) == Text.key(name) || syns.any { Text.key(it) == Text.key(sy) }) continue
            val owner = oilOwner(sy)
            if (oilNameProblem(sy) != null || owner != null) dropped.add(sy + (owner?.let { " (مستعمل لـ «${it.name}»)" } ?: "")) else syns.add(sy)
        }
        val restore = archivedOilName(name)
        val lines = mutableListOf(
            if (restore != null) "🗄️ «$restore» كان مؤرشف — رح رجّعه للقائمة:" else "رح أضيف صنف زيت جديد:",
            "• الاسم: $name", "• السعر: ${Money.both(price)}"
        )
        if (syns.isNotEmpty()) lines.add("• أسماء تانية بيفهمها: ${syns.joinToString("، ")}")
        if (dropped.isNotEmpty()) lines.add("⚠️ ما رح زيد هالأسماء: ${dropped.joinToString("، ")}")
        if (amt.needsConfirmation) lines.add(amt.warn())
        lines.add("متأكد؟")
        return ask(lines.joinToString("\n"), listOf(yes("✅ نعم، أضف الصنف") { doOilAdd(name, price, syns) }))
    }

    private fun doOilAdd(name: String, price: Long, syns: List<String>): Reply {
        saveSetting(settings.encodeOilAdd(clock(), name, price, syns))?.let { return Reply(listOf("❌ $it — ما انضاف الصنف.")) }
        refreshItems()
        return Reply(listOf("✅ انضاف صنف الزيت «$name» بسعر ${Money.both(price)}.\nللبيع: مبيع زيت $name\nبيتسجّل بوقته بتقرير آخر اليوم.\nللتراجع: احذف صنف $name"))
    }

    private fun oilRemoveCmd(nameIn: String): Reply = withItem(nameIn, oilItems) { item ->
        ask(
            "رح أشيل «${item.name}» (${Money.lira(item.priceLira)}) من قائمة الزيت — أرشفة:\n" +
                "• ما عاد يطلع بالمبيع ولا بالأسعار.\n• المبيعات اللي انسجّلت قبل بتضل متل ما هي بالكشوف والتقارير.\n" +
                "• لإرجاعه: صنف زيت ${item.name} <السعر>\nمتأكد؟",
            listOf(yes("✅ نعم، شيل الصنف") { doOilArchive(item) })
        )
    }

    private fun doOilArchive(item: OilItem): Reply {
        saveSetting(settings.encodeOilArchive(clock(), item.name))?.let { return Reply(listOf("❌ $it — الصنف ما انشال.")) }
        refreshItems()
        return Reply(listOf("✅ انشال «${item.name}» من قائمة الزيت (أرشفة). صار فيها ${oilItems.size} صنف.\nللتراجع: صنف زيت ${item.name} ${Money.lira(item.priceLira)}"))
    }

    private fun oilRenameCmd(fromIn: String, toIn: String): Reply = withItem(fromIn, oilItems) { item ->
        val to = Text.clean(toIn)
        oilNameProblem(to)?.let { return@withItem Reply(listOf("❌ $it. ما غيّرت شي.")) }
        if (Text.key(to) == Text.key(item.name)) return@withItem Reply(listOf("الاسم هو نفسه أصلاً — ما غيّرت شي."))
        oilOwner(to, except = item)?.let { return@withItem Reply(listOf("❌ الاسم «$to» مستعمل لصنف «${it.name}». اختار اسم تاني — ما غيّرت شي.")) }
        archivedOilName(to)?.let { return@withItem Reply(listOf("❌ في صنف مؤرشف اسمه «$it». اختار اسم تاني — ما غيّرت شي.")) }
        ask(
            "رح غيّر اسم الصنف:\nمن «${item.name}» ← إلى «$to»\n" +
                "• الاسم القديم بيضل مفهوم بالأوامر (مبيع زيت ${item.name}).\n• المبيعات اللي انسجّلت قبل بتضل باسمها القديم بالكشوف.\nمتأكد؟",
            listOf(yes("✅ نعم، غيّر الاسم") { doOilRename(item, to) })
        )
    }

    private fun doOilRename(item: OilItem, to: String): Reply {
        saveSetting(settings.encodeOilRename(clock(), item.name, to))?.let { return Reply(listOf("❌ $it — الاسم ما تغيّر.")) }
        refreshItems()
        return Reply(listOf("✅ صار اسم الصنف «$to» (كان «${item.name}»).\nللتراجع: غير اسم صنف $to الى ${item.name}"))
    }

    // ═════ استيراد قائمة أسعار (نص ملصوق أو مقروء من صورة): ملخص أول، وما بيتغيّر شي إلا بموافقة ═════

    private fun isImportHead(line: String): Boolean {
        val k = Text.key(line)
        return k == "استيراد" || k.startsWith("استيراد اصناف") || k.startsWith("استيراد الاصناف") || k.startsWith("استيراد اسعار") ||
            k.startsWith("استيراد الاسعار") || k.startsWith("استيراد قائمه") || k.startsWith("استيراد قائمة") ||
            k.startsWith("لصق قائمه") || k.startsWith("لصق قائمة") || k.startsWith("لصق اسعار") || k.startsWith("لصق الاسعار")
    }

    /** الرسالة كلها (أول سطر = الأمر، والباقي = القائمة). */
    private fun importEntry(input: String): Reply {
        val all = Text.stripInvisible(input).replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val headIdx = all.indexOfFirst { it.isNotBlank() }
        val head = Text.clean(all[headIdx])
        val body = all.drop(headIdx + 1).joinToString("\n")
        val fromPhoto = Text.key(head).contains("صوره") || Text.key(head).contains("صورة")
        // رقم الصورة (#12) من الواجهة: بيربط صور الصفوف بهالقراءة بس (مش بصورة قديمة)
        val scanId = if (fromPhoto) Regex("#(\\d+)").find(head)?.groupValues?.get(1) else null
        safeChat("U|" + esc(head + if (body.isBlank()) "" else "\n" + body.trim()))
        val pre = mutableListOf<String>()
        if (queue.isNotEmpty()) { pre.add("(ألغيت ${queue.size} أمر قديم كانوا ناطرين)"); queue.clear() }
        pending?.let { pre.add(it.abandon); pending = null }
        val r = try { pricedGuard() ?: gate(Book.OIL) ?: importCmd(body, fromPhoto, scanId) } catch (e: Exception) {
            pending = null
            Reply(listOf("⚠️ صار خطأ غير متوقع بقراءة القائمة: ${e.message}\nما تغيّر شي."))
        }
        val out = r.copy(texts = pre + r.texts, options = pendingOptions)
        out.texts.forEach { safeChat("A|" + esc(it)) }
        return out
    }

    private class ImportSession(val fromPhoto: Boolean, val scanId: String?) {
        val done = mutableListOf<String>()
        val undo = mutableListOf<String>()
        var prices = 0
        var added = 0
    }

    private fun itemsCount(n: Int): String = when {
        n == 1 -> "صنف واحد"
        n == 2 -> "صنفين"
        n in 3..10 -> "$n أصناف"
        else -> "$n صنف"
    }

    private fun pct(old: Long, new: Long): String = String.format(java.util.Locale.US, "%+.0f%%", (new.toDouble() / old - 1) * 100)
    private fun pctScore(s: Double): String = "${(s * 100).toInt()}%"

    private fun importCmd(body: String, fromPhoto: Boolean, scanId: String? = null): Reply {
        if (body.isBlank()) return Reply(listOf(
            "الصق القائمة بنفس الرسالة: أول سطر «استيراد اصناف» وتحته كل صنف بسطر (الاسم والسعر). مثال:\nاستيراد اصناف\nRX 40 330,000\nكاز 260 الف\n" +
                "أو صوّر جدول الأسعار من زر 📷 فوق. بيطلعلك ملخص، وما بيتغيّر شي إلا بموافقتك."
        ))
        val parsed = PriceImport.parse(body)
        if (parsed.rows.isEmpty()) return Reply(listOf(
            "ما لقيت ولا سطر فيه اسم صنف وسعر واضحين." +
                (if (parsed.skipped.isEmpty()) "" else "\nأسطر ما فهمتها: ${parsed.skipped.take(5).joinToString(" · ")}") +
                (if (fromPhoto) "\nجرّب صورة أوضح: إضاءة منيحة، الجدول معبّي الصورة، والجوال موازي للورقة." else "\nكل صنف بسطر: الاسم وبعده السعر (مثلاً: كاز 260,000).")
        ))
        val ms = PriceImport.classify(parsed.rows, oilItems)
        val by = ms.groupBy { it.kind }
        val change = by[PriceImport.Kind.CHANGE].orEmpty(); val check = by[PriceImport.Kind.CHECK].orEmpty()
        val news = by[PriceImport.Kind.NEW].orEmpty(); val same = by[PriceImport.Kind.SAME].orEmpty(); val dups = by[PriceImport.Kind.DUP].orEmpty()
        val sb = StringBuilder("📋 لقيت ${itemsCount(parsed.rows.size)}" + (if (fromPhoto) " بالصورة" else " بالقائمة") + ":")
        if (change.isNotEmpty()) sb.append("\n\n💲 أسعار جديدة (الاسم واضح) — ${change.size}:\n" +
            change.joinToString("\n") { "• ${it.item!!.name}: ${Money.lira(it.item.priceLira)} ← ${Money.lira(it.row.price)} (${pct(it.item.priceLira, it.row.price)})" +
                (if (Text.key(it.row.name) != Text.key(it.item.name)) " — بالقائمة: «${it.row.name}»" else "") })
        if (check.isNotEmpty()) sb.append("\n\n🔎 بدها مراجعة — ${check.size}:\n" +
            check.joinToString("\n") { "• «${it.row.name}» ${Money.lira(it.row.price)} — يمكن «${it.item!!.name}» (تطابق ${pctScore(it.score)}) — ${it.reason}" })
        if (news.isNotEmpty()) sb.append("\n\n➕ مش موجودين بقائمتك — ${news.size}:\n" +
            news.joinToString("\n") { "• «${it.row.name}» ${Money.lira(it.row.price)}" + (it.item?.let { i -> " (أقرب شي: ${i.name})" } ?: "") })
        if (same.isNotEmpty()) sb.append("\n\n✔️ نفس السعر — ${same.size}: ${same.joinToString("، ") { it.item!!.name }}")
        if (dups.isNotEmpty()) sb.append("\n\n♊ مكرّر بنفس السعر (تجاهلته) — ${dups.size}: ${dups.joinToString("، ") { "«${it.row.name}» ${Money.lira(it.row.price)}" }}")
        if (parsed.skipped.isNotEmpty()) sb.append("\n\n⏭ أسطر ما فهمتها — ${parsed.skipped.size}: ${parsed.skipped.take(5).joinToString(" · ")}${if (parsed.skipped.size > 5) " …" else ""}")
        val review = change + check + news
        if (review.isEmpty()) return Reply(listOf(sb.append("\n\nكل شي متل ما هو — ما في شي يتغيّر.").toString()))
        sb.append("\n\nلسا ما تغيّر شي. شو بدك؟")
        val s = ImportSession(fromPhoto, scanId)
        val opts = mutableListOf<Opt>()
        if (change.isNotEmpty()) opts.add(Opt("✅ طبّق الأسعار الجديدة الواضحة (${change.size})") { applyClearPrices(s, change, check + news) })
        opts.add(Opt("🔎 راجع صف صف (${review.size})") { reviewStep(s, review, 0) })
        if (news.isNotEmpty() && (change.size + check.size) > 0) {
            opts.add(Opt("💲 راجع الأسعار بس (${change.size + check.size})") { reviewStep(s, change + check, 0, "(الأصناف الجديدة (${news.size}) ما رح تنعرض بهالمراجعة وما رح تنضاف)") })
            opts.add(Opt("➕ راجع الأصناف الجديدة بس (${news.size})") { reviewStep(s, news, 0, "(الأسعار (${change.size + check.size}) ما رح تنعرض بهالمراجعة وما رح تتغيّر)") })
        }
        return ask(sb.toString(), opts)
    }

    /** سؤال بمراجعة القائمة: زر الوقف بيعرض شو تغيّر لهلّق (مش «ما سجّلت شي»). */
    private fun askReview(s: ImportSession, prompt: String, options: List<Opt>, image: String? = null): Reply {
        val abandon = "(ألغيت السؤال السابق — وقفت مراجعة القائمة هون" + (if (s.undo.isEmpty()) ". ما تغيّر شي.)" else
            "، واللي طبّقته قبلها بيضل: ${s.prices} سعر و${s.added} صنف. للتراجع: ${s.undo.joinToString(" · ")})")
        pending = Pending(options + Opt("⏹ وقّف المراجعة", cancel = true) { finishImport(s, stopped = true) }, abandon = abandon)
        return Reply(listOf(prompt), image = image)
    }

    private fun applyClearPrices(s: ImportSession, change: List<PriceImport.Match>, rest: List<PriceImport.Match>): Reply {
        val lines = change.map { applyImportPrice(s, it.item!!, it.row.price) }
        val head = "طبّقت الأسعار الواضحة:\n" + lines.joinToString("\n")
        if (rest.isEmpty()) return finishImport(s, stopped = false, head = head)
        val r = askReview(s, "$head\n\nباقي ${rest.size} صف بدهم مراجعة (أسماء مش واضحة أو أصناف جديدة). بدك تراجعهم هلّق؟",
            listOf(Opt("🔎 راجع الباقي (${rest.size})") { reviewStep(s, rest, 0) }))
        return r
    }

    private fun applyImportPrice(s: ImportSession, item: OilItem, newP: Long): String {
        val cur = oilItems.firstOrNull { Text.key(it.name) == Text.key(item.name) } ?: return "❌ «${item.name}» ما عاد موجود بالقائمة — تجاهلته."
        if (cur.priceLira == newP) return "✔️ ${cur.name}: السعر نفسه ${Money.lira(newP)}."
        saveSetting(settings.encodePrice(clock(), Settings.OIL, cur.name, cur.priceLira, newP))?.let { return "❌ ${cur.name}: $it" }
        refreshItems()
        s.prices++; s.undo.add("سعر ${cur.name} ${cur.priceLira}")
        return "✅ ${cur.name}: ${Money.lira(cur.priceLira)} ← ${Money.lira(newP)}"
    }

    private fun applyImportAdd(s: ImportSession, name: String, price: Long): String {
        oilNameProblem(name)?.let { return "❌ «$name»: $it — ما أضفته." }
        oilOwner(name)?.let { return "❌ «$name» موجود أصلاً باسم «${it.name}» — ما أضفته." }
        val wasArchived = archivedOilName(name) != null
        saveSetting(settings.encodeOilAdd(clock(), name, price, emptyList()))?.let { return "❌ «$name»: $it" }
        refreshItems()
        s.added++; s.undo.add("احذف صنف $name")
        return if (wasArchived) "✅ رجع «$name» من الأرشيف بسعر ${Money.lira(price)}" else "✅ انضاف «$name» بسعر ${Money.lira(price)}"
    }

    private fun reviewStep(s: ImportSession, steps: List<PriceImport.Match>, i: Int, prefix: String? = null): Reply {
        if (i >= steps.size) return finishImport(s, stopped = false, head = prefix)
        val m = steps[i]
        val row = m.row
        val next = { line: String -> reviewStep(s, steps, i + 1, line) }
        val cur = m.item?.let { it0 -> oilItems.firstOrNull { Text.key(it.name) == Text.key(it0.name) } }
        val sb = StringBuilder()
        prefix?.let { sb.append(it).append("\n\n") }
        sb.append("🔎 (${i + 1}/${steps.size}) «${row.name}» — ${Money.lira(row.price)}")
        val opts = mutableListOf<Opt>()
        fun priceOpt(label: String, item: OilItem) = Opt(label) { next(applyImportPrice(s, item, row.price)) }
        fun warn(item: OilItem) = (row.price.toDouble() / item.priceLira).let { if (it >= 2.0 || it <= 0.5) " ⚠️ تغيير كبير" else "" }
        when {
            m.kind == PriceImport.Kind.CHANGE && cur != null -> {
                sb.append("\nهو «${cur.name}»: سعره هلّق ${Money.lira(cur.priceLira)} ← بالقائمة ${Money.lira(row.price)} (${pct(cur.priceLira, row.price)})${warn(cur)}")
                opts.add(priceOpt("✅ غيّر سعر ${cur.name} لـ ${Money.lira(row.price)}", cur))
            }
            m.kind == PriceImport.Kind.CHECK && cur != null -> {
                sb.append("\nيمكن «${cur.name}» (تطابق ${pctScore(m.score)}) — ${m.reason}. سعره هلّق ${Money.lira(cur.priceLira)}${if (cur.priceLira != row.price) " (${pct(cur.priceLira, row.price)})${warn(cur)}" else ""}")
                opts.add(if (cur.priceLira == row.price) Opt("✅ هو «${cur.name}» — نفس السعر") { next("✔️ ${cur.name}: السعر نفسه.") }
                    else priceOpt("✅ هو «${cur.name}» — غيّر السعر لـ ${Money.lira(row.price)}", cur))
            }
            else -> {
                sb.append("\nمش موجود بقائمتك." + (cur?.let { "\nأقرب صنف: «${it.name}» (تطابق ${pctScore(m.score)}) — سعره ${Money.lira(it.priceLira)}" } ?: ""))
                cur?.let { opts.add(priceOpt("↔ هو «${it.name}» — غيّر السعر لـ ${Money.lira(row.price)}", it)) }
            }
        }
        for (alt in m.alts) {
            val a = oilItems.firstOrNull { Text.key(it.name) == Text.key(alt.name) } ?: continue
            if (a === cur) continue
            opts.add(if (a.priceLira == row.price) Opt("↔ هو «${a.name}» — نفس السعر") { next("✔️ ${a.name}: السعر نفسه.") }
                else priceOpt("↔ هو «${a.name}» — غيّر السعر لـ ${Money.lira(row.price)}", a))
        }
        if (m.kind != PriceImport.Kind.CHANGE && oilNameProblem(row.name) == null && oilOwner(row.name) == null) {
            val arch = archivedOilName(row.name)
            val add = Opt(if (arch != null) "🗄️ رجّع «$arch» المؤرشف بسعر ${Money.lira(row.price)}" else "➕ أضف «${row.name}» صنف جديد بسعر ${Money.lira(row.price)}") { next(applyImportAdd(s, row.name, row.price)) }
            // تطابق ضعيف: «صنف جديد» أول زر، حتى ما ينكبس اقتراح غلط بالغلط
            if (m.score < 0.72) opts.add(0, add) else opts.add(add)
        }
        opts.add(Opt("⏭ تجاهل هالصف") { next("⏭ «${row.name}»: تجاهلته.") })
        if (m.kind != PriceImport.Kind.CHANGE) sb.append("\n(إذا الاسم مقروء غلط: تجاهل، وبعدين اكتب: صنف زيت <الاسم الصح> <السعر>)")
        if (s.scanId != null) sb.append("\n📷 قارن مع صورة الصف 👇")
        sb.append("\n(اللي طبّقته قبل بيضل)")
        return askReview(s, sb.toString(), opts, image = s.scanId?.let { "scan:$it:${row.line}" })
    }

    private fun finishImport(s: ImportSession, stopped: Boolean, head: String? = null): Reply {
        pending = null
        val sb = StringBuilder()
        head?.let { sb.append(it).append("\n\n") }
        sb.append(if (stopped) "⏹ وقّفت المراجعة." else "✅ خلصت المراجعة.")
        if (s.prices + s.added == 0) sb.append(" ما تغيّر شي بقائمة الزيت.")
        else {
            sb.append(" تغيّر ${s.prices} سعر وانضاف ${s.added} صنف — بيتسجّلوا بوقتهم بتقرير آخر اليوم.")
            sb.append("\nللتراجع (كل سطر أمر لحاله):\n" + s.undo.joinToString("\n"))
        }
        return Reply(listOf(sb.toString()))
    }

    private fun pricedGuard(): Reply? =
        if (Money.main != Cur.LBP) Reply(listOf("🛢️ أسعار الزيت والأصناف معرّفة بالليرة اللبنانية، فبتشتغل بس لما العملة الأساسية ليرة لبنانية. اليوم بعملة ${Money.main.nameAr}. ما سجّلت شي."))
        else null

    private fun rateExample(m: Cur, sec: Cur): String = when {
        m == Cur.LBP -> "سعر الصرف " + when (sec) { Cur.USD -> "90000"; Cur.EUR -> "97000"; Cur.SEK -> "9000"; Cur.TRY -> "2200"; else -> "7" }
        sec == Cur.LBP -> "سعر الصرف 89700 ليرة"
        sec == Cur.SYP -> "سعر الصرف 15000 ل.س"
        sec == Cur.USD -> "سعر الصرف 0.92"
        else -> "سعر الصرف 1.1"
    }

    private val weakCurs = setOf(Cur.LBP, Cur.SYP)

    private class RateRes(val nn: java.math.BigInteger = java.math.BigInteger.ZERO, val nd: java.math.BigInteger = java.math.BigInteger.ONE, val err: Reply? = null)

    /** يفسّر نص سعر الصرف (رقم + عملة اختيارية للاتجاه) كنسبة «أساسية لكل وحدة ثانية»؛ مشترك بين «سعر الصرف» و«العملات … سعر». */
    private fun resolveRate(m: Cur, sec: Cur, amountText: String): RateRes {
        fun bad(msg: String) = RateRes(err = Reply(listOf(msg + "\nما غيّرت شي.")))
        val isDefault = m == Cur.LBP && sec == Cur.USD
        val norm = Cur.normalizePhrases(Text.latinDigits(amountText)).replace(Regex("([$€₺])"), " $1 ")
        var viaWord: Cur? = null
        val numToks = mutableListOf<String>()
        for (t in norm.split(" ").filter { it.isNotEmpty() }) {
            val cw = Cur.byWord(t)
            if (cw != null) {
                if (viaWord != null && viaWord != cw) return bad("كتبت أكتر من عملة بسعر الصرف. مثال: ${rateExample(m, sec)}")
                viaWord = cw
            } else numToks.add(t)
        }
        if (viaWord != null && viaWord != m && viaWord != sec) return bad("عملات اليوم ${m.nameAr} و${sec.nameAr} بس.")
        if (isDefault && viaWord == Cur.USD) return bad("اكتب سعر الصرف بالليرة، مثلاً: سعر الصرف 90000")
        val numText = numToks.joinToString(" ")
        val bd: java.math.BigDecimal = run {
            if (m == Cur.LBP && viaWord != sec) {
                // NumberParser بيشتغل على عملة الحالية؛ ولو الأساسية الجديدة ليرة والحالية غيرها، نقرأ الرقم كأنه بالليرة وبنرجّع الوضع
                val sm = Money.main; val ss = Money.second; val sn = Money.rateNum; val sd = Money.rateDen
                val lp = try {
                    if (sm != Cur.LBP) Money.setProfile(Cur.LBP, null, java.math.BigInteger.ZERO, java.math.BigInteger.ONE)
                    NumberParser.parse(numText)
                } finally { if (sm != Cur.LBP) Money.setProfile(sm, ss, sn, sd) }
                val lira = lp.lira
                if (lira != null) return@run java.math.BigDecimal(lira)
                if (isDefault) return bad("ما فهمت سعر الصرف «$amountText»: ${lp.message}")
            }
            parseRatio(numText) ?: return bad("ما فهمت سعر الصرف «$amountText». مثال: ${rateExample(m, sec)}")
        }
        val unscaled = bd.unscaledValue(); val ten = java.math.BigInteger.TEN.pow(maxOf(bd.scale(), 0))
        val num: java.math.BigInteger; val den: java.math.BigInteger
        if (viaWord == sec) { num = ten; den = unscaled } else { num = unscaled; den = ten }   // «عدد ثانية» = معكوس
        val g = num.gcd(den); val nn = num / g; val nd = den / g
        val v = java.math.BigDecimal(nn).divide(java.math.BigDecimal(nd), 12, java.math.RoundingMode.HALF_UP)
        if (isDefault) {
            if (nd != java.math.BigInteger.ONE) return bad("سعر الدولار بالليرة لازم يكون رقم صحيح (مثلاً 90000).")
            val lv = nn.toLong()
            if (lv < 1_000 || lv > 10_000_000) return bad("سعر الصرف ${Money.lira(lv)} مو منطقي (لازم بين 1,000 و 10,000,000).")
        } else if (v < java.math.BigDecimal("0.000001") || v > java.math.BigDecimal("1000000000")) {
            return bad("سعر الصرف مو منطقي. مثال: ${rateExample(m, sec)}")
        }
        // حارس الاتجاه: ليرة (ضعيفة) مقابل عملة قوية — الرقم المنطقي لازم يطلع بالاتجاه الصح
        if ((m in weakCurs) != (sec in weakCurs)) {
            val mw = m in weakCurs
            if (!mw && v >= java.math.BigDecimal.ONE) return bad("الرقم كبير: السعر = كم ${m.nameAr} بساوي 1 ${sec.nameAr} (رقم صغير جداً). إذا قصدك كم ${sec.nameAr} بتساوي 1 ${m.nameAr} اكتب العملة بعد الرقم، مثال: ${rateExample(m, sec)}")
            if (mw && sec !in weakCurs && v < java.math.BigDecimal(100)) return bad("الرقم صغير: السعر = كم ${m.nameAr} بساوي 1 ${sec.nameAr} (رقم كبير). مثال: ${rateExample(m, sec)}")
        }
        return RateRes(nn, nd)
    }

    private val ratioRegex = Regex("\\d+([.,]\\d+)?")
    /** رقم سعر صرف عشري (حتى 6 خانات): «0.92» «0,92» «89,700» «89700». */
    private fun parseRatio(t: String): java.math.BigDecimal? {
        val x = t.trim().replace(" ", "")
        val bd: java.math.BigDecimal = when {
            Regex("\\d{1,3}(,\\d{3})+(\\.\\d+)?").matches(x) -> java.math.BigDecimal(x.replace(",", ""))
            Regex("\\d{1,3}(\\.\\d{3}){2,}").matches(x) -> java.math.BigDecimal(x.replace(".", ""))
            Regex("\\d+,\\d{1,6}").matches(x) -> java.math.BigDecimal(x.replace(",", "."))
            ratioRegex.matches(x) -> java.math.BigDecimal(x)
            else -> return null
        }
        return if (bd.scale() > 6 || bd.signum() <= 0) null else bd
    }

    private fun rateCmd(amountText: String?): Reply {
        val m = Money.main
        val sec = Money.second
            ?: return Reply(listOf("اليوم بعملة وحدة (${m.nameAr}) — ما في سعر صرف.\nلإضافة عملة ثانية بتختارها قبل ما تفتح يوم جديد: العملات ${m.nameAr} دولار"))
        if (amountText == null) return Reply(listOf("💱 سعر الصرف الحالي: " + (Money.rateText() ?: "مو محدّد") + "\nلتغييره: " + rateExample(m, sec)))
        val rr = resolveRate(m, sec, amountText)
        if (rr.err != null) return rr.err
        val nn = rr.nn; val nd = rr.nd
        val oldN = Money.rateNum; val oldD = Money.rateDen
        val hadOld = Money.hasSecond
        if (hadOld && nn * oldD == oldN * nd) return Reply(listOf("سعر الصرف هو نفسه أصلاً: ${Money.rateText()} — ما غيّرت شي."))
        val oldTxt = if (hadOld) Money.ratioText(oldN, oldD, m) else "غير محدّد"
        val newTxt = Money.ratioText(nn, nd, m)
        val pct = if (hadOld) {
            val ch = (java.math.BigDecimal(nn).multiply(java.math.BigDecimal(oldD)).divide(java.math.BigDecimal(nd).multiply(java.math.BigDecimal(oldN)), 9, java.math.RoundingMode.HALF_UP) - java.math.BigDecimal.ONE).toDouble()
            String.format(java.util.Locale.US, "%+.1f%%", ch * 100) to (Math.abs(ch) >= 0.2)
        } else "—" to false
        val warn = if (pct.second) "\n⚠️ تغيير كبير (${pct.first}) — تأكد من الرقم!" else ""
        val s1 = "1${if (sec.spaced) " " else ""}${sec.sym}"
        val prompt = if (Money.isDefaultPair)
            "رح أغيّر سعر الصرف:\nمن 1$ = ${Money.lira(oldN.toLong())}\nإلى 1$ = ${Money.lira(nn.toLong())} (${pct.first})$warn\n" +
                "• مبالغ الليرة المسجّلة ما بتتغيّر أبداً.\n" +
                "• الدولار المعروض بالكشوفات (حتى حركات اليوم اللي قبل) رح يتحسب بالسعر الجديد.\n" +
                "• التغيير بيتسجّل بوقته وبيظهر بتقرير آخر اليوم.\nمتأكد؟"
        else
            "رح أغيّر سعر الصرف:\nمن $s1 = $oldTxt\nإلى $s1 = $newTxt (${pct.first})$warn\n" +
                "• المبالغ المسجّلة بـ${m.nameAr} ما بتتغيّر أبداً.\n" +
                "• ${sec.nameAr} المعروضة بالكشوفات (حتى حركات اليوم اللي قبل) رح تتحسب بالسعر الجديد.\n" +
                "• التغيير بيتسجّل بوقته وبيظهر بتقرير آخر اليوم.\nمتأكد؟"
        return ask(prompt, listOf(yes("✅ نعم، غيّر سعر الصرف") { doSetRate(m, sec, nn, nd, oldN, oldD, hadOld) }))
    }

    private fun doSetRate(m: Cur, sec: Cur, nn: java.math.BigInteger, nd: java.math.BigInteger, oldN: java.math.BigInteger, oldD: java.math.BigInteger, hadOld: Boolean): Reply {
        if (m == Cur.LBP && sec == Cur.USD) {
            val old = oldN.toLong(); val v = nn.toLong()
            saveSetting(settings.encodeRate(clock(), old, v))?.let { return Reply(listOf("❌ $it — السعر ما تغيّر.")) }
            Money.rate = v
            return Reply(listOf("✅ سعر الصرف الجديد: 1$ = ${Money.lira(v)} (كان ${Money.lira(old)})\nللتراجع: سعر الصرف $old"))
        }
        saveSetting(settings.encodePairRate(clock(), m, sec, if (hadOld) oldN else java.math.BigInteger.ZERO, if (hadOld) oldD else java.math.BigInteger.ONE, nn, nd))?.let { return Reply(listOf("❌ $it — السعر ما تغيّر.")) }
        Money.setProfile(m, sec, nn, nd)
        val s1 = "1${if (sec.spaced) " " else ""}${sec.sym}"
        return Reply(listOf("✅ سعر الصرف الجديد: $s1 = ${Money.ratioText(nn, nd, m)}" + (if (hadOld) " (كان ${Money.ratioText(oldN, oldD, m)})" else "")))
    }

    // ═════ عملات اليوم (أساسية + ثانية) ═════

    private fun curFromWord(w: String): Cur? {
        val k = Text.key(w)
        return Cur.byWord(k) ?: Cur.byWord(k.removePrefix("ال"))
    }

    private fun currenciesCmd(words: List<String>): Reply {
        val m = Money.main; val sec = Money.second
        val current = "💱 عملة اليوم: ${m.nameAr}" + (if (sec != null) " — الثانية بين قوسين: ${sec.nameAr}" + (Money.rateText()?.let { " ($it)" } ?: " (سعرها مو محدّد — اكتب: ${rateExample(m, sec)})") else " (عملة وحدة)")
        if (words.isEmpty()) return Reply(listOf(current + "\nلتغييرها قبل ما تفتح يوم جديد: العملات يورو دولار — أو: العملات دولار بلا (عملة وحدة)\nالعملات: ليرة لبنانية، دولار، يورو، كرونة سويدية، ليرة تركية، ليرة سورية"))
        if (day != null) return Reply(listOf("$current\nاليوم مفتوح — العملة بتتغيّر بس بعد ما تسكّر اليوم وقبل أول حركة بيوم جديد. ما غيّرت شي."))
        val allToks = Cur.normalizePhrases(words.joinToString(" ")).split(" ").filter { it.isNotEmpty() && Text.key(it) != "و" }
        // من أول رقم وطالع = سعر الثانية بالأساسية (مثلاً: العملات يورو دولار 0.92 — أو: العملات دولار ليرة 89700 ليرة)
        val numIdx = allToks.indexOfFirst { t -> Regex("[\\d.,٠-٩۰-۹٫٬]+").matches(t) }
        val rateTok: String? = if (numIdx >= 0) allToks.drop(numIdx).joinToString(" ") else null
        val toks = if (numIdx >= 0) allToks.take(numIdx) else allToks
        val noneWords = setOf("بلا", "بدون", "بلاش", "لا", "ولا", "none")
        val picked = mutableListOf<Cur?>()
        for (t in toks) {
            if (Text.key(t) in noneWords) { picked.add(null); continue }
            picked.add(curFromWord(t) ?: return Reply(listOf("ما عرفت العملة «$t». العملات: ليرة لبنانية، دولار، يورو، كرونة سويدية، ليرة تركية، ليرة سورية، (أو «بلا» للتانية). ما غيّرت شي.")))
        }
        if (picked.isEmpty() || picked.size > 2 || picked[0] == null) return Reply(listOf("اكتب العملة الأساسية أولاً ثم الثانية (أو بلا). مثال: العملات يورو دولار\nما غيّرت شي."))
        val nm = picked[0]!!; val ns = picked.getOrNull(1)
        if (ns == nm) return Reply(listOf("نفس العملة بالتنتين — اختار عملة تانية أو «بلا». ما غيّرت شي."))
        var newRate: Pair<java.math.BigInteger, java.math.BigInteger>? = null
        if (rateTok != null) {
            if (ns == null) return Reply(listOf("كتبت سعر صرف بس العملة الثانية «بلا» — شيل الرقم أو اختار عملة تانية. ما غيّرت شي."))
            val rr = resolveRate(nm, ns, rateTok)
            if (rr.err != null) return rr.err
            newRate = rr.nn to rr.nd
        }
        if (nm == m && ns == sec && newRate == null) return Reply(listOf("$current\nهي نفسها أصلاً — ما غيّرت شي."))
        val r = newRate ?: if (ns == null) null else if (nm == Cur.LBP && ns == Cur.USD) java.math.BigInteger.valueOf(settings.rate ?: config.rate) to java.math.BigInteger.ONE else settings.rateFor(nm, ns)
        val rateLine = when {
            ns == null -> "• عملة وحدة: ما في قوسين ولا سعر صرف."
            newRate != null -> "• سعر الصرف الجديد: 1${if (ns.spaced) " " else ""}${ns.sym} = ${Money.ratioText(r!!.first, r.second, nm)}"
            r == null -> "• ⚠️ سعر ${ns.nameAr} مو محدّد — ما بتنعرض ولا بتنقبل مبالغ فيها لحد ما تكتب: ${rateExample(nm, ns)}"
            else -> "• السعر المحفوظ: 1${if (ns.spaced) " " else ""}${ns.sym} = ${Money.ratioText(r.first, r.second, nm)} (بتقدر تغيّره بـ«سعر الصرف»)."
        }
        val extra = mutableListOf<String>()
        if (nm != Cur.LBP) extra.add("• الزيت والأصناف المسعّرة بتشتغل بس لما العملة الأساسية ليرة لبنانية.")
        if (readCarry().any { it[0] != "CREDIT" } && carryCurrency() != nm) extra.add("• الأرصدة المحفوظة من آخر يوم مغلق بعملة ${carryCurrency().nameAr} — ما بتنرحّل لهالعملة (بتبدأ بصفر).")
        return ask(
            "رح أعتمد للأيام الجاية:\n• العملة الأساسية: ${nm.nameAr}\n• العملة الثانية (بين قوسين): ${ns?.nameAr ?: "بلا"}\n$rateLine\n" + extra.joinToString("\n", postfix = if (extra.isEmpty()) "" else "\n") +
                "• المبالغ المسجّلة سابقاً ما بتتغيّر.\nمتأكد؟",
            listOf(yes("✅ نعم، اعتمد العملات") { doSetCurrencies(nm, ns, newRate) })
        )
    }

    private fun doSetCurrencies(nm: Cur, ns: Cur?, newRate: Pair<java.math.BigInteger, java.math.BigInteger>? = null): Reply {
        if (day != null) return Reply(listOf("اليوم انفتح بالأثناء — العملة بتتغيّر بعد إغلاقه. ما غيّرت شي."))
        saveSetting(settings.encodeSetting(clock(), "curMain", nm.code))?.let { return Reply(listOf("❌ $it — العملة ما تغيّرت.")) }
        val oldMainCode = settings.mainCur.code
        saveSetting(settings.encodeSetting(clock(), "curSecond", ns?.code ?: "NONE"))?.let {
            // ما نخلّي الأساسية الجديدة لحالها مع ثانية قديمة: نرجّع الأساسية القديمة (أفضل جهد)
            val back = saveSetting(settings.encodeSetting(clock(), "curMain", oldMainCode))
            return Reply(listOf("❌ $it — العملات ما تغيّرت." + (if (back != null) " ⚠️ شوف «اعدادات» وتأكد من العملات قبل ما تفتح اليوم." else "")))
        }
        var rateNote = ""
        if (newRate != null && ns != null) {
            val old = if (nm == Cur.LBP && ns == Cur.USD) (settings.rate ?: config.rate).let { java.math.BigInteger.valueOf(it) to java.math.BigInteger.ONE } else settings.rateFor(nm, ns)
            val err = if (nm == Cur.LBP && ns == Cur.USD) saveSetting(settings.encodeRate(clock(), old!!.first.toLong(), newRate.first.toLong()))
                else saveSetting(settings.encodePairRate(clock(), nm, ns, old?.first ?: java.math.BigInteger.ZERO, old?.second ?: java.math.BigInteger.ONE, newRate.first, newRate.second))
            rateNote = if (err != null) "\n⚠️ $err — سعر الصرف ما انحفظ، اكتب: ${rateExample(nm, ns)}" else "\nسعر الصرف: 1${if (ns.spaced) " " else ""}${ns.sym} = ${Money.ratioText(newRate.first, newRate.second, nm)}"
        }
        applySelectedProfile()
        carryDecided = false
        return Reply(listOf("✅ عملة اليوم الجاي: ${nm.nameAr}" + (if (ns != null) " + ${ns.nameAr} بين قوسين" else " (عملة وحدة)") + rateNote + "\nأول حركة بتفتح اليوم بهالعملة."))
    }

    // ═════ الصناديق الخاصة (نقد / أسماء / أصناف) ═════

    private val reservedBoxWords = setOf(
        "زيت", "الزيت", "الزيوت", "واصل", "الواصل", "ديون", "دين", "الدين", "الديون", "صندوق", "الصندوق", "كشف", "اصناف", "الاصناف",
        "اسعار", "الاسعار", "سعر", "صنف", "ملخص", "مساعده", "مساعدة", "كلمات", "الكلمات", "الف", "مليون", "دولار", "حساب",
        "نقد", "اسماء", "وارد", "مصروف", "سلفه", "سلفة", "سداد", "نعم", "لا", "تراجع", "الغي"
    )
    private val inWords = setOf("وارد", "واردات", "دخل", "ايراد", "قبض", "ايداع")
    private val outWords = setOf("مصروف", "صرف", "خرج", "دفع", "مصاريف", "سحب")
    private val upWords = setOf("سلفه", "سلفة", "سلف", "دين", "عليه", "قيد", "زياده", "زيادة")
    private val downWords = setOf("سداد", "سدد", "تسديد", "دفع", "رد")

    private fun boxNameProblem(nameIn: String): String? {
        val name = Text.clean(nameIn)
        val k = Text.key(name)
        val first = k.split(" ").first()
        if (name.length < 2 || name.length > 30) return "اسم الصندوق لازم يكون من 2 لـ 30 حرف."
        if (name.any { it.isDigit() || it in "|%()（）\n" }) return "اسم الصندوق ما بيحتوي أرقام ولا أقواس."
        if (CommandParser.isVerbWord(first) || first in reservedBoxWords) return "الاسم «$name» بيبدأ بكلمة أمر بالتطبيق («$first») — اختار اسم تاني حتى ما يختلط مع الأوامر."
        settings.findBox(name)?.let { return "في صندوق باسم «${it.name}» (${Settings.typeLabel(it.type)}) أصلاً." }
        for (b in settings.boxes.values) {
            val a = b.key.split(" "); val c = k.split(" ")
            val n = minOf(a.size, c.size)
            if (a.take(n) == c.take(n)) return "الاسم قريب من صندوق «${b.name}» وبيختلط معه — اختار اسم مختلف."
        }
        if (startsAName(first)) return "في حساب (دين/واصل) اسمه بيبدأ بـ«$first» — اختار اسم تاني حتى ما تختلط الحركات."
        return null
    }

    private fun boxUsage(type: String, n: String): String = when (type) {
        "CASH" -> "• $n مصروف 50 الف بنزين\n• $n وارد 100 الف\n• $n 30 الف غدا (بسألك وارد أم مصروف)\n• كشف $n"
        "NAMES" -> "• $n سلفة علاء 100 الف\n• $n سداد علاء 40 الف\n• كشف $n"
        else -> "• $n صنف قهوة 50 الف (تعريف صنف)\n• $n قهوة عدد 3 (بيع)\n• $n سعر قهوة 60 الف (تعديل السعر)\n• $n الاصناف — كشف $n"
    }

    private fun createBox(nameIn: String, type: String?): Reply {
        val name = Text.clean(nameIn)
        boxNameProblem(name)?.let { return Reply(listOf("❌ $it\nما أنشأت شي.")) }
        if (type == null) return ask(
            "شو نوع الصندوق «$name»؟",
            listOf(
                Opt("💵 صندوق نقد (وارد / مصروف + رصيد)") { createBox(name, "CASH") },
                Opt("👥 دفتر أسماء (سلفة / سداد لكل اسم)") { createBox(name, "NAMES") },
                Opt("🏷️ قائمة أصناف بأسعار (بيع بالعدد)") { createBox(name, "ITEMS") }
            )
        )
        return ask(
            "رح أنشئ ${Settings.typeLabel(type)} باسم «$name».\nطريقة الاستعمال:\n${boxUsage(type, name)}\n" +
                "• ما بينغلق خلال اليوم، وبيظهر بتقرير آخر اليوم وبكشفه الخاص بس.\n• بتقدر تحذفه (أرشفة) بالأمر: احذف صندوق $name\nمتأكد؟",
            listOf(yes("✅ نعم، انشئ الصندوق") { doCreateBox(name, type) })
        )
    }

    private fun doCreateBox(name: String, type: String): Reply {
        boxNameProblem(name)?.let { return Reply(listOf("❌ $it")) }
        val t = clock()
        saveSetting(settings.encodeBox(t, name, type))?.let { return Reply(listOf("❌ $it — ما انحفظ الصندوق.")) }
        // لو الصندوق كان محذوف اليوم (نفس الاسم): بنسجّل إعادة إنشائه بسجل اليوم حتى يبدأ فتره جديدة فاضية
        val d = day
        if (d != null && d.customBoxes().any { Text.key(it) == Text.key(name) && d.customDeleted(it) }) commit(Event(t, Event.BNEW, listOf("CUSTOM", name)))
        return Reply(listOf("✅ انشأت ${Settings.typeLabel(type)} «$name».\n${boxUsage(type, name)}"))
    }

    private fun confirmBig(prompt: String, amt: NumberParser.Result, run: () -> Reply): Reply =
        if (amt.needsConfirmation) ask("$prompt\n${amt.warn()}", listOf(yes { run() })) else run()

    private fun customStatementCmd(def: Settings.BoxDef, short: Boolean): Reply {
        val d = day
        val t = d?.let { Reports.customStatement(it, def.name, short) } ?: return Reply(listOf("ما في حركات بصندوق «${def.name}» اليوم."))
        return Reply(listOf(t), formal = Reports.formalWrap("كشف صندوق «${def.name}»" + (if (short) " (مختصر)" else ""), t.substringAfter("\n"), clock()))
    }

    /** أمر يخص صندوق خاص؟ يرجع الرد، أو null إذا ما كان إله (بيكمل التحليل العادي). */
    private fun customRoute(raw: String): Reply? = liveCustomRoute(raw) ?: deletedCustomRoute(raw)

    private val boxVerbSet = setOf("وارد", "واردات", "دخل", "ايراد", "قبض", "ايداع", "مصروف", "صرف", "خرج", "دفع", "مصاريف", "سحب",
        "سلفه", "سلفة", "سلف", "عليه", "قيد", "زياده", "زيادة", "سداد", "سدد", "تسديد", "رد", "صنف", "سعر", "اصناف", "الاصناف", "اسعار", "الاسعار")

    /** أمر على صندوق خاص محذوف: جواب واضح بدل ما ينفهم غلط، وكشف أرشيفه مسموح. */
    private fun deletedCustomRoute(raw: String): Reply? {
        if (settings.deletedBoxes.isEmpty()) return null
        val keys = raw.split(" ").filter { it.isNotEmpty() }.map { Text.key(it) }
        if (keys.isEmpty()) return null
        if (keys[0] == "كشف") {
            var i = 1
            if (keys.getOrNull(i) == "حساب") i++
            if (keys.getOrNull(i) == "صندوق") i++
            var end = keys.size
            var short = false
            if (end > i && keys[end - 1] in setOf("مختصر", "ملخص")) { short = true; end-- }
            else if (end > i && keys[end - 1] in setOf("مفصل", "تفصيلي")) end--
            if (end > i) settings.deletedBoxes[keys.subList(i, end).joinToString(" ")]?.let { return customStatementCmd(it, short) }
            return null
        }
        for (def in settings.deletedBoxes.values.sortedByDescending { it.key.length }) {
            val bk = def.key.split(" ")
            if (keys.size >= bk.size && keys.take(bk.size) == bk) {
                val next = keys.getOrNull(bk.size)
                if (next == null || next in boxVerbSet) {
                    val tw = when (def.type) { "CASH" -> "نقد"; "NAMES" -> "اسماء"; else -> "اصناف" }
                    return Reply(listOf("🚫 صندوق «${def.name}» محذوف. أنشئه من جديد: انشاء صندوق ${def.name} $tw\n(حركاته القديمة بتضل بتقرير آخر اليوم.)"))
                }
            }
        }
        return null
    }

    private fun liveCustomRoute(raw: String): Reply? {
        if (settings.boxes.isEmpty()) return null
        val words = raw.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val keys = words.map { Text.key(it) }
        fun boxAt(from: Int, to: Int = keys.size): Settings.BoxDef? =
            if (to > from) settings.findBox(keys.subList(from, to).joinToString(" ")) else null
        if (keys[0] == "كشف") {
            var i = 1
            if (keys.getOrNull(i) == "حساب") i++
            if (keys.getOrNull(i) == "صندوق") i++
            var end = keys.size
            var short = false
            if (end > i && keys[end - 1] in setOf("مختصر", "ملخص")) { short = true; end-- }
            else if (end > i && keys[end - 1] in setOf("مفصل", "تفصيلي")) end--
            return boxAt(i, end)?.let { customStatementCmd(it, short) }
        }
        if (keys.size > 2 && keys[1] == "صندوق" && keys[0] in setOf("اغلق", "اغلاق", "سكر", "اقفل", "قفل", "تقفيل")) {
            return boxAt(2)?.let { Reply(listOf("🗃️ صندوق «${it.name}» صندوق خاص — ما بينغلق خلال اليوم. بيدخل بتقرير آخر اليوم (اغلق اليوم).")) }
        }
        if (keys.size >= 2 && keys[0] in setOf("اصناف", "الاصناف", "اسعار", "الاسعار")) {
            boxAt(1)?.takeIf { it.type == "ITEMS" }?.let { return pricedGuard() ?: itemsList(it) }
        }
        for (def in settings.boxes.values.sortedByDescending { it.key.length }) {
            val bk = def.key.split(" ")
            if (keys.size >= bk.size && keys.take(bk.size) == bk) {
                val rest = words.drop(bk.size)
                // حالة مضطربة (الإعدادات بتقول الصندوق موجود وسجل اليوم بيقول محذوف): بنرجّع السجل ليطابق
                if (day?.customDeleted(def.name) == true &&
                    commit(Event(clock(), Event.BNEW, listOf("CUSTOM", def.name))) !is Outcome.Ok)
                    return Reply(listOf("❌ حالة صندوق «${def.name}» مضطربة — اعمل «فحص الحسابات» وما سجّلت شي."))
                val go = {
                    when (def.type) {
                        "CASH" -> cashCmd(def, rest)
                        "NAMES" -> namesCmd(def, rest)
                        else -> pricedGuard() ?: itemsCmd(def, rest)
                    }
                }
                return carryGate { go() ?: Reply(listOf("ما فهمت الأمر على صندوق «${def.name}» — ما سجّلت شي.")) } ?: go()
            }
        }
        return null
    }

    private fun verbOf(ws: List<String>, up: Set<String>, down: Set<String>, upKind: String, downKind: String): Pair<String?, List<String>> {
        val k = Text.key(ws.firstOrNull() ?: return null to ws)
        return when {
            k in up -> upKind to ws.drop(1)
            k in down -> downKind to ws.drop(1)
            else -> null to ws
        }
    }

    private fun customDo(def: Settings.BoxDef, kind: String, name: String, amount: Long, qty: Int, userNote: String, confirmed: Boolean = false): Reply {
        val ev = Event(clock(), Event.CBOX, listOf(def.name, kind, name, amount.toString(), qty.toString(), userNote, Event.b(confirmed), "C"))
        return when (val o = commit(ev)) {
            is Outcome.Ok -> {
                val m = o.movement
                val d = day!!
                val nt = if (m.userNote.isEmpty()) "" else " (${m.userNote})"
                val box = def.name
                val body = when (m.type) {
                    MType.CASH_IN -> "✅ وارد بصندوق «$box»: ${Money.both(m.amount)}$nt\nالرصيد: ${Money.both(d.cashBalance(box))}" + (if (d.cashBalance(box) < 0) " ⚠️ سالب" else "")
                    MType.CASH_OUT -> "✅ مصروف من صندوق «$box»: ${Money.both(-m.amount)}$nt\nالرصيد: ${Money.both(d.cashBalance(box))}" + (if (d.cashBalance(box) < 0) " ⚠️ سالب" else "")
                    MType.LEDGER_UP -> "✅ سلفة لـ ${m.name} بصندوق «$box»: ${Money.both(m.amount)}$nt\n${Reports.balancePhrase(d.ledgerBalance(box, m.name))}"
                    MType.LEDGER_DOWN -> "✅ سداد من ${m.name} بصندوق «$box»: ${Money.both(-m.amount)}$nt" +
                        (if (m.note.contains("الزائد") || m.note.contains("دفعة مقدّمة")) "\n${m.note}" else "") + "\n${Reports.balancePhrase(d.ledgerBalance(box, m.name))}"
                    else -> {
                        val sales = d.customMoves(box).filter { it.active && it.type == MType.ITEM_SALE }
                        "✅ بيع ${m.name}${if (m.qty > 1) " × ${m.qty}" else ""}: ${Money.both(m.amount)}$nt\nمجموع صندوق «$box»: ${Reports.pieces(sales.sumOf { it.qty })} — ${Money.both(sales.sumOf { it.amount })}"
                    }
                }
                Reply(listOf("$body\n${stamp(m)}"))
            }
            is Outcome.NeedsConfirm -> ask(o.message, listOf(yes("✅ نعم، أكّد") { customDo(def, kind, name, amount, qty, userNote, true) }))
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
        }
    }

    private fun joinNote(vararg n: String) = n.filter { it.isNotBlank() }.joinToString("، ")

    private fun cashCmd(def: Settings.BoxDef, rest: List<String>): Reply? {
        val (txt, paren) = CommandParser.extractParen(rest.joinToString(" "))
        var ws = txt.split(" ").filter { it.isNotEmpty() }
        if (ws.isEmpty()) return customStatementCmd(def, false)
        val (verb, ws2) = verbOf(ws, inWords, outWords, "IN", "OUT")
        ws = ws2
        val (pre, a) = CommandParser.splitNameAmount(ws)
        if (a.isEmpty()) return if (verb == null) null else Reply(listOf("ناقص المبلغ. مثال: ${def.name} مصروف 50 الف بنزين"))
        val (amtText, post) = CommandParser.splitAmountNote(a)
        val note = joinNote(pre, post, paren)
        val (amt, err) = amountOrError(amtText)
        if (err != null) return err
        val lira = amt!!.lira!!
        fun go(kind: String) = confirmBig("فهمت: ${if (kind == "IN") "وارد" else "مصروف"} ${Money.both(lira)} بصندوق «${def.name}»", amt) { customDo(def, kind, def.name, lira, 1, note) }
        if (verb != null) return go(verb)
        return ask(
            "فهمت: ${Money.both(lira)} بصندوق «${def.name}»${if (note.isNotEmpty()) " ($note)" else ""} — وارد (دخل للصندوق) أم مصروف (طلع منه)؟",
            listOf(Opt("⬇️ وارد") { go("IN") }, Opt("⬆️ مصروف") { go("OUT") })
        )
    }

    private fun namesCmd(def: Settings.BoxDef, rest: List<String>): Reply? {
        val (txt, paren) = CommandParser.extractParen(rest.joinToString(" "))
        val ws0 = txt.split(" ").filter { it.isNotEmpty() }
        if (ws0.isEmpty()) return customStatementCmd(def, false)
        val (verb, ws) = verbOf(ws0, upWords, downWords, "UP", "DOWN")
        val (name, a) = CommandParser.splitNameAmount(ws)
        if (name.isEmpty() || a.isEmpty()) return if (verb == null) null else Reply(listOf("صيغة الأمر: ${def.name} ${if (verb == "UP") "سلفة" else "سداد"} علاء 100 الف"))
        val (amtText, post) = CommandParser.splitAmountNote(a)
        val note = joinNote(post, paren)
        val (amt, err) = amountOrError(amtText)
        if (err != null) return err
        if (verb != null) return ledgerAct(def, verb, name, amt!!, note)
        return ask(
            "فهمت: ${Money.both(amt!!.lira!!)} على «$name» بصندوق «${def.name}» — سلفة (بتزيد الرصيد) أم سداد (بتنقصه)؟",
            listOf(Opt("➕ سلفة") { ledgerAct(def, "UP", name, amt, note) }, Opt("➖ سداد") { ledgerAct(def, "DOWN", name, amt, note) })
        )
    }

    private fun ledgerAct(def: Settings.BoxDef, kind: String, nameIn: String, amt: NumberParser.Result, note: String): Reply {
        val lira = amt.lira!!
        val names = day?.ledgerNames(def.name) ?: emptyList()
        fun go(n: String) = confirmBig("فهمت: ${if (kind == "UP") "سلفة" else "سداد"} ${Money.both(lira)} — $n — صندوق «${def.name}»", amt) { customDo(def, kind, n, lira, 1, note) }
        names.firstOrNull { Text.key(it) == Text.key(nameIn) }?.let { return go(it) }
        val typed = Text.clean(nameIn)
        val sim = similar(typed, names)
        if (sim.isNotEmpty()) return ask(
            "في اسم قريب من «$typed» بصندوق «${def.name}» — مين قصدك؟",
            sim.map { n -> Opt(n) { go(n) } } + listOf(Opt("اسم جديد: $typed") { guardNew(typed, false) { go(typed) } })
        )
        return guardNew(typed, false) { go(typed) }
    }

    private fun itemsList(def: Settings.BoxDef): Reply {
        val items = settings.boxItems(def.name)
        if (items.isEmpty()) return Reply(listOf("ما في أصناف بصندوق «${def.name}» لسا.\nلإضافة صنف: ${def.name} صنف قهوة 50 الف"))
        return Reply(listOf("🏷️ أصناف صندوق «${def.name}» (${items.size}):\n" + items.joinToString("\n") { "• ${it.name} — ${Money.both(it.priceLira)}" } +
            "\nللبيع: ${def.name} ${items.first().name} عدد 2 — لتعديل سعر: ${def.name} سعر ${items.first().name} <المبلغ>"))
    }

    private fun itemsCmd(def: Settings.BoxDef, rest: List<String>): Reply? {
        val (txt, paren) = CommandParser.extractParen(rest.joinToString(" "))
        val ws = txt.split(" ").filter { it.isNotEmpty() }
        if (ws.isEmpty()) return itemsList(def)
        val items = settings.boxItems(def.name)
        val k0 = Text.key(ws[0])
        return when {
            k0 in setOf("صنف", "اضف", "اضافه", "اضافة", "جديد") -> defineItem(def, ws.drop(1))
            k0 == "سعر" -> if (ws.size == 1) itemsList(def) else priceFor(def.name, ws.drop(1).joinToString(" "), items)
            k0 in setOf("اصناف", "الاصناف", "اسعار", "الاسعار", "قائمه", "قائمة") -> itemsList(def)
            else -> {
                val q = CommandParser.splitOilQty(ws)
                q.error?.let { return Reply(listOf("❌ $it\nما سجّلت شي.")) }
                val m = ProductMatcher.match(q.item, items)
                fun sell(it: OilItem) = if (q.qty > BIG_QTY) ask(
                    "فهمت: بيع ${it.name} × ${q.qty} = ${Money.both(it.priceLira * q.qty)} بصندوق «${def.name}»\n⚠️ كمية كبيرة — متأكد؟",
                    listOf(yes { customDo(def, "SALE", it.name, it.priceLira, q.qty, paren) })
                ) else customDo(def, "SALE", it.name, it.priceLira, q.qty, paren)
                when {
                    m.matched != null -> sell(m.matched)
                    m.candidates.isNotEmpty() -> ask("${m.message} — أي صنف قصدك؟", m.candidates.map { c -> Opt("${c.name} — ${Money.lira(c.priceLira)}") { sell(c) } })
                    else -> Reply(listOf("❌ ${m.message} بصندوق «${def.name}». ما سجّلت شي.\n" +
                        (if (items.isEmpty()) "لسا ما في أصناف — لإضافة صنف: ${def.name} صنف قهوة 50 الف" else "الأصناف: ${items.joinToString("، ") { it.name }}\nلإضافة صنف جديد: ${def.name} صنف <الاسم> <السعر>")))
                }
            }
        }
    }

    private fun defineItem(def: Settings.BoxDef, ws: List<String>): Reply {
        val (name, a) = CommandParser.splitNameAmount(ws)
        if (name.isEmpty() || a.isEmpty()) return Reply(listOf("صيغة تعريف صنف: ${def.name} صنف قهوة 50 الف"))
        if (name.length > 40 || name.contains('|')) return Reply(listOf("❌ اسم الصنف غير صالح. ما سجّلت شي."))
        val (amt, err) = amountOrError(a)
        if (err != null) return err
        val price = amt!!.lira!!
        val existing = settings.boxItems(def.name).firstOrNull { Text.key(it.name) == Text.key(name) }
        if (existing != null) return Reply(listOf("الصنف «${existing.name}» موجود أصلاً بسعر ${Money.both(existing.priceLira)}.\nلتغيير السعر: ${def.name} سعر ${existing.name} ${amt.lira}"))
        return confirmBig("رح أضيف صنف «${Text.clean(name)}» بسعر ${Money.both(price)} لصندوق «${def.name}».", amt) {
            ask("رح أضيف صنف «${Text.clean(name)}» بسعر ${Money.both(price)} لصندوق «${def.name}». متأكد؟",
                listOf(yes("✅ نعم، أضف الصنف") {
                    saveSetting(settings.encodeItem(clock(), def.name, Text.clean(name), price))?.let { e -> Reply(listOf("❌ $e")) }
                        ?: Reply(listOf("✅ أضفت «${Text.clean(name)}» — ${Money.both(price)}.\nللبيع: ${def.name} ${Text.clean(name)} عدد 2"))
                }))
        }
    }

    // ═════ اقتراحات للأمر الملتبس ═════

    private val nearPhrases = listOf("كشف", "كشف مختصر", "ملخص الحركات", "اصناف الزيت", "اسعار الزيت", "صدر الملف", "اغلق اليوم", "الكلمات المتعلمة", "مساعدة", "تراجع", "سعر الصرف")

    private fun suggestNear(raw: String): Reply? {
        val k = Text.key(raw)
        val ws = k.split(" ").filter { it.isNotEmpty() }
        if (ws.isEmpty()) return null
        val opts = mutableListOf<Opt>()
        for (def in settings.boxes.values) {
            val n = def.key.split(" ").size
            if (ws.size < n) continue
            val head = ws.take(n).joinToString(" ")
            if (head != def.key && head.length >= 4 && Text.distance(head, def.key) <= 1) {
                val rest = raw.split(" ").filter { it.isNotEmpty() }.drop(n).joinToString(" ")
                opts.add(Opt("🗃️ قصدت صندوق «${def.name}»") { customRoute((def.name + " " + rest).trim()) ?: Reply(listOf("ما فهمت الأمر على صندوق «${def.name}» — ما سجّلت شي.")) })
            }
        }
        if (k.none { it.isDigit() }) {
            for (p in nearPhrases) {
                val pk = Text.key(p)
                if (pk != k && pk.length >= 4 && k.length >= 4 && Text.distance(k, pk) <= 2) opts.add(Opt("قصدت: $p") { commandCore(p) })
            }
        }
        if (opts.isEmpty()) return null
        return ask("ما فهمت «${Text.clean(raw)}». قصدك:", opts.take(4))
    }

    private fun commandCore(raw: String): Reply {
        if (!allowNumName) looseNumber(raw)?.let { return Reply(listOf("❌ ما فهمت الرقم «$it» — اكتبه بالأرقام (مثلاً: 50 الف أو 55 الف) وعيد الأمر.\nما سجّلت شي.")) }
        val c = CommandParser.parse(raw)
        if (c is Cmd.Unknown) return (if (c.message.startsWith("ما فهمت")) (suggestNear(raw) ?: askVerb(raw)) else null) ?: Reply(listOf(c.message))
        noteGuard(c, raw)?.let { return it }
        return exec(c)
    }

    private fun needsDay(c: Cmd) = c is Cmd.Debt || c is Cmd.Pay || c is Cmd.Wasel || c is Cmd.Main || c is Cmd.Oil || c is Cmd.Rename

    private fun exec(c: Cmd): Reply {
        if (needsDay(c)) carryGate { exec(c) }?.let { return it }
        return execNow(c)
    }

    private fun builtinDeleted(b: Book): Boolean = day?.isDeleted(b) ?: (b.name in settings.hidden)

    /** للقائمة المنسدلة بالواجهة: الصناديق الخاصة الحالية (اسم، نوع CASH/NAMES/ITEMS) والمدمجة المحذوفة. */
    /** للواجهة: هل في يوم مفتوح (العملة مقفولة)؟ */
    fun hasOpenDay(): Boolean = day != null
    /** للواجهة: أسماء العملات المختارة (أساسية، ثانية أو «بلا») — الحالية إذا اليوم مفتوح. */
    fun currencyNames(): Pair<String, String> = if (day != null) Money.main.nameAr to (Money.second?.nameAr ?: "بلا") else settings.mainCur.nameAr to (settings.secondCur?.nameAr ?: "بلا")

    fun customBoxList(): List<Pair<String, String>> = settings.boxes.values.map { it.name to it.type }
    fun isBuiltinDeleted(book: String): Boolean = when (book) { "DEBT" -> builtinDeleted(Book.DEBT); "WASEL" -> builtinDeleted(Book.WASEL); "OIL" -> builtinDeleted(Book.OIL); else -> false }
    private fun deletedMsg(b: Book) = Reply(listOf("🚫 صندوق ${b.label} محذوف. أنشئه من جديد: انشاء صندوق ${b.label}\n(حركاته القديمة بتضل بتقرير آخر اليوم.)"))
    private fun gate(b: Book): Reply? = if (builtinDeleted(b)) deletedMsg(b) else null

    private fun execNow(c: Cmd): Reply = when (c) {
        is Cmd.Audit -> auditCmd()
        is Cmd.LateDebts -> lateCmd()
        is Cmd.Help -> Reply(listOf(HELP))
        is Cmd.Unknown -> Reply(listOf(c.message))
        is Cmd.Transfer -> gate(Book.DEBT) ?: transferCmd(c)
        is Cmd.Correct -> correctCmd(c)
        is Cmd.CorrectionsList -> correctionsList()
        is Cmd.ForgetCorrection -> forgetCorrection(c.wrong)
        is Cmd.Currencies -> currenciesCmd(c.words)
        is Cmd.SetPrice -> pricedGuard() ?: if (c.text.isBlank()) Reply(listOf("اكتب: سعر <الصنف> <المبلغ> — مثال: سعر RX 2T 400 الف")) else priceFor(Settings.OIL, c.text, oilItems)
        is Cmd.SetRate -> rateCmd(c.amountText)
        is Cmd.OilAdd -> pricedGuard() ?: gate(Book.OIL) ?: oilAddCmd(c.text, c.synonyms)
        is Cmd.OilRemove -> pricedGuard() ?: gate(Book.OIL) ?: oilRemoveCmd(c.name)
        is Cmd.OilRename -> pricedGuard() ?: gate(Book.OIL) ?: oilRenameCmd(c.from, c.to)
        is Cmd.CreateBox -> createBox(c.name, c.type)
        is Cmd.Forget -> forgetCmd(c.word)
        is Cmd.VocabList -> vocabList()
        is Cmd.Debt -> gate(Book.DEBT) ?: debt(c.name, c.amountText, c.note)
        is Cmd.Pay -> gate(Book.DEBT) ?: pay(c)
        is Cmd.Wasel -> gate(Book.WASEL) ?: wasel(c.name, c.amountText, c.note)
        is Cmd.Main -> gate(Book.WASEL) ?: main(c.name, c.amountText)
        is Cmd.Oil -> pricedGuard() ?: gate(Book.OIL) ?: oil(c)
        is Cmd.CloseBox -> (c.book?.let { gate(it) }) ?: closeBoxCmd(c)
        is Cmd.OpenBox -> openBoxCmd(c)
        is Cmd.Rename -> gate(Book.DEBT) ?: rename(c.from, c.to)
        is Cmd.Reverse -> reverse(c.id)
        is Cmd.Undo -> undo()
        is Cmd.Statement -> (if (c.name != null) gate(Book.DEBT) else null) ?: statement(c)
        is Cmd.BoxStatement -> gate(c.book) ?: withDay { d ->
            val t = Reports.boxStatement(d, c.book, c.short)
            Reply(listOf(t), formal = Reports.formalWrap("كشف صندوق " + (if (c.book == Book.OIL) "الزيت" else "الواصل") + (if (c.short) " (مختصر)" else ""), t.substringAfter("\n"), clock()))
        }
        is Cmd.Summary -> withDay { Reply(listOf(Reports.summary(it))) }
        is Cmd.OilList -> pricedGuard() ?: Reply(listOf(oilList()))
        is Cmd.Export -> export()
        is Cmd.Close -> close()
    }

    private fun withDay(f: (Day) -> Reply): Reply {
        val d = day
        if (d == null || d.isEmpty) return Reply(listOf("ما في حركات اليوم لسا."))
        return f(d)
    }

    private fun amountOrError(text: String): Pair<NumberParser.Result?, Reply?> {
        val r = NumberParser.parse(text)
        if (r.lira == null && r.alts.isNotEmpty()) {
            // قراءتين للرقم (1.500 مليون = 1.5 ولا 1,500؟): زر لكل قراءة بيعيد الأمر نفسه بالرقم الواضح
            val line = curRaw?.let { Text.latinDigits(it) }
            val tok = r.alts[0].first
            val rx = Regex("(?<![\\d.,])" + Regex.escape(tok) + "(?![\\d.,])")
            if (line != null && rx.containsMatchIn(line)) {
                return null to ask(r.message, r.alts.map { (_, alt) ->
                    val fixed = rx.replaceFirst(line, alt)
                    Opt("🔢 $fixed") { curRaw = fixed; command(fixed) }
                })
            }
        }
        if (r.lira == null) return null to Reply(listOf("ما فهمت المبلغ «$text»: ${r.message}\nما سجّلت شي."))
        return r to null
    }

    private fun detailLine(r: NumberParser.Result) = if (r.detail.isNotEmpty()) "\n(${r.detail})" else ""
    private fun stamp(m: Movement) = "#${m.id} · ${Reports.hm(m.time)}"

    // ─── دين ───
    private fun debt(nameIn: String, amountText: String, userNote: String = ""): Reply {
        val nt = if (userNote.isEmpty()) "" else " ($userNote)"
        val (amt, err) = amountOrError(amountText)
        if (err != null) return err
        val lira = amt!!.lira!!
        val bigWarn = if (amt.needsConfirmation) "\n${amt.warn()}" else ""
        val doIt = { name: String, isNew: Boolean -> recordDebt(name, lira, amountText, amt, isNew, userNote) }
        val resolved = resolveDebtName(nameIn)
        if (resolved !is NameRes.Exact) {
            verbGuessForDebt(nameIn, amountText, userNote) { doIt(Text.clean(nameIn), true) }?.let { return it }
        }
        return when (val res = resolved) {
            is NameRes.Exact ->
                if (bigWarn.isEmpty()) doIt(res.name, false)
                else ask("فهمت: دين على ${res.name} بقيمة ${Money.both(lira)}$nt${detailLine(amt)}$bigWarn", listOf(yes { doIt(res.name, false) }))
            is NameRes.Similar -> {
                val typed = Text.clean(nameIn)
                ask(
                    "فهمت: دين بقيمة ${Money.both(lira)}$nt${detailLine(amt)}\nفي اسم قريب من «$typed» — مين قصدك؟$bigWarn",
                    res.names.map { n -> Opt(n) { doIt(n, false) } } + Opt("اسم جديد: $typed") { guardNew(typed) { doIt(typed, true) } }
                )
            }
            is NameRes.New ->
                if (res.warning == null && bigWarn.isEmpty()) doIt(res.name, true)
                else ask(
                    "فهمت: دين على «${res.name}» (اسم جديد) بقيمة ${Money.both(lira)}$nt${detailLine(amt)}" +
                        (res.warning?.let { "\n⚠️ $it" } ?: "") + bigWarn,
                    listOf(yes { doIt(res.name, true) })
                )
        }
    }

    private fun recordDebt(name: String, lira: Long, text: String, amt: NumberParser.Result, isNew: Boolean, userNote: String = ""): Reply {
        val note = if (amt.detail.isNotEmpty()) Text.clean(text) else ""
        return when (val o = commit(Event(clock(), Event.DEBT, listOf(name, lira.toString(), note, userNote)))) {
            is Outcome.Ok -> {
                remember(o.movement.name)
                val d = day!!
                Reply(listOf(
                    "✅ دين على ${o.movement.name}${if (isNew) " (اسم جديد)" else ""}: ${Money.both(lira)}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}${detailLine(amt)}" +
                        "\n${Reports.balancePhrase(d.balance(o.movement.name))}\n${stamp(o.movement)}"
                ))
            }
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
        }
    }

    // ─── سداد ───
    private fun pay(c: Cmd.Pay): Reply {
        if (!c.full && c.amountText == null) return Reply(listOf("كم بدو يسدد ${c.name}؟ اكتب مثلاً: سدد ${c.name} 270 الف — أو: سدد ${c.name} كامل"))
        if (c.full && c.fullWord.isNotEmpty()) {
            // «سدد محمد كامل»: لو في حساب اسمه «محمد كامل» فكلمة «كامل» ممكن تكون من الاسم — ما منخمّن
            val combined = "${c.name} ${c.fullWord}"
            val d0 = day
            val combinedName = d0?.findDebtName(combined)
            if (combinedName != null) {
                if (d0.findDebtName(c.name) == null) return Reply(listOf("كم بدو يسدد $combinedName؟ اكتب مثلاً: سدد $combinedName 270 الف"))
                return ask("«سدد ${Text.clean(combined)}» — في حسابين: «${d0.findDebtName(c.name)}» و«$combinedName». شو قصدك؟", listOf(
                    Opt("سداد كامل لحساب «${d0.findDebtName(c.name)}»") { pay(c.copy(fullWord = "")) },
                    Opt("حساب «$combinedName» — حدّد المبلغ") { Reply(listOf("اكتب المبلغ: سدد $combinedName 270 الف")) }
                ))
            }
        }
        var amt: NumberParser.Result? = null
        if (!c.full) {
            val (a, err) = amountOrError(c.amountText!!)
            if (err != null) return err
            amt = a
        }
        fun handle(name: String): Reply {
            val d = day   // ممكن يكون null: أول حركة باليوم (بيفتح اليوم لما تنسجّل)
            if (d == null && !c.full) {
                // ما في يوم مفتوح: نسأل قبل ما نسجّل أي شي، حتى ما ينفتح يوم فاضي إذا انلغى السؤال
                val lira0 = amt!!.lira!!
                return ask("ما في حساب دين باسم «$name» اليوم (حساب جديد).\nإذا أكّدت: بيتسجّل سداد ${Money.both(lira0)}، وبيصير رصيد $name دائن ${Money.both(lira0)} (إلو مصاري عندك)." +
                    (if (amt.needsConfirmation) "\n${amt.warn()}" else ""),
                    listOf(yes("✅ نعم، أكّد السداد") { doPay(name, lira0, true, if (amt.detail.isNotEmpty()) Text.clean(c.amountText!!) else "", c.note) }))
            }
            val bal = d?.balance(name) ?: 0L
            val exists = d?.findDebtName(name) != null
            return if (c.full) {
                if (!exists) Reply(listOf("ما في حساب دين باسم «$name» اليوم — «كامل» ما إلها معنى بلا دين. إذا بدك تسجّل دفعة مقدّمة اكتب المبلغ: سدد $name 100 الف"))
                else if (bal <= 0) Reply(listOf("ما في دين على $name — ${Reports.balancePhrase(bal)}"))
                else doPay(name, bal, false, "سداد كامل", c.note)
            } else {
                val lira = amt!!.lira!!
                if (amt.needsConfirmation) ask("فهمت: سداد من $name بقيمة ${Money.both(lira)}\n${amt.warn()}", listOf(yes { doPay(name, lira, false, "", c.note) }))
                else doPay(name, lira, false, if (amt.detail.isNotEmpty()) Text.clean(c.amountText!!) else "", c.note)
            }
        }
        // v2.3: اسم جديد أو حساب رصيده صفر/دائن مقبول (دفعة مقدّمة = رصيد دائن)، بس دايماً بعد سؤال، وأسماء مشابهة بتنسأل أول
        return when (val res = resolveDebtName(c.name)) {
            is NameRes.Exact -> handle(res.name)
            is NameRes.Similar -> {
                val typed = Text.clean(c.name)
                ask("ما في حساب اسمه «$typed» اليوم${if (c.full) " — سداد كامل" else " — سداد ${Money.both(amt!!.lira!!)}"}. قصدك:", res.names.map { n -> Opt(n) { handle(n) } } + Opt("اسم جديد: $typed") { guardNew(typed) { handle(typed) } })
            }
            is NameRes.New ->
                if (res.warning == null) handle(res.name)
                else ask("فهمت: سداد من «${res.name}» (اسم جديد)\n⚠️ ${res.warning}", listOf(yes { handle(res.name) }))
        }
    }

    private fun doPay(name: String, lira: Long, confirmed: Boolean, note: String, userNote: String = ""): Reply {
        return when (val o = commit(Event(clock(), Event.PAY, listOf(name, lira.toString(), Event.b(confirmed), note, userNote, "C")))) {
            is Outcome.Ok -> {
                val d = day!!
                val bal = d.balance(name)
                val paid = -o.movement.amount
                remember(o.movement.name)
                val extra = if (o.movement.note.contains("الزائد") || o.movement.note.contains("دفعة مقدّمة")) "\n${o.movement.note}" else ""
                Reply(listOf("✅ سداد من $name: ${Money.both(paid)}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}$extra\n${Reports.balancePhrase(bal)}\n${stamp(o.movement)}"))
            }
            is Outcome.NeedsConfirm -> ask(o.message, listOf(yes("✅ نعم، أكّد السداد") { doPay(name, lira, true, note, userNote) }))
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
        }
    }

    // ─── الواصل ───
    private fun wasel(nameIn: String, amountText: String, userNote: String = ""): Reply {
        val (amt, err) = amountOrError(amountText)
        if (err != null) return err
        val lira = amt!!.lira!!
        val bigWarn = if (amt.needsConfirmation) "\n${amt.warn()}" else ""
        val doIt = { name: String -> recordWasel(name, lira, amountText, amt, userNote) }
        return when (val res = resolveWaselName(nameIn)) {
            is NameRes.Exact -> if (bigWarn.isEmpty()) doIt(res.name)
                else ask("فهمت: واصل من ${res.name} ${Money.both(lira)}${detailLine(amt)}$bigWarn", listOf(yes { doIt(res.name) }))
            is NameRes.Similar -> {
                val typed = Text.clean(nameIn)
                ask("فهمت: واصل ${Money.both(lira)}${detailLine(amt)}\nفي اسم قريب من «$typed» بالواصل اليوم — مين قصدك؟$bigWarn",
                    res.names.map { n -> Opt(n) { doIt(n) } } + Opt("اسم جديد: $typed") { guardNew(typed) { doIt(typed) } })
            }
            is NameRes.New -> if (res.warning == null && bigWarn.isEmpty()) doIt(res.name)
                else ask("فهمت: واصل من «${res.name}» ${Money.both(lira)}${detailLine(amt)}" + (res.warning?.let { "\n⚠️ $it" } ?: "") + bigWarn,
                    listOf(yes { doIt(res.name) }))
        }
    }

    private fun recordWasel(name: String, lira: Long, text: String, amt: NumberParser.Result, userNote: String = ""): Reply {
        val note = if (amt.detail.isNotEmpty()) Text.clean(text) else ""
        return when (val o = commit(Event(clock(), Event.WASEL, listOf(name, lira.toString(), note, userNote)))) {
            is Outcome.Ok -> {
                val d = day!!
                val n = o.movement.name
                val main = d.mainAccount(n)
                Reply(listOf(
                    "✅ واصل من $n: ${Money.both(lira)}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}${detailLine(amt)}\nمجموع واصل $n: ${Money.both(d.waselTotal(n))}" +
                        (if (main != null) "\nالحساب الرئيسي: ${Money.both(main.amount)} → ${Reports.waselResult(d, n)}" else "") +
                        "\n${stamp(o.movement)}"
                ))
            }
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
        }
    }

    private fun main(nameIn: String, amountText: String): Reply {
        val (amt, err) = amountOrError(amountText)
        if (err != null) return err
        val lira = amt!!.lira!!
        val doIt = { name: String -> recordMain(name, lira, amountText, amt) }
        fun confirmReplace(name: String): Reply {
            val old = day?.mainAccount(name)
            val warns = mutableListOf<String>()
            if (old != null) warns.add("الحساب الرئيسي لـ $name مسجّل ${Money.both(old.amount)} — بدّلو لـ ${Money.both(lira)}؟")
            if (amt.needsConfirmation) warns.add(amt.warn())
            return if (warns.isEmpty()) doIt(name) else ask(warns.joinToString("\n"), listOf(yes { doIt(name) }))
        }
        return when (val res = resolveWaselName(nameIn)) {
            is NameRes.Exact -> confirmReplace(res.name)
            is NameRes.Similar -> {
                val typed = Text.clean(nameIn)
                ask("فهمت: حساب رئيسي ${Money.both(lira)}\nفي اسم قريب من «$typed» بالواصل اليوم — مين قصدك؟",
                    res.names.map { n -> Opt(n) { confirmReplace(n) } } + Opt("اسم جديد: $typed") { guardNew(typed) { confirmReplace(typed) } })
            }
            is NameRes.New -> if (res.warning == null) confirmReplace(res.name)
                else ask("فهمت: حساب رئيسي لـ «${res.name}» ${Money.both(lira)}\n⚠️ ${res.warning}", listOf(yes { confirmReplace(res.name) }))
        }
    }

    private fun recordMain(name: String, lira: Long, text: String, amt: NumberParser.Result): Reply {
        val note = if (amt.detail.isNotEmpty()) Text.clean(text) else ""
        return when (val o = commit(Event(clock(), Event.MAIN, listOf(name, lira.toString(), note)))) {
            is Outcome.Ok -> {
                val d = day!!
                val n = o.movement.name
                Reply(listOf(
                    "✅ الحساب الرئيسي لـ $n: ${Money.both(lira)}${detailLine(amt)}\nمجموع الواصل: ${Money.both(d.waselTotal(n))}\nالنتيجة: ${Reports.waselResult(d, n)}\n${stamp(o.movement)}"
                ))
            }
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
        }
    }

    // ─── الزيت ───
    private fun oil(c: Cmd.Oil): Reply {
        c.error?.let { return Reply(listOf("❌ $it\nما سجّلت شي.")) }
        val m = ProductMatcher.match(c.item, oilItems)
        val item = m.matched
        if (item != null) return confirmQty(item, c.qty)
        // رقم بأول/آخر الاسم بدون كلمة «عدد»: نشيله ونسأل قبل ما نسجّل (ممكن يكون جزء من الاسم)
        if (!c.qtyGiven) {
            val ws = c.item.split(" ").filter { it.isNotEmpty() }
            for ((num, rest) in listOf(ws.lastOrNull() to ws.dropLast(1), ws.firstOrNull() to ws.drop(1))) {
                val n = num?.let { Text.latinDigits(Text.key(it)).toIntOrNull() }
                if (n != null && n in 1..Day.MAX_QTY && rest.isNotEmpty()) {
                    val mm = ProductMatcher.match(rest.joinToString(" "), oilItems).matched
                    if (mm != null) return ask(
                        "ما لقيت «${c.item}» كصنف. قصدك: ${mm.name} × $n (يعني ${Reports.pieces(n)})؟",
                        listOf(yes("✅ نعم، ${mm.name} × $n") { confirmQty(mm, n) })
                    )
                }
            }
        }
        if (m.candidates.isNotEmpty()) return ask(
            "${m.message} — أي صنف قصدك؟",
            m.candidates.map { cand -> Opt("${cand.name} — ${Money.lira(cand.priceLira)}") { confirmQty(cand, c.qty) } }
        )
        return Reply(listOf("❌ ${m.message}. ما سجّلت شي.\nاكتب «اصناف الزيت» لتشوف الأصناف والأسعار."))
    }

    private fun confirmQty(item: OilItem, qty: Int): Reply =
        if (qty > BIG_QTY) ask(
            "فهمت: مبيع زيت ${item.name} × $qty = ${Money.both(item.priceLira * qty)}\n⚠️ كمية كبيرة — متأكد؟",
            listOf(yes { recordOil(item, qty) })
        ) else recordOil(item, qty)

    private fun recordOil(item: OilItem, qty: Int = 1): Reply =
        when (val o = commit(Event(clock(), Event.OIL, listOf(item.name, item.priceLira.toString(), qty.toString())))) {
            is Outcome.Ok -> {
                val d = day!!
                val sales = d.oilSales()
                val label = if (d.sessions(Book.OIL).size > 1) "صندوق الزيت الحالي" else "صندوق الزيت اليوم"
                val what = if (qty > 1) "${item.name} × $qty — ${Money.both(o.movement.amount)}\n(${Money.lira(item.priceLira)} للقطعة)"
                else "${item.name} — ${Money.both(item.priceLira)}"
                Reply(listOf("✅ مبيع زيت: $what\n$label: ${Reports.pieces(d.oilPieces())} — ${Money.both(sales.sumOf { it.amount })}\n${stamp(o.movement)}"))
            }
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
        }

    // ─── إغلاق صندوق (الزيت / الواصل) خلال اليوم ───
    private fun closeBoxCmd(c: Cmd.CloseBox): Reply {
        c.message?.let { return Reply(listOf(it)) }
        val book = c.book ?: return Reply(listOf("أي صندوق؟"))
        if (book == Book.DEBT) return Reply(listOf(
            "صندوق الديون ما بينغلق خلال اليوم — دين الناس ما بيروح بالإغلاق والأرصدة بتضل لآخر اليوم.\n" +
                "الصناديق اللي بتنغلق: الزيت والواصل. ولتسكير كل شي اكتب «اغلق اليوم»."
        ))
        val d = day
        if (d == null || d.sessionMoves(book).none { it.type != MType.RENAME }) return Reply(listOf("صندوق ${book.label} فاضي — ما في شي يتسكّر."))
        val s = d.sessions(book).last()
        val warn = if (book == Book.WASEL) d.waselNames().filter { d.mainAccount(it) == null }
            .takeIf { it.isNotEmpty() }?.let { "\n⚠️ ما في حساب رئيسي لـ: ${it.joinToString("، ")}" } ?: "" else ""
        return ask(
            Reports.boxReport(d, book, s, clock()) + warn +
                "\nمتأكد بدك تغلق صندوق ${book.label}؟ بينحفظ تقريره وبيبدأ صندوق جديد من الصفر (اليوم بيضل مفتوح).",
            listOf(yes("✅ نعم، اغلق صندوق ${book.label}") { doCloseBox(book) })
        )
    }

    /** فتح صندوق جديد: إذا الحالي فاضي فهو أصلاً جديد؛ إذا فيه حركات، الفتح = إغلاق الحالي (بتأكيد) وبدء جديد. */
    private fun openBoxCmd(c: Cmd.OpenBox): Reply {
        c.message?.let { return Reply(listOf(it)) }
        val book = c.book ?: return Reply(listOf("أي صندوق؟"))
        if (builtinDeleted(book)) return carryGate { restoreBuiltin(book) } ?: restoreBuiltin(book)
        if (book == Book.DEBT) return Reply(listOf("صندوق الديون ما بيتفتح ولا بينغلق خلال اليوم — بيبدأ من الصفر مع يوم جديد (اغلق اليوم)."))
        val d = day
        if (d == null || d.sessionMoves(book).none { it.type != MType.RENAME }) {
            val n = d?.sessions(book)?.lastOrNull()?.number ?: 1
            return Reply(listOf("صندوق ${book.label} الحالي (رقم $n) جديد وفاضي — جاهز، سجّل أول حركة فيه."))
        }
        val r = closeBoxCmd(Cmd.CloseBox(book))
        return r.copy(texts = listOf("لفتح صندوق جديد لازم نسكّر الحالي أولاً:") + r.texts)
    }

    private fun doCloseBox(book: Book): Reply {
        val d = day ?: return Reply(listOf("ما في يوم مفتوح."))
        val now = clock()
        val s = d.sessions(book).last()
        val kind = if (book == Book.OIL) "oil" else "wasel"
        val base = "box-$kind-${Reports.date(d)}-${s.number}-${String.format("%02d%02d", now.hour, now.minute)}"
        val report = Reports.boxReport(d, book, s, now)
        val loc: String
        try {
            store.writeReport(month(d), base, report)
            loc = exporter.export(month(d), "$base.txt", report)
        } catch (e: Exception) {
            return Reply(listOf("❌ ما قدرت احفظ تقرير الصندوق: ${e.message}\nالصندوق بعده مفتوح — جرّب مرة تانية."))
        }
        return when (val o = commit(Event(now, Event.BOX, listOf(if (book == Book.OIL) "OIL" else "WASEL")))) {
            is Outcome.Ok -> Reply(listOf(
                "✅ انغلق صندوق ${book.label} رقم ${s.number}.\nالتقرير محفوظ:\n$loc\n\nبدأ صندوق ${book.label} جديد (رقم ${s.number + 1}) من الصفر — اليوم بعده مفتوح."
           ), exported = true)
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
        }
    }

    private fun oilList(): String {
        val archived = settings.archivedOil(config.items)
        return "🛢️ أصناف الزيت (${oilItems.size}):\n" + oilItems.joinToString("\n") { i ->
            val base = config.items.firstOrNull { it.name == i.name }?.priceLira
            "• ${i.name} — ${Money.both(i.priceLira)}" + (if (base != null && base != i.priceLira) " ✏️ معدّل (الأساسي ${Money.lira(base)})" else "")
        } + (if (archived.isEmpty()) "" else "\n🗄️ مؤرشفة (${archived.size}): ${archived.joinToString("، ")}") +
            "\nلتعديل سعر: سعر <الصنف> <المبلغ> — مثال: سعر RX 2T 400 الف" +
            "\nإضافة: صنف زيت <الاسم> <السعر> — حذف: احذف صنف <الاسم> — اسم: غير اسم صنف <القديم> الى <الجديد>" +
            "\nقائمة كاملة: «استيراد اصناف» وتحتها سطر لكل صنف — أو صوّر الجدول من زر 📷"
    }

    // ─── تعديل الاسم ───
    private fun rename(fromIn: String, toIn: String): Reply = findTodayDebt(fromIn, { from ->
        // v2.4: تغيير الاسم لاسم جديد بيبدأ/بيخلص بكلمة أمر (امسح زيد) بيسأل أول
        if (day?.findDebtName(toIn) == null) guardNew(Text.clean(toIn)) { doRename(from, toIn, false) } else doRename(from, toIn, false)
    }, "تعديل الاسم")

    private fun doRename(from: String, to: String, confirmed: Boolean): Reply =
        when (val o = commit(Event(clock(), Event.REN, listOf(from, Text.clean(to), Event.b(confirmed))))) {
            is Outcome.Ok -> {
                remember(o.movement.name)
                Reply(listOf("✅ صار اسم «$from» ← «${o.movement.name}»\n${Reports.balancePhrase(day!!.balance(o.movement.name))}\n${stamp(o.movement)}"))
            }
            is Outcome.NeedsConfirm -> ask(o.message, listOf(yes("✅ نعم، ادمجهم") { doRename(from, to, true) }))
            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
        }

    // ─── الإلغاء (حركة عكسية، بدون حذف) ───
    private fun reverse(id: Int): Reply {
        val d = day ?: return Reply(listOf("ما في حركات اليوم لسا."))
        val check = d.checkReverse(id)
        if (check is Outcome.Rejected) return Reply(listOf("❌ ${check.message}"))
        val m = d.find(id)!!
        val warn = if (check is Outcome.NeedsConfirm) "\n⚠️ ${check.message}" else ""
        val pair = d.xferPair(m)?.let { (o, i) -> "\n🔁 هاي جزء من تحويل: رح ينلغى القيدين سوا (#${o.id} عند ${o.name} و #${i.id} عند ${i.name}) ويرجع المبلغ لمحلّه." } ?: ""
        return ask(
            "رح ألغي هالحركة بحركة عكسية (ما في حذف):\n${Reports.moveLine(m, withBook = true)}$pair$warn\nمتأكد؟",
            listOf(yes("✅ نعم، الغيها") { doReverse(id) })
        )
    }

    private fun doReverse(id: Int): Reply = when (val o = commit(Event(clock(), Event.REV, day?.find(id)?.let { m -> listOf(id.toString(), Event.b(true), m.name, m.amount.toString()) } ?: listOf(id.toString(), Event.b(true))))) {
        is Outcome.Ok -> {
            val d = day!!
            val m = o.movement
            val after = when (m.book) {
                Book.DEBT -> Reports.balancePhrase(d.balance(m.name))
                Book.WASEL -> "مجموع واصل ${m.name}: ${Money.both(d.waselTotal(m.name))} — ${Reports.waselResult(d, m.name)}"
                Book.OIL -> "صندوق الزيت: ${Reports.pieces(d.oilPieces())} — ${Money.both(d.oilSales().sumOf { s -> s.amount })}"
                Book.CUSTOM -> when (d.find(m.reverses ?: 0)?.type) {
                    MType.CASH_IN, MType.CASH_OUT -> "رصيد صندوق «${m.box}»: ${Money.both(d.cashBalance(m.box))}"
                    MType.LEDGER_UP, MType.LEDGER_DOWN -> "صندوق «${m.box}» · ${m.name}: ${Reports.balancePhrase(d.ledgerBalance(m.box, m.name))}"
                    else -> "صندوق «${m.box}»: راجع الكشف (كشف ${m.box})"
                }
            }
            Reply(listOf("✅ انلغت الحركة #$id (${m.name})\n$after\n${stamp(m)}"))
        }
        is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
        is Outcome.NeedsConfirm -> Reply(listOf(o.message))
    }

    private fun undo(): Reply {
        val d = day ?: return Reply(listOf("ما في حركات اليوم لسا."))
        val last = d.movements.lastOrNull { it.type != MType.REVERSAL && it.type != MType.RENAME && !it.isMarker && it.type != MType.CARRY && it.reversedBy == null }
            ?: return Reply(listOf("ما في حركة بتنلغى."))
        return reverse(last.id)
    }

    // ─── الكشوفات ───
    private fun statement(c: Cmd.Statement): Reply = withDay { d ->
        if (c.name == null) {
            val t = if (c.short) Reports.shortAll(d) else Reports.detailedAll(d)
            Reply(listOf(t), formal = Reports.formalWrap(if (c.short) "كشف الديون (مختصر)" else "كشف الديون (مفصّل)", t.substringAfter("\n").substringAfter("\n"), clock()))
        } else findTodayDebt(c.name, { n ->
            Reply(listOf(if (c.short) Reports.personShort(d, n) else Reports.personDetailed(d, n)), formal = Reports.formalPerson(d, n, c.short, clock()))
        }, "الكشف")
    }

    // ─── التصدير والإغلاق ───
    private fun month(d: Day) = Reports.date(d).substring(0, 7)
    private fun baseName(d: Day): String {
        val base = "daily-closing-report-${Reports.date(d)}"
        if (!store.closedDayExists(base)) return base
        var i = 2
        while (store.closedDayExists("$base-$i")) i++
        return "$base-$i"
    }

    private fun export(): Reply = withDay { d ->
        val now = clock()
        try {
            val loc = exporter.export(month(d), "${baseName(d)}-draft.txt", Reports.closingReport(d, now, draft = true, changes = settings.changeLines(d.openedAt), boxLog = boxLog(d)))
            Reply(listOf("✅ صدّرت تقرير اليوم (اليوم بعده مفتوح):\n$loc"), exported = true)
        } catch (e: Exception) {
            Reply(listOf("❌ ما قدرت صدّر الملف: ${e.message}"))
        }
    }

    private fun close(): Reply = withDay { d ->
        val warns = d.waselNames().filter { d.mainAccount(it) == null }
        val w = if (warns.isNotEmpty()) "\n⚠️ ما في حساب رئيسي لـ: ${warns.joinToString("، ")}" else ""
        ask(
            Reports.summary(d) + (Reports.customSection(d, detailed = false)?.let { "\n\n$it" } ?: "") + w +
                "\n\nمتأكد بدك تغلق اليوم؟ بينحفظ التقرير، وبعدها بيبدأ يوم جديد من الصفر (بيسألك أول حركة إذا بدك ترحّل الأرصدة).",
            listOf(yes("✅ نعم، اغلق اليوم") { doClose() })
        )
    }

    private fun doClose(): Reply {
        val d = day ?: return Reply(listOf("ما في يوم مفتوح."))
        val now = clock()
        val base = baseName(d)
        val chg = settings.changeLines(d.openedAt)
        val bl = boxLog(d)
        val report = Reports.closingReport(d, now, changes = chg, boxLog = bl)
        val auditCopy = Reports.closingReport(d, now, audit = true, changes = chg, boxLog = bl)
        val loc: String
        try {
            store.writeReport(month(d), base, auditCopy)
            loc = exporter.export(month(d), "$base.txt", report)
        } catch (e: Exception) {
            return Reply(listOf("❌ ما قدرت احفظ تقرير الإغلاق: ${e.message}\nاليوم بعده مفتوح — جرّب مرة تانية."))
        }
        // لقطة الأرصدة للترحيل الاختياري (ما بتأثر على الإغلاق إذا فشلت)
        var carryWarn = ""
        try { store.writeCarry(carryLines(d, now, base)) } catch (x: Exception) { carryWarn = "\n⚠️ ما قدرت احفظ لقطة الأرصدة للترحيل: ${x.message}" }
        try {
            jappend(Event(now, Event.CLOSE, listOf(base)))
            store.rotate(base)
            jSeq = 0; seqBias = 0
        } catch (e: Exception) {
            closeFailed = true
            return Reply(listOf("⚠️ التقرير انحفظ ($loc) بس صار خطأ بإغلاق السجل: ${e.message}\nسكّر التطبيق وافتحه من جديد."))
        }
        val date = Reports.date(d)
        day = null
        carryDecided = false
        closeFailed = false
        applySelectedProfile()
        val credits = d.carryItems(now.toLocalDate()).filter { it[0] == "CREDIT" }
        val creditNote = if (credits.isEmpty()) "" else "\nℹ️ في رصيد دائن (إلو مصاري عندك): " + credits.joinToString("، ") { "${it[2]}${if (it[1].isNotEmpty()) " (${it[1]})" else ""} ${Money.both(it[3].toLong())}" } + " — ما بينرحّل، دوّنه."
        return Reply(listOf("✅ تم إغلاق يوم $date.\nالتقرير محفوظ:\n$loc\n\nبدأ يوم جديد من الصفر — أول حركة بتفتحه.$carryWarn$creditNote"), exported = true)
    }


    // ════════════════ حذف الصناديق (أرشفة) وإعادة إنشائها ════════════════

    private sealed class DelTarget {
        class Built(val book: Book) : DelTarget()
        class Custom(val def: Settings.BoxDef) : DelTarget()
    }

    private val delVerbs = setOf("احذف", "حذف", "امسح", "شيل", "ازل", "الغي", "الغاء")

    /** «احذف/حذف/امسح/الغي صندوق <اسم>»: بدون كلمة «صندوق» بس لأسماء الصناديق المعروفة بالضبط. */
    private fun deleteRoute(raw: String): Reply? {
        val keys = raw.split(" ").filter { it.isNotEmpty() }.map { Text.key(it) }
        if (keys.size < 2 || keys[0] !in delVerbs) return null
        val hasWord = keys[1] == "صندوق"
        val start = if (hasWord) 2 else 1
        if (start >= keys.size) return Reply(listOf("أي صندوق بدك تحذف؟ مثال: احذف صندوق مصاريف — احذف صندوق الزيت"))
        val tk = keys.drop(start)
        val t = tk.joinToString(" ")
        if (Regex("^#?\\d+$").matches(Text.latinDigits(t)) || tk[0] == "اخر" || tk[0] == "الاخر") return null
        val strict = setOf("الزيت", "الواصل", "الديون")
        val loose = mapOf("الزيت" to Book.OIL, "زيت" to Book.OIL, "الزيوت" to Book.OIL, "الواصل" to Book.WASEL, "واصل" to Book.WASEL,
            "الديون" to Book.DEBT, "ديون" to Book.DEBT, "الدين" to Book.DEBT, "دين" to Book.DEBT)
        val built = if (hasWord || t in strict) loose[t] else null
        val custom = settings.findBox(t)
        return when {
            built != null -> if (builtinDeleted(built)) Reply(listOf("🚫 صندوق ${built.label} محذوف أصلاً. لإعادته: انشاء صندوق ${built.label}"))
                else carryGate { deleteConfirm(DelTarget.Built(built)) } ?: deleteConfirm(DelTarget.Built(built))
            custom != null -> carryGate { deleteConfirm(DelTarget.Custom(custom)) } ?: deleteConfirm(DelTarget.Custom(custom))
            !hasWord -> null
            settings.deletedBoxes[t] != null -> Reply(listOf("🚫 صندوق «${settings.deletedBoxes[t]!!.name}» محذوف أصلاً. لإعادته: انشاء صندوق ${settings.deletedBoxes[t]!!.name}"))
            else -> {
                val names = settings.boxes.values.map { "«${it.name}»" } + listOf("«الزيت»", "«الواصل»", "«الديون»").filter { n -> !builtinDeleted(loose[n.trim('«', '»')]!!) }
                Reply(listOf("ما لقيت صندوق باسم «${words(raw).drop(start).joinToString(" ")}».\nالصناديق الموجودة: ${names.joinToString("، ")}"))
            }
        }
    }

    private fun words(raw: String) = raw.split(" ").filter { it.isNotEmpty() }

    // ════════════════ اغلاق حساب (تسوية) بصندوق الواصل ════════════════
    private val settleVerbs = setOf("اغلاق", "اغلق", "سكر", "تسكير", "تسوية", "سوي", "صفر", "تصفير").map { Text.key(it) }.toSet()

    private sealed class SettleTarget(val name: String, val cut: Int) {
        class Wasel(name: String, cut: Int) : SettleTarget(name, cut)
        class Debt(name: String, cut: Int) : SettleTarget(name, cut)
        class Ledger(val box: String, name: String, cut: Int, val qualified: Boolean) : SettleTarget(name, cut)
        fun where(): String = when (this) { is Wasel -> "صندوق الواصل"; is Debt -> "الديون"; is Ledger -> "صندوق «$box»" }
    }

    /** أطول اسم من القائمة بيطابق بداية الكلمات (عدد الكلمات المطابقة، الاسم) أو null. */
    private fun longestPrefix(names: List<String>, rw: List<String>): Pair<String, Int>? {
        for (n in names.sortedByDescending { words(it).size }) {
            val nw = words(n)
            if (nw.isNotEmpty() && rw.size >= nw.size && nw.indices.all { Text.key(rw[it]) == Text.key(nw[it]) }) return n to nw.size
        }
        return null
    }

    /** «اغلاق حساب يحيى (اخذ الباقي)» — «اغلاق حساب رئيسي يحيى» — «سكّر حساب يحيى»: حركة تسوية ظاهرة بتصفّر الفرق/الرصيد. بتشتغل بالواصل والديون وصناديق الأسماء الخاصة. */
    private fun settleRoute(raw: String): Reply? {
        val ws = words(raw)
        if (ws.size < 2 || Text.key(ws[0]) !in settleVerbs || Text.key(ws[1]) != Text.key("حساب")) return null
        var i = 2
        var sawMain = false
        if (ws.size > i && Text.key(ws[i]) == Text.key("رئيسي")) { i++; sawMain = true }
        val (noParen, paren) = CommandParser.extractParen(ws.drop(i).joinToString(" "))
        val rw = words(noParen)
        if (rw.isEmpty()) return Reply(listOf("أي حساب بدك تسكّر؟ مثال: اغلاق حساب يحيى (اخذ الباقي)"))
        val d = day ?: return Reply(listOf("ما في يوم مفتوح — ما في حسابات لتسكيرها."))
        // كل الأهداف الممكنة
        val cands = mutableListOf<SettleTarget>()
        if (!d.isDeleted(Book.WASEL)) longestPrefix(d.waselNames(), rw)?.let { cands.add(SettleTarget.Wasel(it.first, it.second)) }
        if (!sawMain && !d.isDeleted(Book.DEBT)) longestPrefix(d.debtNames(), rw)?.let { cands.add(SettleTarget.Debt(it.first, it.second)) }
        if (!sawMain) for (def in settings.boxes.values) {
            if (def.type != "NAMES" || d.customDeleted(def.name)) continue
            val bw = words(def.name)
            val names = d.ledgerNames(def.name)
            if (bw.isNotEmpty() && rw.size > bw.size && bw.indices.all { Text.key(rw[it]) == Text.key(bw[it]) }) {
                longestPrefix(names, rw.drop(bw.size))?.let { cands.add(SettleTarget.Ledger(def.name, it.first, bw.size + it.second, true)) }
            }
            longestPrefix(names, rw)?.let { cands.add(SettleTarget.Ledger(def.name, it.first, it.second, false)) }
        }
        if (cands.isEmpty()) {
            if (d.isDeleted(Book.WASEL) && d.isDeleted(Book.DEBT)) return deletedMsg(Book.WASEL)
            val known = d.waselNames() + (if (sawMain) emptyList() else d.debtNames())
            return Reply(listOf("ما لقيت حساب «${rw.joinToString(" ")}» بالواصل ولا بالديون ولا بصناديق الأسماء اليوم." +
                if (known.isEmpty()) "" else "\nالحسابات الموجودة: ${known.distinct().take(15).joinToString("، ")}"))
        }
        // أطول تطابق بيفوز؛ الصندوق المذكور بالاسم صراحة بيفوز؛ بعدها اللي عليه شي يتسكّر
        val maxCut = cands.maxOf { it.cut }
        var chosen = cands.filter { it.cut == maxCut }
        if (chosen.any { it is SettleTarget.Ledger && it.qualified }) chosen = chosen.filter { it is SettleTarget.Ledger && it.qualified }
        fun hasWork(t: SettleTarget): Boolean = when (t) {
            is SettleTarget.Wasel -> (d.waselDiff(t.name) ?: 0L) != 0L
            is SettleTarget.Debt -> d.balance(t.name) != 0L
            is SettleTarget.Ledger -> d.ledgerBalance(t.box, t.name) != 0L
        }
        if (chosen.size > 1 && chosen.any { hasWork(it) }) chosen = chosen.filter { hasWork(it) }
        fun noteOf(t: SettleTarget) = (rw.drop(t.cut).joinToString(" ") + " " + paren).trim()
        if (chosen.size > 1) {
            return ask("«${chosen[0].name}» موجود بأكتر من مكان: ${chosen.joinToString("، ") { it.where() }}. أي حساب بدك تسكّر؟",
                chosen.map { t -> Opt("🔤 ${t.where()}") { settleConfirm(d, t, noteOf(t)) } })
        }
        val t = chosen[0]
        return settleConfirm(d, t, noteOf(t))
    }

    private fun settleConfirm(d: Day, t: SettleTarget, note: String): Reply {
        val name = t.name
        val noteLine = if (note.isEmpty()) "" else "\nالملاحظة: $note"
        val footer = "بتنكتب حركة «تسوية» ظاهرة بالكشف وبالتقرير (مو سداد — ما بتنحسب مقبوضات)، والحركات الأصلية بتضل. وبتقدر تلغيها بـ«الغي <رقم>». متأكد؟"
        when (t) {
            is SettleTarget.Wasel -> {
                val diff = d.waselDiff(name) ?: return Reply(listOf("❌ ما في حساب رئيسي لـ $name — ما في شي يتسكّر."))
                if (diff == 0L) return Reply(listOf("حساب $name مطابق أصلاً ✅ — ما في فرق يتسكّر."))
                val main = d.mainAccount(name)!!
                val kind = if (diff > 0) "زايد" else "ناقص"
                val prev = d.waselSettle(name).let { if (it == 0L) "" else "\nفي تسوية سابقة مجموعها ${if (it < 0) "زايد " else "ناقص "}${Money.both(Math.abs(it))} (محسوبة بالفرق)." }
                return ask(
                    "رح أسكّر حساب $name بتسوية: $kind ${Money.both(Math.abs(diff))}\n" +
                        "(الحساب الرئيسي ${Money.both(main.amount)} — الواصل ${Money.both(d.waselTotal(name))})$noteLine$prev\n" +
                        "بتنكتب حركة «تسوية» ظاهرة بالكشف وبالتقرير، والحركات الأصلية بتضل. وبتقدر تلغيها بـ«الغي <رقم>». متأكد؟",
                    listOf(yes("✅ نعم، سكّر الحساب") {
                        when (val o = commit(Event(clock(), Event.SETTLE, listOf(name, note)))) {
                            is Outcome.Ok -> Reply(listOf("✅ انسكّر حساب $name بتسوية $kind ${Money.both(Math.abs(o.movement.amount))}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}\nالنتيجة: ${Reports.waselResult(day!!, name)}\n${stamp(o.movement)}"))
                            is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
                            is Outcome.NeedsConfirm -> Reply(listOf(o.message))
                        }
                    })
                )
            }
            is SettleTarget.Debt -> {
                val bal = d.balance(name)
                if (bal == 0L) return Reply(listOf("حساب $name خالص أصلاً ✅ — ما في شي يتسكّر."))
                val what = if (bal > 0) "المتبقي عليه ${Money.both(bal)}" else "رصيد دائن (إلو عندنا) ${Money.both(-bal)}"
                return ask("رح أسكّر حساب دين $name بتسوية: $what$noteLine\n$footer", listOf(yes("✅ نعم، سكّر الحساب") {
                    when (val o = commit(Event(clock(), Event.SETTLE, listOf(name, note, "D")))) {
                        is Outcome.Ok -> Reply(listOf("✅ انسكّر حساب $name بتسوية ${Money.both(Math.abs(o.movement.amount))}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}\n${Reports.balancePhrase(day!!.balance(name))}\n${stamp(o.movement)}"))
                        is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
                        is Outcome.NeedsConfirm -> Reply(listOf(o.message))
                    }
                }))
            }
            is SettleTarget.Ledger -> {
                val bal = d.ledgerBalance(t.box, name)
                if (bal == 0L) return Reply(listOf("حساب $name بصندوق «${t.box}» خالص أصلاً ✅ — ما في شي يتسكّر."))
                val what = if (bal > 0) "المتبقي عليه ${Money.both(bal)}" else "رصيد دائن ${Money.both(-bal)}"
                return ask("رح أسكّر حساب $name بصندوق «${t.box}» بتسوية: $what$noteLine\n$footer", listOf(yes("✅ نعم، سكّر الحساب") {
                    when (val o = commit(Event(clock(), Event.SETTLE, listOf(name, note, "L", t.box)))) {
                        is Outcome.Ok -> Reply(listOf("✅ انسكّر حساب $name بصندوق «${t.box}» بتسوية ${Money.both(Math.abs(o.movement.amount))}${if (o.movement.userNote.isEmpty()) "" else " (${o.movement.userNote})"}\n${Reports.balancePhrase(day!!.ledgerBalance(t.box, name))}\n${stamp(o.movement)}"))
                        is Outcome.Rejected -> Reply(listOf("❌ ${o.message}"))
                        is Outcome.NeedsConfirm -> Reply(listOf(o.message))
                    }
                }))
            }
        }
    }

    /** وصف الصندوق قبل الحذف: (اسم معروض، عدد الحركات الفعّالة، سطر ملخص، المتبقي على الناس). */
    private fun describe(t: DelTarget): Triple<String, String, Long> {
        val d = day
        return when (t) {
            is DelTarget.Built -> when (t.book) {
                Book.DEBT -> {
                    val names = d?.debtNames() ?: emptyList()
                    val open = names.sumOf { (d?.balance(it) ?: 0L).coerceAtLeast(0) }
                    val n = d?.debtMoves()?.count { it.active } ?: 0
                    Triple("الديون", "فيه ${names.size} حساب و$n حركة، والمتبقي على الزباين ${Money.both(open)}", open)
                }
                Book.WASEL -> {
                    val names = d?.waselNames() ?: emptyList()
                    Triple("الواصل", "فيه ${names.size} اسم و${d?.sessionMoves(Book.WASEL)?.count { it.active } ?: 0} حركة بالصندوق الحالي", 0L)
                }
                else -> Triple("الزيت", "فيه ${Reports.pieces(d?.oilPieces() ?: 0)} بقيمة ${Money.both(d?.oilSales()?.sumOf { it.amount } ?: 0)}", 0L)
            }
            is DelTarget.Custom -> {
                val box = t.def.name
                val ms = d?.customMoves(box)?.filter { it.active } ?: emptyList()
                when (t.def.type) {
                    "CASH" -> Triple(box, "فيه ${ms.size} حركة والرصيد ${Money.both(d?.cashBalance(box) ?: 0)}", 0L)
                    "NAMES" -> {
                        val open = (d?.ledgerNames(box) ?: emptyList()).sumOf { (d?.ledgerBalance(box, it) ?: 0L).coerceAtLeast(0) }
                        Triple(box, "فيه ${ms.size} حركة والمتبقي على الأسماء ${Money.both(open)}", open)
                    }
                    else -> Triple(box, "فيه ${ms.size} حركة بيع بقيمة ${Money.both(ms.filter { it.type == MType.ITEM_SALE }.sumOf { it.amount })}", 0L)
                }
            }
        }
    }

    /** v2.4: كل رصيد أو فرق على الصندوق قبل الحذف (مفتوح، دائن، فرق واصل غير مسوّى، رصيد نقد): ما بيتحذف بكبسة «نعم» عادية. */
    private fun riskLines(t: DelTarget): List<String> {
        val d = day ?: return emptyList()
        val out = mutableListOf<String>()
        fun balances(names: List<String>, bal: (String) -> Long) {
            val open = names.map { bal(it) }.filter { it > 0 }
            val credit = names.map { bal(it) }.filter { it < 0 }
            if (open.isNotEmpty()) out.add("متبقي على ${open.size} حساب: ${Money.both(open.sum())}")
            if (credit.isNotEmpty()) out.add("رصيد دائن (إلهم) لـ ${credit.size} حساب: ${Money.both(-credit.sum())}")
        }
        when (t) {
            is DelTarget.Built -> when (t.book) {
                Book.DEBT -> balances(d.debtNames()) { d.balance(it) }
                Book.WASEL -> {
                    for (n in d.waselNames()) {
                        val res = Reports.waselResult(d, n)
                        if (res.startsWith("ما في") && d.waselTotal(n) == 0L) continue
                        if (!res.startsWith("مطابق") && !res.startsWith("مسكّر")) out.add("$n: ${if (res.startsWith("ما في")) "واصل ${Money.both(d.waselTotal(n))} بدون حساب رئيسي" else res}")
                    }
                }
                else -> {}
            }
            is DelTarget.Custom -> {
                val box = t.def.name
                when (t.def.type) {
                    "CASH" -> { val b = d.cashBalance(box); if (b != 0L) out.add("رصيد الصندوق ${Money.both(b)}") }
                    "NAMES" -> balances(d.ledgerNames(box)) { d.ledgerBalance(box, it) }
                    else -> {}
                }
            }
        }
        return out
    }

    private fun deleteConfirm(t: DelTarget): Reply {
        val (name, summary, _) = describe(t)
        val risks = riskLines(t)
        val head = "🗑️ حذف صندوق «$name» (أرشفة):\n" +
            "• بيختفي من القائمة وبينحرر اسمه.\n" +
            "• ما بتنمسح أي حركة: بتضل محفوظة بتقرير آخر اليوم مع توقيت الإنشاء والحذف وتواقيت الحركات.\n" +
            "• $summary."
        if (risks.isNotEmpty()) {
            val strong = Opt("🗑️ احذف «$name» رغم الرصيد المتبقي") { doDelete(t) }
            return ask(
                "$head\n⚠️ على الصندوق رصيد أو فروقات غير مسوّاة:\n" + risks.joinToString("\n") { "   • $it" } + "\nبيختفي من الشاشة (بيضل بالتقرير بس).\n" +
                    "لتأكيد الحذف اكتب اسم الصندوق: «$name» — أو اضغط الزر.",
                listOf(strong, Opt("↩️ لا، خليه") { Reply(listOf("تمام، ما حذفت شي.")) }),
                mapOf(Text.key(name) to strong)
            )
        }
        return ask("$head\nمتأكد؟", listOf(yes("✅ نعم، احذف الصندوق") { doDelete(t) }))
    }

    private fun doDelete(t: DelTarget): Reply {
        val now = clock()
        val (ev, line, name) = when (t) {
            is DelTarget.Built -> Triple(Event(now, Event.BDEL, listOf(t.book.name, "", Event.b(false))), settings.encodeDelete(now, "@${t.book.name}"), "صندوق ${t.book.label}")
            is DelTarget.Custom -> Triple(Event(now, Event.BDEL, listOf("CUSTOM", t.def.name, Event.b(false))), settings.encodeDelete(now, t.def.name), "صندوق «${t.def.name}»")
        }
        when (val o = commit(ev)) {
            is Outcome.Rejected -> return Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> return Reply(listOf(o.message))
            is Outcome.Ok -> {}
        }
        saveSetting(line)?.let { err ->
            // ما انكتب الحذف بالإعدادات: منرجّع سجل اليوم ليطابق (مستحيل نترك حالتين مختلفتين)
            val back = commit(Event(clock(), Event.BNEW, if (t is DelTarget.Built) listOf(t.book.name, "") else listOf("CUSTOM", (t as DelTarget.Custom).def.name)))
            return Reply(listOf("❌ $err — ما انحذف $name" + if (back is Outcome.Ok) " (رجّعته متل ما كان)." else ". ⚠️ حالته مضطربة — اعمل «فحص الحسابات»."))
        }
        return Reply(listOf("✅ انحذف $name (أرشفة) الساعة ${Reports.hm(now)}. حركاته محفوظة بتقرير آخر اليوم.\nلإعادته فاضي: انشاء ${if (t is DelTarget.Built) "صندوق ${t.book.label}" else "صندوق ${(t as DelTarget.Custom).def.name}"}"))
    }

    private fun restoreBuiltin(book: Book): Reply = ask(
        "رح أنشئ صندوق ${book.label} من جديد فاضي من الصفر. حركاته القديمة بتضل محفوظة بتقرير آخر اليوم" +
            (if (book == Book.OIL) "، وقائمة أسعار الزيت وسعر الصرف بيضلوا متل ما هم" else "") + ".\nمتأكد؟",
        listOf(yes("✅ نعم، انشئه") { doRestoreBuiltin(book) })
    )

    private fun doRestoreBuiltin(book: Book): Reply {
        val now = clock()
        when (val o = commit(Event(now, Event.BNEW, listOf(book.name, "")))) {
            is Outcome.Rejected -> return Reply(listOf("❌ ${o.message}"))
            is Outcome.NeedsConfirm -> return Reply(listOf(o.message))
            is Outcome.Ok -> {}
        }
        saveSetting(settings.encodeRestore(now, "@${book.name}"))?.let { err ->
            val back = commit(Event(clock(), Event.BDEL, listOf(book.name, "", Event.b(false))))
            return Reply(listOf("❌ $err — ما أنشأت الصندوق" + if (back is Outcome.Ok) " (رجّعته محذوف متل ما كان)." else ". ⚠️ حالته مضطربة — اعمل «فحص الحسابات»."))
        }
        return Reply(listOf("✅ أنشأت صندوق ${book.label} من جديد (فاضي) الساعة ${Reports.hm(now)}."))
    }

    /** سجل الصناديق للتقرير: إنشاء/حذف بالتواقيت. */
    private fun boxLog(d: Day): List<String> {
        val out = mutableListOf<Pair<LocalDateTime, String>>()
        for (m in d.movements) {
            if (m.book == Book.CUSTOM) continue
            when (m.type) {
                MType.BOXDEL -> out.add(m.time to if (m.note == Day.CARRIED_DEL) "ℹ️ صندوق ${m.book.label} محذوف من يوم سابق (وضل محذوف)" else "🕒 ${Reports.hm(m.time)} — 🗑️ حُذف (أرشفة) صندوق ${m.book.label}")
                MType.BOXNEW -> out.add(m.time to "🕒 ${Reports.hm(m.time)} — 🆕 أُعيد إنشاء صندوق ${m.book.label}")
                else -> {}
            }
        }
        for (e in settings.life) if (!e.time.isBefore(d.openedAt)) out.add(e.time to "🕒 ${Reports.hm(e.time)} — 🗃️ صندوق «${e.name}» ${if (e.kind == 'C') "أُنشئ" else "حُذف (أرشفة)"}")
        for (b in d.customBoxes()) {
            val def = settings.findBox(b) ?: continue
            val created = settings.createdAt(def.name) ?: def.time
            if (created.isBefore(d.openedAt) && d.customAll(b).any { !it.isMarker }) out.add(created to "🗃️ صندوق «${def.name}» (${Settings.typeLabel(def.type)}) أُنشئ ${Reports.dhm(created)}")
        }
        return out.sortedBy { it.first }.map { it.second }
    }

    // ════════════════ إعدادات التطبيق (أيام تذكير الديون) ════════════════

    private val lateWords = setOf("التذكير", "التاخير", "المتاخر", "المتاخره", "المتاخرة", "الدين", "الديون", "الدين_المتاخر")

    /** أيام الدين المتأخر الحالية (للإعدادات بالواجهة). */
    val lateDays: Int get() = settings.lateDays

    private fun settingsRoute(raw: String): Reply? {
        val keys = words(raw).map { Text.key(it) }
        if (keys.isEmpty()) return null
        if (keys.size == 1 && keys[0] in setOf("اعدادات", "الاعدادات", "اعدادات التطبيق")) return Reply(listOf(
            "⚙️ الإعدادات:\n• الدين المتأخر: بعد ${settings.lateDays} يوم بدون حركة — أنت بتختار الرقم (1 لـ 365) من زر ⚙️ أو بالأمر: ايام التذكير 10.\n" +
                "• ترحيل الأرصدة: بيسألك أول حركة بكل يوم جديد (ترحّل أو تبدأ بصفر) — الافتراضي دايماً صفر.\n" +
                "• الرقم السري: من زر ⚙️ فوق بالشاشة (مطفّى افتراضياً)."
        ))
        // أيام الدين المتأخر: الشخص بيختار الرقم بنفسه (1..365). عدة صيغ: «ايام التذكير 10» · «ايام الدين المتاخر 10» · «تذكير 10»
        val lateHead = keys.size >= 2 && ((keys[0] == "ايام" && keys[1] in lateWords) || (keys[0] == "تذكير" && keys.size <= 3))
        if (lateHead) {
            val n = keys.drop(1).firstNotNullOfOrNull { Text.latinDigits(it).toIntOrNull() }
                ?: return Reply(listOf("اكتب الرقم: ايام التذكير 7 (الحالي ${settings.lateDays} يوم). بتختار أي رقم من 1 لـ 365."))
            if (n !in 1..365) return Reply(listOf("الرقم لازم يكون من 1 لـ 365 يوم. (الحالي ${settings.lateDays})"))
            if (n == settings.lateDays) return Reply(listOf("أيام التذكير هيك أصلاً: $n."))
            return ask("رح أغيّر تذكير الديون المتأخرة من ${settings.lateDays} لـ $n يوم بدون حركة. متأكد؟", listOf(yes("✅ نعم، غيّر") {
                saveSetting(settings.encodeSetting(clock(), "lateDays", n.toString()))?.let { Reply(listOf("❌ $it")) }
                    ?: Reply(listOf("✅ صار التذكير بعد $n يوم."))
            }))
        }
        return null
    }

    // ════════════════ ترحيل الأرصدة (اختياري) وتذكير الديون ════════════════

    private fun escC(s: String) = s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A").replace("\r", "%0D")
    private fun unescC(s: String) = s.replace("%0D", "\r").replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")

    /** أسطر لقطة الأرصدة: ترويسة (تاريخ اليوم المغلق|اسم ملف إغلاقه) ثم نوع|دفتر|اسم|رصيد|آخر نشاط. */
    private fun carryLines(d: Day, now: LocalDateTime, base: String): List<String> =
        listOf("# ${Reports.date(d)}|${escC(base)}|${Money.main.code}") + d.carryItems(now.toLocalDate()).map { it.joinToString("|") { f -> escC(f) } }

    private fun readCarry(): List<List<String>> = try {
        store.readCarry().filter { !it.startsWith("#") }.map { l -> l.split("|").map { unescC(it) } }
            .filter { it.size == 5 && it[3].toLongOrNull() != null && it[3].toLong() > 0 }
    } catch (_: Exception) { emptyList() }

    /** عملة لقطة الأرصدة (الأسطر القديمة بدون عملة = ليرة لبنانية). */
    private fun carryCurrency(): Cur = try {
        val head = store.readCarry().firstOrNull { it.startsWith("#") }
        Cur.byCode(head?.removePrefix("#")?.trim()?.split("|")?.getOrNull(2)) ?: Cur.LBP
    } catch (_: Exception) { Cur.LBP }

    /** اللقطة قديمة؟ (مو من آخر يوم مغلق، مثلاً فشلت كتابتها عند آخر إغلاق). يرجع وصف أو null. */
    private fun staleCarry(): String? = try {
        val head = store.readCarry().firstOrNull { it.startsWith("#") }
        val parts = head?.removePrefix("#")?.trim()?.split("|")
        val snapBase = parts?.getOrNull(1)?.let { unescC(it) }
        val last = store.lastClosedBase()
        if (head != null && last != null && snapBase != null && snapBase != last) "لقطة الأرصدة من يوم ${parts[0]} بس آخر يوم مغلق غير ($last) — يمكن أرصدة اليوم الأخير ناقصة" else null
    } catch (_: Exception) { null }

    /** أول حركة بيوم جديد وفي أرصدة من آخر يوم مغلق: نسأل (الأول «ابدأ بصفر» لأنو الافتراضي). */
    private fun carryGate(cont: () -> Reply): Reply? {
        if (day != null || carryDecided) return null
        val all = readCarry()
        val items = all.filter { it[0] != "CREDIT" }
        val credits = all.filter { it[0] == "CREDIT" }
        if (items.isEmpty()) { carryDecided = true; return null }
        val total = items.sumOf { it[3].toLong() }
        val staleMsg = staleCarry()
        if (staleMsg != null) {
            // اللقطة قديمة = أرصدتها غلط (يمكن انسدّت/اتغيّرت بعدها): ما منعرض الترحيل أبداً، بس الصفر
            return ask(
                "📅 يوم جديد. ⚠️ $staleMsg.\nما بقدر أرحّل أرصدة غير موثوقة — ممكن تكون انسدّت أو اتغيّرت بعد اللقطة. التقرير الأخير المحفوظ فيه الأرصدة الصحيحة، دوّنها منو.\nبتبدأ اليوم بصفر؟",
                listOf(Opt("0️⃣ ابدأ بصفر") { carryDecided = true; cont() })
            )
        }
        val cc = carryCurrency()
        if (cc != Money.main) {
            // أرصدة بعملة غير عملة اليوم: ما منرحّلها (500 يورو غير 500 كرونة)، بس الصفر
            val listing = "👁️ الأرصدة من آخر يوم مغلق (بعملة ${cc.nameAr} — للعرض بس):\n" + items.joinToString("\n") { "• ${it[2]}: ${cc.fmt(it[3].toLong())}" }
            return ask(
                "📅 يوم جديد. آخر يوم مغلق كان بعملة ${cc.nameAr} واليوم بعملة ${Money.main.nameAr} — ما بقدر أرحّل أرصدة بعملتين مختلفتين. الأرصدة محفوظة بتقرير آخر يوم مغلق.\nبتبدأ اليوم بصفر؟",
                listOf(
                    Opt("0️⃣ ابدأ بصفر") { carryDecided = true; cont() },
                    Opt("👁️ شوف الأرصدة") { val again = carryGate(cont); if (again != null) again.copy(texts = listOf(listing) + again.texts) else Reply(listOf(listing)) }
                )
            )
        }
        val stale = ""
        val credit = if (credits.isEmpty()) "" else "\nℹ️ كمان في ${credits.size} رصيد دائن (مصاري إلهم عندك) بمجموع ${Money.both(credits.sumOf { it[3].toLong() })}: " +
            credits.joinToString("، ") { it[2] + (if (it[1].isNotEmpty()) " (${it[1]})" else "") } + " — هدول ما بينرحّلوا، دوّنهم."
        return ask(
            "📅 يوم جديد. في ${items.size} رصيد من آخر يوم مغلق بمجموع ${Money.both(total)}.$stale$credit\nترحّل الأرصدة أم تبدأ بصفر؟",
            listOf(
                Opt("0️⃣ ابدأ بصفر") {
                    carryDecided = true
                    val r = cont()
                    r.copy(texts = listOf("0️⃣ بدأت اليوم بصفر (ما انرحّل ${items.size} رصيد بمجموع ${Money.both(total)} — محفوظين بتقرير آخر يوم مغلق).") + r.texts)
                },
                Opt("↪️ رحّل الأرصدة") { val head = doCarry(items); val r = cont(); r.copy(texts = head + r.texts) },
                Opt("👁️ شوف الأرصدة") {
                    // عرض فقط: ما بيتسجّل شي، وبعدها بنرجع نسأل نفس السؤال
                    val listing = "👁️ الأرصدة من آخر يوم مغلق (للعرض بس — ما سجّلت شي):\n" +
                        items.joinToString("\n") { "• ${it[2]}: ${Money.both(it[3].toLong())}" }
                    val again = carryGate(cont)
                    if (again != null) again.copy(texts = listOf(listing) + again.texts) else Reply(listOf(listing))
                }
            )
        )
    }

    private fun doCarry(items: List<List<String>>): List<String> {
        carryDecided = true
        val now = clock()
        var n = 0
        var skipped = 0
        var sum = 0L
        for (it in items) {
            if (it[0] == "NAMES" && settings.findBox(it[1]) == null) { skipped++; continue }
            if (it[0] == "DEBT" && builtinDeleted(Book.DEBT)) { skipped++; continue }
            if (commit(Event(now, Event.CARRY, listOf(it[0], it[1], it[2], it[3], it[4]))) is Outcome.Ok) { n++; sum += it[3].toLong(); if (it[0] == "DEBT") remember(it[2]) } else skipped++
        }
        carryDecided = true
        val texts = mutableListOf("↪ رحّلت $n رصيد بمجموع ${Money.both(sum)}" + (if (skipped > 0) " (تخطّيت $skipped: صندوقه محذوف أو الاسم مكرر)" else "") + ".")
        day?.let { d -> lateText(d)?.let { texts.add(it) } }
        return texts
    }

    private fun lateText(d: Day): String? {
        val late = d.lateDebts(clock().toLocalDate(), settings.lateDays)
        if (late.isEmpty()) return null
        return "⏰ ديون متأخرة (${late.size}) — مرّ عليها ${settings.lateDays} يوم أو أكتر بدون حركة:\n" +
            late.joinToString("\n") { (n, b, age) -> "• $n: ${Money.both(b)} — آخر حركة قبل $age يوم" } +
            "\n(تذكير داخل التطبيق بس — ما بيتبعت شي لحدا.)"
    }

    private fun lateCmd(): Reply {
        val d = day ?: return Reply(listOf("ما في يوم مفتوح. التذكير بيشتغل على الأرصدة المرحّلة، وبيسألك عن الترحيل أول حركة بكل يوم جديد."))
        if (d.debtMoves().none { it.type == MType.CARRY }) return Reply(listOf("ما في ديون مرحّلة اليوم — التذكير بيشتغل بس مع ترحيل الأرصدة (اليوم بدأ من الصفر)."))
        return Reply(listOf(lateText(d) ?: "ما في ديون متأخرة ✅ (الحد: ${settings.lateDays} يوم بدون حركة)."))
    }

    // ════════════════ حماية الملاحظة الشبيهة بأمر ════════════════

    private val noteMoneyWords = setOf("دولار", "دولارات", "$", "الف", "الاف", "مليون", "ملايين", "ليرة", "ل.ل", "لل")
    private fun isMoneyWord(w: String) = w.contains("$") || w.contains("€") || w.contains("₺") || Text.key(w) in noteMoneyWords || Cur.isCurrencyWord(w)

    /**
     * الملاحظة شكلها أمر تاني؟ (اسم + مبلغ بعملة/وحدة، أو فعل أمر + مبلغ). المبلغ ممكن يكون بأولها ويتبعه كلام (مثلاً «ماجد 50 الف بنزين»).
     * الملاحظات العادية (حتى بأرقام، مثل «فاتورة رقم 12») بتتسجّل بصمت.
     */
    private fun looksLikeCommand(note: String): Boolean {
        val ws = words(note)
        if (ws.size < 2) return false
        val verbFirst = CommandParser.isVerbWord(Text.key(ws[0]))
        val (nm, am) = CommandParser.splitNameAmount(ws)
        if (am.isEmpty() || (nm.isEmpty() && !verbFirst)) return false
        val toks = words(am)
        for (n in toks.size downTo 1) {
            val p = toks.take(n).joinToString(" ")
            if (words(p).any { isMoneyWord(it) } && NumberParser.parse(p).let { it.lira != null || it.alts.isNotEmpty() }) return true
        }
        return false
    }

    private fun noteGuard(c: Cmd, raw: String): Reply? {
        if (c !is Cmd.Debt && c !is Cmd.Pay && c !is Cmd.Wasel) return null
        // الملاحظة بين قوسين = قرار صريح من المستخدم؛ بنفحص بس الكلام اللي بعد المبلغ مباشرة (بدون قوسين)
        val (rawNo, paren) = CommandParser.extractParen(raw)
        val base = if (paren.isEmpty()) c else CommandParser.parse(rawNo)
        val inline = when (base) { is Cmd.Debt -> base.note; is Cmd.Pay -> base.note; is Cmd.Wasel -> base.note; else -> return null }
        if (inline.isBlank() || !looksLikeCommand(inline)) return null
        val cleanNo = Text.clean(rawNo)
        if (!cleanNo.endsWith(inline)) return null
        val head = Text.clean(cleanNo.removeSuffix(inline))
        if (head.isEmpty()) return null
        val tail = if (paren.isEmpty()) inline else "$inline ($paren)"
        return ask(
            "«$inline» اللي بآخر الأمر شكلها أمر تاني. كيف بدك أسجّلها؟\n• ملاحظة: بتنكتب مع «$head»\n• أمر تاني: بنفّذ «$head» وبعدها «$tail» لحالها",
            listOf(
                Opt("سجّلها ملاحظة") { exec(c) },
                Opt("سجّلها أمر تاني") {
                    val r1 = commandCore(head)
                    if (pending != null) r1.copy(texts = r1.texts + "ℹ️ بعد ما تخلّص هالسؤال، اكتب: $tail")
                    else { val r2 = commandCore(tail); Reply(r1.texts + r2.texts) }
                }
            )
        )
    }

    // ════════════════ فحص الحسابات ════════════════

    private fun auditCmd(): Reply {
        val problems = mutableListOf<String>()
        val d = day
        var bad = 0
        var mism = 0
        var events = 0
        var replay: Day? = null
        var pos = 0; var gaps = 0; var odd = 0; var off = 0
        for (l in try { store.readJournal() } catch (_: Exception) { emptyList() }) {
            pos++
            val e = Event.decode(l)
            if (e == null) { bad++; continue }
            if (e.seq != null && e.seq != pos + off) {
                if (e.seq > pos + off) gaps += e.seq - (pos + off) else odd++
                off = e.seq - pos
            }
            events++
            when (e.op) {
                Event.OPEN -> if (replay == null) replay = Day(e.time)
                Event.CLOSE -> {}
                else -> { val r = replay ?: Day(e.time).also { replay = it }; if (r.apply(e) !is Outcome.Ok) mism++ }
            }
        }
        if (bad > 0) problems.add("$bad سطر تالف بسجل اليوم")
        if (gaps > 0) problems.add("ناقص $gaps سطر من سجل اليوم (انمسح بالكامل)")
        if (odd > 0) problems.add("ترتيب أسطر سجل اليوم غير متوقع (سطر مكرر أو منقول)")
        if (mism > 0) problems.add("$mism عملية بالسجل ما انطبقت عند إعادة البناء")
        val sTest = Settings()
        val badSettings = try { store.readSettings().count { !sTest.apply(it) } } catch (_: Exception) { 0 }
        if (badSettings > 0) problems.add("$badSettings سطر تالف بملف الإعدادات")
        staleCarry()?.let { problems.add(it) }
        if (d != null) {
            for (b in listOf(Book.DEBT, Book.WASEL, Book.OIL)) if (d.isDeleted(b) != (b.name in settings.hidden)) problems.add("حالة حذف صندوق ${b.label} بسجل اليوم ≠ ملف الإعدادات")
            for (box in d.customBoxes()) if (d.customDeleted(box) == (settings.findBox(box) != null)) problems.add("حالة حذف صندوق «$box» بسجل اليوم ≠ ملف الإعدادات")
            problems.addAll(d.selfCheck())
            if (replay == null || replay.movements != d.movements) problems.add("حركات الشاشة ما بتطابق إعادة بناء السجل")
        }
        if (problems.isNotEmpty()) return Reply(listOf("⚠️ لقيت ${problems.size} ملاحظة بالفحص:\n" + problems.joinToString("\n") { "• $it" } +
            "\nما غيّرت شي. صدّر الملف (صدر الملف) وابعتلي الملاحظات ونصلحها."))
        if (d == null) return Reply(listOf("✅ سليم — ما في يوم مفتوح، وفحصت ملف الإعدادات (${settings.changes.size} تغيير سعر، ${settings.boxes.size} صندوق خاص): كله سليم."))
        val active = d.movements.count { it.active }
        return Reply(listOf("✅ الحسابات سليمة.\n• ${Reports.moves(d.movements.size)} ($active فعّالة) — الأرصدة = مجموع الحركات الفعّالة بحسابين مختلفين ومتطابقين.\n" +
            "• سجل اليوم: $events سطر، كلهم سليمين وإعادة بنائهم بتعطي نفس الحركات بالضبط.\n• ملف الإعدادات سليم."))
    }

    companion object {
        private const val BIG_QTY = 50
        private const val ABANDON = "(ألغيت السؤال السابق وما سجّلته)"
        val HELP = """
            📘 الأوامر:
            • دين: ابو حلب 30 الف — باسل 200 دولار و 210.000
            • ملاحظة مع الدين/السداد/الواصل: باسل 200,000 متير ضباب — أو بين قوسين: باسل 200,000 (متير ضباب)
            • سداد: سدد ابو حلب 270 الف — سدد عبد الله كامل (إذا ما عليه دين، أو دفع أكتر من دينه: بيسألك وبيتسجل رصيد دائن إله)
            • واصل: واصل عبد الله 10 مليون
            • حساب رئيسي: حساب رئيسي عبد الله 100 مليون
            • إغلاق حساب (بكل الصناديق): اغلاق حساب يحيى — بيسقط المتبقي (مو سداد) — لحساب بصندوق محدد: اغلاق حساب مصاريف باسل — بيسألك تأكيد وبينلغي بـ«الغي <رقم>»
            • شوف الأرصدة: أول حركة بيوم جديد بتلاقي زر «👁️ شوف الأرصدة» بيعرضها بدون ما يسجّل
            • زيت: مبيع زيت كاز — مبيع زيت RX ATF عدد 2 — مبيع زيت ار اكس تو تي 3 قطع
            • كشف مفصل: كشف — كشف حساب عبد الله
            • كشف مختصر: كشف مختصر — كشف مختصر عبد الله
            • كشف صندوق: كشف صندوق الزيت — كشف صندوق الواصل
            • ملخص الحركات — اصناف الزيت
            • تعديل اسم: عدل الاسم من شوالي الى شوا
            • إلغاء حركة: الغي 12 — أو: تراجع (آخر حركة)
            • تحويل عملية لحساب تاني: حول 7 إلى باسل — جزء منها: حول 7 إلى باسل 500 الف — مع ملاحظة: حول 7 إلى باسل (السبب). بيشتغل على الدين والواصل، والحساب الجديد بيصير عليه دين. للتراجع: الغي <رقم التحويل>
            • تصحيح الإملاء: صحح صاد الى باسل (بعدها كل «صاد» بتتصحّح لحالها) — التصحيحات — انسَ تصحيح صاد
            • إغلاق صندوق خلال اليوم: اغلق صندوق الزيت — اغلق صندوق الواصل
            • فتح صندوق جديد: افتح صندوق الزيت — افتح صندوق الواصل
            • تعديل سعر زيت: سعر RX 2T 400 الف — عرض السعر: سعر RX 2T — الأسعار: اسعار الزيت
            • صنف زيت جديد: صنف زيت Mobil 10w40 905 الف (موبيل، موبيل 10) — حذف صنف (أرشفة): احذف صنف كاز — تغيير اسم: غير اسم صنف RX 40 الى RX 40 جديد
            • قائمة أسعار كاملة: اكتب «استيراد اصناف» بأول سطر وتحتها كل صنف بسطر (الاسم والسعر)، أو صوّر الجدول من زر 📷 — بيطلع ملخص وما بيتغيّر شي إلا بموافقتك
            • سعر الصرف: سعر الصرف 90000 (بيسألك تأكيد ويسجّل التغيير بالتقرير) — لعملات تانية: سعر الصرف 1.1 — أو بالاتجاه التاني: سعر الصرف 89700 ليرة
            • عملة اليوم: العملات (بتعرض الحالية) — العملات يورو دولار — العملات دولار بلا (عملة وحدة). بتتغيّر بس قبل ما تفتح يوم جديد. العملات: ليرة لبنانية، دولار، يورو، كرونة سويدية، ليرة تركية، ليرة سورية
            • مبلغ بالعملة الثانية: باسل 200 دولار — ماجد 50 يورو (بيتحوّل بالسعر المحدّد). الزيت والأصناف المسعّرة بتشتغل بس لما العملة الأساسية ليرة لبنانية
            • صندوق خاص: انشاء صندوق مصاريف نقد (أو اسماء / اصناف) — مصاريف مصروف 50 الف بنزين — كشف مصاريف
            • حذف صندوق (أرشفة): احذف صندوق مصاريف — احذف صندوق الزيت. إعادته: انشاء صندوق الزيت
            • فحص الحسابات — الديون المتأخرة — اعدادات — ايام التذكير 10
            • صدّر الملف — اغلق اليوم
            • كلمات جديدة: إذا كتبت كلمة ما بعرفها بسألك شو قصدك، وبعد 3 تأكيدات (5 للسداد/الواصل/الإلغاء) بتعتمدها. «الكلمات المتعلمة» — «انسَ كلمة ...»
            • تحت كل كشف زر «📄 نسخة رسمية» (نسخ — مشاركة — طباعة)
            • 🎤 زر الميكروفون: احكي الأمر وبينكتب بالخانة (راجعه واضغط إرسال) — 🔊 تحت كل رد: بيقرأ الرد بصوت عالي
            • أكتر من أمر برسالة وحدة: اكتب كل أمر بسطر (Enter بينزّل سطر جديد)
            • ☰ (فوق شمال): كل الأوامر الجاهزة بقائمة — ⚙️ الإعدادات والتحديث
            المبالغ: 30 الف، مليونين، 2.5 مليون، نص مليون، مليون ونص، 10 دولار، 1345 و 500 (بعملة غير الليرة: 12.50 مثلاً)
        """.trimIndent()
    }
}
