package org.daftardayn.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.daftardayn.app.core.Exporter
import java.io.IOException

/**
 * يكتب تقرير TXT في: Documents/ديون المحطة/<YYYY-MM>/<الملف>
 * عبر MediaStore — بدون أي صلاحية (لا تخزين ولا إنترنت). الملف يظهر بمدير الملفات.
 * إذا الملف موجود ومن إنشاء التطبيق نفسه، يُكتب فوقه (هذا للمسودة فقط؛ تقارير الإغلاق أسماؤها فريدة).
 */
class MediaStoreExporter(private val ctx: Context) : Exporter {
    /** آخر ملف تصدّر (للمشاركة / الحفظ على درايف عبر قائمة المشاركة). */
    var lastUri: Uri? = null
        private set
    var lastName: String? = null
        private set
    var lastContent: String? = null
        private set

    override fun export(month: String, fileName: String, content: String): String {
        val useDocuments = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val top = if (useDocuments) Environment.DIRECTORY_DOCUMENTS else Environment.DIRECTORY_DOWNLOADS
        val rel = "$top/ديون المحطة/$month/"
        val collection: Uri =
            if (useDocuments) MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = ctx.contentResolver

        var uri: Uri? = null
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(rel, fileName),
            null
        )?.use { c ->
            if (c.moveToFirst()) uri = ContentUris.withAppendedId(collection, c.getLong(0))
        }

        // ملف موجود: نكتب فوقه. إذا انحذف من برّا (صف قديم بقاعدة الملفات) أو صار مو مسموح نكتب عليه، ما منفشل:
        // منكمّل بملف جديد باسم تاني حتى ما يضيع التقرير (العيب 10 بمراجعة v1.9).
        val existing = uri
        if (existing != null) {
            try {
                write(resolver, existing, content)
                lastUri = existing; lastName = fileName; lastContent = content
                return "$rel$fileName"
            } catch (_: Exception) { /* ننتقل لملف جديد */ }
        }

        val name = if (existing != null) altName(fileName) else fileName
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target: Uri = resolver.insert(collection, values) ?: throw IOException("ما قدرت أنشئ الملف بـ $rel")
        try {
            write(resolver, target, content)
        } catch (e: Exception) {
            try { resolver.delete(target, null, null) } catch (_: Exception) {}
            throw IOException("ما قدرت أكتب الملف: ${e.message}")
        }
        lastUri = target; lastName = name; lastContent = content
        return "$rel$name"
    }

    private fun write(resolver: android.content.ContentResolver, target: Uri, content: String) {
        val out = resolver.openOutputStream(target, "wt") ?: throw IOException("ما قدرت أفتح الملف للكتابة")
        out.use { it.write(content.toByteArray(Charsets.UTF_8)); it.flush() }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(target, done, null, null)
    }

    /** اسم بديل بدون تضارب: draft.txt ← draft-1731234567890.txt */
    private fun altName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        return base + "-" + System.currentTimeMillis() + ext
    }
}
