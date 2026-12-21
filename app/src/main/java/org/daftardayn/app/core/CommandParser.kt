package org.daftardayn.app.core

/** الأوامر المفهومة. الأسماء تبقى كما كتبها المستخدم؛ التطبيع للمقارنة فقط. */
sealed class Cmd {
    object Help : Cmd()
    object Close : Cmd()
    object Summary : Cmd()
    object Export : Cmd()
    object OilList : Cmd()
    object Undo : Cmd()
    data class Reverse(val id: Int) : Cmd()
    data class Statement(val name: String?, val short: Boolean) : Cmd()
    data class Rename(val from: String, val to: String) : Cmd()
    data class Wasel(val name: String, val amountText: String, val note: String = "") : Cmd()
    data class Main(val name: String, val amountText: String) : Cmd()
    /** qtyGiven = المستخدم كتب العدد صراحة (عدد 2 / 2 قطع / x2 / قطعتين). error = عدد غير مفهوم. */
    data class Oil(val item: String, val qty: Int = 1, val qtyGiven: Boolean = false, val error: String? = null) : Cmd()
    data class CloseBox(val book: Book?, val message: String? = null) : Cmd()
    data class OpenBox(val book: Book?, val message: String? = null) : Cmd()
    data class Pay(val name: String, val amountText: String?, val full: Boolean, val note: String = "", val fullWord: String = "") : Cmd()
    data class Debt(val name: String, val amountText: String, val note: String = "") : Cmd()
    data class BoxStatement(val book: Book, val short: Boolean) : Cmd()
    data class Forget(val word: String) : Cmd()
    object VocabList : Cmd()
    /** «سعر <صنف> <مبلغ>»: النص كله بعد كلمة سعر (الفصل بين الاسم والمبلغ بيتم بالمحرّك لأنو أسماء مثل RX 2T فيها أرقام). */
    data class SetPrice(val text: String) : Cmd()
    data class SetRate(val amountText: String?) : Cmd()
    /** إنشاء صندوق خاص. type = CASH / NAMES / ITEMS أو null (بنسأل). */
    data class CreateBox(val name: String, val type: String?) : Cmd()
    /** فحص سلامة الحسابات والسجل. */
    object Audit : Cmd()
    /** قائمة الديون المرحّلة المتأخرة (تذكير داخل التطبيق فقط). */
    object LateDebts : Cmd()
    /** عرض/تغيير عملات اليوم (أساسية + ثانية). */
    data class Currencies(val words: List<String>) : Cmd()
    /** «حول <رقم العملية> إلى <اسم> [مبلغ] [(ملاحظة)]»: نقل عملية (أو جزء منها) لحساب دين. */
    data class Transfer(val id: Int, val target: String, val amountText: String?, val note: String) : Cmd()
    /** قاموس تصحيح الإملاء: «صحح <غلط> الى <صح>» / «التصحيحات» / «انس تصحيح <غلط>». */
    data class Correct(val wrong: String, val right: String) : Cmd()
    object CorrectionsList : Cmd()
    data class ForgetCorrection(val wrong: String) : Cmd()
    /** «صنف زيت <الاسم> <السعر> [(مرادف، مرادف)]»: إضافة صنف لقائمة الزيت. */
    data class OilAdd(val text: String, val synonyms: String) : Cmd()
    /** «احذف صنف <الاسم>»: أرشفة صنف زيت. */
    data class OilRemove(val name: String) : Cmd()
    /** «غير اسم صنف <القديم> الى <الجديد>». */
    data class OilRename(val from: String, val to: String) : Cmd()
    data class Unknown(val message: String) : Cmd()
}

object CommandParser {
    private val unitWords = setOf(
        "الف", "ألف", "آلاف", "الاف", "ألاف", "الفين", "ألفين",
        "مليون", "ملايين", "ملاين", "مليونين", "دولار", "دولارات", "$"
    )

    /** كلمات أوامر: اسم دين جديد يبدأ بإحداها (أو بشبيه لها) يحتاج تأكيد لأنه غالباً أمر مكتوب غلط. */
    val commandWords = listOf("سد", "سدد", "سداد", "واصل", "حساب", "مبيع", "بيع", "كشف", "عدل", "الغي", "الغاء", "اغلق", "صدر", "ملخص", "تراجع")

