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
 * ملف الإعدادات الأساسي (station_config.txt) بيبقى الأساس، وهالملف بيعدّل فوقه بس.
 * التراجع عن أي تعديل سعر = تسجيل السعر القديم من جديد (كل تغيير بيتسجّل بوقته).
 */
class Settings {
    class Change(val time: LocalDateTime, val kind: Char, val scope: String, val item: String, val old: Long, val new: Long)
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
    private val itemDefs = LinkedHashMap<String, LinkedHashMap<String, Pair<String, Long>>>() // boxKey → itemKey → (اسم، سعر)

    fun clear() { changes.clear(); boxes.clear(); rate = null; pairRates.clear(); oilPrices.clear(); itemDefs.clear(); hidden.clear(); deletedBoxes.clear(); life.clear(); values.clear() }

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
                    if (p[2] == OIL) oilPrices[Text.key(p[3])] = n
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
            else -> "🕒 $hm — سعر ${if (c.scope == OIL) "" else "«${c.scope}» · "}${c.item}: ${Money.lira(c.old)} ← ${Money.lira(c.new)}"
        }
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
