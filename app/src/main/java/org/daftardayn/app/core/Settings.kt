package org.daftardayn.app.core

import java.time.LocalDateTime

/**
 * إعدادات عامة بتبقى بين الأيام (ملف settings.log، إضافة فقط — ما في تعديل ولا حذف):
 *   R|وقت|قديم|جديد                    تغيير سعر الصرف
 *   P|وقت|نطاق|صنف|قديم|جديد           تغيير سعر صنف (النطاق «oil» أو اسم صندوق خاص)
 *   B|وقت|اسم|نوع                      إنشاء صندوق خاص (CASH / NAMES / ITEMS)
 *   I|وقت|صندوق|صنف|سعر                تعريف صنف بصندوق أصناف
 *   X|وقت|مفتاح                        حذف (أرشفة) صندوق: «@DEBT» «@WASEL» «@OIL» أو اسم صندوق خاص
 *   U|وقت|@TAG                         إعادة إنشاء صندوق مدمج محذوف
 *   S|وقت|مفتاح|قيمة                   إعداد عام (مثلاً أيام تذكير الديون، وعملات اليوم: curMain / curSecond)
 *   Q|وقت|أساسية|ثانية|قديمN|قديمD|جديدN|جديدD   سعر صرف لزوج عملات غير (ليرة لبنانية/دولار) كنسبة دقيقة
 *   O|وقت|صنف|سعر|مرادف1;مرادف2        إضافة صنف زيت (أو إرجاع صنف مؤرشف بنفس الاسم)
 *   Z|وقت|صنف                          أرشفة صنف زيت (بيختفي من القائمة، والمبيعات القديمة بتضل)
 *   N|وقت|قديم|جديد                    تغيير اسم صنف زيت (القديم بيصير مرادف)
 * قائمة الزيت النهائية = ملف الأصناف الأساسي + كل عمليات الزيت (P/O/Z/N) بترتيبها (oilOps).
 * ملف الإعدادات الأساسي (station_config.txt) بيبقى الأساس، وهالملف بيعدّل فوقه بس.
 * التراجع عن أي تعديل سعر = تسجيل السعر القديم من جديد (كل تغيير بيتسجّل بوقته).
 */
class Settings {
    class Change(val time: LocalDateTime, val kind: Char, val scope: String, val item: String, val old: Long, val new: Long)
    /** عملية على قائمة الزيت: 'P' سعر · 'O' إضافة · 'Z' أرشفة · 'N' تغيير اسم (arg = الاسم الجديد). */
    class OilOp(val kind: Char, val name: String, val arg: String = "", val price: Long = 0, val synonyms: List<String> = emptyList())
    class BoxDef(val name: String, val type: String, val time: LocalDateTime) {
        val key: String get() = Text.key(name)
    }

    val changes = mutableListOf<Change>()
    val boxes = LinkedHashMap<String, BoxDef>()
    var rate: Long? = null
        private set
    /** أسعار الصرف لأزواج العملات الغير افتراضية: «MAIN/SECOND» → (بسط، مقام) = وحدة من الثانية بالأساسية. */
    val pairRates = HashMap<String, Pair<java.math.BigInteger, java.math.BigInteger>>()
    /** صناديق مدمجة محذوفة حالياً (DEBT / WASEL / OIL). */
    val hidden = LinkedHashSet<String>()
    /** صناديق خاصة محذوفة (مفتاح → تعريفها القديم) حتى يرجع ينشئها. */
    val deletedBoxes = LinkedHashMap<String, BoxDef>()
    /** سجل إنشاء/حذف الصناديق الخاصة: (وقت، 'C' إنشاء / 'D' حذف، اسم). */
    class LifeEntry(val time: LocalDateTime, val kind: Char, val name: String)
    val life = mutableListOf<LifeEntry>()
    private val values = HashMap<String, String>()
    private val oilPrices = HashMap<String, Long>()
    /** عمليات قائمة الزيت بترتيب الملف. */
    val oilOps = mutableListOf<OilOp>()
    private val itemDefs = LinkedHashMap<String, LinkedHashMap<String, Pair<String, Long>>>() // boxKey → itemKey → (اسم، سعر)

