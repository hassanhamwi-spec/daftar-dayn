package org.daftardayn.app.core

/** صنف زيت من جدول الأسعار. */
data class OilItem(
    val name: String,
    val priceLira: Long,
    val synonyms: List<String>,
    val isAmbiguous: Boolean = false
)

data class Config(val rate: Long, val items: List<OilItem>)

/**
 * ملف الإعدادات الوحيد (assets/station_config.txt):
 *   rate = 89700
 *   الاسم_الرسمي | السعر | مرادف1 | مرادف2 | ... | [ملتبس]
 * الأسطر التي تبدأ بـ # تعليقات.
 */
object ConfigLoader {
    fun parse(text: String): Config {
        var rate = 89_700L
        val items = mutableListOf<OilItem>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.contains("|")) {
                val parts = line.split("|").map { it.trim() }
                val price = parts.getOrNull(1)?.replace(",", "")?.toLongOrNull()
                    ?: throw IllegalArgumentException("سعر غير صالح في: $line")
                require(price > 0) { "سعر غير صالح في: $line" }
                val rest = parts.drop(2).filter { it.isNotEmpty() }
                items.add(OilItem(parts[0], price, rest.filter { it != "[ملتبس]" }, rest.contains("[ملتبس]")))
            } else if (line.contains("=")) {
                val k = line.substringBefore("=").trim()
                val v = line.substringAfter("=").trim().replace(",", "")
                if (k == "rate") rate = v.toLongOrNull()?.takeIf { it > 0 }
                    ?: throw IllegalArgumentException("سعر صرف غير صالح: $line")
            }
        }
        return Config(rate, items)
    }
}

data class Candidate(val name: String, val priceLira: Long)

data class ProductMatch(
    val matched: OilItem?,
    val message: String,
    val candidates: List<OilItem> = emptyList()
)

/**
 * مطابقة صنف الزيت (من H1C المقبول، مع تحسين قاعدة الملتبس):
 * - تطابق تام مع صنف واحد → يُقبل، إلا إذا كان الصنف معلّماً [ملتبس] والصيغة عامة بلا تمييز → سؤال.
 * - تطابق تام مع أكثر من صنف → سؤال بالمرشحين.
 * - تطابق جزئي → سؤال بأقرب المرشحين (حتى 6).
 * - لا شيء → صنف غير معروف.
 */
object ProductMatcher {
    private val distinguishers = listOf("بي", "b", "كبير", "صغير", "12x1", "4x4", "12×1", "4×4")

    fun match(input: String, items: List<OilItem>): ProductMatch {
        val key = Text.key(input)
        if (key.isEmpty()) return ProductMatch(null, "اكتب اسم الصنف")
        val keyNs = key.replace(" ", "")
        val exact = mutableListOf<OilItem>()
        val partial = mutableListOf<OilItem>()
        for (item in items) {
            val keys = (listOf(item.name) + item.synonyms).map { Text.key(it) }
            if (keys.any { it == key || it.replace(" ", "") == keyNs }) exact.add(item)
            else if (key.length >= 2 && keys.any { it.contains(key) || (it.length >= 3 && key.contains(it)) }) partial.add(item)
        }
        return when {
            exact.size == 1 -> {
                val item = exact[0]
                val isOfficial = Text.key(item.name) == key
                if (item.isAmbiguous && !isOfficial && distinguishers.none { key.contains(it) }) {
                    ProductMatch(null, "الصنف «$input» بيحتمل أكثر من نوع", listOf(item))
                } else ProductMatch(item, "مطابق")
            }
            exact.size > 1 -> ProductMatch(null, "«$input» بيطابق أكثر من صنف", exact)
            partial.isNotEmpty() -> ProductMatch(null, "ما لقيت «$input» بالضبط", partial.take(6))
            else -> ProductMatch(null, "ما عرفت الصنف «$input»")
        }
    }
}
