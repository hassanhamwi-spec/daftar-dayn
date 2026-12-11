package org.daftardayn.app.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** كل الكشوفات والتقارير دوال نقية: تأخذ اليوم وترجع نص. لا تغيّر شيئاً، ويمكن طلبها أي عدد من المرات. */
object Reports {
    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    private val DHM = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    const val LINE = "────────────"

    fun hm(t: LocalDateTime): String = t.format(HM)
    fun dhm(t: LocalDateTime): String = t.format(DHM)
    fun date(day: Day): String = day.openedAt.toLocalDate().toString()

    /** عدّ بالعربي: 1 حركة، 2 حركتين، 3-10 حركات، 11+ حركة. */
    fun count(n: Int, one: String, two: String, many: String): String = when {
        n == 1 -> "1 $one"
        n == 2 -> two
        n in 3..10 -> "$n $many"
        else -> "$n $one"
    }
    fun moves(n: Int) = count(n, "حركة", "حركتين", "حركات")
    fun pieces(n: Int) = count(n, "قطعة", "قطعتين", "قطع")

    private fun signed(l: Long): String = (if (l > 0) "+" else "") + Money.both(l)

    /** حالة الرصيد بالكلمات. */
    fun balancePhrase(bal: Long): String = when {
        bal > 0 -> "الرصيد: ${Money.both(bal)}"
        bal == 0L -> "خالص ومطابق ✅"
        else -> "رصيد دائن (إلو): ${Money.both(-bal)}"
    }

    private fun shortPhrase(bal: Long): String = when {
        bal > 0 -> Money.both(bal)
        bal == 0L -> "خالص ومطابق ✅"
        else -> "رصيد دائن ${Money.both(-bal)}"
    }

    /** تظهر بالكشوفات والتقرير؟ الملغاة (الأصل + حركة الإلغاء) ما بتظهر؛ نسخة التدقيق الداخلية (audit) بتعرض كل شي. */
    fun shown(m: Movement, audit: Boolean = false): Boolean = audit || (m.reversedBy == null && m.type != MType.REVERSAL)

    private fun bookWord(b: Book) = if (b == Book.OIL) "الزيت" else "الواصل"

    /** سطر حركة واحدة بالكشف المفصل. */
    fun moveLine(m: Movement, withBook: Boolean = false): String {
        val sb = StringBuilder()
        sb.append("#").append(m.id).append(" · ").append(hm(m.time)).append(" · ")
        if (withBook && !m.isMarker) sb.append(if (m.book == Book.CUSTOM) "🗃️ " + m.box else m.book.label).append(" · ")
        when (m.type) {
            MType.DEBT, MType.PAY -> sb.append(m.type.label).append(" ").append(signed(m.amount))
            MType.REVERSAL -> sb.append("إلغاء #").append(m.reverses).append(" ").append(signed(m.amount))
            MType.RENAME -> sb.append(m.type.label)
            MType.WASEL, MType.MAIN -> sb.append(m.type.label).append(" ").append(Money.both(m.amount))
            MType.SETTLE -> {
                sb.append("🧾 تسوية (إغلاق حساب) — ")
                if (m.book == Book.WASEL) sb.append(if (m.amount < 0) "زايد " else "ناقص ")
                else sb.append(if (m.amount < 0) "أُسقط المتبقي " else "أُغلق رصيد دائن ")
                sb.append(Money.both(Math.abs(m.amount)))
            }
            MType.OIL -> {
                sb.append(m.name)
                if (m.qty > 1) sb.append(" × ").append(m.qty)
                sb.append(" ").append(Money.both(m.amount))
            }
            MType.CASH_IN, MType.CASH_OUT, MType.LEDGER_UP, MType.LEDGER_DOWN -> sb.append(m.type.label).append(" ").append(signed(m.amount))
            MType.ITEM_SALE -> {
                sb.append(m.name)
                if (m.qty > 1) sb.append(" × ").append(m.qty)
                sb.append(" ").append(Money.both(m.amount))
            }
            MType.BOXCLOSE -> sb.append("📦 إغلاق صندوق ").append(bookWord(m.book)).append(" رقم ").append(m.note)
            MType.BOXDEL -> sb.append("🗑️ حذف (أرشفة) ").append(if (m.book == Book.CUSTOM) "صندوق «${m.box}»" else m.name).append(if (m.note == Day.CARRIED_DEL) " (من يوم سابق)" else "")
            MType.BOXNEW -> sb.append("🆕 إعادة إنشاء ").append(if (m.book == Book.CUSTOM) "صندوق «${m.box}»" else m.name)
            MType.CARRY -> sb.append("↪ رصيد مرحّل ").append(Money.both(m.amount))
            MType.XFER -> sb.append("🔁 تحويل ").append(signed(m.amount))
        }
        if (withBook && !m.isMarker && m.type != MType.OIL && m.type != MType.ITEM_SALE && m.type != MType.CASH_IN && m.type != MType.CASH_OUT && !(m.type == MType.REVERSAL && m.book == Book.CUSTOM && m.name == m.box)) sb.append(" · ").append(m.name)
        if (m.note.isNotEmpty() && m.type != MType.REVERSAL && !m.isMarker) sb.append(" — ").append(m.note)
        if (m.userNote.isNotEmpty()) sb.append(" (").append(m.userNote).append(")")
        if (m.reversedBy != null) sb.append("  ⟵ ملغاة بـ #").append(m.reversedBy)
        return sb.toString()
    }