    fun clear() { changes.clear(); boxes.clear(); rate = null; pairRates.clear(); oilPrices.clear(); oilOps.clear(); itemDefs.clear(); hidden.clear(); deletedBoxes.clear(); life.clear(); values.clear() }

    /** أيام التأخير لتذكير الديون (الافتراضي 7). */
    val lateDays: Int get() = values["lateDays"]?.toIntOrNull()?.coerceIn(1, 365) ?: 7
    /** العملة الأساسية المختارة للأيام الجاية (الافتراضي ليرة لبنانية). */
    val mainCur: Cur get() = Cur.byCode(values["curMain"]) ?: Cur.LBP
    /** العملة الثانية المختارة (null = «بلا»). الافتراضي دولار، وإذا ساوت الأساسية = بلا. */
    val secondCur: Cur? get() {
        val v = values["curSecond"]
        val c = if (v == null) Cur.USD else if (v == "NONE") null else Cur.byCode(v)
        return if (c == mainCur) null else c
    }
    /** سعر الثانية بالأساسية لزوج معيّن (بسط/مقام) أو null إذا غير محدّد. */
    fun rateFor(m: Cur, s: Cur): Pair<java.math.BigInteger, java.math.BigInteger>? =
        if (m == Cur.LBP && s == Cur.USD) rate?.let { java.math.BigInteger.valueOf(it) to java.math.BigInteger.ONE }
        else pairRates["${m.code}/${s.code}"]
    fun encodePairRate(t: LocalDateTime, m: Cur, s: Cur, oldN: java.math.BigInteger, oldD: java.math.BigInteger, newN: java.math.BigInteger, newD: java.math.BigInteger) =
        withCrc("Q|$t|${m.code}|${s.code}|$oldN|$oldD|$newN|$newD")

    fun encodeSetting(t: LocalDateTime, key: String, value: String) = withCrc("S|$t|${f(key)}|${f(value)}")
    fun encodeDelete(t: LocalDateTime, key: String) = withCrc("X|$t|${f(key)}")
    fun encodeRestore(t: LocalDateTime, tag: String) = withCrc("U|$t|$tag")

    /** عدد الأسطر اللي انرفضت بآخر load (تالفة/ناقصة) — بيطلع منها تحذير عند التشغيل. */
    var rejected = 0
        private set

    /**
     * tailUnterminated: آخر سطر بالملف بدون \n (احتمال قطع بنص الكتابة). السطر الناقص بدون crc ما بنقبله أبداً،
     * وأي سطر بدون crc بعد أول سطر فيه crc مرفوض (الأسطر القديمة v1.6 كلها قبل الجديدة).
     */
    fun load(lines: List<String>, tailUnterminated: Boolean = false) {
        clear(); rejected = 0
        var sawCrc = false
        lines.forEachIndexed { i, line ->
            val crcLine = hasCrc(line)
            val ok = if (crcLine) apply(line).also { if (it) sawCrc = true }
            else if (sawCrc || (tailUnterminated && i == lines.lastIndex)) false
            else apply(line)
            if (!ok) rejected++
        }
    }

    /** السطر بينتهي بـ |#<hex> (crc حقيقي)؟ اسم صندوق/صنف بيبدأ بـ # ما بيتلخبط لأنو بعده كلام مو hex. */
    private fun hasCrc(line: String): Boolean {
        val cut = line.lastIndexOf("|#")
        return cut >= 0 && Regex("[0-9a-f]{1,8}").matches(line.substring(cut + 2))
    }