    /** كلمات أوامر معروفة: ما بتنتعلّم كبدائل ولا بتنسحب عليها كلمة جديدة. */
    private val verbWords = commandWords.toSet() + setOf(
        "غير", "امسح", "احذف", "تصدير", "اغلاق", "سكر", "اقفل", "قفل", "تقفيل", "عدد", "افتح", "فتح", "انشاء", "انشئ", "ابدا", "ابدأ", "انس", "انسي", "الكلمات", "مساعده", "مساعدة", "رئيسي", "الرئيسي", "سعر", "الصرف", "صندوق", "اضف", "اضافه", "اضافة",
        "حذف", "شيل", "ازل", "فحص", "افحص", "تحقق", "اعدادات", "الاعدادات", "ايام", "متاخرات", "المتاخرات", "تذكير",
        "حول", "انقل", "صحح", "تصحيح", "التصحيحات", "نص", "نصف", "ربع", "ثلث"
    )
    private val auditPhrases = setOf("فحص الحسابات", "افحص الحسابات", "فحص", "افحص", "فحص الحسابات والسجل", "تحقق من الحسابات", "تاكد من الحسابات", "فحص شامل")
    private val latePhrases = setOf("الديون المتاخره", "الديون المتاخرة", "ديون متاخره", "ديون متاخرة", "متاخرات", "المتاخرات", "تذكير الديون", "تذكير", "الديون القديمه", "الديون القديمة")
    fun isVerbWord(keyWord: String) = keyWord in verbWords

    /** v2.4: كلمات بتنسأل بس لما تبدأ فيها اسم جديد (حارس الأسماء). مفصولة عن verbWords حتى ما نخرّب كلمات متعلَّمة (مثل «نزل» = دين). */
    private val nameGuardExtras = setOf("سوي", "صفر", "تصفير", "قيد", "الغى", "شطب", "اشطب", "رجع", "ارجع", "ضيف", "نزل",
        "امسحي", "احذفي", "الغ", "ازاله", "ازالة", "امحي", "بدل", "نظف", "سجل", "سجلي", "ادفع", "ادفعي", "delete", "undo", "remove")
    fun isNameGuardWord(keyWord: String) = keyWord in verbWords || keyWord in nameGuardExtras

    private val closePhrases = listOf("اغلق اليوم", "اغلاق اليوم", "سكر اليوم", "سكّر اليوم", "اقفل اليوم", "قفل اليوم", "تقفيل اليوم")
    private val yesWords = setOf("نعم", "اي", "ايه", "ايوه", "اكيد", "تاكيد", "موافق", "تمام", "yes", "ok", "اوكي")
    private val noWords = setOf("لا", "لأ", "كلا", "الغاء", "الغي", "no", "بلا", "خلص لا")

    fun isYes(input: String) = Text.key(input).removePrefix("✅").trim() in yesWords
    fun isNo(input: String) = Text.key(input).removePrefix("❌").trim() in noWords

    private fun isAmountWord(w: String) = w.any { it.isDigit() } || w in unitWords

    /** يفصل الاسم عن المبلغ: المبلغ يبدأ من أول كلمة فيها رقم أو كلمة وحدة. */
    fun splitNameAmount(words: List<String>): Pair<String, String> {
        val i = words.indexOfFirst { isAmountWord(Text.latinDigits(it)) }
        if (i < 0) return words.joinToString(" ") to ""
        return words.take(i).joinToString(" ") to words.drop(i).joinToString(" ")
    }

    // ───────── العدد بمبيع الزيت ─────────
    class OilQty(val item: String, val qty: Int, val given: Boolean, val error: String? = null)

    private val countFillers = setOf("قطع", "قطعه", "علبه", "علب", "حبه", "حبات", "حبة", "قطعة", "علبة")
    private val dualWords = setOf("قطعتين", "قطعتان", "علبتين", "علبتان", "حبتين", "حبتان")

