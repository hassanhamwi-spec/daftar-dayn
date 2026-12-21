package org.daftardayn.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * مزوّد خاص (مش مكشوف لباقي التطبيقات) لملف وحيد: صورة الجدول اللي بتلتقطها الكاميرا.
 * تطبيق الكاميرا بياخد إذن كتابة مؤقت على هالرابط بس — التطبيق نفسه ما بيطلب صلاحية الكاميرا ولا التخزين.
 */
class ScanPhotoProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun file(): File = photoFile(context ?: throw FileNotFoundException("no context"))

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (uri.lastPathSegment != NAME) throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file(), ParcelFileDescriptor.parseMode(mode))
    }

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        val f = file()
        c.addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> NAME; OpenableColumns.SIZE -> f.length(); else -> null } }.toTypedArray())
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val NAME = "photo.jpg"
        fun photoFile(ctx: Context): File = File(File(ctx.cacheDir, "scan").apply { mkdirs() }, NAME)
        fun uri(ctx: Context): Uri = Uri.parse("content://${ctx.packageName}.scan/$NAME")
    }
}