    private fun f(s: String) = Text.clean(s).replace("|", "/")
    /** أسطر الإعدادات الجديدة بتنتهي بـ |#crc ليُكتشف السطر الناقص/التالف. الأسطر القديمة (بدون crc) بتضل مقبولة. */
    private fun withCrc(body: String) = body + "|#" + Event.crcOf(body)

    fun encodeRate(t: LocalDateTime, old: Long, new: Long) = withCrc("R|$t|$old|$new")
    fun encodePrice(t: LocalDateTime, scope: String, item: String, old: Long, new: Long) = withCrc("P|$t|${f(scope)}|${f(item)}|$old|$new")
    fun encodeBox(t: LocalDateTime, name: String, type: String) = withCrc("B|$t|${f(name)}|$type")
    fun encodeItem(t: LocalDateTime, box: String, item: String, price: Long) = withCrc("I|$t|${f(box)}|${f(item)}|$price")
    fun encodeOilAdd(t: LocalDateTime, item: String, price: Long, synonyms: List<String>) =
        withCrc("O|$t|${f(item)}|$price|${synonyms.joinToString(";") { f(it).replace(";", ",") }}")
    fun encodeOilArchive(t: LocalDateTime, item: String) = withCrc("Z|$t|${f(item)}")
    fun encodeOilRename(t: LocalDateTime, old: String, new: String) = withCrc("N|$t|${f(old)}|${f(new)}")

    /** يطبّق سطر. يرجع false إذا السطر تالف (بيتجاهل). */
    fun apply(line: String): Boolean {
        var body = line
        val cut = line.lastIndexOf("|#")
        if (cut >= 0 && hasCrc(line)) { body = line.substring(0, cut); if (line.substring(cut + 2) != Event.crcOf(body)) return false }
        val p = body.split("|")
        try {
            when (p[0]) {
                "R" -> { if (p.size != 4) return false; val n = p[3].toLong(); if (n < 1_000 || n > 10_000_000) return false
                    changes.add(Change(LocalDateTime.parse(p[1]), 'R', "", "", p[2].toLong(), n)); rate = n }
                "P" -> { if (p.size != 6) return false; val n = p[5].toLong(); if (n <= 0) return false
                    val t = LocalDateTime.parse(p[1])
                    changes.add(Change(t, 'P', p[2], p[3], p[4].toLong(), n))
                    if (p[2] == OIL) { oilPrices[Text.key(p[3])] = n; oilOps.add(OilOp('P', p[3], price = n)) }
                    else itemDefs[Text.key(p[2])]?.let { m -> m[Text.key(p[3])]?.let { m[Text.key(p[3])] = it.first to n } } }
                "B" -> { if (p.size != 4 || p[3] !in TYPES) return false
                    val d = BoxDef(p[2], p[3], LocalDateTime.parse(p[1]))
                    if (boxes.putIfAbsent(d.key, d) == null) { deletedBoxes.remove(d.key); life.add(LifeEntry(d.time, 'C', d.name)) } }
                "X" -> { if (p.size != 3) return false
                    val t = LocalDateTime.parse(p[1])
                    if (p[2].startsWith("@")) { if (p[2].substring(1) !in BUILTIN) return false; hidden.add(p[2].substring(1)) }
                    else { val key = Text.key(p[2]); val d = boxes.remove(key) ?: return false
                        deletedBoxes[key] = d; itemDefs.remove(key); life.add(LifeEntry(t, 'D', d.name)) } }
                "U" -> { if (p.size != 3 || !p[2].startsWith("@") || p[2].substring(1) !in BUILTIN) return false; hidden.remove(p[2].substring(1)) }
                "S" -> { if (p.size != 4) return false
                    if (p[2] == "curMain" && Cur.byCode(p[3]) == null) return false
                    if (p[2] == "curSecond" && p[3] != "NONE" && Cur.byCode(p[3]) == null) return false
                    values[p[2]] = p[3] }
                "Q" -> { if (p.size != 8) return false
                    val m = Cur.byCode(p[2]) ?: return false; val sc = Cur.byCode(p[3]) ?: return false
                    if (m == sc) return false
                    val on = java.math.BigInteger(p[4]); val od = java.math.BigInteger(p[5]); val nn = java.math.BigInteger(p[6]); val nd = java.math.BigInteger(p[7])
                    if (nn.signum() <= 0 || nd.signum() <= 0 || on.signum() < 0 || od.signum() <= 0 || nn.bitLength() > 80 || nd.bitLength() > 80) return false
                    changes.add(Change(LocalDateTime.parse(p[1]), 'Q', "${m.code}/${sc.code}", "$on/$od>$nn/$nd", 0L, 0L))
                    pairRates["${m.code}/${sc.code}"] = nn to nd }
                "O" -> { if (p.size != 5 || p[2].isBlank()) return false; val n = p[3].toLong(); if (n <= 0) return false
                    val syn = p[4].split(";").map { Text.clean(it) }.filter { it.isNotEmpty() }
                    val t = LocalDateTime.parse(p[1])
                    oilOps.add(OilOp('O', p[2], price = n, synonyms = syn)); changes.add(Change(t, 'A', OIL, p[2], 0, n)) }
                "Z" -> { if (p.size != 3 || p[2].isBlank()) return false
                    oilOps.add(OilOp('Z', p[2])); changes.add(Change(LocalDateTime.parse(p[1]), 'H', OIL, p[2], 0, 0)) }
                "N" -> { if (p.size != 4 || p[2].isBlank() || p[3].isBlank()) return false
                    oilOps.add(OilOp('N', p[2], arg = p[3])); changes.add(Change(LocalDateTime.parse(p[1]), 'N', p[2], p[3], 0, 0)) }
                "I" -> { if (p.size != 5) return false; val n = p[4].toLong(); if (n <= 0) return false
                    itemDefs.getOrPut(Text.key(p[2])) { LinkedHashMap() }.putIfAbsent(Text.key(p[3]), p[3] to n) }
                else -> return false
            }
        } catch (e: Exception) { return false }
        return true
    }