    /**
     * يفصل اسم الصنف عن العدد. صيغ العدد المقبولة فقط: «عدد 2» · «2 قطع/علب/حبات» · «x2» · «2x» · «قطعتين».
     * رقم عادي بآخر الاسم ما بنعتبره عدداً (ممكن يكون جزء من الاسم مثل RX 2T)؛ المحرّك بيسأل إذا ما لقى الصنف.
     */
    fun splitOilQty(words: List<String>): OilQty {
        val keys = words.map { Text.latinDigits(Text.key(it)) }
        val drop = BooleanArray(words.size)
        val found = mutableListOf<Int>()
        var i = 0
        while (i < words.size) {
            val k = keys[i]
            when {
                k == "عدد" && i + 1 < words.size && keys[i + 1].matches(Regex("\\d+")) -> { found.add(keys[i + 1].toIntOrNull() ?: Int.MAX_VALUE); drop[i] = true; drop[i + 1] = true; i += 2; continue }
                k == "عدد" -> return OilQty(words.joinToString(" "), 1, false, "ما فهمت العدد — اكتب مثلاً: مبيع زيت RX ATF عدد 2")
                k.matches(Regex("^[x×]\\d+$")) -> { found.add(k.substring(1).toIntOrNull() ?: Int.MAX_VALUE); drop[i] = true }
                k.matches(Regex("^\\d+[x×]$")) -> { found.add(k.dropLast(1).toIntOrNull() ?: Int.MAX_VALUE); drop[i] = true }
                k.matches(Regex("\\d+")) && i + 1 < words.size && keys[i + 1] in countFillers -> { found.add(k.toIntOrNull() ?: Int.MAX_VALUE); drop[i] = true; drop[i + 1] = true; i += 2; continue }
                k in dualWords -> { found.add(2); drop[i] = true }
            }
            i++
        }
        val item = words.indices.filter { !drop[it] && keys[it] !in countFillers }.joinToString(" ") { words[it] }
        if (found.isEmpty()) return OilQty(item, 1, false)
        if (found.distinct().size > 1) return OilQty(item, 1, true, "العدد مكتوب أكتر من مرة بقيم مختلفة (${found.joinToString("، ")}) — اكتب عدد واحد")
        val n = found[0]
        if (n < 1) return OilQty(item, 1, true, "العدد لازم يكون 1 أو أكثر")
        if (n > Day.MAX_QTY) return OilQty(item, 1, true, "العدد كبير جداً ($n)")
        return OilQty(item, n, true)
    }

    private val boxVerbs = setOf("اغلق", "اغلاق", "سكر", "اقفل", "قفل", "تقفيل")

    private val openVerbs = setOf("افتح", "فتح", "انشاء", "انشئ", "ابدا", "ابدأ", "جديد")

    /** «افتح/فتح/انشاء صندوق الزيت|الواصل»: بدء صندوق جديد (إذا الحالي فيه حركات بيتسكّر الأول بعد تأكيد). */
    private fun parseOpenBox(kw: List<String>, words: List<String>): Cmd? {
        if (kw.size < 2 || kw[0] !in openVerbs || kw[1] != "صندوق") return null
        val what = kw.drop(2).joinToString(" ")
        return when {
            what in setOf("الزيت", "زيت", "الزيوت") -> Cmd.OpenBox(Book.OIL)
            what in setOf("الواصل", "واصل") -> Cmd.OpenBox(Book.WASEL)
            what in setOf("الديون", "ديون", "الدين", "دين") -> Cmd.OpenBox(Book.DEBT)
            what.isEmpty() -> Cmd.OpenBox(null, "أي صندوق؟ اكتب: افتح صندوق الزيت — أو: افتح صندوق الواصل — أو صندوق خاص: انشاء صندوق مصاريف نقد")
            else -> parseCreateBox(kw.drop(2), if (words.size == kw.size) words.drop(2) else kw.drop(2))
        }
    }

    private val cashTypeWords = setOf("نقد", "نقدي", "نقدى", "كاش", "مصاريف نقد")
    private val namesTypeWords = setOf("اسماء", "اسما", "ذمم", "حسابات")
    private val itemsTypeWords = setOf("اصناف", "صنف", "سلع", "بضاعه", "بضاعة")

