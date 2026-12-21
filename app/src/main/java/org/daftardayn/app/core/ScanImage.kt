package org.daftardayn.app.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * تجهيز صورة جدول الأسعار قبل القراءة (بدون أندرويد، حتى تنفحص بالاختبارات):
 * تسوية الإضاءة (الظل)، وتعديل الميلان. الصورة بتضل رمادي — التحويل لأبيض/أسود خرّب الحروف العربية بالتجربة.
 */
object ScanImage {
    /** صورة رمادي: px بين 0 (أسود) و255 (أبيض). */
    class Gray(val w: Int, val h: Int, val px: IntArray) {
        operator fun get(x: Int, y: Int) = px[y * w + x]
    }

    fun fromArgb(argb: IntArray, w: Int, h: Int): Gray = Gray(w, h, IntArray(w * h) { i ->
        val c = argb[i]
        (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
    })

    fun toArgb(g: Gray): IntArray = IntArray(g.px.size) { i -> val v = g.px[i]; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }

    /** تسوية الإضاءة: خلفية الورقة = أعلى قيمة بكل مربع، ممسوحة؛ وبعدها كل بكسل ÷ خلفيته، ومدّ التباين. */
    fun flatten(g: Gray): Gray {
        val b = max(8, g.w / 72)
        val gw = ceil(g.w / b.toDouble()).toInt(); val gh = ceil(g.h / b.toDouble()).toInt()
        val grid = IntArray(gw * gh)
        for (y in 0 until g.h) { val gy = y / b; for (x in 0 until g.w) { val i = gy * gw + x / b; val v = g.px[y * g.w + x]; if (v > grid[i]) grid[i] = v } }
        // توسيع 3×3 (يشيل أثر الحروف السميكة) ثم متوسط 5×5 (يمسح)
        val dil = IntArray(grid.size)
        for (y in 0 until gh) for (x in 0 until gw) {
            var m = 0
            for (dy in -1..1) for (dx in -1..1) { val xx = x + dx; val yy = y + dy; if (xx in 0 until gw && yy in 0 until gh) m = max(m, grid[yy * gw + xx]) }
            dil[y * gw + x] = m
        }
        val bg = DoubleArray(grid.size)
        for (y in 0 until gh) for (x in 0 until gw) {
            var s = 0; var n = 0
            for (dy in -2..2) for (dx in -2..2) { val xx = x + dx; val yy = y + dy; if (xx in 0 until gw && yy in 0 until gh) { s += dil[yy * gw + xx]; n++ } }
            bg[y * gw + x] = max(1.0, s.toDouble() / n)
        }
        val out = IntArray(g.px.size)
        for (y in 0 until g.h) {
            val fy = ((y + 0.5) / b - 0.5).coerceIn(0.0, gh - 1.0); val y0 = floor(fy).toInt(); val y1 = min(gh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until g.w) {
                val fx = ((x + 0.5) / b - 0.5).coerceIn(0.0, gw - 1.0); val x0 = floor(fx).toInt(); val x1 = min(gw - 1, x0 + 1); val tx = fx - x0
                val top = bg[y0 * gw + x0] * (1 - tx) + bg[y0 * gw + x1] * tx
                val bot = bg[y1 * gw + x0] * (1 - tx) + bg[y1 * gw + x1] * tx
                val back = top * (1 - ty) + bot * ty
                out[y * g.w + x] = (g.px[y * g.w + x] * 255.0 / back).roundToInt().coerceIn(0, 255)
            }
        }
        // مدّ التباين بين نسبة 1% و99%
        val hist = IntArray(256); out.forEach { hist[it]++ }
        val lo = percentile(hist, out.size, 0.01); val hi = max(lo + 1, percentile(hist, out.size, 0.99))
        for (i in out.indices) out[i] = ((out[i] - lo) * 255.0 / (hi - lo)).roundToInt().coerceIn(0, 255)
        return Gray(g.w, g.h, out)
    }

    private fun percentile(hist: IntArray, n: Int, p: Double): Int {
        val target = (n * p).toLong(); var acc = 0L
        for (v in 0..255) { acc += hist[v]; if (acc > target) return v }
        return 255
    }

    /** عتبة Otsu (للتقدير بس، مش للصورة اللي بتنقرا). */
    fun otsu(hist: IntArray, n: Int): Int {
        var sum = 0.0; for (v in 0..255) sum += v.toDouble() * hist[v]
        var sumB = 0.0; var wB = 0L; var best = 0.0; var th = 127
        for (v in 0..255) {
            wB += hist[v]; if (wB == 0L) continue
            val wF = n - wB; if (wF == 0L) break
            sumB += v.toDouble() * hist[v]
            val mB = sumB / wB; val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; th = v }
        }
        return th
    }