    private fun header(title: String, day: Day, closedAt: LocalDateTime? = null): String {
        val status = if (closedAt == null) "مفتوح من ${hm(day.openedAt)}" else "أُغلق ${dhm(closedAt)}"
        return "$title\nيوم ${date(day)} ($status)"
    }

    // ───────── كشف شخص ─────────
    fun personDetailed(day: Day, name: String): String {
        val k = Text.key(name)
        val moves = day.debtMoves().filter { shown(it) && Text.key(it.name) == k }
        val sb = StringBuilder(header("📄 كشف حساب مفصل — $name", day)).append("\n").append(LINE).append("\n")
        moves.forEach { sb.append(moveLine(it)).append("\n") }
        sb.append(LINE).append("\n").append(balancePhrase(day.balance(name)))
        return sb.toString()
    }

    fun personShort(day: Day, name: String): String {
        val bal = day.balance(name)
        val k = Text.key(name)
        val active = day.debtMoves().filter { it.active && Text.key(it.name) == k }
        val debts = active.filter { it.type == MType.DEBT }.sumOf { it.amount }
        val carried = active.filter { it.type == MType.CARRY }.sumOf { it.amount }
        val paid = -active.filter { it.type == MType.PAY }.sumOf { it.amount }
        val settle = active.filter { it.type == MType.SETTLE }.sumOf { it.amount }
        val moved = -active.filter { it.type == MType.XFER }.sumOf { it.amount }
        return "📋 كشف مختصر — $name\nيوم ${date(day)}\n" +
            (if (carried > 0) "رصيد مرحّل: ${Money.both(carried)}\n" else "") + "مجموع الدين: ${Money.both(debts)}\nمجموع السداد: ${Money.both(paid)}\n" +
            (if (moved != 0L) "محوّل لحساب تاني: ${Money.both(moved)}\n" else "") +
            (if (settle != 0L) "تسوية (إغلاق حساب): ${if (settle < 0) "أُسقط " else "أُغلق دائن "}${Money.both(Math.abs(settle))}\n" else "") + "$LINE\n${balancePhrase(bal)}"
    }


    // ───────── القالب الرسمي (للنسخ / المشاركة / الطباعة) ─────────
    private const val FLINE = "━━━━━━━━━━━━━━"
    const val DEFAULT_STATION = "اسم المحل"
    /** الاسم اللي بيطلع برأس الكشوفات الرسمية: بيتغيّر من ⚙️ «اسم المحل» (التطبيق بيحمّله عند الإقلاع). */
    @Volatile var station: String = DEFAULT_STATION

    private fun formalHead(title: String, now: LocalDateTime, to: String? = null): String {
        val sb = StringBuilder()
        sb.append(station).append("\n").append(FLINE).append("\n").append(title).append("\n")
        if (to != null) sb.append("السيد/ة: ").append(to).append("\n")
        sb.append("التاريخ: ").append(now.toLocalDate()).append("   الوقت: ").append(hm(now)).append("\n").append(FLINE).append("\n")
        return sb.toString()
    }

    /** سطر سعر الصرف للتقارير: الوضع الافتراضي بنفس نص الإصدارات السابقة. null = عملة وحدة (ما في سعر). */
    private fun rateLine(): String? = when {
        Money.isDefaultPair -> "سعر الصرف: ${Money.lira(Money.rate)} = 1$"
        Money.hasSecond -> "سعر الصرف: ${Money.rateText()}"
        else -> null
    }
    /** سطر عملة اليوم بالتقارير (بيطلع بس إذا الملف غير ليرة+دولار). */
    private fun currencyLine(): String? =
        if (Money.isDefaultPair) null else "عملة اليوم: ${Money.main.nameAr}" + (Money.second?.let { " — الثانية: ${it.nameAr}" } ?: " (عملة وحدة)")
    private fun currencyBlock(): String = listOfNotNull(currencyLine(), rateLine()).joinToString("") { it + "\n" }

