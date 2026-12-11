package org.daftardayn.app.core

import java.time.LocalDateTime

enum class Book(val label: String) { DEBT("الديون"), WASEL("الواصل"), OIL("الزيت"), CUSTOM("صندوق خاص") }

enum class MType(val label: String) {
    DEBT("دين"), PAY("سداد"), REVERSAL("إلغاء"), RENAME("تعديل اسم"),
    WASEL("واصل"), MAIN("حساب رئيسي"), OIL("مبيع زيت"), BOXCLOSE("إغلاق صندوق"),
    CASH_IN("وارد"), CASH_OUT("مصروف"), LEDGER_UP("سلفة"), LEDGER_DOWN("سداد"), ITEM_SALE("بيع صنف"),
    /** علامات حياة الصندوق (حذف = أرشفة، إعادة إنشاء) — ما بتدخل بأي مجموع. */
    BOXDEL("حذف صندوق"), BOXNEW("إعادة إنشاء صندوق"),
    /** رصيد مرحّل من يوم سابق (اختياري، بس لما يختار المستخدم الترحيل). */
    CARRY("رصيد مرحّل"),
    /** تسوية حساب واصل: بتصفّر الفرق (زايد/ناقص) بحركة ظاهرة؛ المبلغ بالإشارة (بيعاكس الفرق). */
    SETTLE("تسوية حساب"),
    /** تحويل عملية (أو جزء منها) لحساب دين تاني: قيد سالب على المصدر، مربوط بقيد دين على الحساب الجديد. */
    XFER("تحويل")
}

/** حركة واحدة. لا تُحذف أي حركة أبداً: التصحيح بحركة إلغاء (عكسية). */
data class Movement(
    val id: Int,
    val time: LocalDateTime,
    val book: Book,
    val type: MType,
    val name: String,
    val amount: Long,
    val note: String = "",
    val reverses: Int? = null,
    val reversedBy: Int? = null,
    /** عدد القطع بمبيع الزيت (amount = سعر القطعة × qty). */
    val qty: Int = 1,
    /** ملاحظة كتبها المستخدم مع الأمر (مثلاً «متير ضباب»)، بتظهر بين قوسين بالكشوفات. */
    val userNote: String = "",
    /** اسم الصندوق الخاص (للحركات من نوع CUSTOM فقط). */
    val box: String = "",
    /** للرصيد المرحّل: تاريخ آخر حركة على الحساب قبل الترحيل (yyyy-MM-dd). */
    val since: String = "",
    /** ربط التحويل: بقيد التحويل = رقم العملية الأصلية، وبقيد الدين الجديد = رقم قيد التحويل. */
    val link: Int? = null
) {
    /** حركة فعّالة تدخل بالمجاميع: ليست إلغاءً ولا تعديل اسم ولا إغلاق/حذف صندوق، وغير ملغاة. */
    val active: Boolean get() = reversedBy == null && type != MType.REVERSAL && type != MType.RENAME && type != MType.BOXCLOSE &&
        type != MType.BOXDEL && type != MType.BOXNEW
    /** علامة (ما هي حركة مالية). */
    val isMarker: Boolean get() = type == MType.BOXCLOSE || type == MType.BOXDEL || type == MType.BOXNEW
}

/**
 * جلسة صندوق: من بداية اليوم أو من آخر إغلاق/حذف، حتى الإغلاق التالي. closedAt = null للجلسة الحالية.
 * deleted = انتهت بحذف الصندوق (أرشفة)، carriedDeleted = الحذف من يوم سابق (مو من اليوم).
 */
class BoxSession(val book: Book, val number: Int, val closedAt: LocalDateTime?, val movements: List<Movement>, val deleted: Boolean = false, val carriedDeleted: Boolean = false)

sealed class Outcome {
    data class Ok(val movement: Movement) : Outcome()
    data class NeedsConfirm(val message: String) : Outcome()
    data class Rejected(val message: String) : Outcome()
}

/**
 * يوم عمل واحد: يبدأ من الصفر (لا ترحيل) ويبقى مفتوحاً حتى الإغلاق.
 * الأرصدة لا تُخزَّن منفصلة؛ تُحسب دائماً من الحركات الفعّالة، فالرصيد = مجموع الحركات دائماً.
 */
class Day(val openedAt: LocalDateTime) {
    private val list = mutableListOf<Movement>()
    private var nextId = 1

    val movements: List<Movement> get() = list.toList()
    fun find(id: Int): Movement? = list.firstOrNull { it.id == id }
    val isEmpty: Boolean get() = list.isEmpty()

