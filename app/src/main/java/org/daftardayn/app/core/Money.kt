package org.daftardayn.app.core

import java.math.BigInteger
import java.util.Locale

/**
 * العملات المدعومة. كل المبالغ المخزّنة هي «أصغر وحدة» بالعملة الأساسية لليوم:
 * ليرة (لبنانية/سورية) = وحدة صحيحة، والباقي (دولار/يورو/كرونة/تركي) = سنت (scale = 100).
 * الوضع الافتراضي (ليرة لبنانية + دولار) نفس سلوك الإصدارات السابقة بالضبط.
 */
enum class Cur(
    val code: String,
    val nameAr: String,
    /** رمز العرض (بعد الرقم). */
    val sym: String,
    /** عدد الأصغر بالوحدة: 1 (بدون كسور) أو 100 (سنتات). */
    val scale: Long,
    /** مسافة قبل الرمز؟ («100 ل.ل» / «5.00 kr») مقابل («5.00$»). */
    val spaced: Boolean,
    /** حد «مبلغ كبير يحتاج تأكيد» بالوحدات الكاملة. */
    val confirmMajor: Long,
    /** كلمات بتدل على العملة بالإدخال (بعد التطبيع، مفاتيح Text.key). */
    val words: Set<String>
) {
    LBP("LBP", "ليرة لبنانية", "ل.ل", 1, true, 500_000_000L, setOf("ليرة", "ليره", "ل.ل", "لل", "لبناني", "لبنانية")),
    USD("USD", "دولار", "$", 100, false, 5_000L, setOf("دولار", "دولارات", "دولارا", "$")),
    EUR("EUR", "يورو", "€", 100, false, 5_000L, setOf("يورو", "يوروات", "€")),
    SEK("SEK", "كرونة سويدية", "kr", 100, true, 50_000L, setOf("كرونة", "كرونه", "كرون", "كرونات", "كرونا")),
    TRY("TRY", "ليرة تركية", "₺", 100, false, 200_000L, setOf("₺", "ل.ت")),
    SYP("SYP", "ليرة سورية", "ل.س", 1, true, 100_000_000L, setOf("ل.س"));

    val decimals: Int get() = if (scale == 100L) 2 else 0
    val confirmMinor: Long get() = confirmMajor * scale

    /** تنسيق مبلغ بأصغر وحدة. */
    fun fmt(minor: Long): String {
        if (scale == 1L) return String.format(Locale.US, "%,d", minor) + " " + sym
        val a = Math.abs(minor)
        val s = String.format(Locale.US, "%,d.%02d", a / 100, a % 100)
        return (if (minor < 0) "-" else "") + s + (if (spaced) " " else "") + sym
    }

    companion object {
        fun byCode(c: String?): Cur? = values().firstOrNull { it.code == c }
        /** كل كلمات العملات (مفاتيح) → العملة. «ليرة» لحالها = لبنانية. */
        private val wordMap: Map<String, Cur> by lazy {
            val m = HashMap<String, Cur>()
            for (c in values()) for (w in c.words) m[Text.key(w)] = c
            m
        }
        fun byWord(w: String): Cur? = wordMap[Text.key(w)]
        fun isCurrencyWord(w: String): Boolean = byWord(w) != null
        /** تطبيع عبارات العملة من كلمتين لكلمة وحدة: «ليرة تركية» → ₺ ، «ليرة سورية» → ل.س ، «كرونة سويدية» → كرونة. */
        fun normalizePhrases(s: String): String {
            var t = s
            t = Regex("(?<!\\p{L})ليرة\\s+(?:ال)?(?:لبنانية|لبنانيه|لبناني)(?!\\p{L})").replace(t, "ل.ل")
            t = Regex("(?<!\\p{L})ليره\\s+(?:ال)?(?:لبنانية|لبنانيه|لبناني)(?!\\p{L})").replace(t, "ل.ل")
            t = Regex("(?<!\\p{L})ليرة\\s+(?:ال)?(?:تركية|تركيه|تركي)(?!\\p{L})").replace(t, "₺")
            t = Regex("(?<!\\p{L})ليره\\s+(?:ال)?(?:تركية|تركيه|تركي)(?!\\p{L})").replace(t, "₺")
            t = Regex("(?<!\\p{L})ليرة\\s+(?:ال)?(?:سورية|سوريه|سوري)(?!\\p{L})").replace(t, "ل.س")
            t = Regex("(?<!\\p{L})ليره\\s+(?:ال)?(?:سورية|سوريه|سوري)(?!\\p{L})").replace(t, "ل.س")
            t = Regex("(?<!\\p{L})(كرونة|كرونه|كرون|كرونات)\\s+(?:ال)?(?:سويدية|سويديه|سويدي)(?!\\p{L})").replace(t) { it.groupValues[1] }
            return t
        }
    }
}

/**
 * ملف العملة الحالي (عملة أساسية + عملة ثانية اختيارية للعرض بين قوسين + سعر الثانية بالأساسية).
 * السعر كنسبة دقيقة: «وحدة كاملة من الثانية = rn/rd وحدة كاملة من الأساسية» (للدولار مقابل الليرة: 89,700/1).
 * rn = 0 يعني السعر غير محدّد (العملة الثانية ما بتنعرض ولا بتنقبل).
 */
