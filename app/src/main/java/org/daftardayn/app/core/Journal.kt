package org.daftardayn.app.core

import java.time.LocalDateTime

/**
 * حدث مسجّل في دفتر اليوم (سطر نصي واحد). يُكتب فقط بعد نجاح العملية، ويُعاد تطبيقه عند التشغيل
 * لإعادة بناء اليوم كما كان تماماً (نفس أرقام الحركات ونفس الأوقات).
 */
data class Event(val time: LocalDateTime, val op: String, val args: List<String> = emptyList(), val seq: Int? = null) {
    fun arg(i: Int): String = args.getOrElse(i) { "" }
    fun long(i: Int): Long = arg(i).toLong()
    fun bool(i: Int): Boolean = arg(i) == "1"

    companion object {
        const val OPEN = "OPEN"
        const val CLOSE = "CLOSE"
        const val DEBT = "DEBT"
        const val PAY = "PAY"
        const val REV = "REV"
        const val REN = "REN"
        const val WASEL = "WASEL"
        const val MAIN = "MAIN"
        const val SETTLE = "SETTLE"
        const val OIL = "OIL"
        const val BOX = "BOX"
        const val CBOX = "CBOX"
        const val BDEL = "BDEL"
        const val BNEW = "BNEW"
        const val CARRY = "CARRY"
        /** تحويل: (رقم العملية، الحساب، المبلغ، ملاحظة، موافقة، بصمة: اسم الأصل، مبلغ الأصل) */
        const val XFER = "XFER"
        private const val VERSION = "1"
        /** النسخة 2: نفس السطر + رقم تسلسلي (رقم السطر بسجل اليوم) حتى يُكتشف أي سطر ناقص بالنص، مو بس التالف. */
        private const val VERSION_SEQ = "2"

        fun b(v: Boolean) = if (v) "1" else "0"

        /** بصمة CRC لأي نص (تُستعمل لأسطر الإعدادات كمان). */
        fun crcOf(s: String): String = crc(s)

        private fun esc(s: String) = s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A").replace("\r", "%0D")
        private fun unesc(s: String) = s.replace("%0D", "\r").replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")

        private fun crc(s: String): String {
            val c = java.util.zip.CRC32()
            c.update(s.toByteArray(Charsets.UTF_8))
            return java.lang.Long.toHexString(c.value)
        }

        /** السطر ينتهي بـ |#crc ليُكتشف أي سطر ناقص أو تالف. */
        fun encode(e: Event, seq: Int? = null): String {
            val head = if (seq == null) listOf(VERSION, e.time.toString(), e.op) else listOf(VERSION_SEQ, seq.toString(), e.time.toString(), e.op)
            val body = (head + e.args).joinToString("|") { esc(it) }
            return body + "|#" + crc(body)
        }

        /** يرجع null لسطر تالف (مثلاً سطر ناقص بسبب انقطاع مفاجئ). */
        fun decode(line: String): Event? {
            if (line.isBlank()) return null
            val cut = line.lastIndexOf("|#")
            if (cut < 0) return null
            val body = line.substring(0, cut)
            if (line.substring(cut + 2) != crc(body)) return null
            val p = body.split("|").map { unesc(it) }
            if (p.size >= 3 && p[0] == VERSION) {
                val t = try { LocalDateTime.parse(p[1]) } catch (e: Exception) { return null }
                return Event(t, p[2], p.drop(3))
            }
            if (p.size >= 4 && p[0] == VERSION_SEQ) {
                val n = p[1].toIntOrNull() ?: return null
                if (n < 1) return null
                val t = try { LocalDateTime.parse(p[2]) } catch (e: Exception) { return null }
                return Event(t, p[3], p.drop(4), n)
            }
            return null
        }
    }
}