    /** «<الاسم> [نقد|اسماء|اصناف]»: الكلمة الأخيرة هي النوع إذا كانت من كلمات الأنواع. */
    private fun parseCreateBox(restKeys: List<String>, restWords: List<String>): Cmd {
        if (restKeys.isEmpty()) return Cmd.OpenBox(null, "أي صندوق؟")
        val last = restKeys.last()
        val type = when (last) {
            in cashTypeWords -> "CASH"
            in namesTypeWords -> "NAMES"
            in itemsTypeWords -> "ITEMS"
            else -> null
        }
        val nameKeys = if (type != null) restKeys.dropLast(1) else restKeys
        if (nameKeys.isEmpty()) return Cmd.OpenBox(null, "اسم الصندوق وين؟ مثال: انشاء صندوق مصاريف نقد")
        return Cmd.CreateBox(restWords.take(nameKeys.size).joinToString(" "), type)
    }

    /** «اغلق صندوق الزيت» / «اغلق صندوق الواصل». صندوق الديون ما بينغلق. */
    private fun parseCloseBox(kw: List<String>): Cmd? {
        if (kw.size < 2 || kw[0] !in boxVerbs || kw[1] != "صندوق") return null
        val what = kw.drop(2).joinToString(" ")
        return when {
            what in setOf("الزيت", "زيت", "الزيوت") -> Cmd.CloseBox(Book.OIL)
            what in setOf("الواصل", "واصل") -> Cmd.CloseBox(Book.WASEL)
            what in setOf("الديون", "ديون", "الدين", "دين") -> Cmd.CloseBox(Book.DEBT)
            else -> Cmd.CloseBox(null, "أي صندوق؟ اكتب: اغلق صندوق الزيت — أو: اغلق صندوق الواصل")
        }
    }

    private val oilAddHeads = setOf("اضف", "اضافه", "اضافة", "ضيف", "زيد")
    private val oilDelVerbs = setOf("احذف", "امسح", "شيل", "الغي", "الغاء", "ازل", "حذف")
    const val OIL_ADD_USAGE = "صيغة إضافة صنف زيت: صنف زيت Mobil 10w40 905 الف — مع أسماء تانية بين قوسين بالآخر: صنف زيت Mobil 10w40 905 الف (موبيل، موبيل 10)"
    const val OIL_RENAME_USAGE = "صيغة تغيير اسم صنف: غير اسم صنف RX 40 الى RX 40 جديد"

    /** أوامر إدارة قائمة الزيت: إضافة / أرشفة / تغيير اسم. */
    private fun parseOilAdmin(kw: List<String>, words: List<String>, parenNote: String): Cmd? {
        // «صنف زيت …» أو «اضف صنف زيت …»
        val addAt = when {
            kw.size >= 2 && kw[0] == "صنف" && kw[1] == "زيت" -> 2
            kw.size >= 3 && kw[0] in oilAddHeads && kw[1] == "صنف" && kw[2] == "زيت" -> 3
            else -> -1
        }
        if (addAt > 0) {
            if (words.size <= addAt) return Cmd.Unknown(OIL_ADD_USAGE)
            return Cmd.OilAdd(words.drop(addAt).joinToString(" "), parenNote)
        }
        if (kw.size >= 2 && kw[0] in oilDelVerbs && kw[1] == "صنف") {
            var at = 2
            if (kw.getOrNull(2) == "زيت" && kw.size > 3) at = 3
            if (words.size <= at) return Cmd.Unknown("أي صنف بدك تشيل؟ مثال: احذف صنف كاز")
            val n = words.drop(at).joinToString(" ")
            return Cmd.OilRemove(if (parenNote.isEmpty()) n else "$n ($parenNote)")
        }
        if (kw.size >= 3 && (kw[0] == "عدل" || kw[0] == "غير") && (kw[1] == "اسم" || kw[1] == "الاسم") && kw[2] == "صنف") {
            var rest = words.drop(3); var restK = kw.drop(3)
            if (restK.firstOrNull() == "من") { rest = rest.drop(1); restK = restK.drop(1) }
            val sep = restK.indexOfFirst { it == "الى" || it == "الي" }
            if (sep <= 0 || sep == restK.size - 1) return Cmd.Unknown(OIL_RENAME_USAGE)
            val to = rest.drop(sep + 1).joinToString(" ")
            return Cmd.OilRename(rest.take(sep).joinToString(" "), if (parenNote.isEmpty()) to else "$to ($parenNote)")
        }
        return null
    }