    /**
     * زاوية ميلان أسطر الكتابة بالدرجات (موجب = الأسطر نازلة لليمين بإحداثيات الصورة).
     * بتجرّب زوايا بين ±7° وبتختار اللي بتخلّي مجموع النقاط السودا بكل سطر أحدّ ما يمكن.
     */
    fun estimateSkew(g: Gray, maxDeg: Double = 7.0, step: Double = 0.25): Double {
        val f = max(1, ceil(g.w / 800.0).toInt())
        val hist = IntArray(256); var n = 0
        for (y in 0 until g.h step f) for (x in 0 until g.w step f) { hist[g[x, y]]++; n++ }
        val th = otsu(hist, n)
        var cnt = 0
        for (y in 0 until g.h step f) for (x in 0 until g.w step f) if (g[x, y] <= th) cnt++
        if (cnt < 50) return 0.0
        val xs = IntArray(cnt); val ys = IntArray(cnt); var k = 0
        for (y in 0 until g.h step f) for (x in 0 until g.w step f) if (g[x, y] <= th) { xs[k] = x / f; ys[k] = y / f; k++ }
        val hh = g.h / f + 1; val ww = g.w / f + 1
        var bestA = 0.0; var bestS = -1.0
        var a = -maxDeg
        while (a <= maxDeg + 1e-9) {
            val r = Math.toRadians(a); val c = cos(r); val s = sin(r)
            val off = ww + 2
            val bins = IntArray(hh + 2 * off + 4)
            for (i in xs.indices) { val yy = (ys[i] * c - xs[i] * s).roundToInt() + off; if (yy in bins.indices) bins[yy]++ }
            var score = 0.0; for (v in bins) score += v.toDouble() * v
            if (score > bestS + 1e-6 || (abs(score - bestS) <= 1e-6 && abs(a) < abs(bestA))) { bestS = score; bestA = a }
            a += step
        }
        return bestA
    }

    /** تدوير حول المركز بحيث أسطر مايلة بزاوية deg بتصير أفقية. الأطراف الفاضية أبيض. */
    fun rotate(g: Gray, deg: Double): Gray {
        val r = Math.toRadians(deg); val c = cos(r); val s = sin(r)
        val cx = (g.w - 1) / 2.0; val cy = (g.h - 1) / 2.0
        val out = IntArray(g.px.size)
        for (y in 0 until g.h) for (x in 0 until g.w) {
            val dx = x - cx; val dy = y - cy
            val sx = cx + dx * c - dy * s; val sy = cy + dx * s + dy * c
            val x0 = floor(sx).toInt(); val y0 = floor(sy).toInt()
            if (x0 < 0 || y0 < 0 || x0 + 1 >= g.w || y0 + 1 >= g.h) { out[y * g.w + x] = 255; continue }
            val tx = sx - x0; val ty = sy - y0
            val v = g[x0, y0] * (1 - tx) * (1 - ty) + g[x0 + 1, y0] * tx * (1 - ty) + g[x0, y0 + 1] * (1 - tx) * ty + g[x0 + 1, y0 + 1] * tx * ty
            out[y * g.w + x] = v.roundToInt().coerceIn(0, 255)
        }
        return Gray(g.w, g.h, out)
    }

    /** التجهيز الكامل: تسوية إضاءة ثم تعديل ميلان (إذا أكبر من ربع درجة). */
    fun prepare(g: Gray): Gray {
        val flat = flatten(g)
        val a = estimateSkew(flat)
        return if (abs(a) >= 0.3) rotate(flat, a) else flat
    }

    // ───────── تجميع كلمات القراءة بصفوف ─────────

    /** كلمة مقروءة مع مستطيلها بالصورة. */
    data class Word(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** صف من الجدول: نصه (بترتيب القراءة) ومستطيله (لقص صورة الصف بشاشة المراجعة). */
    data class Line(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

    private val arabic = Regex("[\\u0600-\\u06FF]")
    private val digits3 = Regex("\\d{3}")

    /**
     * بيجمع الكلمات بصفوف حسب الارتفاع (مش حسب ترتيب القراءة) — بيشتغل إذا الاسم يمين أو يسار.
     * الصفوف اللي ما فيها رقم من 3 خانات (عناوين، ضجيج) بتنشال.
     */
    fun group(words: List<Word>): List<Line> {
        val ws = words.map { it.copy(text = Text.clean(Text.stripInvisible(it.text))) }.filter { it.text.isNotEmpty() && it.bottom > it.top }
        if (ws.isEmpty()) return emptyList()
        val hs = ws.map { it.bottom - it.top }.sorted()
        val hMed = hs[hs.size / 2].toDouble()
        val sorted = ws.sortedBy { (it.top + it.bottom) / 2.0 }
        val rows = mutableListOf<MutableList<Word>>()
        var cur = mutableListOf(sorted[0]); var sumC = (sorted[0].top + sorted[0].bottom) / 2.0
        for (w in sorted.drop(1)) {
            val c = (w.top + w.bottom) / 2.0
            if (abs(c - sumC / cur.size) < 0.6 * hMed) { cur.add(w); sumC += c }
            else { rows.add(cur); cur = mutableListOf(w); sumC = c }
        }
        rows.add(cur)
        return rows.mapNotNull { r ->
            val texts = r.map { Text.latinDigits(it.text) }
            if (texts.none { digits3.containsMatchIn(it) }) return@mapNotNull null
            val nonNum = r.filter { w -> w.text.any { it.isLetter() } }
            val rtl = nonNum.count { arabic.containsMatchIn(it.text) } * 2 > nonNum.size
            val ordered = if (rtl) r.sortedByDescending { it.left } else r.sortedBy { it.left }
            Line(ordered.joinToString(" ") { it.text }, r.minOf { it.left }, r.minOf { it.top }, r.maxOf { it.right }, r.maxOf { it.bottom })
        }
    }
}