    // ───────── الأسماء ─────────
    private fun names(book: Book): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (m in sessionMoves(book)) if (!m.isMarker) seen.putIfAbsent(Text.key(m.name), m.name)
        return seen.values.toList()
    }

    // ───────── صناديق الزيت والواصل (تُغلق وتُفتح خلال اليوم) ─────────
    /** رقم آخر حركة «إغلاق» أو «حذف» لهالصندوق (0 = ما انغلق ولا انحذف). */
    fun boundary(book: Book): Int = list.lastOrNull { (it.type == MType.BOXCLOSE || it.type == MType.BOXDEL) && it.book == book }?.id ?: 0

    /** حركات الجلسة الحالية للصندوق (بعد آخر إغلاق/حذف)، بدون العلامات. */
    fun sessionMoves(book: Book): List<Movement> { val b = boundary(book); return list.filter { it.book == book && it.id > b && !it.isMarker } }

    fun sessions(book: Book): List<BoxSession> {
        val out = mutableListOf<BoxSession>()
        var cur = mutableListOf<Movement>()
        var n = 1
        for (m in list) {
            if (m.book != book) continue
            when (m.type) {
                MType.BOXCLOSE -> { out.add(BoxSession(book, n, m.time, cur)); cur = mutableListOf(); n++ }
                MType.BOXDEL -> { out.add(BoxSession(book, n, m.time, cur, deleted = true, carriedDeleted = m.note == CARRIED_DEL)); cur = mutableListOf(); n++ }
                MType.BOXNEW -> {}
                else -> cur.add(m)
            }
        }
        out.add(BoxSession(book, n, null, cur))
        return out
    }

    // ───────── حذف الصناديق (أرشفة: ما بتنمسح أي حركة) وإعادة الإنشاء ─────────
    /** الصندوق المدمج محذوف حالياً؟ (آخر علامة حذف/إنشاء) */
    fun isDeleted(book: Book): Boolean =
        list.lastOrNull { (it.type == MType.BOXDEL || it.type == MType.BOXNEW) && it.book == book && (book != Book.CUSTOM) }?.type == MType.BOXDEL

    fun customDeleted(box: String): Boolean {
        val k = Text.key(box)
        return list.lastOrNull { (it.type == MType.BOXDEL || it.type == MType.BOXNEW) && it.book == Book.CUSTOM && Text.key(it.box) == k }?.type == MType.BOXDEL
    }

    private fun bookOf(kind: String): Book? = when (kind) { "DEBT" -> Book.DEBT; "WASEL" -> Book.WASEL; "OIL" -> Book.OIL; "CUSTOM" -> Book.CUSTOM; else -> null }

    /** kind: DEBT / WASEL / OIL / CUSTOM (مع اسم الصندوق). carried = الحذف من يوم سابق (بيتسجّل بأول اليوم). */
    fun deleteBox(t: LocalDateTime, kind: String, boxIn: String, carried: Boolean): Outcome {
        val book = bookOf(kind) ?: return Outcome.Rejected("نوع صندوق غير معروف: $kind")
        if (book == Book.CUSTOM) {
            if (!validName(boxIn)) return Outcome.Rejected("اسم الصندوق فاضي")
            val box = customBoxes().firstOrNull { Text.key(it) == Text.key(boxIn) } ?: Text.clean(boxIn)
            if (customDeleted(box)) return Outcome.Rejected("صندوق «$box» محذوف أصلاً")
            return Outcome.Ok(add(t, Book.CUSTOM, MType.BOXDEL, box, 0, if (carried) CARRIED_DEL else "", box = box))
        }
        if (isDeleted(book)) return Outcome.Rejected("صندوق ${book.label} محذوف أصلاً")
        return Outcome.Ok(add(t, book, MType.BOXDEL, "صندوق ${book.label}", 0, if (carried) CARRIED_DEL else ""))
    }

    /** إعادة إنشاء صندوق محذوف (فاضي من الصفر). */
    fun restoreBox(t: LocalDateTime, kind: String, boxIn: String): Outcome {
        val book = bookOf(kind) ?: return Outcome.Rejected("نوع صندوق غير معروف: $kind")
        if (book == Book.CUSTOM) {
            val box = customBoxes().firstOrNull { Text.key(it) == Text.key(boxIn) } ?: return Outcome.Rejected("ما في صندوق «${Text.clean(boxIn)}» محذوف اليوم")
            if (!customDeleted(box)) return Outcome.Rejected("صندوق «$box» موجود أصلاً")
            return Outcome.Ok(add(t, Book.CUSTOM, MType.BOXNEW, box, 0, box = box))
        }
        if (!isDeleted(book)) return Outcome.Rejected("صندوق ${book.label} موجود أصلاً")
        return Outcome.Ok(add(t, book, MType.BOXNEW, "صندوق ${book.label}", 0))
    }

    /** حركات صندوق الديون بالفترة الحالية (بعد آخر حذف)، بدون العلامات. */
    fun debtMoves(): List<Movement> { val b = boundary(Book.DEBT); return list.filter { it.book == Book.DEBT && it.id > b && !it.isMarker } }

    fun closeBox(t: LocalDateTime, book: Book): Outcome {
        if (book != Book.CUSTOM && isDeleted(book)) return Outcome.Rejected("صندوق ${book.label} محذوف — أنشئه من جديد أولاً")
        if (book == Book.CUSTOM) return Outcome.Rejected("الصناديق الخاصة ما بتنغلق خلال اليوم — بتدخل بتقرير آخر اليوم")
        if (book == Book.DEBT) return Outcome.Rejected("صندوق الديون ما بينغلق — الأرصدة بتضل لآخر اليوم")
        val cur = sessionMoves(book)
        if (cur.none { it.type != MType.RENAME }) return Outcome.Rejected("صندوق ${book.label} فاضي — ما في شي يتسكّر")
        val number = sessions(book).last().number
        return Outcome.Ok(add(t, book, MType.BOXCLOSE, "صندوق ${book.label}", 0, number.toString()))
    }
    fun debtNames(): List<String> = names(Book.DEBT)
    fun waselNames(): List<String> = names(Book.WASEL)
    fun findDebtName(input: String): String? = debtNames().firstOrNull { Text.key(it) == Text.key(input) }
    fun findWaselName(input: String): String? = waselNames().firstOrNull { Text.key(it) == Text.key(input) }

    // ───────── الأرصدة ─────────
    fun balance(name: String): Long {
        val k = Text.key(name)
        var s = 0L
        val b = boundary(Book.DEBT)
        for (m in list) if (m.book == Book.DEBT && m.id > b && m.active && Text.key(m.name) == k) s = Math.addExact(s, m.amount)
        return s
    }

    fun waselTotal(name: String): Long {
        val k = Text.key(name)
        var s = 0L
        for (m in sessionMoves(Book.WASEL)) if ((m.type == MType.WASEL || m.type == MType.XFER) && m.active && Text.key(m.name) == k) s = Math.addExact(s, m.amount)
        return s
    }

    /** مجموع تسويات حساب الواصل الفعّالة (بالإشارة). */
    fun waselSettle(name: String): Long {
        val k = Text.key(name)
        var s = 0L
        for (m in sessionMoves(Book.WASEL)) if (m.type == MType.SETTLE && m.active && Text.key(m.name) == k) s = Math.addExact(s, m.amount)
        return s
    }

    /** الفرق الحالي لحساب الواصل = الواصل − الرئيسي + التسويات (موجب = زايد، سالب = ناقص). null إذا ما في حساب رئيسي. */
    fun waselDiff(name: String): Long? {
        val main = mainAccount(name) ?: return null
        return waselTotal(name) - main.amount + waselSettle(name)
    }

    /** الحساب الرئيسي الحالي = آخر قيد حساب رئيسي غير ملغى. */
    fun mainAccount(name: String): Movement? {
        val k = Text.key(name)
        return sessionMoves(Book.WASEL).lastOrNull { it.type == MType.MAIN && it.active && Text.key(it.name) == k }
    }

    /** مبيعات الزيت الفعّالة بالصندوق الحالي. */
    fun oilSales(): List<Movement> = sessionMoves(Book.OIL).filter { it.type == MType.OIL && it.active }
    fun oilPieces(): Int = oilSales().sumOf { it.qty }

    // ───────── العمليات ─────────
    private fun add(t: LocalDateTime, book: Book, type: MType, name: String, amount: Long, note: String = "", reverses: Int? = null, qty: Int = 1, userNote: String = "", box: String = "", since: String = "", link: Int? = null): Movement {
        val m = Movement(nextId++, t, book, type, name, amount, note, reverses, null, qty, userNote, box, since, link)
        list.add(m)
        return m
    }

    private fun validName(n: String) = Text.clean(n).isNotEmpty()
    private fun cleanNote(n: String) = Text.clean(n).take(MAX_NOTE)

    fun addDebt(t: LocalDateTime, name: String, amount: Long, note: String = "", userNote: String = ""): Outcome {
        if (!validName(name)) return Outcome.Rejected("الاسم فاضي")
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val display = findDebtName(name) ?: Text.clean(name)
        try { Math.addExact(balance(display), amount) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
        return Outcome.Ok(add(t, Book.DEBT, MType.DEBT, display, amount, note, userNote = cleanNote(userNote)))
    }

    /**
     * [credit] = سلوك v2.2: السداد الزائد بينسجّل كامل ومعه رصيد دائن للزبون (إلو مصاري).
     * false = السلوك القديم (v2.1 وقبل): المسدَّد بس، والزائد بالملاحظة — لازم يضل هيك عشان إعادة بناء سجلات قديمة تعطي نفس الأرصدة بالضبط.
     */
    fun pay(t: LocalDateTime, name: String, amount: Long, confirmed: Boolean, note: String = "", userNote: String = "", credit: Boolean = false): Outcome {
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val existing = findDebtName(name)
        val display = existing ?: if (credit && validName(name)) Text.clean(name) else return Outcome.Rejected("ما في حساب دين باسم «${Text.clean(name)}» اليوم")
        val bal = balance(display)
        if (credit && bal <= 0) {
            // v2.3: دفعة مقدّمة (حساب جديد أو رصيده صفر/دائن) = سداد مسجّل كامل ورصيد دائن لصاحب الحساب
            if (!confirmed) return Outcome.NeedsConfirm(
                (if (existing == null) "ما في حساب دين باسم «$display» اليوم (حساب جديد)." else "ما في دين على $display — ${Reports.balancePhrase(bal)}") +
                    "\nإذا أكّدت: بيتسجّل سداد ${Money.both(amount)}، وبيصير رصيد $display دائن ${Money.both(amount - bal)} (إلو مصاري عندك)."
            )
            try { Math.subtractExact(bal, amount) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
            val n = "دفعة مقدّمة ${Money.lira(amount)} — رصيد دائن"
            return Outcome.Ok(add(t, Book.DEBT, MType.PAY, display, -amount, listOf(note, n).filter { it.isNotEmpty() }.joinToString(" | "), userNote = cleanNote(userNote)))
        }
        if (bal <= 0) return Outcome.Rejected(
            if (bal == 0L) "ما في دين على $display — حسابه خالص ومطابق ✅" else "ما في دين على $display — رصيده دائن ${Money.both(-bal)}"
        )
        if (amount > bal && credit) {
            if (!confirmed) return Outcome.NeedsConfirm(
                "المبلغ ${Money.both(amount)} أكبر من رصيد $display ${Money.both(bal)}.\n" +
                    "إذا أكّدت: بيتسجّل السداد كامل ${Money.both(amount)}، وبيصير لـ$display رصيد دائن ${Money.both(amount - bal)} (إلو مصاري عندك)."
            )
            try { Math.subtractExact(bal, amount) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
            val n = "مدفوع ${Money.lira(amount)} — المسدَّد ${Money.lira(bal)} — الزائد ${Money.lira(amount - bal)} (رصيد دائن)"
            return Outcome.Ok(add(t, Book.DEBT, MType.PAY, display, -amount, listOf(note, n).filter { it.isNotEmpty() }.joinToString(" | "), userNote = cleanNote(userNote)))
        }
        if (amount > bal) {
            if (!confirmed) return Outcome.NeedsConfirm(
                "المبلغ ${Money.both(amount)} أكبر من رصيد $display ${Money.both(bal)}.\n" +
                    "إذا أكّدت: بيصير رصيده صفر، والزائد ${Money.both(amount - bal)} بينكتب بالملاحظة."
            )
            val n = "مدفوع ${Money.lira(amount)} — المسدَّد ${Money.lira(bal)} — الزائد ${Money.lira(amount - bal)}"
            return Outcome.Ok(add(t, Book.DEBT, MType.PAY, display, -bal, listOf(note, n).filter { it.isNotEmpty() }.joinToString(" | "), userNote = cleanNote(userNote)))
        }
        return Outcome.Ok(add(t, Book.DEBT, MType.PAY, display, -amount, note, userNote = cleanNote(userNote)))
    }

    /** فحص مسبق للإلغاء بدون تنفيذ: null = مسموح بلا تحذير، NeedsConfirm = مسموح مع تحذير، Rejected = ممنوع. */
    fun checkReverse(id: Int): Outcome? {
        val m = find(id) ?: return Outcome.Rejected("ما في حركة رقم $id اليوم")
        if (m.reversedBy != null) return Outcome.Rejected("الحركة #$id ملغاة من قبل (بالحركة #${m.reversedBy})")
        if (m.type == MType.REVERSAL) return Outcome.Rejected("الحركة #$id هي حركة إلغاء — إذا بدك ترجّع الأصل اكتب الأمر من جديد")
        if (m.type == MType.RENAME) return Outcome.Rejected("تعديل الاسم ما بينلغى — استعمل «عدل الاسم» من جديد")
        if (m.type == MType.BOXCLOSE) return Outcome.Rejected("إغلاق الصندوق ما بينلغى")
        if (m.type == MType.BOXDEL) return Outcome.Rejected("حذف الصندوق ما بينلغى — أنشئ الصندوق من جديد")
        if (m.type == MType.BOXNEW) return Outcome.Rejected("إنشاء الصندوق ما بينلغى")
        if (m.type == MType.CARRY) return Outcome.Rejected("الرصيد المرحّل ما بينلغى — إذا بدك تعدّله سجّل حركة (سداد أو دين)")
        xferPair(m)?.let { (out, inn) -> return checkPair(out, inn) }
        transfersFrom(m.id).firstOrNull()?.let { x ->
            val stuck = xferPair(x)?.let { (o, i) -> checkPair(o, i) is Outcome.Rejected } ?: true
            return Outcome.Rejected(
                if (stuck) "انحوّل من العملية #$id لحساب تاني (التحويل #${x.id})، والتحويل صار بصندوق مغلق أو محذوف فما بينلغى — سجّل التصحيح بحركة جديدة."
                else "انحوّل من العملية #$id لحساب تاني (التحويل #${x.id}) — الغي التحويل أولاً: الغي ${x.id}"
            )
        }
        if (m.book != Book.CUSTOM && m.id < boundary(m.book)) {
            return Outcome.Rejected("الحركة #$id بصندوق ${m.book.label} مغلق أو محذوف — ما بتنلغى. سجّل التصحيح بالصندوق الحالي.")
        }
        if (m.book == Book.CUSTOM && m.id < customBoundary(m.box)) {
            return Outcome.Rejected("الحركة #$id بصندوق «${m.box}» محذوف — ما بتنلغى. سجّل التصحيح بالصندوق الجديد.")
        }
        if (m.type == MType.MAIN) {
            val latest = mainAccount(m.name)
            if (latest == null || latest.id != m.id) return Outcome.Rejected("في حساب رئيسي أحدث لـ ${m.name} (#${latest?.id}) — الغيه هو أولاً")
        }
        if (m.book == Book.DEBT) {
            val newBal = balance(m.name) - m.amount
            if (newBal < 0) return Outcome.NeedsConfirm("إلغاء الحركة #$id رح يخلّي رصيد ${m.name} دائن ${Money.both(-newBal)} (يعني إلو مصاري).")
        }
        if (m.book == Book.CUSTOM && m.type == MType.LEDGER_UP) {
            val newBal = ledgerBalance(m.box, m.name) - m.amount
            if (newBal < 0) return Outcome.NeedsConfirm("إلغاء الحركة #$id رح يخلّي رصيد ${m.name} بصندوق «${m.box}» دائن ${Money.both(-newBal)}.")
        }
        return null
    }

    fun reverse(t: LocalDateTime, id: Int, confirmed: Boolean): Outcome {
        val check = checkReverse(id)
        if (check is Outcome.Rejected) return check
        if (check is Outcome.NeedsConfirm && !confirmed) return check
        val m = find(id)!!
        // التحويل بينلغى كامل (القيدين سوا) حتى ما يضيع مبلغ بالنص
        xferPair(m)?.let { (out, inn) ->
            val r1 = reverseNow(t, out) as Outcome.Ok
            val r2 = reverseNow(t, find(inn.id)!!) as Outcome.Ok
            return if (m.id == out.id) r1 else r2
        }
        return reverseNow(t, m)
    }

    // ───────── التحويل بين الحسابات ─────────
    /** قيود التحويل الفعّالة اللي طالعة من عملية. */
    fun transfersFrom(id: Int): List<Movement> = list.filter { it.type == MType.XFER && it.link == id && it.active }
    /** المبلغ اللي لسا ممكن ينحوّل من العملية. */
    fun transferRemaining(m: Movement): Long = m.amount + transfersFrom(m.id).sumOf { it.amount }

    /** (قيد التحويل، قيد الدين الجديد) إذا الحركة جزء من تحويل. */
    fun xferPair(m: Movement): Pair<Movement, Movement>? {
        if (m.type == MType.XFER) { val inn = list.firstOrNull { it.type == MType.DEBT && it.link == m.id } ?: return null; return m to inn }
        if (m.type == MType.DEBT && m.link != null) { val out = find(m.link) ?: return null; if (out.type == MType.XFER) return out to m }
        return null
    }

    private fun checkPair(out: Movement, inn: Movement): Outcome? {
        if (out.reversedBy != null || inn.reversedBy != null) return Outcome.Rejected("التحويل #${out.id} ملغى من قبل")
        transfersFrom(inn.id).firstOrNull()?.let { x -> return Outcome.Rejected("الدين #${inn.id} انحوّل منه لحساب تاني (التحويل #${x.id}) — الغي التحويل الأحدث أولاً: الغي ${x.id}") }
        if (out.book != Book.CUSTOM && out.id < boundary(out.book) || inn.id < boundary(Book.DEBT))
            return Outcome.Rejected("التحويل #${out.id} بصندوق مغلق أو محذوف — ما بينلغى. سجّل التصحيح بالصندوق الحالي.")
        val newBal = balance(inn.name) - inn.amount
        if (newBal < 0) return Outcome.NeedsConfirm("إلغاء التحويل #${out.id} رح يخلّي رصيد ${inn.name} دائن ${Money.both(-newBal)} (يعني إلو مصاري).")
        return null
    }

    /** فحص مسبق للتحويل: Ok(العملية الأصلية) أو Rejected. */
    fun checkTransfer(id: Int): Outcome {
        val m = find(id) ?: return Outcome.Rejected("ما في عملية رقم $id اليوم")
        if (m.reversedBy != null) return Outcome.Rejected("العملية #$id ملغاة — ما بتنحوّل")
        if (m.type != MType.DEBT && m.type != MType.CARRY && m.type != MType.WASEL || m.book == Book.CUSTOM)
            return Outcome.Rejected("العملية #$id (${m.type.label}) ما بتنحوّل — بنحوّل بس دين أو واصل")
        if (m.id < boundary(m.book)) return Outcome.Rejected("العملية #$id بصندوق ${m.book.label} مغلق أو محذوف — ما بتنحوّل")
        if (isDeleted(Book.DEBT)) return Outcome.Rejected("صندوق الديون محذوف — أنشئه من جديد أولاً")
        if (transferRemaining(m) <= 0) return Outcome.Rejected("العملية #$id انحوّلت كلها من قبل")
        return Outcome.Ok(m)
    }

    /** يحوّل [amount] من العملية [id] لدين على [targetIn]. confirmed = موافقة على رصيد دائن للمصدر. */
    fun transfer(t: LocalDateTime, id: Int, targetIn: String, amount: Long, note: String, confirmed: Boolean): Outcome {
        val c = checkTransfer(id)
        if (c !is Outcome.Ok) return c
        val m = c.movement
        if (!validName(targetIn)) return Outcome.Rejected("اسم الحساب فاضي")
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val rem = transferRemaining(m)
        if (amount > rem) return Outcome.Rejected("المبلغ ${Money.both(amount)} أكبر من الباقي بالعملية #$id (${Money.both(rem)})")
        val target = findDebtName(targetIn) ?: Text.clean(targetIn)
        if (m.book == Book.DEBT && Text.key(target) == Text.key(m.name)) return Outcome.Rejected("العملية #$id أصلاً على حساب $target")
        try { Math.addExact(balance(target), amount) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
        if (m.book == Book.DEBT && balance(m.name) - amount < 0 && !confirmed)
            return Outcome.NeedsConfirm("بعد التحويل بيصير رصيد ${m.name} دائن ${Money.both(amount - balance(m.name))} (لأنه سدّد قسم من قبل).")
        val un = cleanNote(note)
        val out = add(t, m.book, MType.XFER, m.name, -amount, "تحويل من #${m.id} إلى «$target»", userNote = un, link = m.id)
        add(t, Book.DEBT, MType.DEBT, target, amount, "محوّل من #${m.id} (${m.type.label} ${m.name})", userNote = un, link = out.id)
        return Outcome.Ok(out)
    }

    private fun reverseNow(t: LocalDateTime, m: Movement): Outcome {
        val rev = add(t, m.book, MType.REVERSAL, m.name, -m.amount, "إلغاء #${m.id} (${m.type.label})", reverses = m.id, qty = m.qty, box = m.box)
        val idx = list.indexOfFirst { it.id == m.id }
        list[idx] = list[idx].copy(reversedBy = rev.id)
        return Outcome.Ok(rev)
    }

    fun rename(t: LocalDateTime, old: String, new: String, confirmed: Boolean): Outcome {
        if (!validName(old) || !validName(new)) return Outcome.Rejected("الاسم فاضي")
        val from = findDebtName(old) ?: return Outcome.Rejected("ما في حساب دين باسم «${Text.clean(old)}» اليوم")
        val to = Text.clean(new)
        if (to == from) return Outcome.Rejected("الاسم نفسه")
        val target = debtNames().firstOrNull { Text.key(it) == Text.key(to) && it != from }
        val finalName: String
        if (target != null) {
            if (!confirmed) return Outcome.NeedsConfirm(
                "الاسم «$target» موجود ورصيده ${Money.both(balance(target))}.\n" +
                    "إذا أكّدت: بندمج حساب «$from» (${Money.both(balance(from))}) فيه."
            )
            try { Math.addExact(balance(target), balance(from)) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
            finalName = target
        } else finalName = to
        val k = Text.key(from)
        val b = boundary(Book.DEBT)
        for (i in list.indices) if (list[i].book == Book.DEBT && list[i].id > b && !list[i].isMarker && Text.key(list[i].name) == k) list[i] = list[i].copy(name = finalName)
        return Outcome.Ok(add(t, Book.DEBT, MType.RENAME, finalName, 0, if (target != null) "دمج من «$from»" else "من «$from»"))
    }

    fun addWasel(t: LocalDateTime, name: String, amount: Long, note: String = "", userNote: String = ""): Outcome {
        if (!validName(name)) return Outcome.Rejected("الاسم فاضي")
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val display = findWaselName(name) ?: Text.clean(name)
        try { Math.addExact(waselTotal(display), amount) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
        return Outcome.Ok(add(t, Book.WASEL, MType.WASEL, display, amount, note, userNote = cleanNote(userNote)))
    }

    fun setMain(t: LocalDateTime, name: String, amount: Long, note: String = ""): Outcome {
        if (!validName(name)) return Outcome.Rejected("الاسم فاضي")
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val display = findWaselName(name) ?: Text.clean(name)
        val old = mainAccount(display)
        val n = listOf(note, if (old != null) "بدل ${Money.lira(old.amount)}" else "").filter { it.isNotEmpty() }.joinToString(" | ")
        return Outcome.Ok(add(t, Book.WASEL, MType.MAIN, display, amount, n))
    }

    /** تسوية/إغلاق حساب واصل: حركة ظاهرة بتصفّر الفرق. الحركات الأصلية والحساب الرئيسي ما بيتغيّروا. */
    fun settleWasel(t: LocalDateTime, name: String, note: String = ""): Outcome {
        if (isDeleted(Book.WASEL)) return Outcome.Rejected("صندوق الواصل محذوف — أنشئه من جديد أولاً")
        val display = findWaselName(name) ?: return Outcome.Rejected("ما في حساب «${Text.clean(name)}» بصندوق الواصل اليوم")
        val diff = waselDiff(display) ?: return Outcome.Rejected("ما في حساب رئيسي لـ $display — ما في شي يتسكّر")
        if (diff == 0L) return Outcome.Rejected("حساب $display مطابق أصلاً — ما في فرق يتسكّر")
        return Outcome.Ok(add(t, Book.WASEL, MType.SETTLE, display, -diff, "", userNote = cleanNote(note)))
    }

    /** تسوية/إغلاق حساب دين: حركة ظاهرة بتصفّر الرصيد المتبقي (مو سداد — ما بتنحسب مقبوضات). الحركات الأصلية بتضل. */
    fun settleDebt(t: LocalDateTime, name: String, note: String = ""): Outcome {
        if (isDeleted(Book.DEBT)) return Outcome.Rejected("صندوق الديون محذوف — أنشئه من جديد أولاً")
        val display = findDebtName(name) ?: return Outcome.Rejected("ما في حساب دين باسم «${Text.clean(name)}» اليوم")
        val bal = balance(display)
        if (bal == 0L) return Outcome.Rejected("حساب $display خالص أصلاً — ما في شي يتسكّر")
        return Outcome.Ok(add(t, Book.DEBT, MType.SETTLE, display, -bal, "", userNote = cleanNote(note)))
    }

    /** نفس الفكرة لاسم داخل صندوق أسماء خاص. */
    fun settleLedger(t: LocalDateTime, box: String, name: String, note: String = ""): Outcome {
        val b = customBoxes().firstOrNull { Text.key(it) == Text.key(box) } ?: return Outcome.Rejected("ما في صندوق «${Text.clean(box)}» اليوم")
        if (customDeleted(b)) return Outcome.Rejected("صندوق «$b» محذوف — أنشئه من جديد أولاً")
        val display = ledgerNames(b).firstOrNull { Text.key(it) == Text.key(name) } ?: return Outcome.Rejected("ما في اسم «${Text.clean(name)}» بصندوق «$b» اليوم")
        val bal = ledgerBalance(b, display)
        if (bal == 0L) return Outcome.Rejected("حساب $display بصندوق «$b» خالص أصلاً — ما في شي يتسكّر")
        return Outcome.Ok(add(t, Book.CUSTOM, MType.SETTLE, display, -bal, "", userNote = cleanNote(note), box = b))
    }

    fun sellOil(t: LocalDateTime, item: String, price: Long, qty: Int = 1): Outcome {
        if (price <= 0) return Outcome.Rejected("سعر غير صالح")
        if (qty < 1) return Outcome.Rejected("العدد لازم يكون 1 أو أكثر")
        if (qty > MAX_QTY) return Outcome.Rejected("العدد كبير جداً ($qty)")
        val total = try { Math.multiplyExact(price, qty.toLong()) } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
        return Outcome.Ok(add(t, Book.OIL, MType.OIL, item, total, qty = qty))
    }

    // ───────── الصناديق الخاصة (نقد / أسماء / أصناف) ─────────
    // المبالغ بالحركات موقّعة: وارد وسلفة وبيع = موجب، مصروف وسداد = سالب. الإلغاء حركة عكسية.
    /** رقم آخر حذف لهالصندوق الخاص (0 = ما انحذف). */
    fun customBoundary(box: String): Int { val k = Text.key(box); return list.lastOrNull { it.book == Book.CUSTOM && it.type == MType.BOXDEL && Text.key(it.box) == k }?.id ?: 0 }
    /** حركات الصندوق الخاص بفترته الحالية (بعد آخر حذف)، بدون العلامات. */
    fun customMoves(box: String): List<Movement> { val k = Text.key(box); val b = customBoundary(box); return list.filter { it.book == Book.CUSTOM && it.id > b && !it.isMarker && Text.key(it.box) == k } }
    /** كل حركات الصندوق الخاص بكل فتراته (للتقرير)، مع العلامات. */
    fun customAll(box: String): List<Movement> { val k = Text.key(box); return list.filter { it.book == Book.CUSTOM && Text.key(it.box) == k } }
    /** فترات الصندوق الخاص: كل فترة = (حركاتها، علامة الحذف اللي أنهتها أو null). */
    fun customEpochs(box: String): List<Pair<List<Movement>, Movement?>> {
        val out = mutableListOf<Pair<List<Movement>, Movement?>>()
        var cur = mutableListOf<Movement>()
        for (m in customAll(box)) when (m.type) {
            MType.BOXDEL -> { out.add(cur to m); cur = mutableListOf() }
            MType.BOXNEW -> {}
            else -> cur.add(m)
        }
        out.add(cur to null)
        return out
    }
    fun customBoxes(): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (m in list) if (m.book == Book.CUSTOM) seen.putIfAbsent(Text.key(m.box), m.box)
        return seen.values.toList()
    }
    fun cashBalance(box: String): Long = customMoves(box).filter { it.active }.sumOf { it.amount }
    private fun isLedgerType(t: MType) = t == MType.LEDGER_UP || t == MType.LEDGER_DOWN || t == MType.CARRY || t == MType.SETTLE
    fun ledgerNames(box: String): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (m in customMoves(box)) if (isLedgerType(m.type)) seen.putIfAbsent(Text.key(m.name), m.name)
        return seen.values.toList()
    }
    fun ledgerBalance(box: String, name: String): Long {
        val k = Text.key(name)
        return customMoves(box).filter { it.active && Text.key(it.name) == k && isLedgerType(it.type) }.sumOf { it.amount }
    }

    /**
     * kind: IN / OUT (نقد) · UP / DOWN (أسماء) · SALE (أصناف؛ amount = سعر القطعة).
     * amount دايماً موجب هون؛ الإشارة بتنحط حسب النوع.
     */
    fun addCustom(t: LocalDateTime, boxIn: String, kind: String, nameIn: String, amount: Long, qty: Int, userNote: String, confirmed: Boolean, credit: Boolean = false): Outcome {
        if (!validName(boxIn)) return Outcome.Rejected("اسم الصندوق فاضي")
        if (amount <= 0) return Outcome.Rejected("المبلغ لازم يكون أكبر من صفر")
        val box = customBoxes().firstOrNull { Text.key(it) == Text.key(boxIn) } ?: Text.clean(boxIn)
        val un = cleanNote(userNote)
        try {
            return when (kind) {
                "IN" -> { Math.addExact(cashBalance(box), amount); Outcome.Ok(add(t, Book.CUSTOM, MType.CASH_IN, box, amount, userNote = un, box = box)) }
                "OUT" -> { Math.subtractExact(cashBalance(box), amount); Outcome.Ok(add(t, Book.CUSTOM, MType.CASH_OUT, box, -amount, userNote = un, box = box)) }
                "UP" -> {
                    if (!validName(nameIn)) return Outcome.Rejected("الاسم فاضي")
                    val display = ledgerNames(box).firstOrNull { Text.key(it) == Text.key(nameIn) } ?: Text.clean(nameIn)
                    Math.addExact(ledgerBalance(box, display), amount)
                    Outcome.Ok(add(t, Book.CUSTOM, MType.LEDGER_UP, display, amount, userNote = un, box = box))
                }
                "DOWN" -> {
                    val existing = ledgerNames(box).firstOrNull { Text.key(it) == Text.key(nameIn) }
                    val display = existing ?: if (credit && validName(nameIn)) Text.clean(nameIn) else return Outcome.Rejected("ما في حساب باسم «${Text.clean(nameIn)}» بصندوق «$box» اليوم")
                    val bal = ledgerBalance(box, display)
                    if (credit && (bal <= 0 || amount > bal)) {
                        // v2.3: سداد زائد أو دفعة مقدّمة بصندوق أسماء = سداد كامل + رصيد دائن (دايماً بعد تأكيد)
                        if (!confirmed) return Outcome.NeedsConfirm(
                            (if (existing == null) "ما في حساب باسم «$display» بصندوق «$box» اليوم (حساب جديد)."
                            else if (bal <= 0) "ما في رصيد على $display بصندوق «$box» — ${Reports.balancePhrase(bal)}."
                            else "المبلغ ${Money.both(amount)} أكبر من رصيد $display ${Money.both(bal)}.") +
                                "\nإذا أكّدت: بيتسجّل السداد كامل ${Money.both(amount)}، وبيصير رصيد $display دائن ${Money.both(amount - bal)} (إلو مصاري عندك)."
                        )
                        Math.subtractExact(bal, amount)
                        val n = if (bal > 0) "مدفوع ${Money.lira(amount)} — المسدَّد ${Money.lira(bal)} — الزائد ${Money.lira(amount - bal)} (رصيد دائن)" else "دفعة مقدّمة ${Money.lira(amount)} — رصيد دائن"
                        return Outcome.Ok(add(t, Book.CUSTOM, MType.LEDGER_DOWN, display, -amount, n, userNote = un, box = box))
                    }
                    if (bal <= 0) return Outcome.Rejected(if (bal == 0L) "ما في رصيد على $display بصندوق «$box» — خالص ✅" else "رصيد $display دائن ${Money.both(-bal)}")
                    if (amount > bal) {
                        if (!confirmed) return Outcome.NeedsConfirm(
                            "المبلغ ${Money.both(amount)} أكبر من رصيد $display ${Money.both(bal)}.\nإذا أكّدت: بيصير رصيده صفر، والزائد ${Money.both(amount - bal)} بينكتب بالملاحظة."
                        )
                        val n = "مدفوع ${Money.lira(amount)} — المسدَّد ${Money.lira(bal)} — الزائد ${Money.lira(amount - bal)}"
                        return Outcome.Ok(add(t, Book.CUSTOM, MType.LEDGER_DOWN, display, -bal, n, userNote = un, box = box))
                    }
                    Outcome.Ok(add(t, Book.CUSTOM, MType.LEDGER_DOWN, display, -amount, userNote = un, box = box))
                }
                "SALE" -> {
                    if (!validName(nameIn)) return Outcome.Rejected("اسم الصنف فاضي")
                    if (qty < 1) return Outcome.Rejected("العدد لازم يكون 1 أو أكثر")
                    if (qty > MAX_QTY) return Outcome.Rejected("العدد كبير جداً ($qty)")
                    val total = Math.multiplyExact(amount, qty.toLong())
                    Outcome.Ok(add(t, Book.CUSTOM, MType.ITEM_SALE, Text.clean(nameIn), total, qty = qty, userNote = un, box = box))
                }
                else -> Outcome.Rejected("نوع حركة غير معروف: $kind")
            }
        } catch (e: ArithmeticException) { return Outcome.Rejected("المبلغ كبير جداً") }
    }

    // ───────── ترحيل الأرصدة (اختياري؛ الافتراضي دايماً يوم من الصفر) ─────────
    /** kind: DEBT (دين على اسم) أو NAMES (رصيد اسم بدفتر أسماء خاص، box = اسم الدفتر). since = تاريخ آخر حركة. */
    fun carry(t: LocalDateTime, kind: String, boxIn: String, nameIn: String, amount: Long, since: String): Outcome {
        if (amount <= 0) return Outcome.Rejected("الرصيد المرحّل لازم يكون أكبر من صفر")
        if (!validName(nameIn)) return Outcome.Rejected("الاسم فاضي")
        val note = "مرحّل — آخر حركة $since"
        return when (kind) {
            "DEBT" -> {
                if (isDeleted(Book.DEBT)) return Outcome.Rejected("صندوق الديون محذوف")
                val display = Text.clean(nameIn)
                if (findDebtName(display) != null) return Outcome.Rejected("الاسم «$display» موجود أصلاً اليوم")
                Outcome.Ok(add(t, Book.DEBT, MType.CARRY, display, amount, note, since = since))
            }
            "NAMES" -> {
                val box = customBoxes().firstOrNull { Text.key(it) == Text.key(boxIn) } ?: Text.clean(boxIn)
                val display = Text.clean(nameIn)
                if (ledgerNames(box).any { Text.key(it) == Text.key(display) }) return Outcome.Rejected("الاسم «$display» موجود أصلاً بصندوق «$box»")
                Outcome.Ok(add(t, Book.CUSTOM, MType.CARRY, display, amount, note, box = box, since = since))
            }
            else -> Outcome.Rejected("نوع ترحيل غير معروف: $kind")
        }
    }

    /** آخر تاريخ نشاط على حساب دين: اليوم إذا صار عليه دين/سداد، وإلا تاريخ الرصيد المرحّل. */
    fun lastActivity(name: String): java.time.LocalDate? {
        val k = Text.key(name)
        val mine = debtMoves().filter { Text.key(it.name) == k && it.active }
        mine.lastOrNull { it.type == MType.DEBT || it.type == MType.PAY }?.let { return it.time.toLocalDate() }
        return mine.firstOrNull { it.type == MType.CARRY }?.since?.let { try { java.time.LocalDate.parse(it) } catch (_: Exception) { null } }
    }

    /** أسماء الديون المرحّلة اللي لسا عليها رصيد ومرّ عليها >= days يوم بدون حركة. (اسم، رصيد، أيام) */
    fun lateDebts(today: java.time.LocalDate, days: Int): List<Triple<String, Long, Long>> {
        val carried = debtMoves().filter { it.type == MType.CARRY }.map { Text.key(it.name) }.toSet()
        return debtNames().filter { Text.key(it) in carried }.mapNotNull { n ->
            val bal = balance(n)
            val last = lastActivity(n) ?: return@mapNotNull null
            val age = java.time.temporal.ChronoUnit.DAYS.between(last, today)
            if (bal > 0 && age >= days) Triple(n, bal, age) else null
        }.sortedByDescending { it.third }
    }

    /** لقطة الأرصدة اللي ممكن تنرحّل للصباح: (نوع، دفتر، اسم، رصيد، آخر نشاط). بس الأرصدة الموجبة. */
    fun carryItems(todayFallback: java.time.LocalDate): List<List<String>> {
        val out = mutableListOf<List<String>>()
        if (!isDeleted(Book.DEBT)) for (n in debtNames()) {
            val b = balance(n)
            if (b > 0) out.add(listOf("DEBT", "", n, b.toString(), (lastActivity(n) ?: todayFallback).toString()))
            // رصيد دائن (إلو مصاري عندنا): ما بينرحّل بس بنذكّر فيه
            if (b < 0) out.add(listOf("CREDIT", "", n, (-b).toString(), (lastActivity(n) ?: todayFallback).toString()))
        }
        for (box in customBoxes()) {
            if (customDeleted(box)) continue
            val moves = customMoves(box)
            if (moves.none { isLedgerType(it.type) }) continue
            for (n in ledgerNames(box)) {
                val b = ledgerBalance(box, n)
                if (b == 0L) continue
                val k = Text.key(n)
                val lastMove = moves.lastOrNull { it.active && Text.key(it.name) == k && it.type != MType.CARRY }?.time?.toLocalDate()
                val cs = moves.firstOrNull { it.type == MType.CARRY && Text.key(it.name) == k }?.since?.let { try { java.time.LocalDate.parse(it) } catch (_: Exception) { null } }
                val last = (lastMove ?: cs ?: todayFallback).toString()
                if (b > 0) out.add(listOf("NAMES", box, n, b.toString(), last))
                // رصيد دائن بدفتر أسماء (إلو مصاري عندنا): ما بينرحّل بس بنذكّر فيه عند الإغلاق (v2.3)، وآخر نشاط محسوب متل الديون (v2.4)
                if (b < 0) out.add(listOf("CREDIT", box, n, (-b).toString(), last))
            }
        }
        return out
    }

    // ───────── فحص ذاتي لسلامة الحسابات ─────────
    /** مشاكل بالحركات نفسها (قائمة فاضية = سليم). */
    fun selfCheck(): List<String> {
        val bad = mutableListOf<String>()
        var prev = 0
        for (m in list) {
            if (m.id <= prev) bad.add("ترقيم الحركات غير متسلسل عند #${m.id}")
            prev = m.id
            val ok = when (m.type) {
                MType.DEBT, MType.WASEL, MType.MAIN, MType.OIL, MType.CASH_IN, MType.LEDGER_UP, MType.ITEM_SALE, MType.CARRY -> m.amount > 0
                MType.PAY, MType.CASH_OUT, MType.LEDGER_DOWN, MType.XFER -> m.amount < 0
                MType.RENAME, MType.BOXCLOSE, MType.BOXDEL, MType.BOXNEW -> m.amount == 0L
                MType.REVERSAL, MType.SETTLE -> m.amount != 0L
            }
            if (!ok) bad.add("إشارة/قيمة المبلغ غير منطقية بالحركة #${m.id} (${m.type.label}: ${m.amount})")
            if (m.type == MType.REVERSAL) {
                val o = m.reverses?.let { find(it) }
                if (o == null) bad.add("حركة الإلغاء #${m.id} بتشير لحركة مو موجودة")
                else {
                    if (o.reversedBy != m.id) bad.add("الحركة #${o.id} مو مربوطة بإلغائها #${m.id}")
                    if (o.amount + m.amount != 0L) bad.add("مبلغ الإلغاء #${m.id} ما بيعاكس مبلغ الأصل #${o.id}")
                }
            }
            if (m.type == MType.XFER) {
                val inn = list.firstOrNull { it.type == MType.DEBT && it.link == m.id }
                val src = m.link?.let { find(it) }
                if (inn == null || inn.amount != -m.amount) bad.add("التحويل #${m.id} مو مربوط بقيد دين صحيح")
                else if ((inn.reversedBy == null) != (m.reversedBy == null)) bad.add("التحويل #${m.id} ملغى من جهة وحدة بس")
                if (src == null) bad.add("التحويل #${m.id} بيشير لعملية مو موجودة")
            }
            if (m.reversedBy != null) {
                val r = find(m.reversedBy)
                if (r == null || r.type != MType.REVERSAL || r.reverses != m.id) bad.add("الحركة #${m.id} معلّمة ملغاة بدون إلغاء صحيح")
            }
        }
        // حالة الصناديق المحذوفة: ما في حذف مكرر ولا إعادة إنشاء بدون حذف ولا حركة بصندوق محذوف
        val deletedState = HashMap<String, Boolean>()
        for (m in list) {
            val key = if (m.book == Book.CUSTOM) "C:" + Text.key(m.box) else m.book.name
            val wasDeleted = deletedState[key] == true
            when (m.type) {
                MType.BOXDEL -> { if (wasDeleted) bad.add("حذف مكرر للصندوق عند #${m.id}"); deletedState[key] = true }
                MType.BOXNEW -> { if (!wasDeleted) bad.add("إعادة إنشاء بدون حذف عند #${m.id}"); deletedState[key] = false }
                else -> if (wasDeleted && !m.isMarker) bad.add("الحركة #${m.id} مسجّلة بصندوق محذوف")
            }
        }
        // الرصيد = مجموع الحركات الفعّالة (حسابان بمسارين مختلفين: بالاسم، ومن القائمة الخام بعد آخر حذف)
        val byName = debtNames().sumOf { balance(it) }
        val lastDel = list.lastOrNull { it.type == MType.BOXDEL && it.book == Book.DEBT }?.id ?: 0
        val direct = list.filter { it.book == Book.DEBT && it.id > lastDel && !it.isMarker && it.active }.sumOf { it.amount }
        if (byName != direct) bad.add("مجموع أرصدة الديون ($byName) ≠ مجموع حركاتها ($direct)")
        for (box in customBoxes()) {
            val act = customMoves(box).filter { it.active }
            val led = ledgerNames(box).sumOf { ledgerBalance(box, it) }
            val ledDirect = act.filter { isLedgerType(it.type) }.sumOf { it.amount }
            if (led != ledDirect) bad.add("مجموع أرصدة أسماء صندوق «$box» ($led) ≠ مجموع حركاتها ($ledDirect)")
        }
        return bad
    }

    /** الإلغاء بيسجّل بصمة الحركة (اسمها ومبلغها): إذا تغيّرت أرقام الحركات بسبب سطر تالف بالسجل، ما بنلغي حركة شخص تاني بصمت. */
    private fun revChecked(e: Event): Outcome {
        val id = e.long(0).toInt()
        if (e.args.size >= 4) {
            val m = find(id)
            if (m == null || Text.key(m.name) != Text.key(e.arg(2)) || m.amount.toString() != e.arg(3))
                return Outcome.Rejected("الحركة #$id ما بتطابق بصمة الإلغاء المسجّلة (غالباً سجل تالف)")
        }
        return reverse(e.time, id, e.bool(1))
    }

    /** التحويل بيسجّل بصمة العملية الأصلية (اسم ومبلغ) متل الإلغاء. */
    private fun xferChecked(e: Event): Outcome {
        val id = e.long(0).toInt()
        val m = find(id)
        if (m == null || Text.key(m.name) != Text.key(e.arg(5)) || m.amount.toString() != e.arg(6))
            return Outcome.Rejected("العملية #$id ما بتطابق بصمة التحويل المسجّلة (غالباً سجل تالف)")
        return transfer(e.time, id, e.arg(1), e.long(2), e.arg(3), e.bool(4))
    }

    // ───────── تطبيق حدث من السجل (نفس المسار للتشغيل الحي وإعادة البناء) ─────────
    fun apply(e: Event): Outcome = when (e.op) {
        Event.DEBT -> addDebt(e.time, e.arg(0), e.long(1), e.arg(2), e.arg(3))
        Event.PAY -> pay(e.time, e.arg(0), e.long(1), e.bool(2), e.arg(3), e.arg(4), credit = e.arg(5) == "C")
        Event.REV -> revChecked(e)
        Event.REN -> rename(e.time, e.arg(0), e.arg(1), e.bool(2))
        Event.WASEL -> addWasel(e.time, e.arg(0), e.long(1), e.arg(2), e.arg(3))
        Event.MAIN -> setMain(e.time, e.arg(0), e.long(1), e.arg(2))
        Event.SETTLE -> when (e.arg(2)) {
            "D" -> settleDebt(e.time, e.arg(0), e.arg(1))
            "L" -> settleLedger(e.time, e.arg(3), e.arg(0), e.arg(1))
            else -> settleWasel(e.time, e.arg(0), e.arg(1))   // القديم/الواصل: (اسم، ملاحظة)
        }
        Event.OIL -> sellOil(e.time, e.arg(0), e.long(1), e.arg(2).toIntOrNull() ?: 1)
        Event.BDEL -> deleteBox(e.time, e.arg(0), e.arg(1), e.bool(2))
        Event.BNEW -> restoreBox(e.time, e.arg(0), e.arg(1))
        Event.CARRY -> carry(e.time, e.arg(0), e.arg(1), e.arg(2), e.long(3), e.arg(4))
        Event.CBOX -> addCustom(e.time, e.arg(0), e.arg(1), e.arg(2), e.long(3), e.arg(4).toIntOrNull() ?: 1, e.arg(5), e.bool(6), credit = e.arg(7) == "C")
        Event.XFER -> xferChecked(e)
        Event.BOX -> closeBox(e.time, if (e.arg(0) == "OIL") Book.OIL else if (e.arg(0) == "WASEL") Book.WASEL else Book.DEBT)
        else -> Outcome.Rejected("حدث غير معروف: ${e.op}")
    }

    companion object { const val MAX_QTY = 999; const val MAX_NOTE = 100; const val CARRIED_DEL = "من يوم سابق" }
}