    /** بعد المبلغ: أي كلمات مو جزء من المبلغ = ملاحظة. يرجع (نص المبلغ، الملاحظة). */
    fun splitAmountNote(amountText: String): Pair<String, String> {
        val ws = amountText.split(" ").filter { it.isNotEmpty() }
        val i = ws.indexOfFirst { !NumberParser.isAmountToken(it) }
        if (i < 0) return amountText to ""
        // كلمة بعد المبلغ بتشبه تتمة له (ونص، ونصف، ربع، ثلث، أو أي كلمة ملصوقة بواو العطف) ما منعتبرها ملاحظة:
        // منتركها جزء من المبلغ فيرفضه المحلل كملتبس ويطلب توضيح، بدل ما نسجّل مبلغ ناقص بصمت.
        // (اللي بدو ملاحظة بهالشكل يحطها بين قوسين.)
        val kk = Text.key(ws[i])
        val fractionWords = setOf("نص", "نصف", "ربع", "ثلث", "تلت", "تلاتة", "ثلاثة")
        if (kk in fractionWords || (kk.length > 1 && kk.startsWith("و"))) return amountText to ""
        return ws.take(i).joinToString(" ") to ws.drop(i).joinToString(" ")
    }

    private fun joinNotes(vararg n: String) = n.filter { it.isNotBlank() }.joinToString("، ")

    private val trailingParen = Regex("\\s*[(（]([^()（）]*)[)）]\\s*$")

    /** يفصل ملاحظة بين قوسين بآخر النص: (النص بدون القوسين، الملاحظة). */
    fun extractParen(s: String): Pair<String, String> {
        val t = Text.clean(s)
        val m = trailingParen.find(t) ?: return t to ""
        return Text.clean(t.removeRange(m.range)) to Text.clean(m.groupValues[1])
    }

