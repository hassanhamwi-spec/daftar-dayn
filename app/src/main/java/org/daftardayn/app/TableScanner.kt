package org.daftardayn.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import org.daftardayn.app.core.ScanImage
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * قراءة جدول أسعار من صورة، على الجوال بالكامل (بدون إنترنت ولا صلاحيات):
 * تصغير/تكبير لعرض ~1800، تسوية إضاءة وميلان (ScanImage)، Tesseract عربي+إنجليزي، وتجميع الكلمات بصفوف.
 * النتيجة نص (سطر لكل صف) + صورة مقصوصة لكل صف لشاشة المراجعة. ما في أي حفظ هون.
 */
class TableScanner(private val ctx: Context) {
    class Result(val lines: List<String>, val crops: Map<Int, Bitmap>)

    /** يشغّل على خيط جانبي (بياخد ثواني). بيرمي استثناء برسالة مفهومة إذا فشل. */
    fun scan(uri: Uri): Result {
        val src = decode(uri)
        val targetW = when { src.width < 1800 -> 1800; src.width > 2000 -> 2000; else -> src.width }
        val scaled = if (targetW == src.width) src else Bitmap.createScaledBitmap(src, targetW, max(1, (src.height * targetW.toDouble() / src.width).toInt()), true)
        if (scaled !== src) src.recycle()
        val w = scaled.width; val h = scaled.height
        val argb = IntArray(w * h)
        scaled.getPixels(argb, 0, w, 0, 0, w, h)
        scaled.recycle()
        val prepared = ScanImage.prepare(ScanImage.fromArgb(argb, w, h))
        val bmp = Bitmap.createBitmap(ScanImage.toArgb(prepared), w, h, Bitmap.Config.ARGB_8888)
        val words = ocr(bmp)
        val rows = ScanImage.group(words)
        val crops = HashMap<Int, Bitmap>()
        rows.forEachIndexed { i, r ->
            if (i >= MAX_CROPS) return@forEachIndexed
            val pad = max(8, (r.bottom - r.top) / 3)
            val l = max(0, r.left - pad); val t = max(0, r.top - pad)
            val rr = min(w, r.right + pad); val b = min(h, r.bottom + pad)
            if (rr - l < 4 || b - t < 4) return@forEachIndexed
            var c = Bitmap.createBitmap(bmp, l, t, rr - l, b - t)
            if (c.width > 800) c = Bitmap.createScaledBitmap(c, 800, max(1, c.height * 800 / c.width), true)
            crops[i] = c
        }
        bmp.recycle()
        return Result(rows.map { it.text }, crops)
    }

    private fun decode(uri: Uri): Bitmap {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: throw IllegalStateException("ما قدرت افتح الصورة")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("الملف مش صورة مفهومة")
        var sample = 1
        // فك الصورة مصغّرة من الأول (صورة 12 ميغا كاملة بتاكل ذاكرة كتير): أطول ضلع ~2000–4000
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: throw IllegalStateException("ما قدرت اقرأ الصورة")
        val rot = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (_: Exception) { 0f }
        if (rot == 0f) return bmp
        val m = Matrix().apply { postRotate(rot) }
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (out !== bmp) bmp.recycle()
        return out
    }

    private fun ocr(bmp: Bitmap): List<ScanImage.Word> {
        val base = prepareData()
        val tess = TessBaseAPI()
        try {
            if (!tess.init(base.absolutePath, "ara+eng")) throw IllegalStateException("ما قدرت شغّل قارئ الصور (ملفات اللغة)")
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            tess.setImage(bmp)
            tess.getUTF8Text() // بيشغّل القراءة
            val out = ArrayList<ScanImage.Word>()
            val it = tess.resultIterator ?: return out
            try {
                it.begin()
                do {
                    val level = TessBaseAPI.PageIteratorLevel.RIL_WORD
                    val text = it.getUTF8Text(level) ?: continue
                    if (it.confidence(level) < 0f || text.isBlank()) continue
                    val r = it.getBoundingRect(level)
                    out.add(ScanImage.Word(text, r.left, r.top, r.right, r.bottom))
                } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            } finally { it.delete() }
            return out
        } finally { tess.recycle() }
    }

    /** ملفات اللغة لازم تكون بمسار عادي: بنسخها من داخل التطبيق لمرة وحدة (وبنعيد النسخ إذا الحجم مختلف). */
    private fun prepareData(): File {
        val base = File(ctx.filesDir, "tesseract")
        val dir = File(base, "tessdata").apply { mkdirs() }
        for (name in listOf("ara.traineddata", "eng.traineddata")) {
            val dst = File(dir, name)
            val size = ctx.assets.openFd("tessdata/$name").use { it.length }
            if (dst.exists() && dst.length() == size) continue
            val tmp = File(dir, "$name.tmp")
            ctx.assets.open("tessdata/$name").use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) throw IllegalStateException("ما قدرت جهّز ملفات اللغة") }
        }
        return base
    }

    companion object { private const val MAX_CROPS = 80 }
}