    private fun formalFoot(): String =
        FLINE + "\n" + (if (Money.isDefaultPair) "سعر الصرف المعتمد: 1$ = " + String.format(java.util.Locale.US, "%,d", Money.rate) + " ل.ل" else (listOfNotNull(currencyLine(), Money.rateText()?.let { "سعر الصرف المعتمد: $it" }).joinToString("\n"))) + "\nمع خالص التحية والتقدير\n" + station + (Brand.footer()?.let { "\n" + it } ?: "")

    /** كشف حساب شخص بالقالب الرسمي. short = بدون تفاصيل الحركات. الملغاة ما بتظهر. */
    fun formalPerson(day: Day, name: String, short: Boolean, now: LocalDateTime): String {
        val k = Text.key(name)
        val shownMoves = day.debtMoves().filter { shown(it) && it.type != MType.RENAME && Text.key(it.name) == k }
        val active = day.debtMoves().filter { it.active && Text.key(it.name) == k }
        val debts = active.filter { it.type == MType.DEBT }.sumOf { it.amount }
        val carriedF = active.filter { it.type == MType.CARRY }.sumOf { it.amount }
        val paid = -active.filter { it.type == MType.PAY }.sumOf { it.amount }
        val settleF = active.filter { it.type == MType.SETTLE }.sumOf { it.amount }
        val movedF = -active.filter { it.type == MType.XFER }.sumOf { it.amount }
        val bal = day.balance(name)
        val sb = StringBuilder(formalHead(if (short) "كشف حساب (مختصر)" else "كشف حساب مفصّل", now, name))
        if (!short) {
            sb.append("الحركات:\n")
            if (shownMoves.isEmpty()) sb.append("لا يوجد حركات.\n")
            shownMoves.forEachIndexed { i, m ->
                val what = if (m.type == MType.PAY) "سداد" else if (m.type == MType.DEBT) "دين" else if (m.type == MType.SETTLE) "تسوية (إغلاق حساب)" else if (m.type == MType.XFER) "تحويل لحساب آخر" else m.type.label // مرحّل: «رصيد مرحّل»
                val amount = Money.both(if (m.type == MType.PAY || m.type == MType.XFER) -m.amount else if (m.type == MType.SETTLE) Math.abs(m.amount) else m.amount)
                sb.append(i + 1).append(") ").append(hm(m.time)).append(" — ").append(what).append(": ").append(amount)
                if (m.note.isNotEmpty() && m.type != MType.REVERSAL) sb.append(" — ").append(m.note)
                if (m.userNote.isNotEmpty()) sb.append(" (").append(m.userNote).append(")")
                sb.append("\n")
            }
            sb.append(FLINE).append("\n")
        }
        if (carriedF > 0) sb.append("رصيد مرحّل من قبل: ").append(Money.both(carriedF)).append("\n")
        sb.append("إجمالي الدين: ").append(Money.both(debts)).append("\n")
        sb.append("إجمالي المسدَّد: ").append(Money.both(paid)).append("\n")
        if (movedF != 0L) sb.append("محوّل لحساب آخر: ").append(Money.both(movedF)).append("\n")
        if (settleF != 0L) sb.append("تسوية (إغلاق حساب): ").append(if (settleF < 0) "أُسقط " else "أُغلق دائن ").append(Money.both(Math.abs(settleF))).append("\n")
        sb.append(when {
            bal > 0 -> "الرصيد المستحق: " + Money.both(bal)
            bal == 0L -> "الحساب خالص ومطابق"
            else -> "رصيد دائن لصالحكم: " + Money.both(-bal)
        }).append("\n")
        sb.append(formalFoot())
        return sb.toString()
    }

    /** أي كشف آخر (كل الديون، صندوق الزيت/الواصل) بنفس الرأس والتذييل الرسمي. */
    fun formalWrap(title: String, body: String, now: LocalDateTime): String =
        formalHead(title, now) + body.trimEnd() + "\n" + formalFoot()

    // ───────── كشف كل الديون ─────────
    private fun debtBody(day: Day): String = debtBodyIn(day.debtMoves().filter { true }, "ما في ديون اليوم.")