    fun oilPrice(name: String): Long? = oilPrices[Text.key(name)]

    fun boxItems(box: String): List<OilItem> =
        itemDefs[Text.key(box)]?.values?.map { OilItem(it.first, it.second, emptyList()) } ?: emptyList()

    fun findBox(input: String): BoxDef? = boxes[Text.key(input)]

    /** تغييرات حصلت من وقت معيّن (لتقرير اليوم)، كأسطر مقروءة. */
    fun changeLines(since: LocalDateTime): List<String> = changes.filter { !it.time.isBefore(since) }.map { c ->
        val hm = Reports.hm(c.time)
        when (c.kind) {
            'R' -> "🕒 $hm — سعر الصرف: ${Money.lira(c.old)} ← ${Money.lira(c.new)} = 1$"
            'Q' -> {
                val (mc, sc) = c.scope.split("/").let { Cur.byCode(it[0])!! to Cur.byCode(it[1])!! }
                val (o, n) = c.item.split(">").map { it.split("/").let { x -> java.math.BigInteger(x[0]) to java.math.BigInteger(x[1]) } }
                val oldT = if (o.first.signum() == 0) "غير محدّد" else Money.ratioText(o.first, o.second, mc)
                "🕒 $hm — سعر الصرف (1${if (sc.spaced) " " else ""}${sc.sym}): $oldT ← ${Money.ratioText(n.first, n.second, mc)}"
            }
            'A' -> "🕒 $hm — 🛢️ صنف زيت جديد: ${c.item} بسعر ${Money.lira(c.new)}"
            'H' -> "🕒 $hm — 🛢️ صنف زيت انشال من القائمة (أرشفة): ${c.item}"
            'N' -> "🕒 $hm — 🛢️ صنف زيت تغيّر اسمه: ${c.scope} ← ${c.item}"
            else -> "🕒 $hm — سعر ${if (c.scope == OIL) "" else "«${c.scope}» · "}${c.item}: ${Money.lira(c.old)} ← ${Money.lira(c.new)}"
        }
    }