    fun parse(input: String): Cmd {
        val cleaned = Text.clean(input)
        // ملاحظة بين قوسين بآخر الأمر: «باسل 200,000 (متير ضباب)». ما بتنطبق على الزيت لأنو أسماء الأصناف فيها أقواس.
        val firstKey = Text.key(cleaned.split(" ").firstOrNull() ?: "")
        var parenNote = ""
        var o = cleaned
        if (firstKey != "مبيع" && firstKey != "بيع") {
            trailingParen.find(cleaned)?.let { parenNote = Text.clean(it.groupValues[1]); o = Text.clean(cleaned.removeRange(it.range)) }
        }
        val words = o.split(" ").filter { it.isNotEmpty() }
        val k = Text.key(o)
        val kw = k.split(" ").filter { it.isNotEmpty() }
        if (kw.isEmpty()) return Cmd.Unknown("اكتب أمر")
        val kd = Text.latinDigits(k)

        if (k in setOf("مساعده", "مساعدة", "الاوامر", "شو الاوامر", "help", "?", "؟")) return Cmd.Help
        parseCloseBox(kw)?.let { return it }
        parseOpenBox(kw, words)?.let { return it }
        if (closePhrases.any { k == Text.key(it) || k.startsWith(Text.key(it) + " ") }) return Cmd.Close
        if (kw[0] in setOf("العملات", "العمله", "العملة", "عملات", "عمله", "عملة") && kw.size <= 5) return Cmd.Currencies(words.drop(1))
        if (k in auditPhrases) return Cmd.Audit
        if (k in latePhrases) return Cmd.LateDebts
        if (k.contains("ملخص الحركات")) return Cmd.Summary
        if (kw[0] == "صدر" || kw[0] == "تصدير" || kw[0] == "صدّر") return Cmd.Export
        if ((kw[0] == "انس" || kw[0] == "انسي") && kw.size >= 3 && (kw[1] == "كلمه" || kw[1] == "كلمة")) return Cmd.Forget(words.drop(2).joinToString(" "))
        if (k.startsWith("الكلمات") && (k.contains("المتعلمه") || k.contains("المتعلمة"))) return Cmd.VocabList
        if (k in setOf("اصناف الزيت", "الاصناف", "قائمه الزيت", "قائمة الزيت", "اسعار الزيت", "الزيت")) return Cmd.OilList
        if (kw[0] == "سعر" && kw.size >= 2) {
            if (kw[1] in setOf("الصرف", "الدولار", "صرف", "الدولاء")) return Cmd.SetRate(words.drop(2).joinToString(" ").ifEmpty { null })
            return Cmd.SetPrice(words.drop(1).joinToString(" "))
        }
        parseOilAdmin(kw, words, parenNote)?.let { return it }
        if (k in setOf("تراجع", "الغي اخر حركه", "الغي اخر حركة", "الغاء اخر حركه", "الغاء اخر حركة")) return Cmd.Undo

        // «الغي» / «الغاء» لحالها أو «الغي اخر عملية/حركة/قيد»: إلغاء آخر حركة (بيسأل تأكيد قبل ما ينفّذ)
        if (Regex("^(الغي|الغاء|الغ|امسح|احذف)(\\s+(ال)?اخر(\\s+(ال)?(حركه|حركة|عمليه|عملية|قيد|معامله|معاملة|دين|سداد))?)?$").matches(kd)) return Cmd.Undo
        Regex("^(الغي|الغاء|امسح|احذف)\\s*(ال)?(حركه|حركة|رقم)?\\s*#?\\s*(\\d+)$").find(kd)?.let {
            val id = it.groupValues[4].toIntOrNull() ?: return Cmd.Unknown("رقم حركة غير صالح")
            return Cmd.Reverse(id)
        }

        if (kw[0] in setOf("صحح", "تصحيح") && kw.size >= 2) {
            val sep = kw.indexOfFirst { it == "الي" || it == "ل" || it == "بدل" }
            if (sep <= 1 || sep == kw.size - 1) return Cmd.Unknown("صيغة التصحيح: صحح صاد الى باسل")
            return Cmd.Correct(words.subList(1, sep).joinToString(" "), words.drop(sep + 1).joinToString(" "))
        }
        if (k in setOf("التصحيحات", "تصحيحات", "قاموس التصحيح", "قائمه التصحيحات", "قائمة التصحيحات")) return Cmd.CorrectionsList
        if ((kw[0] == "انس" || kw[0] == "انسي") && kw.size >= 3 && kw[1] == "تصحيح") return Cmd.ForgetCorrection(words.drop(2).joinToString(" "))

        if (kw[0] == "حول" || kw[0] == "انقل") {
            var i = 1
            if (kw.getOrNull(i) in setOf("عمليه", "عملية", "العمليه", "العملية", "حركه", "حركة", "الحركه", "الحركة", "رقم")) i++
            if (kw.getOrNull(i) == "رقم") i++
            var sep = (i until kw.size).firstOrNull { kw[it] == "الي" || kw[it] == "ل" || kw[it] == "لعند" }
            // الإملاء مرات بيكتب «على» بدل «إلى»: مقبولة بس مباشرة بعد الرقم وبعدها اسم (وبكل الأحوال في شاشة تأكيد)
            if (sep == null && kw.size > i + 2 && kw[i + 1] == "علي" && NumWords.valueOf(words[i]) != null) sep = i + 1
            val usage = "صيغة التحويل: حول <رقم العملية> إلى <الاسم> — مثال: حول 7 إلى باسل (أو جزء: حول 7 إلى باسل 500 الف)"
            if (sep == null || sep == i) return Cmd.Unknown(usage)
            val id = NumWords.valueOf(words.subList(i, sep).joinToString(" ")) ?: return Cmd.Unknown("ما فهمت رقم العملية «${words.subList(i, sep).joinToString(" ")}».\n$usage")
            val rest = words.drop(sep + 1)
            if (rest.isEmpty()) return Cmd.Unknown("لمين بدك تحوّلها؟\n$usage")
            val (n, a) = splitNameAmount(rest)
            if (n.isEmpty()) return Cmd.Unknown("ناقص اسم الحساب.\n$usage")
            val (amt, note) = if (a.isEmpty()) "" to "" else splitAmountNote(a)
            return Cmd.Transfer(id, n, amt.ifEmpty { null }, joinNotes(note, parenNote))
        }

        if (kw[0] == "كشف") {
            var rest = words.drop(1)
            var restK = kw.drop(1)
            if (restK.firstOrNull() == "حساب") { rest = rest.drop(1); restK = restK.drop(1) }
            val shortWords = setOf("مختصر", "ملخص")
            val detailWords = setOf("مفصل", "تفصيلي")
            val short = restK.any { it in shortWords }
            val keep = restK.indices.filter { restK[it] !in shortWords && restK[it] !in detailWords }
            val name = keep.joinToString(" ") { rest[it] }.ifEmpty { null }
            when (Text.key(name ?: "")) {
                "صندوق الزيت", "صندوق زيت", "الزيت", "زيت" -> return Cmd.BoxStatement(Book.OIL, short)
                "صندوق الواصل", "صندوق واصل", "الواصل", "واصل" -> return Cmd.BoxStatement(Book.WASEL, short)
                "صندوق الديون", "صندوق الدين", "الديون", "ديون" -> return Cmd.Statement(null, short)
            }
            return Cmd.Statement(name, short)
        }

        if ((kw[0] == "عدل" || kw[0] == "غير") && kw.size > 1 && (kw[1] == "الاسم" || kw[1] == "اسم")) {
            var rest = words.drop(2)
            var restK = kw.drop(2)
            if (restK.firstOrNull() == "من") { rest = rest.drop(1); restK = restK.drop(1) }
            val sep = restK.indexOfFirst { it == "الى" || it == "الي" || it == "ل" }
            if (sep <= 0 || sep == restK.size - 1) return Cmd.Unknown("صيغة تعديل الاسم: عدل الاسم من شوالي الى شوا")
            return Cmd.Rename(rest.take(sep).joinToString(" "), rest.drop(sep + 1).joinToString(" "))
        }

        if (kw[0] == "واصل") {
            val (n, a) = splitNameAmount(words.drop(1))
            if (n.isEmpty() || a.isEmpty()) return Cmd.Unknown("صيغة الواصل: واصل عبد الله 10 مليون")
            val (amt, note) = splitAmountNote(a)
            return Cmd.Wasel(n, amt, joinNotes(note, parenNote))
        }

        if (kw[0] == "حساب" && kw.size > 1 && (kw[1] == "رئيسي" || kw[1] == "الرئيسي")) {
            val (n, a) = splitNameAmount(words.drop(2))
            if (n.isEmpty() || a.isEmpty()) return Cmd.Unknown("صيغة الحساب الرئيسي: حساب رئيسي عبد الله 100 مليون")
            return Cmd.Main(n, a)
        }

        if ((kw[0] == "مبيع" || kw[0] == "بيع") && kw.size > 1 && kw[1] == "زيت") {
            val q = splitOilQty(words.drop(2))
            if (q.item.isEmpty()) return Cmd.Unknown("اكتب اسم الصنف: مبيع زيت كاز — أو مع عدد: مبيع زيت RX ATF عدد 2")
            return Cmd.Oil(q.item, q.qty, q.given, q.error)
        }

        if (kw[0] == "سدد" || kw[0] == "سداد") {
            val rest = words.drop(1)
            if (rest.isEmpty()) return Cmd.Unknown("صيغة السداد: سدد ابو حلب 270 الف — أو: سدد عبد الله كامل")
            val lastK = Text.key(rest.last())
            if (lastK == "كامل" || lastK == "كله" || lastK == "الكل" || lastK == "بالكامل") {
                val n = rest.dropLast(1).joinToString(" ")
                if (n.isEmpty()) return Cmd.Unknown("مين بدو يسدد؟ مثال: سدد عبد الله كامل")
                return Cmd.Pay(n, null, true, parenNote, rest.last())
            }
            val (n, a) = splitNameAmount(rest)
            if (n.isEmpty()) return Cmd.Unknown("مين بدو يسدد؟ مثال: سدد ابو حلب 270 الف")
            val (amt, note) = splitAmountNote(a)
            return Cmd.Pay(n, amt.ifEmpty { null }, false, joinNotes(note, parenNote))
        }

        val (n, a) = splitNameAmount(words)
        if (a.isNotEmpty() && n.isNotEmpty()) {
            val (amt, note) = splitAmountNote(a)
            return Cmd.Debt(n, amt, joinNotes(note, parenNote))
        }
        if (a.isNotEmpty()) return Cmd.Unknown("ناقص الاسم. مثال: ابو حلب 30 الف")
        return Cmd.Unknown("ما فهمت «$o». اكتب «مساعدة» لتشوف الأوامر.")
    }
}