    private fun debtBodyIn(moves: List<Movement>, emptyText: String): String {
        val seen = LinkedHashMap<String, String>()
        for (m in moves) seen.putIfAbsent(Text.key(m.name), m.name)
        val names = seen.values.toList()
        if (names.isEmpty()) return emptyText
        val sb = StringBuilder()
        var outstanding = 0L
        var credit = 0L
        var settled = 0
        for (n in names) {
            val b = moves.filter { it.active && Text.key(it.name) == Text.key(n) }.sumOf { it.amount }
            if (b > 0) outstanding += b else if (b < 0) credit += -b else settled++
            sb.append("• ").append(n).append(": ").append(shortPhrase(b)).append("\n")
        }
        sb.append(LINE).append("\n")
        sb.append("مجموع الديون المتبقية: ").append(Money.both(outstanding)).append("\n")
        if (credit > 0) sb.append("مجموع الأرصدة الدائنة: ").append(Money.both(credit)).append("\n")
        sb.append("عدد الحسابات: ").append(names.size).append(" (خالص: ").append(settled).append(")")
        return sb.toString()
    }

    /** ملخص الديون لكل فترات الصندوق (الفترة المحذوفة بتظهر بعنوان «حُذف» وبتواقيتها). */
    fun debtSection(day: Day): String {
        val all = day.sessions(Book.DEBT)
        val sessions = visibleSessions(day, Book.DEBT, all)
        val deletedLine = deletedLine(day, Book.DEBT, "الديون")
        if (sessions.isEmpty()) return deletedLine ?: "ما في ديون اليوم."
        val multi = sessions.size > 1 || sessions.any { it.deleted }
        val body = sessions.joinToString("\n\n") { s ->
            val title = if (multi) "📒 صندوق الديون — رقم ${s.number}" + (if (s.deleted) " (حُذف ${hm(s.closedAt!!)})" else " (الحالي)") + "\n" else ""
            title + debtBodyIn(s.movements, "ما في ديون بهالصندوق.")
        }
        return body + (deletedLine?.let { "\n\n$it" } ?: "")
    }

    /** الجلسات اللي بتنعرض: بنشيل الجلسة الحالية الفاضية بعد حذف، والجلسات الفاضية المحذوفة من يوم سابق. */
    private fun visibleSessions(day: Day, book: Book, all: List<BoxSession>): List<BoxSession> {
        var l = all
        if (day.isDeleted(book) && l.size > 1 && l.last().movements.isEmpty()) l = l.dropLast(1)
        return l.filter { !(it.carriedDeleted && it.movements.isEmpty()) }.let { if (it.isEmpty() && !day.isDeleted(book)) all.takeLast(1) else it }
    }

    private fun deletedLine(day: Day, book: Book, label: String): String? =
        if (day.isDeleted(book)) "🚫 صندوق $label محذوف حالياً — أنشئه من جديد: انشاء صندوق $label" else null

    /** سطر الحالة فوق الشاشة: اليوم + عدد الحركات + المتبقي على الزباين (ديون). */
    fun dayStatus(day: Day): String {
        val out = day.debtNames().sumOf { day.balance(it).coerceAtLeast(0) }
        val n = day.movements.count { shown(it) && !it.isMarker }
        return "يوم ${date(day)} مفتوح من ${hm(day.openedAt)} · ${moves(n)}" + (if (out > 0) " · متبقي على الزباين: ${Money.lira(out)}" else "")
    }

    fun shortAll(day: Day): String = header("📋 كشف مختصر — الديون", day) + "\n" + LINE + "\n" + debtBody(day) + (deletedLine(day, Book.DEBT, "الديون")?.let { "\n$it" } ?: "")

    fun detailedAll(day: Day): String {
        val sb = StringBuilder(header("📄 كشف مفصل — كل الحسابات", day)).append("\n")
        val names = day.debtNames()
        if (names.isEmpty()) sb.append(LINE).append("\nما في ديون اليوم.\n")
        for (n in names) {
            val k = Text.key(n)
            sb.append("\n▪️ ").append(n).append("\n")
            day.debtMoves().filter { shown(it) && Text.key(it.name) == k }.forEach { sb.append(moveLine(it)).append("\n") }
            sb.append("   ").append(balancePhrase(day.balance(n))).append("\n")
        }
        if (names.isNotEmpty()) sb.append(LINE).append("\n").append(debtBody(day).substringAfter(LINE + "\n")).append("\n")
        deletedLine(day, Book.DEBT, "الديون")?.let { sb.append(it).append("\n") }
        sb.append("\n").append(waselSection(day, detailed = true)).append("\n\n").append(oilSection(day, detailed = true))
        customSection(day, detailed = true)?.let { sb.append("\n\n══════ الصناديق الخاصة ══════\n").append(it) }
        return sb.toString()
    }