    /**
     * قائمة الزيت النهائية: الأصناف الأساسية بعد تطبيق كل عمليات الزيت بترتيبها.
     * الأرشفة بتخفي الصنف بس (إضافته من جديد بنفس الاسم بترجّعه). تغيير الاسم بيخلّي القديم مرادف.
     */
    fun oilCatalog(base: List<OilItem>): List<OilItem> = replayOil(base).filter { !it.second }.map { it.first }

    /** أسماء أصناف الزيت المؤرشفة حالياً. */
    fun archivedOil(base: List<OilItem>): List<String> = replayOil(base).filter { it.second }.map { it.first.name }

    private class Slot(var item: OilItem, var hidden: Boolean = false)

    /** (الصنف، مؤرشف؟) لكل صنف بعد تطبيق العمليات بالترتيب. */
    private fun replayOil(base: List<OilItem>): List<Pair<OilItem, Boolean>> {
        val slots = base.map { Slot(it) }.toMutableList()
        fun find(name: String, visibleOnly: Boolean): Slot? {
            val k = Text.key(name)
            return slots.firstOrNull { (!visibleOnly || !it.hidden) && Text.key(it.item.name) == k }
        }
        for (op in oilOps) when (op.kind) {
            'P' -> find(op.name, true)?.let { it.item = it.item.copy(priceLira = op.price) } ?: find(op.name, false)?.let { it.item = it.item.copy(priceLira = op.price) }
            'O' -> {
                val s = find(op.name, false)
                if (s != null) {
                    val keys = (listOf(s.item.name) + s.item.synonyms).map { Text.key(it) }.toMutableSet()
                    val extra = op.synonyms.filter { keys.add(Text.key(it)) }
                    s.hidden = false; s.item = s.item.copy(priceLira = op.price, synonyms = s.item.synonyms + extra)
                } else slots.add(Slot(OilItem(Text.clean(op.name), op.price, op.synonyms.filter { Text.key(it) != Text.key(op.name) }.distinctBy { Text.key(it) })))
            }
            'Z' -> find(op.name, true)?.hidden = true
            'N' -> find(op.name, true)?.let { s ->
                if (find(op.arg, true).let { it == null || it === s }) {
                    val old = s.item.name
                    val syn = (s.item.synonyms + old).filter { Text.key(it) != Text.key(op.arg) }.distinctBy { Text.key(it) }
                    s.item = s.item.copy(name = Text.clean(op.arg), synonyms = syn)
                }
            }
        }
        return slots.map { it.item to it.hidden }
    }

    /** أسطر «سجل الصناديق» للتقرير: إنشاء/حذف الصناديق الخاصة اللي صارت من وقت معيّن. */
    fun lifeLines(since: LocalDateTime): List<String> = life.filter { !it.time.isBefore(since) }.map { e ->
        "🕒 ${Reports.hm(e.time)} — 🗃️ صندوق «${e.name}» ${if (e.kind == 'C') "أُنشئ" else "حُذف (أرشفة)"}"
    }

    /** وقت إنشاء صندوق خاص حي (إذا انخلق قبل اليوم). */
    fun createdAt(name: String): LocalDateTime? = life.lastOrNull { it.kind == 'C' && Text.key(it.name) == Text.key(name) }?.time

    companion object {
        const val OIL = "oil"
        val BUILTIN = setOf("DEBT", "WASEL", "OIL")
        val TYPES = setOf("CASH", "NAMES", "ITEMS")
        fun typeLabel(t: String) = when (t) { "CASH" -> "صندوق نقد"; "NAMES" -> "دفتر أسماء"; else -> "قائمة أصناف" }
    }
}