object Money {
    @Volatile var main: Cur = Cur.LBP
        private set
    @Volatile var second: Cur? = Cur.USD
        private set
    @Volatile private var rn: BigInteger = BigInteger.valueOf(89_700L)
    @Volatile private var rd: BigInteger = BigInteger.ONE

    /** الاسم القديم: سعر الدولار بالليرة (للوضع الافتراضي). يضبط النسبة الحالية كرقم صحيح. */
    var rate: Long
        get() = if (rn.signum() == 0) 0L else {
            val two = BigInteger.TWO
            rn.multiply(two).add(rd).divide(rd.multiply(two)).toLong()
        }
        set(v) { rn = BigInteger.valueOf(v); rd = BigInteger.ONE }

    fun setProfile(m: Cur, s: Cur?, num: BigInteger, den: BigInteger) {
        main = m
        second = if (s == m) null else s
        rn = num; rd = if (den.signum() == 0) BigInteger.ONE else den
    }
    fun resetDefault(rate: Long) = setProfile(Cur.LBP, Cur.USD, BigInteger.valueOf(rate), BigInteger.ONE)

    val rateNum: BigInteger get() = rn
    val rateDen: BigInteger get() = rd
    /** هل العملة الثانية فعّالة (موجودة وسعرها محدّد)؟ */
    val hasSecond: Boolean get() = second != null && rn.signum() > 0
    val isDefaultPair: Boolean get() = main == Cur.LBP && second == Cur.USD

    /** أصغر وحدة من الثانية → أصغر وحدة من الأساسية (تقريب النصف لأعلى). يرمي ArithmeticException عند التجاوز. */
    fun fromSecond(secMinor: Long): Long {
        val s = second ?: throw ArithmeticException("no second currency")
        require(secMinor >= 0)
        val num = BigInteger.valueOf(secMinor).multiply(rn).multiply(BigInteger.valueOf(main.scale))
        val den = rd.multiply(BigInteger.valueOf(s.scale))
        return num.multiply(BigInteger.TWO).add(den).divide(den.multiply(BigInteger.TWO)).longValueExact()
    }

    /** أصغر وحدة بالأساسية → أصغر وحدة بالثانية (تقريب لأقرب وحدة، النصف لأعلى بالقيمة المطلقة). */
    fun toSecond(mainMinor: Long): Long {
        val s = second ?: return 0L
        if (rn.signum() == 0) return 0L
        val a = BigInteger.valueOf(mainMinor).abs()
        val num = a.multiply(rd).multiply(BigInteger.valueOf(s.scale))
        val den = rn.multiply(BigInteger.valueOf(main.scale))
        val big = num.multiply(BigInteger.TWO).add(den).divide(den.multiply(BigInteger.TWO))
        val c = if (big.bitLength() > 62) Long.MAX_VALUE / 2 else big.toLong()   // عرض فقط: ما نلف الرقم بأسعار شاذة
        return if (mainMinor < 0) -c else c
    }

    // أسماء قديمة محفوظة (الوضع الافتراضي ليرة/دولار)
    fun liraToCents(lira: Long): Long = toSecond(lira)
    fun centsToLira(cents: Long): Long = fromSecond(cents)
    fun dollars(cents: Long): String = Cur.USD.fmt(cents)

    /** مبلغ بالعملة الأساسية. (الاسم القديم «lira» محفوظ.) */
    fun lira(x: Long): String = main.fmt(x)

    /** العرض المعتمد: الأساسية وبجانبها الثانية بين قوسين (إذا موجودة وسعرها محدّد). */
    fun both(x: Long): String = if (hasSecond) "${main.fmt(x)} (${second!!.fmt(toSecond(x))})" else main.fmt(x)

    /** سعر الصرف كنص: «1$ = 89,700 ل.ل» (أو null إذا ما في ثانية فعّالة). */
    fun rateText(): String? {
        val s = second ?: return null
        if (rn.signum() == 0) return null
        return "1${if (s.spaced) " " else ""}${s.sym} = ${ratioText(rn, rd, main)}"
    }

    /** نسبة rn/rd بالأساسية كنص مقروء (حتى 6 خانات عشرية، بدون أصفار زائدة). */
    fun ratioText(n: BigInteger, d: BigInteger, cur: Cur): String {
        val exact = java.math.BigDecimal(n).divide(java.math.BigDecimal(d), 15, java.math.RoundingMode.HALF_UP)
        val bd = (if (exact < java.math.BigDecimal.ONE) exact.round(java.math.MathContext(5, java.math.RoundingMode.HALF_UP)) else exact.setScale(6, java.math.RoundingMode.HALF_UP)).stripTrailingZeros()
        val plain = if (bd.scale() < 0) bd.setScale(0).toPlainString() else bd.toPlainString()
        val whole = plain.substringBefore('.')
        val frac = if (plain.contains('.')) "." + plain.substringAfter('.') else ""
        val g = String.format(Locale.US, "%,d", whole.toBigInteger()) + frac
        return g + (if (cur.spaced) " " else "") + cur.sym
    }
}
