package org.daftardayn.app.core

/**
 * بصمة المطوّر (credit): سطر صغير بآخر الكشوفات والتقارير (وبشاشة «عن البرنامج» بالتطبيق).
 * مطفّأة افتراضياً بالنواة (حتى الفحوص الذهبية تضل نفسها)، والتطبيق بيشغّلها عند الإقلاع.
 * رقم النسخة (copyId) بيطلع بالسطر نفسه؛ واسم صاحب النسخة (licensee) بيطلع بشاشة «عن البرنامج» وبالترحيب بس. الاثنين بيجوا من وقت البناء.
 */
object Brand {
    const val OWNER_AR = "حسن الحموي"
    const val OWNER_EN = "Hasan Hamwi"
    const val APP_NAME = "دفتر دين"

    @Volatile var enabled = false
    @Volatile var copyId = ""
    @Volatile var licensee = ""

    /** السطر اللي بيطلع بالتذييل؛ null إذا البصمة مطفّأة. */
    fun footer(): String? {
        if (!enabled) return null
        val sb = StringBuilder("برنامج «$APP_NAME» — تطوير $OWNER_AR ($OWNER_EN)")
        if (copyId.isNotEmpty()) sb.append(" — نسخة رقم ").append(copyId)
        return sb.toString()
    }

    /** تنظيف اسم المحل: بدون محارف مخفية/اتجاه ولا | ولا فواصل أسطر، وحد 40 حرف (بدون قص إيموجي بالنص). */
    fun clean(s: String?): String {
        var t = Text.stripInvisible(s ?: "").replace('|', ' ').replace('\u2028', ' ').replace('\u2029', ' ')
        t = Text.clean(t)
        if (t.length > 40) {
            t = t.take(40)
            if (t.last().isHighSurrogate()) t = t.dropLast(1)
            t = t.trim()
        }
        return t
    }
}
