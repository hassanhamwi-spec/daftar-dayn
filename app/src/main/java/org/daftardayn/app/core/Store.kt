package org.daftardayn.app.core

import java.io.File
import java.io.FileOutputStream

/** تصدير ملف TXT إلى «ديون المحطة/<الشهر>/<الملف>». يرجع وصف مكان الملف. يرمي استثناء عند الفشل. */
interface Exporter {
    fun export(month: String, fileName: String, content: String): String
}

/**
 * التخزين الداخلي للتطبيق (ملفات نصية فقط، بدون إنترنت):
 *  current.log  — أحداث اليوم المفتوح (سطر لكل عملية ناجحة، مع fsync بعد كل سطر)
 *  chat.log     — نص المحادثة لليوم المفتوح
 *  names.txt    — أسماء الديون من الأيام السابقة (للتنبيه على الأسماء المتشابهة فقط)
 *  learned.txt  — تأكيدات الكلمات المتعلَّمة (قاموس منفصل عن الحسابات)
 *  settings.log — تعديلات الأسعار وسعر الصرف والصناديق الخاصة (إضافة فقط، بتبقى بين الأيام)
 *  carry.txt    — لقطة أرصدة آخر يوم مغلق (للترحيل الاختياري فقط؛ بتنكتب عند الإغلاق)
 *  archive/     — تقارير الأيام المغلقة وسجلاتها. لا شيء يُحذف تلقائياً.
 */
class FileStore(private val dir: File) {
    private val journal = File(dir, "current.log")
    private val chat = File(dir, "chat.log")
    private val names = File(dir, "names.txt")
    private val vocab = File(dir, "learned.txt")
    private val settings = File(dir, "settings.log")
    private val carry = File(dir, "carry.txt")
    private val archive = File(dir, "archive")

    init { dir.mkdirs() }

    /** إذا آخر بايت بالملف مو \n (سطر ناقص بسبب انقطاع)، لازم نبدأ السطر الجديد بسطر جديد حتى ما ينلصق فيه ويضيع. */
    private fun needsLeadingNewline(f: File): Boolean = try {
        if (!f.exists() || f.length() == 0L) false
        else java.io.RandomAccessFile(f, "r").use { it.seek(f.length() - 1); it.read() != '\n'.code }
    } catch (_: Exception) { false }

    private fun appendSync(f: File, line: String) {
        val lead = if (needsLeadingNewline(f)) "\n" else ""
        FileOutputStream(f, true).use { out ->
            out.write((lead + line + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
    }

    private fun readLines(f: File): List<String> =
        if (f.exists()) f.readText(Charsets.UTF_8).split("\n").filter { it.isNotEmpty() } else emptyList()

    fun readJournal(): List<String> = readLines(journal)
    fun appendJournal(line: String) = appendSync(journal, line)

    fun readNames(): List<String> = readLines(names)
    fun addName(name: String) = appendSync(names, name.replace("\n", " "))

    fun readVocab(): List<String> = readLines(vocab)
    fun appendVocab(line: String) = appendSync(vocab, line)

    fun readSettings(): List<String> = readLines(settings)
    fun settingsTailUnterminated(): Boolean = needsLeadingNewline(settings)

    /** آخر سطر بسجل اليوم ناقص (بدون \n)؟ */
    fun journalTailUnterminated(): Boolean = needsLeadingNewline(journal)

    /**
     * ينقل الذيل الناقص (بعد آخر \n) لملف current.log.torn ويقصّ السجل عند آخر \n،
     * حتى ما يصير «سطر تالف بنص السجل» بعد أول حركة جديدة. ما بيحذف شي: الذيل بيتحفظ جانباً.
     */
    fun quarantineTornTail() {
        val bytes = journal.readBytes()
        val cutAt = bytes.lastIndexOf('\n'.code.toByte()) + 1
        if (cutAt >= bytes.size) return
        FileOutputStream(File(dir, "current.log.torn"), true).use { it.write(bytes.copyOfRange(cutAt, bytes.size) + "\n".toByteArray()); it.flush(); it.fd.sync() }
        java.io.RandomAccessFile(journal, "rw").use { it.setLength(cutAt.toLong()); it.fd.sync() }
    }
    fun appendSettings(line: String) = appendSync(settings, line)

    fun readCarry(): List<String> = readLines(carry)

    /** يكتب لقطة الترحيل بشكل آمن (ملف مؤقت ثم إعادة تسمية). قائمة فاضية = ما في شي للترحيل. */
    fun writeCarry(lines: List<String>) {
        val tmp = File(dir, "carry.txt.tmp")
        FileOutputStream(tmp).use { it.write(lines.joinToString("\n").toByteArray(Charsets.UTF_8)); it.flush(); it.fd.sync() }
        if (!tmp.renameTo(carry)) { carry.writeText(lines.joinToString("\n"), Charsets.UTF_8); tmp.delete() }
    }

    /** اسم آخر يوم مغلق بالأرشيف (للتأكد إنو لقطة الترحيل مو قديمة). */
    fun lastClosedBase(): String? = try {
        File(archive, "logs").listFiles { f -> f.name.endsWith(".log") }?.maxByOrNull { it.lastModified() }?.name?.removeSuffix(".log")
    } catch (_: Exception) { null }

    fun readChat(): List<String> = readLines(chat)
    fun appendChat(line: String) {
        val lead = if (needsLeadingNewline(chat)) "\n" else ""
        FileOutputStream(chat, true).use { it.write((lead + line + "\n").toByteArray(Charsets.UTF_8)) }
    }

    /** هل اسم اليوم المغلق مستعمل من قبل (لتفادي الكتابة فوق تقرير يوم مغلق). */
    fun closedDayExists(base: String): Boolean = File(archive, "logs/$base.log").exists()

    /** كتابة تقرير الإغلاق داخلياً بشكل آمن (ملف مؤقت ثم إعادة تسمية). */
    fun writeReport(month: String, base: String, content: String): File {
        val d = File(archive, "reports/$month").apply { mkdirs() }
        val tmp = File(d, "$base.txt.tmp")
        FileOutputStream(tmp).use { it.write(content.toByteArray(Charsets.UTF_8)); it.flush(); it.fd.sync() }
        val f = File(d, "$base.txt")
        if (!tmp.renameTo(f)) { f.writeText(content, Charsets.UTF_8); tmp.delete() }
        return f
    }

    /** نقل سجل اليوم المغلق ونص محادثته إلى الأرشيف (إعادة تسمية، لا حذف). */
    fun rotate(base: String) {
        val logs = File(archive, "logs").apply { mkdirs() }
        val chats = File(archive, "chats").apply { mkdirs() }
        if (journal.exists()) {
            val target = File(logs, "$base.log")
            if (target.exists()) error("سجل اليوم $base موجود بالأرشيف")
            if (!journal.renameTo(target)) error("ما قدرت انقل سجل اليوم للأرشيف")
        }
        if (chat.exists()) {
            var target = File(chats, "$base.chat")
            var i = 2
            while (target.exists()) target = File(chats, "$base-${i++}.chat")
            chat.renameTo(target)
        }
    }
}