    // ───────── الواصل (حسب جلسات الصندوق) ─────────
    private fun waselNamesIn(moves: List<Movement>): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (m in moves) if (m.book == Book.WASEL) seen.putIfAbsent(Text.key(m.name), m.name)
        return seen.values.toList()
    }
    private fun waselTotalIn(moves: List<Movement>, name: String): Long =
        moves.filter { (it.type == MType.WASEL || it.type == MType.XFER) && it.active && Text.key(it.name) == Text.key(name) }.sumOf { it.amount }
    private fun mainIn(moves: List<Movement>, name: String): Movement? =
        moves.lastOrNull { it.type == MType.MAIN && it.active && Text.key(it.name) == Text.key(name) }

    private fun waselSettleIn(moves: List<Movement>, name: String): Long =
        moves.filter { it.type == MType.SETTLE && it.active && Text.key(it.name) == Text.key(name) }.sumOf { it.amount }

    private fun waselResultIn(moves: List<Movement>, name: String): String {
        val main = mainIn(moves, name) ?: return "ما في حساب رئيسي بعد"
        val settle = waselSettleIn(moves, name)
        val diff = waselTotalIn(moves, name) - main.amount + settle
        val settled = if (settle == 0L) "" else " (بعد تسوية ${if (settle < 0) "زايد " else "ناقص "}${Money.both(Math.abs(settle))})"
        return when {
            diff > 0 -> "زايد ${Money.both(diff)}$settled"
            diff < 0 -> "ناقص ${Money.both(-diff)}$settled"
            settle != 0L -> "مسكّر ✅$settled"
            else -> "مطابق ✅"
        }
    }

    /** نتيجة شخص بالصندوق الحالي. */
    fun waselResult(day: Day, name: String): String = waselResultIn(day.sessionMoves(Book.WASEL), name)

    private fun waselPersonIn(moves: List<Movement>, name: String, detailed: Boolean, audit: Boolean): String {
        val k = Text.key(name)
        val sb = StringBuilder("▪️ ").append(name).append("\n")
        if (detailed) moves.filter { it.book == Book.WASEL && shown(it, audit) && Text.key(it.name) == k }.forEach { sb.append(moveLine(it)).append("\n") }
        sb.append("   مجموع الواصل: ").append(Money.both(waselTotalIn(moves, name))).append("\n")
        val main = mainIn(moves, name)
        sb.append("   الحساب الرئيسي: ").append(if (main != null) Money.both(main.amount) else "—").append("\n")
        sb.append("   النتيجة: ").append(waselResultIn(moves, name))
        return sb.toString()
    }

    private fun sessionTitle(book: Book, s: BoxSession, multi: Boolean, base: String): String =
        if (!multi) base else base + " — رقم ${s.number}" + (if (s.deleted) " (حُذف ${hm(s.closedAt!!)})" else if (s.closedAt != null) " (أُغلق ${hm(s.closedAt)})" else " (الحالي)")

    private fun waselBody(moves: List<Movement>, detailed: Boolean, audit: Boolean, emptyText: String): String {
        val names = waselNamesIn(moves)
        if (names.isEmpty()) return emptyText
        return names.joinToString("\n") { waselPersonIn(moves, it, detailed, audit) }
    }

    fun waselSection(day: Day, detailed: Boolean, audit: Boolean = false): String {
        val sessions = visibleSessions(day, Book.WASEL, day.sessions(Book.WASEL))
        val multi = sessions.size > 1 || sessions.any { it.deleted }
        val dl = deletedLine(day, Book.WASEL, "الواصل")
        if (sessions.isEmpty()) return dl ?: "ما في واصل اليوم."
        return sessions.joinToString("\n\n") { s ->
            val empty = if (!multi) "ما في واصل اليوم." else "ما في واصل بهالصندوق."
            sessionTitle(Book.WASEL, s, multi, "💵 صندوق الواصل") + "\n" + waselBody(s.movements, detailed, audit, empty)
        } + (dl?.let { "\n\n$it" } ?: "")
    }

    // ───────── الزيت (حسب جلسات الصندوق) ─────────
    private fun oilBody(moves: List<Movement>, detailed: Boolean, audit: Boolean, emptyText: String): String {
        val sales = moves.filter { it.type == MType.OIL && it.active }
        if (sales.isEmpty() && moves.none { it.book == Book.OIL }) return emptyText
        val sb = StringBuilder()
        if (detailed) moves.filter { it.book == Book.OIL && shown(it, audit) }.forEach { sb.append(moveLine(it)).append("\n") }
        val grouped = LinkedHashMap<String, MutableList<Movement>>()
        sales.forEach { grouped.getOrPut(it.name) { mutableListOf() }.add(it) }
        if (detailed && grouped.isNotEmpty()) sb.append(LINE).append("\n")
        grouped.forEach { (item, ms) -> sb.append("• ").append(item).append(" × ").append(ms.sumOf { it.qty }).append(" = ").append(Money.both(ms.sumOf { it.amount })).append("\n") }
        sb.append("المجموع: ").append(pieces(sales.sumOf { it.qty })).append(" — ").append(Money.both(sales.sumOf { it.amount }))
        return sb.toString()
    }

    fun oilSection(day: Day, detailed: Boolean, audit: Boolean = false): String {
        val sessions = visibleSessions(day, Book.OIL, day.sessions(Book.OIL))
        val multi = sessions.size > 1 || sessions.any { it.deleted }
        val dl = deletedLine(day, Book.OIL, "الزيت")
        if (sessions.isEmpty()) return dl ?: "ما في مبيع زيت اليوم."
        return sessions.joinToString("\n\n") { s ->
            val empty = if (!multi) "ما في مبيع زيت اليوم." else "ما في مبيع زيت بهالصندوق."
            sessionTitle(Book.OIL, s, multi, "🛢️ صندوق الزيت") + "\n" + oilBody(s.movements, detailed, audit, empty)
        }.let { if (multi) it + "\n\n" + oilGrandTotal(sessions) else it } + (dl?.let { "\n\n$it" } ?: "")
    }

    private fun oilGrandTotal(sessions: List<BoxSession>): String {
        val all = sessions.flatMap { it.movements }.filter { it.type == MType.OIL && it.active }
        return "مجموع الزيت لكل الصناديق: ${pieces(all.sumOf { it.qty })} — ${Money.both(all.sumOf { it.amount })}"
    }

    /** تقرير صندوق واحد (يُصدَّر عند إغلاقه). */
    fun boxReport(day: Day, book: Book, session: BoxSession, closedAt: LocalDateTime): String {
        val title = if (book == Book.OIL) "تقرير صندوق الزيت رقم ${session.number}" else "تقرير صندوق الواصل رقم ${session.number}"
        val body = if (book == Book.OIL) oilBody(session.movements, true, false, "ما في مبيع زيت بهالصندوق.")
        else waselBody(session.movements, true, false, "ما في واصل بهالصندوق.")
        val first = session.movements.firstOrNull()?.time
        return buildString {
            append(title).append("\n")
            append("يوم: ").append(date(day)).append("\n")
            if (first != null) append("أول حركة: ").append(dhm(first)).append("\n")
            append("أُغلق: ").append(dhm(closedAt)).append("\n")
            append(currencyBlock())
            append("\n").append(LINE).append("\n").append(body).append("\n")
            Brand.footer()?.let { append("\n").append(it).append("\n") }
        }
    }

    /** كشف صندوق الزيت/الواصل (كل جلسات اليوم: المغلقة والحالية). */
    fun boxStatement(day: Day, book: Book, short: Boolean): String {
        val title = if (book == Book.OIL) "📄 كشف صندوق الزيت" else "📄 كشف صندوق الواصل"
        val body = if (book == Book.OIL) oilSection(day, detailed = !short) else waselSection(day, detailed = !short)
        return header(if (short) title.replace("📄", "📋") + " (مختصر)" else title, day) + "\n" + LINE + "\n" + body
    }

    // ───────── الصناديق الخاصة ─────────
    private fun customKind(moves: List<Movement>): String = when {
        moves.any { it.type == MType.CASH_IN || it.type == MType.CASH_OUT } -> "CASH"
        moves.any { it.type == MType.LEDGER_UP || it.type == MType.LEDGER_DOWN || it.type == MType.CARRY } -> "NAMES"
        else -> "ITEMS"
    }

    /** جسم صندوق خاص: لكل فترة (قبل/بعد الحذف) جسمها، والفترة المحذوفة بعنوانها وتوقيت الحذف. */
    fun customBody(day: Day, box: String, detailed: Boolean, audit: Boolean = false): String {
        val epochs = day.customEpochs(box).filter { (ms, del) -> ms.any { shown(it, audit) } || del != null && ms.isNotEmpty() }
        if (epochs.size <= 1 && epochs.all { it.second == null }) return customBodyIn(epochs.firstOrNull()?.first ?: emptyList(), detailed, audit)
        return epochs.mapIndexed { i, (ms, del) ->
            "— الفترة ${i + 1}" + (if (del != null) " (حُذف ${hm(del.time)})" else " (الحالية)") + "\n" + customBodyIn(ms, detailed, audit)
        }.joinToString("\n\n")
    }

    private fun customBodyIn(all: List<Movement>, detailed: Boolean, audit: Boolean): String {
        val act = all.filter { it.active }
        val sb = StringBuilder()
        if (detailed) all.filter { shown(it, audit) }.forEach { sb.append(moveLine(it)).append("\n") }
        if (detailed && sb.isNotEmpty()) sb.append(LINE).append("\n")
        when (customKind(all)) {
            "CASH" -> {
                val inn = act.filter { it.type == MType.CASH_IN }.sumOf { it.amount }
                val out = -act.filter { it.type == MType.CASH_OUT }.sumOf { it.amount }
                sb.append("وارد: ").append(Money.both(inn)).append("\n")
                sb.append("مصروف: ").append(Money.both(out)).append("\n")
                val bal = inn - out
                sb.append("الرصيد: ").append(Money.both(bal)).append(if (bal < 0) " ⚠️ سالب" else "")
            }
            "NAMES" -> {
                val seenN = LinkedHashMap<String, String>()
                for (m in all) if (m.type == MType.LEDGER_UP || m.type == MType.LEDGER_DOWN || m.type == MType.CARRY) seenN.putIfAbsent(Text.key(m.name), m.name)
                val names = seenN.values.toList()
                var rest = 0L
                for (n in names) {
                    val b = act.filter { it.type != MType.CASH_IN && Text.key(it.name) == Text.key(n) && (it.type == MType.LEDGER_UP || it.type == MType.LEDGER_DOWN || it.type == MType.CARRY || it.type == MType.SETTLE) }.sumOf { it.amount }
                    if (b > 0) rest += b
                    sb.append("• ").append(n).append(": ").append(if (b > 0) Money.both(b) else if (b == 0L) "خالص ✅" else "رصيد دائن " + Money.both(-b)).append("\n")
                }
                sb.append("مجموع المتبقي: ").append(Money.both(rest))
            }
            else -> {
                val grouped = LinkedHashMap<String, MutableList<Movement>>()
                act.filter { it.type == MType.ITEM_SALE }.forEach { grouped.getOrPut(it.name) { mutableListOf() }.add(it) }
                grouped.forEach { (item, ms) -> sb.append("• ").append(item).append(" × ").append(ms.sumOf { it.qty }).append(" = ").append(Money.both(ms.sumOf { it.amount })).append("\n") }
                val s = act.filter { it.type == MType.ITEM_SALE }
                sb.append("المجموع: ").append(pieces(s.sumOf { it.qty })).append(" — ").append(Money.both(s.sumOf { it.amount }))
            }
        }
        return sb.toString()
    }

    private fun customTitle(day: Day, box: String): String {
        val k = customKind(day.customAll(box))
        return "🗃️ صندوق «$box» (" + when (k) { "CASH" -> "نقد"; "NAMES" -> "أسماء"; else -> "أصناف" } + ")" + (if (day.customDeleted(box)) " 🚫 محذوف" else "")
    }

    /** كل الصناديق الخاصة اللي فيها حركات اليوم، أو null إذا ما في. */
    fun customSection(day: Day, detailed: Boolean, audit: Boolean = false): String? {
        val boxes = day.customBoxes().filter { b -> day.customAll(b).any { shown(it, audit) && !it.isMarker } }
        if (boxes.isEmpty()) return null
        return boxes.joinToString("\n\n") { b -> customTitle(day, b) + "\n" + customBody(day, b, detailed, audit) }
    }

    /** كشف صندوق خاص واحد (النص، أو null إذا ما في حركات). */
    fun customStatement(day: Day, box: String, short: Boolean): String? {
        if (day.customAll(box).none { shown(it) && !it.isMarker }) return null
        return header((if (short) "📋 كشف مختصر — " else "📄 كشف — ") + "صندوق «$box»", day) + "\n" + LINE + "\n" + customBody(day, box, !short)
    }

    // ───────── ملخص الحركات ─────────
    fun summary(day: Day): String {
        val debtActive = day.debtMoves().filter { it.active }
        // دين محوّل من حساب دين تاني ما بينعدّ دين جديد (وإلا بينحسب مرتين)؛ المحوّل من الواصل دين جديد فعلاً وبيطلع بسطر لحاله
        val innD2D = debtActive.filter { it.type == MType.DEBT && it.link != null && day.find(it.link)?.book == Book.DEBT }
        val innWasel = debtActive.filter { it.type == MType.DEBT && it.link != null && day.find(it.link)?.book != Book.DEBT }
        val debts = debtActive.filter { it.type == MType.DEBT && it.link == null }
        val pays = debtActive.filter { it.type == MType.PAY }
        val names = day.debtNames()
        val outstanding = names.sumOf { day.balance(it).coerceAtLeast(0) }
        val shownCount = day.movements.count { shown(it) && !it.isMarker }
        val sb = StringBuilder(header("📊 ملخص حركات اليوم", day)).append("\n").append(LINE).append("\n")
        sb.append("📒 الديون\n")
        sb.append("دين: ").append(moves(debts.size)).append(" — ").append(Money.both(debts.sumOf { it.amount })).append("\n")
        sb.append("سداد: ").append(moves(pays.size)).append(" — ").append(Money.both(-pays.sumOf { it.amount })).append("\n")
        debtActive.filter { it.type == MType.SETTLE }.let { st -> if (st.isNotEmpty()) sb.append("تسويات (إغلاق حساب): ").append(moves(st.size)).append(" — ").append(Money.both(Math.abs(st.sumOf { it.amount }))).append("\n") }
        if (innWasel.isNotEmpty()) sb.append("دين محوّل من الواصل: ").append(moves(innWasel.size)).append(" — ").append(Money.both(innWasel.sumOf { it.amount })).append("\n")
        if (innD2D.isNotEmpty()) sb.append("تحويل بين حسابات الدين: ").append(moves(innD2D.size)).append(" — ").append(Money.both(innD2D.sumOf { it.amount })).append(" (ما بيغيّر مجموع الدين)\n")
        val carriedSum = debtActive.filter { it.type == MType.CARRY }.sumOf { it.amount }
        if (carriedSum > 0) sb.append("رصيد مرحّل من قبل: ").append(Money.both(carriedSum)).append("\n")
        sb.append("المتبقي على الزباين: ").append(Money.both(outstanding)).append("\n")
        deletedLine(day, Book.DEBT, "الديون")?.let { sb.append(it).append("\n") }
        sb.append("الحسابات: ").append(names.size).append(" (خالص: ").append(names.count { day.balance(it) == 0L }).append(")\n")
        sb.append("\n").append(waselSection(day, detailed = false)).append("\n\n").append(oilSection(day, detailed = false))
        customSection(day, detailed = false)?.let { sb.append("\n\n══════ الصناديق الخاصة ══════\n").append(it) }
        sb.append("\n").append(LINE).append("\nكل الحركات: ").append(shownCount)
        return sb.toString()
    }

    // ───────── تقرير الإغلاق (ملف TXT) ─────────
    /** audit=true: نسخة التدقيق الداخلية بكل الحركات بما فيها الملغاة (ما بتنصدّر). */
    fun closingReport(day: Day, closedAt: LocalDateTime?, draft: Boolean = false, audit: Boolean = false, changes: List<String> = emptyList(), boxLog: List<String> = emptyList()): String {
        val sb = StringBuilder()
        sb.append(if (draft) "تقرير اليوم (اليوم ما زال مفتوحاً — نسخة ${dhm(closedAt ?: day.openedAt)})" else "تقرير إغلاق اليوم").append("\n")
        if (audit) sb.append("(نسخة تدقيق داخلية — فيها الحركات الملغاة)\n")
        sb.append("يوم: ").append(date(day)).append("\n")
        sb.append("فُتح: ").append(dhm(day.openedAt)).append("\n")
        if (!draft && closedAt != null) sb.append("أُغلق: ").append(dhm(closedAt)).append("\n")
        sb.append(currencyBlock())
        if (changes.isNotEmpty()) {
            sb.append("\n══════ تغييرات الأسعار وسعر الصرف خلال اليوم ══════\n")
            changes.forEach { sb.append(it).append("\n") }
            sb.append(if (Money.isDefaultPair) "(الأسعار الجديدة انطبقت على المبيعات بعد وقت التغيير بس. مبالغ الليرة ما تغيّرت؛ الدولار المعروض بيتحسب بسعر الصرف الحالي.)\n"
                else "(الأسعار الجديدة انطبقت على المبيعات بعد وقت التغيير بس. المبالغ المسجّلة ما تغيّرت؛ العملة الثانية المعروضة بتتحسب بسعر الصرف الحالي.)\n")
        }
        if (boxLog.isNotEmpty()) {
            sb.append("\n══════ سجل الصناديق (إنشاء / حذف بالتواقيت) ══════\n")
            boxLog.forEach { sb.append(it).append("\n") }
        }
        sb.append("\n══════ ملخص الديون ══════\n").append(debtSection(day)).append("\n")
        sb.append("\n══════ كل الحركات بالترتيب ══════\n")
        val lines = day.movements.filter { shown(it, audit) }
        if (lines.isEmpty()) sb.append("ما في حركات.\n")
        lines.forEach { sb.append(moveLine(it, withBook = true)).append("\n") }
        sb.append("\n══════ ").append(waselSection(day, detailed = false, audit = audit)).append("\n")
        sb.append("\n══════ ").append(oilSection(day, detailed = false, audit = audit)).append("\n")
        customSection(day, detailed = false, audit = audit)?.let { sb.append("\n══════ الصناديق الخاصة ══════\n").append(it).append("\n") }
        Brand.footer()?.let { sb.append("\n").append(FLINE).append("\n").append(it).append("\n") }
        return sb.toString()
    }
}
