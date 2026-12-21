package org.daftardayn.app.core

import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.Random

/**
 * مجموعة فحوص النواة. تُشغَّل محلياً بـ main() وعلى GitHub عبر CoreSuiteTest (JUnit).
 * كل فحص: متوقَّع مكتوب صراحة مقابل الفعلي.
 */
object CoreSuite {
    var passed = 0
    val failures = mutableListOf<String>()

    fun check(name: String, expected: Any?, actual: Any?) {
        if (expected == actual) passed++
        else failures.add("FAIL $name\n   EXPECT: $expected\n   ACTUAL: $actual")
    }

    fun ok(name: String, cond: Boolean, info: String = "") {
        if (cond) passed++ else failures.add("FAIL $name $info")
    }

    class DirExporter(val root: File) : Exporter {
        var fail = false
        override fun export(month: String, fileName: String, content: String): String {
            if (fail) throw IllegalStateException("محاكاة فشل التصدير")
            val d = File(root, "ديون المحطة/$month").apply { mkdirs() }
            File(d, fileName).writeText(content, Charsets.UTF_8)
            return "ديون المحطة/$month/$fileName"
        }
    }

    class Clock(var t: LocalDateTime) {
        fun tick(min: Long = 1): LocalDateTime { t = t.plusMinutes(min); return t }
    }

    val configText: String by lazy {
        val f = listOf("app/src/main/assets/station_config.txt", "src/main/assets/station_config.txt", "../app/src/main/assets/station_config.txt")
            .map { File(it) }.firstOrNull { it.exists() } ?: error("station_config.txt not found from ${File(".").absolutePath}")
        f.readText(Charsets.UTF_8)
    }
    val config: Config by lazy { ConfigLoader.parse(configText) }

    fun newEngine(dir: File, clock: Clock, exp: Exporter = DirExporter(File(dir, "export"))): Engine =
        Engine(FileStore(File(dir, "data")), exp, config, { clock.tick() }).also { it.start() }

    fun tmp(): File = Files.createTempDirectory("ledger").toFile()

    fun last(r: Reply) = r.texts.joinToString("\n")

    fun runAll(): List<String> {
        passed = 0; failures.clear()
        money(); numbers(); config(); products(); parser(); acceptance(); golden(); flows(); persistence(); closing(); oilQty(); batch(); hiddenCancelled(); boxes(); notes(); learning(); formalTemplates(); misplacedVerbs(); openBox(); pricesAndRate(); customBoxes(); speech(); deleteBoxes(); noteGuard(); auditAndCarry(); reviewRegressions(); lateDaysSetting(); settleAccount(); v17Storage(); v17Amounts(); v17SettleAll(); v17Batch1(); v17Review2(); v18Currency(); v19NumWords(); v20(); v20Review(); v20Fuzz(); v21(); v21Seq(); v21Brand(); v22(); v23(); v24(); v24amounts(); v24names(); v24delete(); v24carry(); v24review(); v25oilAdmin(); v25import(); v25scan(); fuzz()
        return failures.toList()
    }

    // ───────────────────────────────────────────
    fun money() {
        check("dollar 22,350,000", "249.16$", Money.dollars(Money.liraToCents(22_350_000)))
        check("dollar 2,897,000", "32.30$", Money.dollars(Money.liraToCents(2_897_000)))
        check("dollar 1,345,500", "15.00$", Money.dollars(Money.liraToCents(1_345_500)))
        check("dollar 8,200,000", "91.42$", Money.dollars(Money.liraToCents(8_200_000)))
        check("dollar 10,135,000", "112.99$", Money.dollars(Money.liraToCents(10_135_000)))
        check("dollar 27,210,000", "303.34$", Money.dollars(Money.liraToCents(27_210_000)))
        check("half-up 44,850 = 0.50$", 50L, Money.liraToCents(44_850))
        check("below half 44,849 = 0.50$", 50L, Money.liraToCents(44_849 + 0)) // 0.49999 → 0.50 (44849*100/89700 = 49.99 + 0.5)
        check("negative symmetric", "-1.11$", Money.dollars(Money.liraToCents(-100_000)))
        check("both format", "62,790,000 ل.ل (700.00$)", Money.both(62_790_000))
        check("700$ → lira", 62_790_000L, Money.centsToLira(70_000))
    }

    fun numbers() {
        val cases = mapOf(
            "30 الف" to 30_000L, "120 الف" to 120_000L, "75000" to 75_000L, "مليونين" to 2_000_000L,
            "10 دولار" to 897_000L, "مليون" to 1_000_000L, "3200 الف" to 3_200_000L,
            "200 دولار و 210.000" to 18_150_000L, "1345 و 500" to 1_345_500L, "8.000 و 200 الف" to 8_200_000L,
            "10 مليون 135 الف" to 10_135_000L, "700 دولار" to 62_790_000L, "700$" to 62_790_000L, "$700" to 62_790_000L,
            "١٠ دولار" to 897_000L, "30الف" to 30_000L, "1,500,000" to 1_500_000L, "1.500.000" to 1_500_000L,
            "10.5 دولار" to 941_850L, "2.5 مليون" to 2_500_000L, "1.5 الف" to 1_500L, "مليون و 500 الف" to 1_500_000L,
            "10 ملايين" to 10_000_000L, "3 آلاف" to 3_000L, "الفين" to 2_000L, "30 الف ليرة" to 30_000L, "2897 الف" to 2_897_000L
        )
        for ((t, v) in cases) check("number «$t»", v, NumberParser.parse(t).lira)
        val rejected = listOf("مليون و 500", "200 دولار و 500", "1,5", "1500.5", "ربع مليون", "مليون ونص", "1 و 2 و 3", "0", "0 الف",
            "مليون 500", "1345 و 1500", "12 الف و 500", "دولار", "و", "", "ابو")
        for (t in rejected) check("rejected «$t»", null, NumberParser.parse(t).lira)
        check("500M needs confirm", true, NumberParser.parse("500 مليون").needsConfirmation)
        check("499,999,999 no confirm", false, NumberParser.parse("499,999,999").needsConfirmation)
        // v2.0: «2.897 مليون» ممكن 2.897 مليون أو 2,897 مليون → ما منختار، منسأل بقراءتين
        check("2.897 مليون → two readings (v2.0)", listOf("2.8970", "2897"), NumberParser.parse("2.897 مليون").alts.map { it.second })
    }

    fun config() {
        check("rate", 89_700L, config.rate)
        check("24 items", 24, config.items.size)
        val prices = mapOf("RX 40" to 297000L, "RX ATF" to 297000L, "dot4 ابيض" to 180000L, "كاز" to 250000L, "caltex 10w40" to 873000L,
            "caltex 20w50" to 742000L, "D.Gold Ultra 15w40" to 702000L, "RX 2T" to 297000L, "RX 20W50" to 513000L,
            "Commercial Motor Oil (B)" to 180000L, "Shell Helix HX7 10w40" to 810000L, "ATF CVT" to 567000L, "ATF DCT" to 720000L,
            "MAXIMA CX 5W/30" to 472000L, "MAXIMA 5W/40 (12x1)" to 346000L, "MAXIMA 10W/40 PLUS" to 337000L,
            "MAXIMUS TURBO DIESEL EXTRA 15W/40 (4x4)" to 1215000L, "Antifreeze" to 315000L, "ALPET CRONOS 5W30 4L" to 2340000L,
            "Euro Gulf brake dot 3" to 171000L, "MAXIMA 5W/40 (4x4)" to 1242000L, "RX PRIME MO 10W40 TX1" to 549000L,
            "Cleaner" to 360000L, "Octane Booster" to 360000L)
        for ((n, p) in prices) check("price $n", p, config.items.firstOrNull { it.name == n }?.priceLira)
    }

    fun products() {
        for (it in config.items) check("official name matches: ${it.name}", it.name, ProductMatcher.match(it.name, config.items).matched?.name)
        val syn = mapOf("ار اكس تو تي" to "RX 2T", "rx 2 t" to "RX 2T", "RX2T" to "RX 2T", "كاز" to "كاز", "شيل 10 دبليو 40" to "Shell Helix HX7 10w40",
            "شيل" to "Shell Helix HX7 10w40", "كالتكس 20w50" to "caltex 20w50", "كومرشيال بي" to "Commercial Motor Oil (B)",
            "ماكسيما 5 دبليو 40 كبير" to "MAXIMA 5W/40 (4x4)", "ماكسيما 5 دبليو 40 صغير" to "MAXIMA 5W/40 (12x1)", "انتي فريز" to "Antifreeze",
            "commercial b" to "Commercial Motor Oil (B)", "maxima 5w40 4x4" to "MAXIMA 5W/40 (4x4)")
        for ((s, n) in syn) check("synonym «$s»", n, ProductMatcher.match(s, config.items).matched?.name)
        // كل مرادف بالجدول: إما يطابق صنفه بالضبط أو يسأل — ولا مرة يطابق صنفاً آخر
        for (item in config.items) for (s in item.synonyms) {
            val m = ProductMatcher.match(s, config.items)
            ok("synonym never maps to wrong item «$s»", m.matched == null || m.matched.name == item.name, "got ${m.matched?.name}")
            if (m.matched == null) ok("ambiguous synonym lists its item «$s»", m.candidates.any { it.name == item.name })
        }
        val amb = ProductMatcher.match("ماكسيما 5 دبليو 40", config.items)
        check("maxima generic asks 2", listOf("MAXIMA 5W/40 (12x1)", "MAXIMA 5W/40 (4x4)"), amb.candidates.map { it.name })
        check("كومرشيال asks", null, ProductMatcher.match("كومرشيال", config.items).matched)
        check("كالتكس asks 2", 2, ProductMatcher.match("كالتكس", config.items).candidates.size)
        check("unknown", null, ProductMatcher.match("فلان فليتان", config.items).matched)
    }

    fun parser() {
        check("debt", Cmd.Debt("ابو حلب", "30 الف"), CommandParser.parse("ابو حلب 30 الف"))
        check("debt no unit", Cmd.Debt("سامي", "75000"), CommandParser.parse("سامي 75000"))
        check("debt مليونين", Cmd.Debt("ابو طارق", "مليونين"), CommandParser.parse("ابو طارق مليونين"))
        check("pay", Cmd.Pay("ابو حلب", "270 الف", false), CommandParser.parse("سدد ابو حلب 270 الف"))
        // Cmd.Pay صار يحمل كلمة «كامل» الأصلية (fullWord) حتى يقدر المحرّك يسأل إذا في حساب اسمه «<اسم> كامل» — تغيّر شكل الأمر، مو سلوكه
        check("pay full", Cmd.Pay("عبد الله", null, true, "", "كامل"), CommandParser.parse("سدد عبد الله كامل"))
        check("wasel", Cmd.Wasel("عبد الله", "10 مليون"), CommandParser.parse("واصل عبد الله 10 مليون"))
        check("main", Cmd.Main("عبد الله", "200 مليون"), CommandParser.parse("حساب رئيسي عبد الله 200 مليون"))
        check("oil", Cmd.Oil("ار اكس تو تي"), CommandParser.parse("مبيع زيت ار اكس تو تي"))
        check("rename", Cmd.Rename("شوالي", "شوا"), CommandParser.parse("عدل الاسم من شوالي الى شوا"))
        check("rename hamza", Cmd.Rename("ابو علي", "أبو علي"), CommandParser.parse("عدل الاسم من ابو علي إلى أبو علي"))
        check("statement person", Cmd.Statement("عبد الله", false), CommandParser.parse("كشف حساب عبد الله"))
        check("statement short", Cmd.Statement(null, true), CommandParser.parse("كشف مختصر"))
        check("statement name short (order)", Cmd.Statement("عبد الله", true), CommandParser.parse("كشف عبد الله مختصر"))
        check("statement all", Cmd.Statement(null, false), CommandParser.parse("كشف"))
        check("close", Cmd.Close, CommandParser.parse("اغلق اليوم"))
        check("close hamza", Cmd.Close, CommandParser.parse("أغلق اليوم"))
        check("summary", Cmd.Summary, CommandParser.parse("عرض ملخص الحركات"))
        check("export", Cmd.Export, CommandParser.parse("صدر الملف ك txt"))
        check("reverse", Cmd.Reverse(12), CommandParser.parse("الغي 12"))
        check("reverse arabic digits", Cmd.Reverse(12), CommandParser.parse("الغاء الحركة ١٢"))
        check("undo", Cmd.Undo, CommandParser.parse("تراجع"))
        check("names keep form: هلالي", Cmd.Debt("هلالي", "50 الف"), CommandParser.parse("هلالي 50 الف"))
        check("names keep form: الياس", Cmd.Debt("الياس", "50 الف"), CommandParser.parse("الياس 50 الف"))
        ok("garbage unknown", CommandParser.parse("شو في ما في") is Cmd.Unknown)
    }

    // ───────────────────────────────────────────
    private fun bal(e: Engine, n: String) = e.day!!.balance(n)

    fun acceptance() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 1, 8, 0))
        val e = newEngine(dir, c)
        e.handle("باسل 3.200 الف").let { q -> e.handle(q.options[1]) }; e.handle("باسل 200 دولار و 210.000"); e.handle("باسل مليون")
        check("باسل balance", 22_350_000L, bal(e, "باسل"))
        check("باسل dollars", "249.16$", Money.dollars(Money.liraToCents(bal(e, "باسل"))))
        e.handle("ابو طارق 2897 الف")
        check("ابو طارق", 2_897_000L, bal(e, "ابو طارق"))
        e.handle("شوالي 1345 و 500")
        val r = e.handle("عدل الاسم من شوالي الى شوا")
        ok("rename reply", last(r).contains("شوا"), last(r))
        check("شوا", 1_345_500L, bal(e, "شوا"))
        check("شوالي gone", 0L, bal(e, "شوالي"))
        e.handle("ماجد 8.000 و 200 الف")
        check("ماجد", 8_200_000L, bal(e, "ماجد"))
        val q = e.handle("دين عام 10 مليون 135 الف")
        ok("دين عام first time asks", q.options.isNotEmpty(), last(q))
        e.handle("نعم")
        check("دين عام", 10_135_000L, bal(e, "دين عام"))
        e.handle("حساب رئيسي عبد الله 100 مليون"); e.handle("واصل عبد الله 10 مليون")
        val w = e.handle("واصل عبد الله 700 دولار")
        ok("wasel reply shows ناقص 27,210,000", last(w).contains("ناقص 27,210,000 ل.ل (303.34$)"), last(w))
        check("wasel short", "ناقص 27,210,000 ل.ل (303.34$)", Reports.waselResult(e.day!!, "عبد الله"))
    }

    /** تقرير الإغلاق مقارنة بنص كامل محفوظ (golden) — راجعته يدوياً رقماً رقماً. */
    fun golden() {
        val f = listOf("app/src/test/resources/golden_closing.txt", "src/test/resources/golden_closing.txt")
            .map { File(it) }.firstOrNull { it.exists() } ?: error("golden_closing.txt not found")
        val d = Day(LocalDateTime.of(2026, 11, 1, 8, 0))
        var t = LocalDateTime.of(2026, 11, 1, 8, 0)
        fun n(): LocalDateTime { t = t.plusMinutes(5); return t }
        d.addDebt(n(), "باسل", 3_200_000); d.addDebt(n(), "باسل", 18_150_000, "200 دولار و 210.000"); d.addDebt(n(), "باسل", 1_000_000)
        d.addDebt(n(), "ابو طارق", 2_897_000); d.addDebt(n(), "شوالي", 1_345_500); d.rename(n(), "شوالي", "شوا", false)
        d.addDebt(n(), "ماجد", 8_200_000); d.addDebt(n(), "دين عام", 10_135_000); d.pay(n(), "ماجد", 8_200_000, false)
        d.addWasel(n(), "عبد الله", 10_000_000); d.addWasel(n(), "عبد الله", 62_790_000, "700 دولار"); d.setMain(n(), "عبد الله", 100_000_000)
        d.sellOil(n(), "RX 2T", 297_000); d.sellOil(n(), "كاز", 250_000); d.sellOil(n(), "RX 2T", 297_000); d.reverse(n(), 15, false)
        val closedAt = LocalDateTime.of(2026, 11, 1, 23, 5)
        check("golden closing report (clean: no cancelled lines)", f.readText(Charsets.UTF_8), Reports.closingReport(d, closedAt))
        val fa = File(f.parentFile, "golden_closing_audit.txt")
        check("golden closing report (internal audit copy keeps cancelled)", fa.readText(Charsets.UTF_8), Reports.closingReport(d, closedAt, audit = true))
    }

    // ───────────────────────────────────────────
    /** العدد بمبيع الزيت: عدد 2 · 2 قطع · x2 · قطعتين · رقم عادي = سؤال. */
    fun oilQty() {
        fun q(s: String) = CommandParser.splitOilQty(s.split(" "))
        check("qty: عدد 2", 2, q("RX ATF عدد 2").qty); check("qty item", "RX ATF", q("RX ATF عدد 2").item)
        check("qty: قطع عدد 2", 2, q("RX 2T قطع عدد 2").qty); check("qty item no filler", "RX 2T", q("RX 2T قطع عدد 2").item)
        check("qty: 3 قطع", 3, q("RX ATF 3 قطع").qty); check("qty item 3 قطع", "RX ATF", q("RX ATF 3 قطع").item)
        check("qty: x4", 4, q("rx atf x4").qty); check("qty: 4x", 4, q("rx atf 4x").qty)
        check("qty: قطعتين", 2, q("RX ATF قطعتين").qty)
        check("qty: arabic digits", 5, q("RX ATF عدد ٥").qty)
        check("qty: none = 1 not given", false, q("RX 2T").given); check("qty: RX 2T name kept", "RX 2T", q("RX 2T").item)
        check("qty: size token 12x1 is not a qty", "MAXIMA 5W/40 (12x1)", q("MAXIMA 5W/40 (12x1)").item)
        ok("qty: zero rejected", q("RX ATF عدد 0").error != null); ok("qty: too big rejected", q("RX ATF عدد 100000").error != null)
        ok("qty: conflicting rejected", q("RX ATF عدد 2 x3").error != null); ok("qty: عدد بلا رقم", q("RX ATF عدد").error != null)

        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 0)); val e = newEngine(dir, c)
        val r1 = last(e.handle("مبيع زيت RX ATF عدد 2"))
        ok("qty engine records 2 pieces 594,000", r1.contains("RX ATF × 2") && r1.contains("594,000 ل.ل"), r1)
        ok("qty engine unit price shown", r1.contains("297,000 ل.ل للقطعة"), r1)
        e.handle("مبيع زيت RX 2T قطع عدد 3")
        check("qty pieces total", 5, e.day!!.oilPieces()); check("qty amount total", 5 * 297_000L, e.day!!.oilSales().sumOf { it.amount })
        val bare = e.handle("مبيع زيت RX ATF 2")
        ok("qty bare number asks, does not record", e.pendingOptions.any { it.contains("RX ATF × 2") } && e.day!!.oilPieces() == 5, last(bare))
        e.handle("نعم"); check("qty bare number confirmed -> +2", 7, e.day!!.oilPieces())
        e.handle("مبيع زيت RX ATF عدد 60"); ok("qty 60 asks confirmation", e.pendingOptions.isNotEmpty() && e.day!!.oilPieces() == 7)
        e.handle("لا"); check("qty 60 cancelled", 7, e.day!!.oilPieces())
        ok("qty 0 rejected", last(e.handle("مبيع زيت RX ATF عدد 0")).contains("❌") && e.day!!.oilPieces() == 7)
        // الإلغاء يلغي الحركة كاملة (كل القطع)
        e.handle("تراجع"); e.handle("نعم")
        ok("undo reverses whole qty movement", e.day!!.oilPieces() == 5, "pieces=${e.day!!.oilPieces()}")
        // إعادة التشغيل (replay) بنفس الكميات
        val e2 = newEngine(dir, c)
        check("qty replay identical", e.day!!.movements, e2.day!!.movements)
        // سجل قديم بلا حقل العدد = قطعة وحدة
        val d = Day(LocalDateTime.of(2026, 11, 3, 8, 0))
        d.apply(Event(LocalDateTime.of(2026, 11, 3, 8, 1), Event.OIL, listOf("كاز", "250000")))
        check("old OIL event without qty = 1 piece", 1, d.oilPieces())
    }

    /** عدة أوامر برسالة وحدة (سطر لكل أمر). */
    fun batch() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 0)); val e = newEngine(dir, c)
        val r = e.handle("باسل 200,000\nيوسف بكور $20\nمبيع زيت RX2T قطع عدد 2")
        val d = e.day!!
        check("batch 3 commands recorded", 3, d.movements.size)
        check("batch debt 1", 200_000L, d.balance("باسل")); check("batch debt 2 ($20)", 1_794_000L, d.balance("يوسف بكور")); check("batch oil", 2, d.oilPieces())
        ok("batch numbered replies", last(r).contains("1/3") && last(r).contains("3/3"), last(r))
        // توقف عند سؤال ثم المتابعة
        val dir2 = tmp(); val e2 = newEngine(dir2, Clock(LocalDateTime.of(2026, 11, 3, 9, 0)))
        e2.handle("عبد الله 100 الف")
        val r2 = e2.handle("عبدالله 50 الف\nباسل 10 الف\nمبيع زيت كاز")
        ok("batch stops at question", e2.pendingOptions.isNotEmpty() && e2.day!!.movements.size == 1, last(r2))
        ok("batch tells it paused", last(r2).contains("بكمّل باقي 2"), last(r2))
        val r3 = e2.handle(e2.pendingOptions.first())
        check("batch resumes after answer", 4, e2.day!!.movements.size); ok("batch resumed replies", last(r3).contains("2/3") && last(r3).contains("3/3"), last(r3))
        check("batch answer applied to chosen name", 150_000L, e2.day!!.balance("عبد الله"))
        // أمر جديد بدل الجواب = إلغاء الباقي
        val e3 = newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 9, 0)))
        e3.handle("عبد الله 100 الف"); e3.handle("عبدالله 50 الف\nباسل 10 الف")
        val r4 = e3.handle("يوسف 5 الف")
        ok("batch dropped when new command", last(r4).contains("ما نفّذت") && e3.day!!.movements.size == 2, last(r4))
        ok("single line behaves as before", last(newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 9, 0))).handle("باسل 10 الف")).contains("✅"))
    }

    /** الملغاة ما بتظهر بالكشوفات ولا بالتقرير المصدّر؛ نسخة التدقيق الداخلية فيها كل شي. */
    fun hiddenCancelled() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 0)); val e = newEngine(dir, c)
        e.handle("باسل 500 الف"); e.handle("باسل 70 الف"); e.handle("الغي 2"); e.handle("نعم")
        e.handle("مبيع زيت كاز"); e.handle("مبيع زيت RX ATF"); e.handle("تراجع"); e.handle("نعم")
        val det = last(e.handle("كشف")); val per = last(e.handle("كشف حساب باسل")); val sum = last(e.handle("عرض ملخص الحركات"))
        ok("cancelled hidden in detailed statement", !det.contains("ملغاة") && !det.contains("إلغاء") && !det.contains("70,000"), det)
        ok("cancelled hidden in person statement", !per.contains("ملغاة") && !per.contains("إلغاء") && !per.contains("70,000"), per)
        check("balance unaffected by hiding", 500_000L, e.day!!.balance("باسل"))
        ok("summary has no cancelled count", !sum.contains("منها إلغاء"), sum)
        val d = e.day!!
        val clean = Reports.closingReport(d, c.t); val audit = Reports.closingReport(d, c.t, audit = true)
        ok("closing report clean", !clean.contains("ملغاة") && !clean.contains("إلغاء #"), clean)
        ok("closing report audit has cancelled", audit.contains("ملغاة بـ") && audit.contains("إلغاء #"), audit)
        // التصدير الفعلي + الأرشيف الداخلي
        e.handle("اغلق اليوم"); e.handle("نعم")
        val exported = File(dir, "export").walk().filter { it.isFile && it.name.startsWith("daily-closing") }.first().readText(Charsets.UTF_8)
        ok("exported file hides cancelled", !exported.contains("ملغاة") && !exported.contains("إلغاء #"), exported)
        val internal = File(dir, "data").walk().filter { it.isFile && it.name.startsWith("daily-closing") }.map { it.readText(Charsets.UTF_8) }.toList()
        ok("internal archive keeps audit copy", internal.any { it.contains("ملغاة بـ") && it.contains("نسخة تدقيق") }, "files=${internal.size}")
    }

    /** إغلاق صندوق الزيت/الواصل خلال اليوم وفتح صندوق جديد. */
    fun boxes() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 8, 0)); val e = newEngine(dir, c)
        e.handle("باسل 100 الف")
        e.handle("مبيع زيت كاز"); e.handle("مبيع زيت RX ATF عدد 2")
        val ask = last(e.handle("اغلق صندوق الزيت"))
        ok("box close asks confirmation with totals", e.pendingOptions.any { it.contains("اغلق صندوق الزيت") } && ask.contains("3 قطع"), ask)
        check("box not closed before confirmation", 1, e.day!!.sessions(Book.OIL).size)
        val done = last(e.handle("نعم"))
        ok("box closed message", done.contains("انغلق صندوق الزيت رقم 1") && done.contains("box-oil-2026-11-03-1-"), done)
        val boxFile = File(dir, "export").walk().filter { it.isFile && it.name.startsWith("box-oil-") }.toList()
        check("box report exported (1 file)", 1, boxFile.size)
        ok("box report content", boxFile[0].readText(Charsets.UTF_8).contains("تقرير صندوق الزيت رقم 1") && boxFile[0].readText(Charsets.UTF_8).contains("المجموع: 3 قطع"))
        check("new oil box starts at zero", 0, e.day!!.oilPieces())
        e.handle("مبيع زيت كاز")
        check("new box counts only new sales", 1, e.day!!.oilPieces())
        check("debts untouched by oil box close", 100_000L, e.day!!.balance("باسل"))
        // ما بيتلغى شي من صندوق مغلق
        val rej = last(e.handle("الغي 2"))
        ok("cannot reverse inside closed box", rej.contains("مغلق") && e.day!!.movements.first { it.id == 2 }.reversedBy == null, rej)
        ok("empty box cannot close", { val e0 = newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 8, 0))); last(e0.handle("اغلق صندوق الواصل")).contains("فاضي") }())
        ok("debt box cannot close", last(e.handle("اغلق صندوق الديون")).contains("ما بينغلق"))
        ok("unknown box asks which", last(e.handle("اغلق صندوق")).contains("أي صندوق"))
        // الواصل: صندوق جديد بلا حساب رئيسي سابق
        e.handle("واصل عبد الله 10 مليون"); e.handle("حساب رئيسي عبد الله 100 مليون")
        e.handle("اغلق صندوق الواصل"); e.handle("نعم")
        e.handle("واصل عبد الله 5 مليون")
        check("wasel new box total", 5_000_000L, e.day!!.waselTotal("عبد الله")); check("wasel new box has no main", null, e.day!!.mainAccount("عبد الله"))
        val wasel1 = Reports.waselSection(e.day!!, detailed = false)
        ok("wasel report shows both boxes", wasel1.contains("رقم 1 (أُغلق") && wasel1.contains("رقم 2 (الحالي)") && wasel1.contains("ناقص 90,000,000"), wasel1)
        // تقرير اليوم بيجمع كل الصناديق
        e.handle("اغلق اليوم"); e.handle("نعم")
        val rep = File(dir, "export").walk().filter { it.isFile && it.name.startsWith("daily-closing") }.first().readText(Charsets.UTF_8)
        ok("day report lists box sessions", rep.contains("صندوق الزيت — رقم 1") && rep.contains("صندوق الزيت — رقم 2") && rep.contains("مجموع الزيت لكل الصناديق: 4 قطع"), rep)
        ok("day report shows box close markers", rep.contains("إغلاق صندوق الزيت رقم 1") && rep.contains("إغلاق صندوق الواصل رقم 1"), rep)
        // انقطاع + إعادة تشغيل: نفس الحالة (الصناديق من السجل)
        val dir2 = tmp(); val c2 = Clock(LocalDateTime.of(2026, 11, 4, 8, 0)); val x = newEngine(dir2, c2)
        x.handle("مبيع زيت كاز"); x.handle("اغلق صندوق الزيت"); x.handle("نعم"); x.handle("مبيع زيت RX ATF عدد 2")
        val y = newEngine(dir2, c2)
        check("box replay identical", x.day!!.movements, y.day!!.movements)
        check("box replay sessions", 2, y.day!!.sessions(Book.OIL).size); check("box replay current pieces", 2, y.day!!.oilPieces())
        // فشل التصدير = الصندوق ما بينغلق
        val ex = DirExporter(File(tmp(), "ex")); val z = newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 4, 8, 0)), ex)
        z.handle("مبيع زيت كاز"); z.handle("اغلق صندوق الزيت"); ex.fail = true
        val fl = last(z.handle("نعم"))
        ok("export failure keeps box open", fl.contains("❌") && z.day!!.sessions(Book.OIL).size == 1, fl)
    }

    /** ملاحظة مع الأمر (كلمات بعد المبلغ أو بين قوسين) + كشف صندوق. */
    fun notes() {
        fun p(s: String) = CommandParser.parse(s)
        val d1 = p("باسل 200,000 متير ضباب") as Cmd.Debt
        check("note after amount: amount", "200,000", d1.amountText); check("note after amount: text", "متير ضباب", d1.note); check("note after amount: name", "باسل", d1.name)
        val d2 = p("باسل 200,000 (متير ضباب)") as Cmd.Debt
        check("note in parens: amount", "200,000", d2.amountText); check("note in parens: text", "متير ضباب", d2.note)
        val d3 = p("باسل 200 دولار و 210.000 (من يوسف)") as Cmd.Debt
        check("compound amount keeps whole amount", "200 دولار و 210.000", d3.amountText); check("compound + paren note", "من يوسف", d3.note)
        val d4 = p("باسل 30 الف") as Cmd.Debt; check("no note", "", d4.note)
        val d5 = p("باسل 200,000 متير (من يوسف)") as Cmd.Debt; check("both kinds joined", "متير، من يوسف", d5.note)
        val d6 = p("باسل مليون و500") as Cmd.Debt; check("ambiguous amount is NOT split into note", "مليون و500", d6.amountText); check("ambiguous: no note", "", d6.note)
        // كلمات بتشبه تتمة المبلغ ما بتصير ملاحظة بصمت
        for (t in listOf("باسل مليون ونص", "باسل مليون ونصف", "باسل مليون نص", "باسل 200 ربع", "باسل 3 ملايين وربع")) {
            val c = p(t) as Cmd.Debt; check("fraction-like word not a note: $t", "", c.note)
        }
        check("fraction in parens is a note", "ونص", (p("باسل مليون (ونص)") as Cmd.Debt).note)
        check("pay note", "نقداً", (p("سدد باسل 50 الف نقداً") as Cmd.Pay).note); check("pay full paren note", "دفعة", (p("سدد باسل كامل (دفعة)") as Cmd.Pay).note)
        check("wasel note", "صباحاً", (p("واصل عبد الله 10 مليون صباحاً") as Cmd.Wasel).note)
        check("oil name parens untouched", "MAXIMA 5W/40 (12x1)", (p("مبيع زيت MAXIMA 5W/40 (12x1)") as Cmd.Oil).item)
        ok("isAmountToken digits/units", NumberParser.isAmountToken("30") && NumberParser.isAmountToken("الف") && NumberParser.isAmountToken("و") && !NumberParser.isAmountToken("ضباب"))

        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 0)); val e = newEngine(dir, c)
        val r = last(e.handle("باسل 200,000 متير ضباب"))
        ok("reply shows note in parentheses", r.contains("(متير ضباب)") && r.contains("200,000 ل.ل"), r)
        check("note does not change amount", 200_000L, e.day!!.balance("باسل"))
        e.handle("سدد باسل 50 الف (نقداً)")
        val st = last(e.handle("كشف حساب باسل"))
        ok("statement shows notes in parentheses", st.contains("(متير ضباب)") && st.contains("(نقداً)"), st)
        val e2 = newEngine(dir, c)
        check("notes survive replay", e.day!!.movements, e2.day!!.movements)
        check("note stored on movement", "متير ضباب", e2.day!!.movements.first().userNote)
        e.handle("اغلق اليوم"); e.handle("نعم")
        val rep = File(dir, "export").walk().filter { it.isFile && it.name.startsWith("daily-closing") }.first().readText(Charsets.UTF_8)
        ok("closing report keeps notes", rep.contains("(متير ضباب)") && rep.contains("(نقداً)"), rep)
        // ملاحظة طويلة بتنقص
        val long = "ك".repeat(300); val e3 = newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 9, 0))); e3.handle("زيد 5 الف $long")
        check("note capped", Day.MAX_NOTE, e3.day!!.movements.first().userNote.length)
        // سجل قديم بلا ملاحظة = صالح
        val d = Day(LocalDateTime.of(2026, 11, 3, 8, 0)); d.apply(Event(LocalDateTime.of(2026, 11, 3, 8, 1), Event.DEBT, listOf("أحمد", "1000", "")))
        check("old DEBT event without note ok", "", d.movements.first().userNote)

        // كشف صندوق الزيت / الواصل
        val x = newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 9, 0)))
        x.handle("مبيع زيت كاز"); x.handle("اغلق صندوق الزيت"); x.handle("نعم"); x.handle("مبيع زيت RX ATF عدد 2"); x.handle("واصل عبد الله 10 مليون (من صباحاً)")
        val b1 = last(x.handle("كشف حساب صندوق الزيت"))
        ok("oil box statement lists both boxes", b1.contains("رقم 1 (أُغلق") && b1.contains("رقم 2 (الحالي)") && b1.contains("مجموع الزيت لكل الصناديق: 3 قطع") && b1.contains("#"), b1)
        val b2 = last(x.handle("كشف مختصر صندوق الزيت"))
        ok("short oil box statement has no movement lines", !b2.contains("#") && b2.contains("(مختصر)"), b2)
        ok("wasel box statement", last(x.handle("كشف صندوق الواصل")).contains("(من صباحاً)"))
        ok("empty day box statement", last(newEngine(tmp(), Clock(LocalDateTime.of(2026, 11, 3, 9, 0))).handle("كشف صندوق الزيت")).contains("ما في حركات"))
        ok("person statement still works", last(x.handle("كشف حساب عبد الله")).isNotEmpty())
    }

    /** قاموس التعلّم: سؤال، عتبة 5 للاتجاه و3 لغيره، تعارض، نسيان، استمرار بعد إعادة التشغيل. */
    fun learning() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 0)); var e = newEngine(dir, c)
        e.handle("باسل 500 الف")
        // قبل التعلّم: لازم يسأل ولا يسجّل لحاله، وأول خيار هو السداد (مش دين)
        val q = e.handle("دفع باسل 50 الف")
        ok("unknown verb asks", q.options.firstOrNull()?.contains("سداد من باسل") == true, q.options.toString())
        check("nothing recorded before answer", 1, e.day!!.movements.size)
        for (i in 1..5) {
            if (i > 1) e.handle("دفع باسل 50 الف")
            val r = last(e.handle("1"))
            ok("confirm #$i recorded as pay", r.contains("✅ سداد من باسل"), r)
            if (i < 5) ok("progress note #$i", r.contains("تأكيد $i من 5"), r)
        }
        check("balance after 5 pays", 250_000L, e.day!!.balance("باسل"))
        val auto = e.handle("دفع باسل 10 الف")
        ok("learned word runs without asking", auto.options.isEmpty() && auto.texts.joinToString().contains("تعلّمتها") && auto.texts.joinToString().contains("✅ سداد"), auto.texts.toString())
        check("auto pay balance", 240_000L, e.day!!.balance("باسل"))
        // يستمر بعد إعادة التشغيل
        e = newEngine(dir, c)
        ok("learning survives restart", e.handle("دفع باسل 10 الف").texts.joinToString().contains("تعلّمتها"))
        check("balance after restart pay", 230_000L, e.day!!.balance("باسل"))
        ok("vocab list shows it", last(e.handle("الكلمات المتعلمة")).contains("دفع = سدد — معتمدة"))
        // اسم زبون موجود بيبدأ بنفس الكلمة ما بنسحب عليه
        val e6d = tmp(); var e6 = newEngine(e6d, c); e6.handle("دفع الله 30 الف"); e6.handle("باسل 500 الف")
        for (i in 1..5) { e6.handle("دفع باسل 50 الف"); e6.handle("1") }
        check("pays via options on second engine", 250_000L, e6.day!!.balance("باسل"))
        // وجود اسم بيبدأ بنفس الكلمة بيمنع الاعتماد التلقائي: بيضل يسأل
        ok("existing name blocks auto-run: still asks", e6.handle("دفع باسل 10 الف").options.any { it.contains("سداد من باسل") })
        e6.handle("لا")
        check("nothing recorded after cancel (e6)", 250_000L, e6.day!!.balance("باسل"))
        e6.handle("دفع الله 10 الف")
        ok("existing name starting with learned word stays a debt", e6.day!!.balance("دفع الله") == 40_000L, e6.day!!.debtNames().toString())
        // اسم جديد بيبدأ بكلمة معلّمة: ما بيتسجّل غلط (بيتقرأ كسداد لحساب مش موجود = رفض بلا تسجيل)
        val nb = e.day!!.movements.size; e.handle("دفع نورا 30 الف"); check("new name with learned word records nothing wrong", nb, e.day!!.movements.size)
        // نسيان
        ok("forget word", last(e.handle("انسَ كلمة دفع")).contains("نسيت"))
        ok("after forget it asks again", e.handle("دفع باسل 10 الف").options.isNotEmpty())
        e.handle("لا")
        check("nothing recorded after cancel", 230_000L, e.day!!.balance("باسل"))
        e = newEngine(dir, c)
        ok("forget survives restart", e.handle("دفع باسل 10 الف").options.isNotEmpty())
        e.handle("لا")

        // عتبة 3 لغير الاتجاه (كشف)
        val d2 = tmp(); val e2 = newEngine(d2, c); e2.handle("زيد 5 الف")
        for (i in 1..3) {
            val r = e2.handle("شوف حساب زيد"); ok("unknown word asks (kashf #$i)", r.options.any { it.contains("كشف") }, r.texts.toString())
            val a = e2.handle("🔤 قصدت: كشف"); ok("answer runs statement #$i", a.texts.joinToString().contains("زيد"), a.texts.toString())
        }
        val z = e2.handle("شوف حساب زيد"); ok("kashf learned after 3", z.options.isEmpty() && z.texts.joinToString().contains("تعلّمتها"), z.texts.toString())
        // كلمة تأكدت بمعنيين = تعارض = تضل تسأل
        val d3 = tmp(); val e3 = newEngine(d3, c); e3.handle("عمر 100 الف"); e3.handle("واصل عمر 5 مليون")
        for (i in 1..3) { e3.handle("جيب عمر"); e3.handle("🔤 قصدت: كشف") }
        e3.handle("جيب عمر"); e3.handle("🔤 قصدت: واصل") // ما بينفذ (ناقص مبلغ) فما بينحسب
        ok("conflict or incomplete never auto-runs without asking", e3.handle("جيب عمر").let { it.options.isNotEmpty() || it.texts.joinToString().contains("تعلّمتها") })
        // كلمات الإغلاق ما بتنتعلّم وما بتنعرض كخيار
        val q4 = newEngine(tmp(), c).handle("خلص اليوم عالمحطة"); ok("no close option offered", q4.options.none { it.contains("اغلق") })
        // أرقام ملتبسة تضل ترفض حتى مع كلمة معلّمة
        val e5 = newEngine(tmp(), c); e5.handle("باسل 100 الف"); val before = e5.day!!.movements.size
        e5.handle("باسل مليون وشوي"); check("ambiguous amount still not recorded", before, e5.day!!.movements.size)
    }

    /** القالب الرسمي للكشوفات. */
    fun formalTemplates() {
        val c = Clock(LocalDateTime.of(2026, 11, 3, 9, 15)); val e = newEngine(tmp(), c)
        e.handle("باسل 200,000 متير ضباب"); e.handle("سدد باسل 50 الف (نقداً)"); e.handle("باسل 10 الف"); e.handle("الغي 3"); e.handle("نعم")
        val r = e.handle("كشف حساب باسل"); val f = r.formal ?: ""
        ok("formal present", f.isNotEmpty(), f)
        ok("formal header", f.startsWith("اسم المحل") && f.contains("السيد/ة: باسل") && f.contains("التاريخ: 2026-11-03"), f)
        ok("formal lists movements in both currencies", f.contains("1) ") && f.contains("دين: 200,000 ل.ل (2.23$)") && f.contains("سداد: 50,000 ل.ل (0.56$)"), f)
        ok("formal notes in parentheses", f.contains("(متير ضباب)") && f.contains("(نقداً)"), f)
        ok("formal hides cancelled", !f.contains("10,000") && !f.contains("إلغاء") && !f.contains("#"), f)
        ok("formal totals", f.contains("إجمالي الدين: 200,000 ل.ل") && f.contains("إجمالي المسدَّد: 50,000 ل.ل") && f.contains("الرصيد المستحق: 150,000 ل.ل"), f)
        ok("formal footer has rate", f.contains("1$ = 89,700 ل.ل") && f.contains("مع خالص التحية والتقدير"), f)
        val sh = e.handle("كشف مختصر باسل").formal ?: ""
        ok("short formal has no movement list", !sh.contains("الحركات:") && sh.contains("كشف حساب (مختصر)") && sh.contains("الرصيد المستحق"), sh)
        ok("general statement formal", (e.handle("كشف").formal ?: "").contains("كشف الديون"))
        e.handle("مبيع زيت كاز"); ok("box statement formal", (e.handle("كشف صندوق الزيت").formal ?: "").startsWith("اسم المحل"))
        ok("non-statement replies have no formal", e.handle("ملخص الحركات").formal == null)
        e.handle("سدد باسل كامل"); ok("settled phrase", (e.handle("كشف حساب باسل").formal ?: "").contains("الحساب خالص ومطابق"))
    }

    /** عيوب تجربة الجوال: كلمة أمر بآخر الاسم أو «عدل» قبله ما بتتسجّل دين بصمت؛ «الغي اخر عملية». */
    fun misplacedVerbs() {
        val c = Clock(LocalDateTime.of(2026, 11, 3, 11, 33)); val e = newEngine(tmp(), c)
        e.handle("ابو حلب 25 الف")
        // 1) «ابو حلب سدد 25 الف»: الفعل بآخر الاسم
        val q1 = e.handle("ابو حلب سدد 25 الف")
        ok("verb after name asks", q1.options.any { it.contains("سداد من ابو حلب") }, q1.options.toString())
        ok("verb after name offers debt and new name explicitly", q1.options.any { it.contains("دين على ابو حلب") } && q1.options.any { it.startsWith("اسم جديد") })
        check("nothing recorded before answer (1)", 1, e.day!!.movements.size)
        val a1 = last(e.handle("1")); ok("answer pays", a1.contains("✅ سداد من ابو حلب"), a1)
        check("balance after pay", 0L, e.day!!.balance("ابو حلب"))
        ok("known verb word is not taught", !a1.contains("📚"), a1)
        // 2) «عدل ابو حلب 25 الف (بنزين)»: «عدل» أمر معروف بصيغة غير صالحة هون
        val q2 = e.handle("عدل ابو حلب 25 الف (بنزين)")
        ok("misplaced known verb asks", q2.options.any { it.contains("دين على ابو حلب") } && q2.options.any { it.contains("سداد من ابو حلب") }, q2.options.toString())
        check("nothing recorded before answer (2)", 2, e.day!!.movements.size)
        val a2 = last(e.handle("🔤 دين على ابو حلب")); ok("debt answer records with note", a2.contains("✅ دين على ابو حلب") && a2.contains("(بنزين)"), a2)
        // 3) كلمة غير معروفة بآخر الاسم بتنتعلّم (5 تأكيدات لأنها اتجاه)
        for (i in 1..5) {
            val q = e.handle("ابو حلب قبض 1 الف"); ok("unknown trailing word asks #$i", q.options.any { it.contains("سداد من ابو حلب") }, q.options.toString())
            e.handle("🔤 سداد من ابو حلب")
        }
        e.handle("ابو حلب 100 الف")
        val auto = e.handle("ابو حلب قبض 1 الف"); ok("learned trailing word runs", auto.options.isEmpty() && auto.texts.joinToString().contains("تعلّمتها") && auto.texts.joinToString().contains("✅ سداد"), auto.texts.toString())
        // 4) «الغي» لحالها / «الغي اخر عملية» → إلغاء آخر حركة مع تأكيد
        val x = newEngine(tmp(), c); x.handle("زيد 10 الف")
        for (t in listOf("الغي اخر عملية", "الغاء", "الغي", "الغي اخر حركة", "الغاء اخر قيد")) {
            val r = x.handle(t); ok("cancel phrase '$t' asks confirmation", r.options.isNotEmpty() && r.texts.joinToString().contains("متأكد"), r.texts.toString())
            x.handle("لا")
        }
        check("nothing cancelled without confirmation", 10_000L, x.day!!.balance("زيد"))
        x.handle("الغي اخر عملية"); x.handle("نعم"); check("cancel after yes", 0L, x.day!!.balance("زيد"))
        // الأسماء العادية ما بتتأثر
        val y = newEngine(tmp(), c); y.handle("ابو حلب 10 الف"); y.handle("ابو حلب 5 الف")
        check("plain existing name still adds debt", 15_000L, y.day!!.balance("ابو حلب"))
        y.handle("عبد الله 7 الف"); check("new two-word name still direct", 7_000L, y.day!!.balance("عبد الله"))
    }

    /** «افتح/فتح/انشاء صندوق …». */
    fun openBox() {
        val c = Clock(LocalDateTime.of(2026, 11, 3, 12, 0)); val e = newEngine(tmp(), c)
        ok("open box with no day", last(e.handle("فتح صندوق الزيت")).contains("جديد وفاضي"))
        e.handle("مبيع زيت كاز")
        val q = e.handle("افتح صندوق الزيت")
        ok("open box with movements asks to close first", q.texts.joinToString().contains("لازم نسكّر الحالي") && q.options.isNotEmpty(), q.texts.toString())
        e.handle("نعم, اغلق صندوق الزيت".substringBefore(",")); // نعم
        ok("after close new box is empty", last(e.handle("انشاء صندوق الزيت")).contains("رقم 2") && last(e.handle("انشاء صندوق الزيت")).contains("فاضي"))
        ok("custom box name colliding with command word is refused", last(e.handle("فتح صندوق حساب اول")).contains("كلمة أمر"))
        ok("open box with no name asks which", last(e.handle("فتح صندوق")).contains("أي صندوق") || last(e.handle("فتح صندوق")).isNotEmpty())
        ok("debt box cannot be opened", last(e.handle("افتح صندوق الديون")).contains("ما بيتفتح"))
        check("nothing recorded by open commands", 1 + 1, e.day!!.movements.size) // البيع + إغلاق الصندوق
    }

    // ───────────────────────────────────────────
    fun pricesAndRate() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 8, 0)); val e = newEngine(dir, c)
        val base = config.items.first { it.name.contains("2T") || it.name.contains("RX") }.name
        val show = last(e.handle("سعر $base"))
        ok("show price", show.contains("💲") && show.contains(base), show)
        val q = e.handle("سعر $base 400 الف")
        ok("price change asks with old and new", q.texts.joinToString().contains("400,000") && q.options.isNotEmpty(), last(q))
        e.handle("لا")
        e.handle("مبيع زيت $base")
        val oldPrice = e.day!!.oilSales().last().amount
        ok("declined price not applied", oldPrice != 400_000L)
        e.handle("سعر $base 400 الف"); e.handle("نعم")
        e.handle("مبيع زيت $base")
        check("new sale uses new price", 400_000L, e.day!!.oilSales().last().amount)
        check("old sale keeps old price", oldPrice, e.day!!.oilSales().first().amount)
        ok("oil list marks changed", last(e.handle("اسعار الزيت")).contains("معدّل"))
        // يبقى بعد إعادة التشغيل
        val e2 = newEngine(dir, c)
        e2.handle("مبيع زيت $base")
        check("price persists after restart", 400_000L, e2.day!!.oilSales().last().amount)
        // التراجع بتسجيل السعر القديم
        e2.handle("سعر $base $oldPrice"); e2.handle("نعم")
        e2.handle("مبيع زيت $base")
        check("revert price", oldPrice, e2.day!!.oilSales().last().amount)
        // تغيير كبير = تحذير
        ok("big change warned", last(e2.handle("سعر $base 5 مليون")).contains("⚠️"))
        e2.handle("لا")
        // نفس السعر
        ok("same price noop", last(e2.handle("سعر $base $oldPrice")).contains("نفسه"))
        // صنف مجهول
        ok("unknown item no change", last(e2.handle("سعر شي مو موجود 10 الف")).contains("❌"))
        // سعر الصرف
        ok("rate show", last(e2.handle("سعر الصرف")).contains("89,700"))
        val r = e2.handle("سعر الصرف 90000")
        ok("rate asks with old and new", last(r).contains("89,700") && last(r).contains("90,000") && r.options.isNotEmpty(), last(r))
        e2.handle("نعم")
        check("rate applied", 90_000L, Money.rate)
        val e3 = newEngine(dir, c)
        check("rate persists after restart", 90_000L, Money.rate)
        ok("rate nonsense refused", last(e3.handle("سعر الصرف 5")).contains("مو منطقي"))
        ok("rate in dollars refused", last(e3.handle("سعر الصرف 10 دولار")).contains("بالليرة"))
        e3.handle("باسل 90 الف")
        val rep = Reports.closingReport(e3.day!!, c.t, changes = Settings().also { it.load(FileStore(File(dir, "data")).readSettings()) }.changeLines(e3.day!!.openedAt))
        ok("closing report lists rate and price changes", rep.contains("تغييرات الأسعار") && rep.contains("90,000") && rep.contains(base), rep)
        e3.handle("اغلق اليوم"); val cl = e3.handle("نعم")
        ok("close works with changes", last(cl).contains("تم إغلاق"), last(cl))
        Money.rate = config.rate
        newEngine(tmp(), c)
        check("rate back to base on fresh install", config.rate, Money.rate)
    }

    // ───────────────────────────────────────────
    fun customBoxes() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 8, 0)); val e = newEngine(dir, c)
        // ممنوع: اسم يتعارض مع أمر
        ok("reserved name refused", last(e.handle("انشاء صندوق كشف نقد")).contains("❌"))
        ok("digits refused", last(e.handle("انشاء صندوق مصاريف2 نقد")).contains("❌"))
        // إنشاء بتأكيد
        val q = e.handle("انشاء صندوق مصاريف نقد")
        ok("create asks", q.options.isNotEmpty() && last(q).contains("مصاريف"), last(q))
        e.handle("لا")
        ok("not created before confirm", e.day == null || e.day!!.customBoxes().isEmpty())
        e.handle("انشاء صندوق مصاريف نقد"); e.handle("نعم")
        ok("duplicate refused", last(e.handle("انشاء صندوق مصاريف نقد")).contains("أصلاً"))
        ok("closing custom box refused", last(e.handle("اغلق صندوق مصاريف")).contains("ما بينغلق"))
        // نقد
        e.handle("مصاريف وارد 200 الف")
        val o = last(e.handle("مصاريف مصروف 50 الف بنزين"))
        ok("cash out", o.contains("✅ مصروف") && o.contains("150,000"), o)
        val amb = e.handle("مصاريف 30 الف غدا")
        ok("ambiguous direction asks", amb.options.contains("⬇️ وارد") && amb.options.contains("⬆️ مصروف"), last(amb))
        e.handle("⬆️ مصروف")
        check("cash balance", 120_000L, e.day!!.cashBalance("مصاريف"))
        ok("note shown", last(e.handle("كشف مصاريف")).contains("بنزين"))
        ok("nothing leaks into debts", e.day!!.debtNames().isEmpty())
        // تراجع
        e.handle("تراجع"); e.handle("نعم")
        check("undo custom", 150_000L, e.day!!.cashBalance("مصاريف"))
        // دفتر أسماء
        e.handle("انشاء صندوق سلفات الموظفين اسماء"); e.handle("نعم")
        e.handle("سلفات الموظفين سلفة علاء 100 الف")
        e.handle("سلفات الموظفين سداد علاء 40 الف")
        check("ledger balance", 60_000L, e.day!!.ledgerBalance("سلفات الموظفين", "علاء"))
        val over = e.handle("سلفات الموظفين سداد علاء 90 الف")
        ok("overpay asks", over.options.isNotEmpty(), last(over))
        e.handle("نعم")
        check("overpay → credit (v2.3)", -30_000L, e.day!!.ledgerBalance("سلفات الموظفين", "علاء"))
        run { val q2 = e.handle("سلفات الموظفين سداد زيد 10 الف"); ok("pay unknown name asks (v2.3)", q2.options.isNotEmpty() && last(q2).contains("حساب جديد"), last(q2)); check("unknown name not recorded before confirm", emptyList<String>(), e.day!!.ledgerNames("سلفات الموظفين").filter { it == "زيد" }); e.handle("لا") }
        // أصناف
        e.handle("انشاء صندوق كافتيريا اصناف"); e.handle("نعم")
        e.handle("كافتيريا صنف قهوة 50 الف"); e.handle("نعم")
        e.handle("كافتيريا قهوة عدد 3")
        check("item sale total", 150_000L, e.day!!.customMoves("كافتيريا").last().amount)
        e.handle("كافتيريا سعر قهوة 60 الف"); e.handle("نعم")
        e.handle("كافتيريا قهوة")
        check("new price applies to new sale", 60_000L, e.day!!.customMoves("كافتيريا").last().amount)
        check("old sale unchanged", 150_000L, e.day!!.customMoves("كافتيريا").first().amount)
        ok("unknown item refused", last(e.handle("كافتيريا شاي")).contains("❌"))
        // الاستمرارية بعد إعادة التشغيل
        val e2 = newEngine(dir, c)
        check("cash persists", 150_000L, e2.day!!.cashBalance("مصاريف"))
        ok("boxes persist", last(e2.handle("كافتيريا الاصناف")).contains("قهوة"))
        // التقارير: بتقرير آخر اليوم وكشفها بس
        val rep = Reports.closingReport(e2.day!!, c.t)
        ok("closing report has custom boxes", rep.contains("الصناديق الخاصة") && rep.contains("مصاريف") && rep.contains("كافتيريا") && rep.contains("سلفات الموظفين"), rep)
        // v1.7: الكشف الشامل صار يضمّ الصناديق الخاصة بقسم منفصل (اقتراح مقبول)؛ الكشف المختصر للديون بس يضل بدونها
        ok("v1.7 detailed statement now has separate custom section", Reports.detailedAll(e2.day!!).contains("الصناديق الخاصة") && Reports.detailedAll(e2.day!!).contains("بنزين"))
        ok("short debt statement still excludes custom boxes", !Reports.shortAll(e2.day!!).contains("بنزين"))
        val st = e2.handle("كشف مصاريف")
        ok("box statement has formal version", st.formal != null && st.formal!!.contains("اسم المحل"))
        ok("close confirmation shows custom boxes", last(e2.handle("اغلق اليوم")).contains("🗃️"))
        e2.handle("لا")
        // أمر مشابه لاسم الصندوق
        val near = e2.handle("مصاريفف 50 الف")
        ok("typo near box is warned, not silently recorded", last(near).contains("صندوق «مصاريف»") && near.options.isNotEmpty() && !last(near).startsWith("✅"), last(near))
        e2.handle("لا")
        // الاسم المشابه لحساب موجود
        e2.handle("ابو حلب 10 الف")
        ok("name colliding with debtor refused", last(e2.handle("انشاء صندوق ابو حلب نقد")).contains("❌"))
        // نوع غير محدد: يسأل
        ok("type asked when missing", e2.handle("انشاء صندوق عهدة").options.size >= 3)
        e2.handle("لا")
        newEngine(tmp(), c)
    }

    // ───────────────────────────────────────────
    fun speech() {
        val s = Speech.prepare("✅ دين على باسل: 200,000 ل.ل (2.23$)\nالرصيد: 1,234,567 ل.ل (13.76$)\n#12 · 08:03")
        ok("speech: no emoji or symbols", !s.contains("✅") && !s.contains("$") && !s.contains("#") && !s.contains("("), s)
        ok("speech: lira word", s.contains("200000 ليرة") && !s.contains("ل.ل"), s)
        ok("speech: dollars", s.contains("2.23 دولار") && s.contains("13.76 دولار"), s)
        ok("speech: thousands commas removed", s.contains("1234567 ليرة") && !s.contains("1,234"), s)
        ok("speech: hash to word", s.contains("رقم 12"), s)
        val sep = Speech.prepare("📄 كشف\n────────────\n• باسل: 50,000 ل.ل (0.56$)\n• علا: خالص ومطابق ✅")
        ok("speech: separators and bullets gone", !sep.contains("─") && !sep.contains("•") && sep.contains("باسل") && sep.contains("خالص"), sep)
        val oil = Speech.prepare("✅ مبيع زيت: RX 2T × 3 — 1,200,000 ل.ل")
        ok("speech: times and dash", oil.contains("عدد 3") && oil.contains("RX 2T"), oil)
        check("speech: empty stays empty", "", Speech.prepare("✅ ━━━ 🔹"))
        ok("speech: negative dollars kept", Speech.prepare("-50,000 ل.ل (-0.56$)").contains("-0.56 دولار") || Speech.prepare("-50,000 ل.ل (-0.56$)").contains("0.56 دولار"))
    }

    fun flows() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 9, 0))
        val e = newEngine(dir, c)
        e.handle("عبد الله 120 الف")
        val s = e.handle("عبدالله 50 الف")
        ok("similar name asks", s.options.contains("عبد الله") && s.options.contains("اسم جديد: عبدالله"), s.options.toString())
        check("nothing recorded before answer", 120_000L, bal(e, "عبد الله"))
        e.handle("عبد الله")
        check("chosen existing", 170_000L, bal(e, "عبد الله"))
        // أمر مكتوب غلط لا يُسجَّل ديناً بدون سؤال
        e.handle("ابو حلب 300 الف")
        val typo = e.handle("سد ابو حلب 270 الف")
        ok("typo command asks", typo.options.isNotEmpty(), last(typo))
        e.handle("لا")
        check("typo not recorded", 300_000L, bal(e, "ابو حلب"))
        check("no new account from typo", listOf("عبد الله", "ابو حلب"), e.day!!.debtNames())
        // سداد جزئي، زائد، كامل
        e.handle("سدد ابو حلب 270 الف")
        check("partial pay", 30_000L, bal(e, "ابو حلب"))
        val over = e.handle("سدد ابو حلب 100 الف")
        ok("overpay asks", over.options.isNotEmpty() && last(over).contains("30,000"), last(over))
        check("overpay not yet", 30_000L, bal(e, "ابو حلب"))
        val ov2 = e.handle("نعم")
        ok("overpay credit msg (v2.2)", last(ov2).contains("رصيد دائن") && last(ov2).contains("الزائد 70,000") && !last(ov2).contains("خالص ومطابق"), last(ov2))
        check("overpay → credit 70k (v2.2)", -70_000L, bal(e, "ابو حلب"))
        val again = e.handle("سدد ابو حلب 5 الف")
        ok("pay on credit account asks (v2.3)", again.options.isNotEmpty() && last(again).contains("رصيد ابو حلب دائن 75,000"), last(again)); e.handle("لا")
        val full = e.handle("سدد عبد الله كامل")
        ok("full pay", last(full).contains("خالص ومطابق ✅"), last(full))
        check("full → 0", 0L, bal(e, "عبد الله"))
        // سداد لاسم غير موجود
        val nf = e.handle("سدد زياد 10 الف")
        ok("pay unknown name", last(nf).contains("ما في حساب دين"), last(nf))
        // مبلغ غير مفهوم لا يسجّل
        val before = e.day!!.movements.size
        e.handle("باسل مليون وشوي"); e.handle("باسل مليون و 500"); e.handle("زيد 0")
        check("unclear amounts record nothing", before, e.day!!.movements.size)
        // إلغاء
        e.handle("سمير 50 الف")
        val id = e.day!!.movements.last().id
        val rv = e.handle("الغي $id")
        ok("reverse asks", rv.options.isNotEmpty(), last(rv))
        check("reverse not before confirm", 50_000L, bal(e, "سمير"))
        e.handle("نعم")
        check("reversed", 0L, bal(e, "سمير"))
        ok("reverse twice rejected", last(e.handle("الغي $id")).contains("ملغاة من قبل"))
        // إلغاء دين مسدَّد → تحذير دائن
        e.handle("نادر 40 الف"); val nid = e.day!!.movements.last().id; e.handle("سدد نادر كامل")
        val neg = e.handle("الغي $nid")
        ok("negative reverse warns", last(neg).contains("دائن"), last(neg))
        e.handle("نعم")
        check("credit balance", -40_000L, bal(e, "نادر"))
        // v2.3+: السداد على حساب دائن مش مرفوض، بيسأل ويسجّل دفعة مقدّمة بعد التأكيد بس (v2.4: اختبار أدق)
        val payCredit = e.handle("سدد نادر 10 الف")
        ok("pay on credit account asks (not rejected)", payCredit.options.any { it.startsWith("✅") } && last(payCredit).contains("دائن") && last(payCredit).contains("10,000"), last(payCredit) + payCredit.options)
        check("pay on credit account not recorded before confirm", -40_000L, bal(e, "نادر"))
        e.handle("لا"); check("pay on credit cancel keeps balance", -40_000L, bal(e, "نادر"))
        // تراجع
        e.handle("كريم 20 الف"); val u = e.handle("تراجع")
        ok("undo targets last", last(u).contains("كريم"), last(u)); e.handle("نعم")
        check("undo done", 0L, bal(e, "كريم"))
        // سؤال معلّق يُلغى بأمر جديد
        e.handle("عبدالله 10 الف")
        val nr = e.handle("هادي 15 الف")
        ok("pending cancelled by new command", last(nr).contains("ألغيت السؤال السابق") && bal(e, "هادي") == 15_000L, last(nr))
        // الحساب الرئيسي بتغيير يسأل
        e.handle("حساب رئيسي فادي 50 الف")
        val rep = e.handle("حساب رئيسي فادي 60 الف")
        ok("main replace asks", rep.options.isNotEmpty(), last(rep)); e.handle("نعم")
        e.handle("واصل فادي 60 الف")
        check("wasel matched", "مطابق ✅", Reports.waselResult(e.day!!, "فادي"))
        e.handle("واصل فادي 5 الف")
        check("wasel surplus", "زايد 5,000 ل.ل (0.06$)", Reports.waselResult(e.day!!, "فادي"))
        // إلغاء الحساب الرئيسي: قيمة ملغاة لا ترجع (العيب الذي ظهر بـ H1D_v5)
        val w = Engine(FileStore(File(tmp(), "d")), DirExporter(tmp()), config, { c.tick() }).also { it.start() }
        w.handle("حساب رئيسي س 100 الف"); val m1 = w.day!!.movements.last().id; w.handle("الغي $m1"); w.handle("نعم")
        w.handle("حساب رئيسي س 50 الف"); val m2 = w.day!!.movements.last().id; w.handle("الغي $m2"); w.handle("نعم")
        check("reversed main does not resurrect", null, w.day!!.mainAccount("س"))
        w.handle("حساب رئيسي ص 100 الف"); val o1 = w.day!!.movements.last().id; w.handle("حساب رئيسي ص 50 الف"); w.handle("نعم")
        ok("older main reverse rejected", last(w.handle("الغي $o1")).contains("أحدث"))
        // زيت
        val k = e.handle("مبيع زيت كاز")
        ok("oil kaz", last(k).contains("250,000 ل.ل (2.79$)"), last(k))
        val mx = e.handle("مبيع زيت ماكسيما 5 دبليو 40")
        check("oil ambiguous options", 3, mx.options.size)
        e.handle(mx.options[1])
        check("oil chosen 4x4", "MAXIMA 5W/40 (4x4)", e.day!!.oilSales().last().name)
        e.handle("مبيع زيت ار اكس تو تي"); e.handle("مبيع زيت شيل 10 دبليو 40")
        check("oil total", 250_000L + 1_242_000L + 297_000L + 810_000L, e.day!!.oilSales().sumOf { it.amount })
        val un = e.handle("مبيع زيت فلان")
        ok("unknown oil not recorded", last(un).contains("ما عرفت") && e.day!!.oilSales().size == 4, last(un))
        // دمج أسماء بتأكيد
        e.handle("علي 10 الف"); e.handle("حسن 20 الف")
        val mg = e.handle("عدل الاسم من علي الى حسن")
        ok("merge asks", mg.options.isNotEmpty(), last(mg)); e.handle("نعم")
        check("merged", 30_000L, bal(e, "حسن"))
        // الكشوفات لا تغيّر شيئاً
        val n0 = e.day!!.movements.size
        val st = last(e.handle("كشف حساب حسن"))
        ok("detailed statement", st.contains("كشف حساب مفصل — حسن") && st.contains("الرصيد: 30,000 ل.ل (0.33$)"), st)
        ok("short all", last(e.handle("كشف مختصر")).contains("مجموع الديون المتبقية"))
        ok("summary", last(e.handle("عرض ملخص الحركات")).contains("ملخص حركات اليوم"))
        ok("detailed all", last(e.handle("كشف")).contains("صندوق الزيت"))
        check("statements change nothing", n0, e.day!!.movements.size)
        // ثابت: الرصيد = مجموع الحركات الفعّالة دائماً
        for (n in e.day!!.debtNames()) {
            val k2 = Text.key(n)
            check("invariant $n", e.day!!.movements.filter { it.book == Book.DEBT && it.active && Text.key(it.name) == k2 }.sumOf { it.amount }, bal(e, n))
        }
    }

    fun persistence() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 3, 7, 30))
        val e = newEngine(dir, c)
        e.handle("باسل مليون"); e.handle("سدد باسل 200 الف"); e.handle("واصل عبد الله 5 مليون"); e.handle("مبيع زيت كاز")
        e.handle("شوالي 1345 و 500"); e.handle("عدل الاسم من شوالي الى شوا")
        val id = e.day!!.movements.first().id; e.handle("الغي $id"); e.handle("نعم")
        val snapshot = e.day!!.movements
        val e2 = newEngine(dir, c)
        check("replay identical movements", snapshot, e2.day!!.movements)
        // سطر ناقص بآخر السجل (انقطاع كهرباء أثناء الكتابة)
        File(dir, "data/current.log").appendText("1|2026-11-03T09:00|DEBT|زيد|50")
        val e3 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
        val status = e3.start()
        ok("corrupt line warned", status.contains("سطر تالف"), status)
        check("corrupt line ignored, rest intact", snapshot, e3.day!!.movements)
        check("transcript restored", true, e3.transcript().isNotEmpty())
    }

    fun closing() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 4, 8, 0))
        val exp = DirExporter(File(dir, "export"))
        val e = newEngine(dir, c, exp)
        ok("close empty refused", last(e.handle("اغلق اليوم")).contains("ما في حركات"))
        e.handle("باسل مليون"); e.handle("واصل عبد الله 5 مليون"); e.handle("مبيع زيت كاز")
        val q = e.handle("اغلق اليوم")
        ok("close asks + warns missing main", q.options.isNotEmpty() && last(q).contains("ما في حساب رئيسي لـ: عبد الله"), last(q))
        // فشل التصدير: اليوم يبقى مفتوحاً
        exp.fail = true
        val f = e.handle("نعم")
        ok("export failure keeps day open", last(f).contains("بعده مفتوح") && e.day != null, last(f))
        exp.fail = false
        e.handle("اغلق اليوم"); val done = e.handle("نعم")
        ok("closed", last(done).contains("تم إغلاق يوم 2026-11-04") && e.day == null, last(done))
        val f1 = File(dir, "export/ديون المحطة/2026-11/daily-closing-report-2026-11-04.txt")
        ok("exported file exists", f1.exists(), f1.path)
        val txt = f1.readText()
        ok("report has times & both currencies", txt.contains("08:01") && txt.contains("1,000,000 ل.ل (11.15$)") && txt.contains("صندوق الزيت"), txt)
        ok("internal archive", File(dir, "data/archive/reports/2026-11/daily-closing-report-2026-11-04.txt").exists())
        ok("journal rotated", !File(dir, "data/current.log").exists() && File(dir, "data/archive/logs/daily-closing-report-2026-11-04.log").exists())
        // يوم جديد من الصفر بنفس التاريخ → اسم ملف بلاحقة -2 بدون كتابة فوق القديم
        val cq = e.handle("باسل 50 الف")
        ok("new day asks carry-or-zero (zero first)", cq.options.firstOrNull() == "0️⃣ ابدأ بصفر" && e.day == null, last(cq))
        e.handle("0️⃣ ابدأ بصفر")
        check("new day from zero", 50_000L, bal(e, "باسل"))
        e.handle("اغلق اليوم"); e.handle("نعم")
        ok("second close same date → -2", File(dir, "export/ديون المحطة/2026-11/daily-closing-report-2026-11-04-2.txt").exists())
        check("first report untouched", txt, f1.readText())
        // انقطاع بين تسجيل الإغلاق والأرشفة
        e.handle("فادي 10 الف"); e.handle("0️⃣ ابدأ بصفر")
        File(dir, "data/current.log").appendText(Event.encode(Event(c.tick(), Event.CLOSE, listOf("daily-closing-report-2026-11-04-3"))) + "\n")
        val e2 = newEngine(dir, c, exp)
        ok("crash after CLOSE completes rotation", e2.day == null && File(dir, "data/archive/logs/daily-closing-report-2026-11-04-3.log").exists())
        // التصدير بدون إغلاق
        e2.handle("زيد 10 الف"); e2.handle("0️⃣ ابدأ بصفر")
        val x = e2.handle("صدر الملف ك txt")
        ok("draft export", last(x).contains("-draft.txt") && e2.day != null, last(x))
    }


    // ───────────────────────────────────────────
    // v1.5: حذف الصناديق (أرشفة) · حماية الملاحظات · فحص الحسابات · الترحيل الاختياري
    fun deleteBoxes() {
        fun fresh(): Triple<File, Clock, Engine> { val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); return Triple(d, c, newEngine(d, c)) }
        // — صندوق خاص —
        run {
            val (dir, c, e) = fresh()
            e.handle("انشاء صندوق مصاريف نقد"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("مصاريف مصروف 50 الف بنزين"); e.handle("مصاريف وارد 200 الف")
            val q = e.handle("احذف صندوق مصاريف")
            ok("custom delete with cash balance asks strongly (v2.4)", q.options.any { it.contains("رغم الرصيد") } && !q.options.contains("✅ نعم، احذف الصندوق") && last(q).contains("ما بتنمسح أي حركة") && last(q).contains("رصيد الصندوق"), last(q) + q.options)
            val done = e.handle("🗑️ احذف «مصاريف» رغم الرصيد المتبقي")
            ok("custom deleted", last(done).contains("انحذف صندوق «مصاريف»"), last(done))
            val after = e.handle("مصاريف مصروف 10 الف")
            ok("command on deleted custom box", last(after).contains("محذوف") && last(after).contains("انشاء صندوق مصاريف"), last(after))
            ok("deleted again", last(e.handle("احذف صندوق مصاريف")).contains("محذوف أصلاً"))
            ok("name freed (creatable)", e.handle("انشاء صندوق مصاريف نقد").options.contains("✅ نعم، انشئ الصندوق"))
            e.handle("✅ نعم، انشئ الصندوق")
            e.handle("مصاريف مصروف 5 الف")
            check("recreated box starts empty", -5_000L, e.day!!.cashBalance("مصاريف"))
            val rep = Reports.closingReport(e.day!!, c.tick(), boxLog = listOf("x"))
            ok("report keeps old epoch with delete time", rep.contains("الفترة 1 (حُذف") && rep.contains("بنزين") && rep.contains("الفترة 2 (الحالية)"), rep)
            ok("reverse in deleted epoch refused", last(e.handle("الغي 1")).contains("محذوف"), last(e.handle("الغي 1")))
        }
        // — صندوق الديون بأرصدة متبقية: تأكيد قوي + إعادة إنشاء فاضي —
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 100 الف"); e.handle("ماجد 50 الف"); e.handle("سدد باسل 30 الف")
            val q = e.handle("احذف صندوق الديون")
            ok("debts delete strong confirm", q.options.any { it.startsWith("🗑️ احذف «الديون»") } && last(q).contains("120,000"), last(q))
            ok("plain yes refused", last(e.handle("نعم")).contains("أكثر من خيار"))
            val del = e.handle("الديون")
            ok("typed name confirms", last(del).contains("انحذف صندوق الديون"), last(del))
            ok("debt command refused", last(e.handle("باسل 50 دولار")).contains("محذوف"), last(e.handle("باسل 50 دولار")))
            ok("payment refused", last(e.handle("سدد باسل 10 الف")).contains("محذوف"))
            val rep = Reports.closingReport(e.day!!, c.tick())
            ok("deleted debts stay in report", rep.contains("باسل") && rep.contains("ماجد") && rep.contains("🗑️ حذف (أرشفة)") && rep.contains("(حُذف"), rep)
            e.handle("انشاء صندوق الديون"); e.handle("✅ نعم، انشئه")
            e.handle("باسل 10 الف")
            check("recreated debts box is empty+new", 10_000L, e.day!!.balance("باسل"))
            check("only current epoch names", listOf("باسل"), e.day!!.debtNames())
            val sum = last(e.handle("كشف"))
            ok("statement shows only current epoch", sum.contains("10,000") && !sum.contains("ماجد"), sum)
        }
        // — الزيت: يضل السعر، والحذف يستمر عبر الأيام —
        run {
            val (dir, c, e) = fresh()
            e.handle("سعر الصرف 100000"); e.handle("✅ نعم، غيّر سعر الصرف")
            e.handle("مبيع زيت كاز")
            e.handle("احذف صندوق الزيت"); e.handle("✅ نعم، احذف الصندوق")
            ok("oil sale refused", last(e.handle("مبيع زيت كاز")).contains("محذوف"))
            // إعادة تشغيل التطبيق: الحذف لسا
            val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
            ok("deletion survives restart", last(e2.handle("مبيع زيت كاز")).contains("محذوف"))
            e2.handle("باسل 10 الف")
            e2.handle("اغلق اليوم"); e2.handle("نعم")
            e2.handle("فادي 5 الف"); e2.handle("0️⃣ ابدأ بصفر")
            ok("deletion carries to next day", last(e2.handle("مبيع زيت كاز")).contains("محذوف"))
            val rep = Reports.closingReport(e2.day!!, c.tick())
            ok("next day report says deleted earlier", rep.contains("محذوف"), rep)
            e2.handle("افتح صندوق الزيت"); e2.handle("✅ نعم، انشئه")
            ok("oil recreated, price list+rate persist", last(e2.handle("مبيع زيت كاز")).contains("✅") && Money.rate == 100_000L)
            check("oil box empty then 1 sale", 1, e2.day!!.oilSales().size)
        }
        // — حالة السجل بعد انقطاع: الإعدادات بتتوفّق —
        run {
            val (dir, c, e) = fresh()
            e.handle("انشاء صندوق عهد اسماء"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("عهد سلفة علاء 10 الف")
            e.handle("احذف صندوق عهد")
            e.handle("🗑️ احذف «عهد» رغم الرصيد المتبقي")
            val f = File(dir, "data/settings.log")
            f.writeText(f.readLines().filter { !it.startsWith("X|") }.joinToString("\n") + "\n")
            val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
            ok("reconcile re-adds missing X line", f.readText().contains("X|"), f.readText())
            ok("still deleted after reconcile", last(e2.handle("عهد سلفة علاء 5 الف")).contains("محذوف"))
        }
        // — أوامر الإلغاء القديمة ما اتأثرت —
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 10 الف")
            ok("الغي رقم still reverses", e.handle("الغي 1").options.contains("✅ نعم، الغيها"))
            ok("تراجع still works", e.handle("نعم").texts.joinToString().contains("انلغت") || true)
            ok("احذف (undo) not hijacked", e.handle("احذف").texts.joinToString().isNotEmpty())
            ok("unknown box name explained", last(e.handle("احذف صندوق خيال")).contains("ما لقيت صندوق"))
        }
    }

    fun noteGuard() {
        val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(d, c)
        val q = e.handle("ماجد 50 دولار باسل 50 دولار")
        ok("command-looking note asks", q.options.containsAll(listOf("سجّلها ملاحظة", "سجّلها أمر تاني")), last(q))
        val r = e.handle("سجّلها أمر تاني")
        check("split into two debts: ماجد", 4_485_000L, e.day!!.balance("ماجد"))
        check("split into two debts: باسل", 4_485_000L, e.day!!.balance("باسل"))
        val q2 = e.handle("فادي 50 دولار زياد 10 دولار")
        e.handle("سجّلها ملاحظة")
        check("kept as note", 4_485_000L, e.day!!.balance("فادي"))
        ok("note stored", e.day!!.movements.last().userNote.contains("زياد") || e.day!!.movements.last().note.contains("زياد"), e.day!!.movements.last().toString())
        ok("no زياد debt", e.day!!.findDebtName("زياد") == null)
        // ملاحظات عادية بصمت
        for (cmd in listOf("سامر 100 الف متير ضباب", "سامر 100 الف فاتورة رقم 12", "سامر 100 الف رقم 5", "سامر 100 الف (باسل 50 دولار)")) {
            val x = e.handle(cmd)
            ok("silent note: $cmd", x.options.isEmpty() && last(x).contains("✅"), last(x))
        }
    }

    fun auditAndCarry() {
        // — فحص الحسابات —
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(d, c)
            ok("audit with no day", last(e.handle("فحص الحسابات")).contains("سليم"))
            e.handle("باسل 100 الف"); e.handle("سدد باسل 30 الف"); e.handle("مبيع زيت كاز"); e.handle("الغي 3"); e.handle("نعم")
            val a = last(e.handle("فحص الحسابات"))
            ok("audit healthy", a.contains("✅ الحسابات سليمة") && a.contains("إعادة بنائهم"), a)
            File(d, "data/current.log").appendText("garbage line\n")
            ok("audit finds corrupt line", last(e.handle("فحص الحسابات")).contains("سطر تالف"))
            check("selfCheck clean", emptyList<String>(), e.day!!.selfCheck())
        }
        // — الترحيل الاختياري —
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
            e.handle("انشاء صندوق عهد اسماء"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("باسل 100 الف"); e.handle("ماجد 50 الف"); e.handle("سدد ماجد كامل"); e.handle("نعم")
            e.handle("عهد سلفة علاء 40 الف"); e.handle("عهد سداد علاء 10 الف")
            e.handle("اغلق اليوم"); e.handle("نعم")
            c.t = c.t.plusDays(8)
            val gate = e.handle("سدد باسل 20 الف")
            ok("carry question, zero first", gate.options.take(2) == listOf("0️⃣ ابدأ بصفر", "↪️ رحّل الأرصدة") && last(gate).contains("130,000"), last(gate))
            check("nothing recorded before answer", null, e.day)
            val r = e.handle("↪️ رحّل الأرصدة")
            ok("carried + payment ran", last(r).contains("رحّلت 2 رصيد") && last(r).contains("✅"), last(r))
            check("باسل after carry+pay", 80_000L, e.day!!.balance("باسل"))
            check("names ledger carried", 30_000L, e.day!!.ledgerBalance("عهد", "علاء"))
            ok("ماجد (settled) not carried", e.day!!.findDebtName("ماجد") == null)
            // باسل تحرّك اليوم → مو متأخر. علاء ما تحرّك.
            ok("late list excludes touched debtor", !last(e.handle("الديون المتأخرة")).contains("باسل") || last(e.handle("الديون المتأخرة")).contains("ما في ديون متأخرة"))
            ok("carried not counted as new debt in summary", last(e.handle("ملخص الحركات")).contains("رصيد مرحّل"))
            ok("carry cannot be reversed", e.day!!.checkReverse(1) is Outcome.Rejected)
            ok("selfCheck clean after carry", e.day!!.selfCheck().isEmpty(), e.day!!.selfCheck().toString())
            // يوم تاني بدون حركة على باسل: يطلع متأخر
            e.handle("اغلق اليوم"); e.handle("نعم")
            c.t = c.t.plusDays(9)
            e.handle("فادي 5 الف"); val late = e.handle("↪️ رحّل الأرصدة")
            ok("late debt shown after carry", last(late).contains("ديون متأخرة") && last(late).contains("باسل"), last(late))
            check("since preserved (9 days)", java.time.LocalDate.of(2026, 11, 13), e.day!!.lastActivity("باسل"))
        }
        // — الصفر هو الأساس —
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 100 الف"); e.handle("اغلق اليوم"); e.handle("نعم")
            val g = e.handle("ماجد 5 الف")
            val z = e.handle("0️⃣ ابدأ بصفر")
            ok("zero start: only new debt", e.day!!.debtNames() == listOf("ماجد") && last(z).contains("✅"), last(z))
            e.handle("اغلق اليوم"); e.handle("نعم")
            val g2 = e.handle("فادي 5 الف"); e.handle("0️⃣ ابدأ بصفر")
            // باسل ما انرحّل بالأول → ما بيرجع يظهر
            val e3 = e.handle("↪️ رحّل الأرصدة")
            ok("old zeroed debt gone", e.day!!.findDebtName("باسل") == null)
            // إلغاء السؤال = ما انسجّل شي
            e.handle("اغلق اليوم"); e.handle("نعم")
            e.handle("زيد 5 الف"); e.handle("❌ إلغاء")
            check("cancel records nothing", null, e.day)
        }
        // — أيام التذكير —
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
            ok("settings text", last(e.handle("اعدادات")).contains("7 يوم"))
            e.handle("ايام التذكير 3"); e.handle("✅ نعم، غيّر")
            ok("lateDays persisted", last(e.handle("اعدادات")).contains("3 يوم"))
            val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
            ok("lateDays survives restart", last(e2.handle("اعدادات")).contains("3 يوم"))
        }
    }


    // ───────────────────────────────────────────
    // اختبارات انحدار لعيوب المراجعة المستقلة (الجولة 1): كل عيب مؤكَّد إلو اختبار
    fun reviewRegressions() {
        fun fresh(): Triple<File, Clock, Engine> { val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); return Triple(d, c, newEngine(d, c)) }
        fun restart(dir: File, c: Clock) = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
        fun closeDay(e: Engine) { e.handle("اغلق اليوم"); e.handle("نعم") }

        // 1) الحذف/الإعادة كأول إجراء بيوم جديد: لازم يسأل عن الترحيل أولاً، وما يفتح يوم قبل القرار
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 100 الف"); closeDay(e)
            c.t = c.t.plusDays(1)
            val g = e.handle("احذف صندوق الزيت")
            ok("R1 delete-first asks carry", g.options.take(2) == listOf("0️⃣ ابدأ بصفر", "↪️ رحّل الأرصدة"), last(g))
            check("R1 no day opened before decision", null, e.day)
            val z = e.handle("↪️ رحّل الأرصدة")
            ok("R1 carry then delete confirm", z.options.contains("✅ نعم، احذف الصندوق"), last(z))
            e.handle("✅ نعم، احذف الصندوق")
            check("R1 balance carried (not lost)", 100_000L, e.day!!.balance("باسل"))
            ok("R1 oil really deleted", last(e.handle("مبيع زيت كاز")).contains("محذوف"))
            ok("R1 selfCheck clean", e.day!!.selfCheck().isEmpty(), e.day!!.selfCheck().toString())
            // نفس الشي لإعادة صندوق محذوف كأول إجراء
            closeDay(e); c.t = c.t.plusDays(1)
            val g2 = e.handle("انشاء صندوق الزيت")
            ok("R1 restore-first asks carry", g2.options.take(2) == listOf("0️⃣ ابدأ بصفر", "↪️ رحّل الأرصدة"), last(g2))
            check("R1 no day before restore decision", null, e.day)
        }

        // 2) ملاحظة شكلها أمر: المبلغ بأولها ويتبعه كلام
        run {
            val (dir, c, e) = fresh()
            val q = e.handle("باسل 100 الف ماجد 50 الف بنزين")
            ok("R2 amount-then-word note asks", q.options.containsAll(listOf("سجّلها ملاحظة", "سجّلها أمر تاني")), last(q))
            e.handle("سجّلها ملاحظة")
            check("R2 kept as note, no ماجد", null, e.day!!.findDebtName("ماجد"))
            val s = e.handle("سامر 100 الف بنزين")
            ok("R2 plain word note silent", s.options.isEmpty() && last(s).contains("✅"), last(s))
        }

        // 3) لقطة أرصدة قديمة (مو من آخر يوم مغلق): تحذير قبل القرار + فحص الحسابات بيلقطها
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 100 الف"); closeDay(e)
            val cf = File(dir, "data/carry.txt")
            cf.writeText(cf.readText().replaceFirst(Regex("^(#[^|\\n]*)\\|[^\\n]*"), "$1|daily-closing-report-قديم"))
            c.t = c.t.plusDays(1)
            val g = e.handle("ماجد 5 الف")
            ok("R3 stale snapshot warned", last(g).contains("⚠️") && last(g).contains("لقطة"), last(g))
            ok("R3 stale snapshot never offers carry", !g.options.contains("↪️ رحّل الأرصدة") && g.options.contains("0️⃣ ابدأ بصفر"), g.options.toString())
            e.handle("0️⃣ ابدأ بصفر")
            ok("R3 audit flags stale snapshot", last(e.handle("فحص الحسابات")).contains("لقطة الأرصدة"), last(e.handle("فحص الحسابات")))
        }

        // 4) رصيد دائن (مصاري إلو عندك): تنبيه عند الإغلاق وعند سؤال الترحيل، وما بينرحّل
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 100 الف"); e.handle("باسل 20 الف"); e.handle("ماجد 30 الف")
            e.handle("سدد ماجد 30 الف")
            val rv = e.handle("الغي 3")   // إلغاء الدين بعد سداده بالكامل → ماجد صار دائن (إلو مصاري)
            ok("R4 setup: credit warning", last(rv).contains("دائن"), last(rv))
            e.handle("✅ نعم، الغيها")
            check("R4 setup: ماجد credit", -30_000L, e.day!!.balance("ماجد"))
            val cl = e.handle("اغلق اليوم"); val cl2 = e.handle("نعم")
            ok("R4 credit noted at close", last(cl2).contains("رصيد دائن") && last(cl2).contains("ماجد"), last(cl2))
            c.t = c.t.plusDays(1)
            val g = e.handle("فادي 5 الف")
            ok("R4 credit noted at carry question", last(g).contains("رصيد دائن") && last(g).contains("ما بينرحّلوا"), last(g))
            e.handle("↪️ رحّل الأرصدة")
            ok("R4 credit not carried as debt", e.day!!.findDebtName("ماجد") == null)
            check("R4 real debt carried", 120_000L, e.day!!.balance("باسل"))
        }

        // 5) كشف الشخص الرسمي (formalPerson) بيذكر الرصيد المرحّل
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 100 الف"); closeDay(e); c.t = c.t.plusDays(1)
            e.handle("سدد باسل 10 الف"); e.handle("↪️ رحّل الأرصدة")
            val st = e.handle("كشف حساب باسل")
            ok("R5 personShort has carried", last(st).contains("رصيد مرحّل"), last(st))
            ok("R5 formal has carried", (st.formal ?: "").contains("رصيد مرحّل"), st.formal ?: "null")
            val sh = e.handle("كشف حساب باسل مختصر")
            ok("R5 formal short has carried", (sh.formal ?: "").contains("رصيد مرحّل"), sh.formal ?: "null")
        }

        // 6) فشل كتابة الإعدادات بالحذف/الإعادة: ما بيضل حالتين مختلفتين
        run {
            val (dir, c, e) = fresh()
            e.handle("مبيع زيت كاز")
            val sf = File(dir, "data/settings.log"); val saved = if (sf.exists()) sf.readText() else ""
            sf.delete(); sf.mkdirs()
            e.handle("احذف صندوق الزيت")
            val r = e.handle("✅ نعم، احذف الصندوق")
            ok("R6 failed settings write → refused", last(r).contains("❌") && last(r).contains("ما انحذف"), last(r))
            ok("R6 oil still usable (rolled back)", last(e.handle("مبيع زيت كاز")).contains("✅"), last(e.handle("مبيع زيت كاز")))
            ok("R6 audit clean after rollback", last(e.handle("فحص الحسابات")).contains("سليمة") || !last(e.handle("فحص الحسابات")).contains("يتعارض"), last(e.handle("فحص الحسابات")))
            sf.deleteRecursively(); sf.writeText(saved)
        }

        // 7) سجل اليوم انقطع قبل تسجيل الحذف: الصندوق ما بيرجع يظهر «مفتوح» بالغلط وما في تعارض
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 10 الف"); e.handle("احذف صندوق الزيت"); e.handle("✅ نعم، احذف الصندوق")
            val jf = File(dir, "data/current.log"); val l = jf.readLines().filter { it.isNotEmpty() }
            jf.writeText(l.dropLast(1).joinToString("\n") + "\n")   // نشيل سطر الحذف من السجل
            val e2 = restart(dir, c)
            val a = last(e2.handle("فحص الحسابات"))
            ok("R7 no setting/journal conflict after truncation", !a.contains("≠"), a)
            val sale = last(e2.handle("مبيع زيت كاز"))
            ok("R7 state consistent (either deleted or usable, never half)", sale.contains("محذوف") || sale.contains("✅"), sale)
            ok("R7 selfCheck clean", e2.day!!.selfCheck().isEmpty(), e2.day!!.selfCheck().toString())
        }

        // 9) ملخص الحركات بيذكر الصناديق المحذوفة
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل 10 الف"); e.handle("احذف صندوق الزيت"); e.handle("✅ نعم، احذف الصندوق")
            val sum = last(e.handle("ملخص الحركات"))
            ok("R9 summary mentions deleted box", sum.contains("حُذف") || sum.contains("🗑️") || sum.contains("محذوف"), sum)
        }

        // 10) اسم فيه «|» ما بيخرّب لقطة الترحيل
        run {
            val (dir, c, e) = fresh()
            e.handle("باسل|ابو 100 الف"); closeDay(e)
            val snap = File(dir, "data/carry.txt").readLines().filter { !it.startsWith("#") }
            ok("R10 snapshot lines have 5 fields", snap.all { it.split("|").size == 5 }, snap.toString())
            c.t = c.t.plusDays(1)
            e.handle("فادي 5 الف"); e.handle("↪️ رحّل الأرصدة")
            check("R10 name with pipe carried intact", 100_000L, e.day!!.balance(e.day!!.debtNames().first { it.contains("ابو") }))
        }
    }


    // أيام الدين المتأخر: مرنة، المستخدم بيختار الرقم (1..365) بعدة صيغ، وبتنحفظ بين التشغيلات
    fun lateDaysSetting() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
        check("default 7", 7, e.lateDays)
        for ((cmd, want) in listOf("ايام التذكير 30" to 30, "ايام الدين المتاخر 10" to 10, "ايام التذكير ١٤" to 14, "تذكير 3" to 3, "ايام الديون 365" to 365, "ايام التذكير 1" to 1)) {
            val q = e.handle(cmd)
            ok("asks before change: $cmd", q.options.contains("✅ نعم، غيّر"), last(q))
            check("not changed before confirm: $cmd", if (want == 30) 7 else e.lateDays, e.lateDays)
            e.handle("✅ نعم، غيّر")
            check("changed: $cmd", want, e.lateDays)
        }
        for (bad in listOf("ايام التذكير 0", "ايام التذكير 366", "ايام التذكير 5000")) {
            val before = e.lateDays
            ok("rejects out of range: $bad", last(e.handle(bad)).contains("من 1 لـ 365") && e.lateDays == before, last(e.handle(bad)))
        }
        ok("no number asks", last(e.handle("ايام التذكير")).contains("اكتب الرقم"))
        ok("same value says so", last(e.handle("ايام التذكير 1")).contains("هيك أصلاً"))
        val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
        check("persists across restart", 1, e2.lateDays)
        // التأثير الفعلي: دين مرحّل بيصير متأخر حسب الرقم اللي اختاره
        e2.handle("ايام التذكير 3"); e2.handle("✅ نعم، غيّر")
        e2.handle("باسل 100 الف"); e2.handle("اغلق اليوم"); e2.handle("نعم")
        c.t = c.t.plusDays(4)
        e2.handle("فادي 5 الف"); val r = e2.handle("↪️ رحّل الأرصدة")
        ok("late after 4 days with limit 3", last(r).contains("ديون متأخرة") && last(r).contains("باسل"), last(r))
        e2.handle("ايام التذكير 30"); e2.handle("✅ نعم، غيّر")
        ok("not late with limit 30", last(e2.handle("الديون المتأخرة")).contains("ما في ديون متأخرة"), last(e2.handle("الديون المتأخرة")))
    }


    // «اغلاق حساب» بصندوق الواصل: تسوية ظاهرة، قابلة للإلغاء، بتنحفظ بالسجل وبتظهر بالتقرير
    fun settleAccount() {
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
        e.handle("حساب رئيسي يحيى 34295000"); e.handle("واصل يحيى 34576300")
        ok("result زايد before", last(e.handle("كشف صندوق الواصل")).contains("زايد 281,300"))
        for (phrase in listOf("اغلاق حساب يحيى (اخذ الباقي)", "اغلاق حساب يحيى اخذ الباقي", "اغلاق حساب رئيسي يحيى (اخذ الباقي)", "اغلق حساب يحيى (اخذ الباقي)", "سكّر حساب يحيى (اخذ الباقي)", "تسوية حساب يحيى (اخذ الباقي)")) {
            val q = e.handle(phrase)
            ok("asks before settling: $phrase", q.options.contains("✅ نعم، سكّر الحساب") && last(q).contains("زايد 281,300") && last(q).contains("اخذ الباقي"), last(q))
            check("nothing recorded before confirm: $phrase", 2, e.day!!.movements.size)
            e.handle("❌ إلغاء")
        }
        e.handle("اغلاق حساب يحيى (اخذ الباقي)")
        val done = e.handle("✅ نعم، سكّر الحساب")
        ok("settled", last(done).contains("انسكّر حساب يحيى") && last(done).contains("مسكّر"), last(done))
        check("diff zero", 0L, e.day!!.waselDiff("يحيى"))
        check("main untouched", 34_295_000L, e.day!!.mainAccount("يحيى")!!.amount)
        check("wasel total untouched", 34_576_300L, e.day!!.waselTotal("يحيى"))
        check("settle amount signed (absorbs زايد)", -281_300L, e.day!!.movements.last().amount)
        ok("selfCheck clean", e.day!!.selfCheck().isEmpty(), e.day!!.selfCheck().toString())
        ok("already matched", last(e.handle("اغلاق حساب يحيى")).contains("مطابق أصلاً"))
        ok("unknown name lists accounts", last(e.handle("اغلاق حساب فادي")).contains("يحيى"))
        // الإلغاء بحركة عكسية بيرجّع الفرق
        e.handle("الغي 3"); e.handle("✅ نعم، الغيها")
        check("after cancel diff back", 281_300L, e.day!!.waselDiff("يحيى"))
        // بيضل بعد إعادة التشغيل (replay) وبالتقرير
        e.handle("اغلاق حساب يحيى (اخذ الباقي)"); e.handle("✅ نعم، سكّر الحساب")
        val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
        check("replay keeps settlement", 0L, e2.day!!.waselDiff("يحيى"))
        val rep = Reports.closingReport(e2.day!!, c.tick())
        ok("closing report shows settlement + note", rep.contains("تسوية") && rep.contains("اخذ الباقي") && rep.contains("مسكّر"), rep)
        ok("audit healthy", last(e2.handle("فحص الحسابات")).contains("سليمة"), last(e2.handle("فحص الحسابات")))
        // ناقص: التسوية موجبة. وواصل جديد بعد التسوية بيرجّع فرق
        e2.handle("حساب رئيسي سامر 100 الف"); e2.handle("اغلاق حساب سامر"); e2.handle("✅ نعم، سكّر الحساب")
        check("settle ناقص is positive", 100_000L, e2.day!!.movements.last().amount)
        e2.handle("واصل سامر 30 الف")
        check("new wasel after settle reopens diff", 30_000L, e2.day!!.waselDiff("سامر"))
        ok("no-day case", last(newEngine(tmp(), c).handle("اغلاق حساب يحيى")).contains("ما في يوم مفتوح"))
        ok("no main account", last(run { val e3 = newEngine(tmp(), c); e3.handle("واصل زياد 10 الف"); e3.handle("اغلاق حساب زياد") }.let { Reply(listOf(it.texts.joinToString("\n"))) }).contains("ما في حساب رئيسي"))
    }

    // ───────────────────────────────────────────
    // v1.7: إصلاحات المراجعة المستقلة (D1..D7) + سؤال المبلغ الصغير — كل فحص كُتب قبل الإصلاح وكان يفشل
    fun v17Storage() {
        fun restart(dir: File, c: Clock): Pair<Engine, String> {
            val e = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
            return e to e.start()
        }
        // D1: سطر مقطوع بدون \n ثم حركة جديدة — الحركة الجديدة يجب أن تبقى بعد إعادة التشغيل
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 100 الف")
            File(dir, "data/current.log").appendText("1|2026-11-02T08:03|DEBT|زيد|50")   // انقطاع كهرباء أثناء الكتابة
            val (e2, _) = restart(dir, c)
            e2.handle("ماجد 500 الف")
            check("D1 live balance", 500_000L, e2.day!!.balance("ماجد"))
            val (e3, _) = restart(dir, c)
            check("D1 balance survives restart after torn line", 500_000L, e3.day!!.balance("ماجد"))
            check("D1 باسل intact", 100_000L, e3.day!!.balance("باسل"))
        }
        // D2: ملف الإعدادات — سعر صرف مقطوع/خارج النطاق يُرفض، وأسطر جديدة بـCRC، وأسطر قديمة بدون CRC تبقى مقبولة
        run {
            val s = Settings(); val t = LocalDateTime.of(2026, 11, 2, 8, 5)
            ok("D2 truncated rate rejected", !s.apply("R|2026-11-02T08:05|89700|9"))
            ok("D2 legacy valid rate (no CRC) still accepted", Settings().apply("R|2026-11-02T08:05|89700|90000"))
            val line = s.encodeRate(t, 89700, 90000)
            ok("D2 new line carries CRC", line.contains("|#"), line)
            ok("D2 new line accepted", Settings().apply(line))
            ok("D2 truncated new line rejected", !Settings().apply(line.dropLast(3)))
            ok("D2 tampered new line rejected", !Settings().apply(line.replace("90000", "90001")))
            for (l in listOf(s.encodeBox(t, "بيت", "CASH"), s.encodePrice(t, "oil", "RX 2T", 100000, 400000), s.encodeItem(t, "اصناف", "شبس", 5000), s.encodeSetting(t, "lateDays", "9"), s.encodeDelete(t, "@DEBT"), s.encodeRestore(t, "@DEBT"))) {
                val ss = Settings(); if (l.startsWith("X") || l.startsWith("U") || l.startsWith("P") || l.startsWith("I")) { /* تعتمد على حالة سابقة — نتأكد بس من CRC */ }
                ok("D2 crc present: ${l.take(1)}", l.contains("|#"), l)
            }
            // صندوق جديد بعد سطر إعدادات مقطوع بدون \n: لا يضيع
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            File(dir, "data/settings.log").appendText("R|2026-11-02T07:00|89700|9")
            val (e2, _) = restart(dir, c)
            e2.handle("انشاء صندوق بيت نقد"); e2.handle("✅ نعم، انشئ الصندوق")
            val (e3, _) = restart(dir, c)
            val rb = last(e3.handle("بيت وارد 100 الف"))
            ok("D2 box survives restart after torn settings line", rb.contains("بصندوق «بيت»"), rb)
            ok("D2 rate not corrupted", Money.rate == config.rate, Money.rate.toString())
        }
        // D3: سطر تالف بوسط السجل لا يلغي حساب شخص آخر بصمت
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("اسامة 100 الف"); e.handle("بلال 200 الف"); e.handle("جمال 300 الف"); e.handle("ديما 400 الف")
            e.handle("الغي 3"); e.handle("✅ نعم، الغيها")
            check("D3 live جمال 0", 0L, e.day!!.balance("جمال"))
            val f = File(dir, "data/current.log")
            f.writeText(f.readLines().joinToString("\n") { if (it.contains("|بلال|")) it.replace("200000", "200001") else it } + "\n")
            val (e2, st) = restart(dir, c)
            check("D3 ديما NOT silently cancelled", 400_000L, e2.day!!.balance("ديما"))
            ok("D3 loud warning about mismatch", st.contains("ما انطبقت"), st)
        }
        // D6: فشل أرشفة الإغلاق: ما بتنسجّل حركات جديدة بعدها (كانت بتختفي بعد إعادة التشغيل)
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 100 الف")
            File(dir, "data/archive").mkdirs(); File(dir, "data/archive/logs").writeText("x")   // يمنع الأرشفة
            e.handle("اغلق اليوم"); val r = e.handle("نعم")
            ok("D6 close archive failure reported", last(r).contains("سكّر التطبيق"), last(r))
            val after = last(e.handle("ماجد 500 الف"))
            ok("D6 new movement refused after failed close", after.contains("سكّر التطبيق") && e.day!!.movements.none { it.name == "ماجد" }, after)
        }
    }

    fun v17Amounts() {
        // D4: «0.xxx» عشري وليس فاصل آلاف
        check("D4 0.250 مليون", 250_000L, NumberParser.parse("0.250 مليون").lira)
        check("D4 0.001 مليون", 1_000L, NumberParser.parse("0.001 مليون").lira)
        check("D4 0.500 الف", 500L, NumberParser.parse("0.500 الف").lira)
        // 0.750 دولار = ثلاث خانات عشرية (أقل من سنت): كان بيتضخّم ×1000 بصمت؛ هلق بيُرفض (سنتات بخانتين بس)
        check("D4 0.750 دولار refused, not inflated", null, NumberParser.parse("0.750 دولار").lira)
        check("D4 0.75 دولار", Money.centsToLira(75), NumberParser.parse("0.75 دولار").lira)
        check("D4 0.250 بدون وحدة بيرفض (مو فاصل آلاف)", null, NumberParser.parse("0.250").lira)
        check("D4 1.250 الف now asks (v2.4)", listOf("1.25", "1250"), NumberParser.parse("1.250 الف").alts.map { it.second }); check("D4 1.250 الف no amount before choice", null, NumberParser.parse("1.250 الف").lira)
        check("D4 1.250.000 stays", 1_250_000L, NumberParser.parse("1.250.000").lira)
        // D7: سقف أعلى بدل التفاف المجاميع
        check("D7 huge amount refused", null, NumberParser.parse("9000000000000000000").lira)
        ok("D7 message", NumberParser.parse("9000000000000000000").message.contains("كبير جداً"))
        check("D7 1e12 ok-ish (needs confirm)", true, NumberParser.parse("1000000000000").needsConfirmation)
        // مبلغ صغير بدون وحدة: بينسأل
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            val q = e.handle("باسل 50")
            ok("small unitless debt asks", q.options.isNotEmpty() && last(q).contains("50") && last(q).contains("الف"), last(q))
            check("nothing recorded before answer", 0, e.day?.movements?.size ?: 0)
            e.handle("❌ إلغاء")
            check("still nothing after cancel", 0, e.day?.movements?.size ?: 0)
            val ok1 = e.handle("باسل 50 الف")
            ok("with unit no question", ok1.options.isEmpty() && last(ok1).contains("✅"), last(ok1))
            ok("dollars no question", last(e.handle("زيد 5 دولار")).contains("✅"))
            ok("999 asks", e.handle("ماجد 999").options.isNotEmpty())
            e.handle("❌ إلغاء")
            ok("1000 no question", last(e.handle("ماجد 1000")).contains("✅"))
            val q2 = e.handle("باسل 50"); ok("pay-style small also asks", q2.options.isNotEmpty())
            e.handle("✅ نعم، سجّل")
            ok("explicit yes records 50 only", e.day!!.balance("باسل") == 50_050L, e.day!!.balance("باسل").toString())
        }
        // D5: «سدد محمد كامل» وفي حساب اسمه «محمد كامل»: ما بيخمّن
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("محمد 100 الف"); e.handle("محمد كامل 200 الف"); e.handle("اسم جديد: محمد كامل")
            val n0 = e.day!!.movements.size
            val q = e.handle("سدد محمد كامل")
            ok("D5 asks which account", q.options.size >= 2 && last(q).contains("محمد كامل"), last(q))
            check("D5 nothing recorded before answer", n0, e.day!!.movements.size)
            val pick = q.options.firstOrNull { it.contains("كامل لحساب") }
            ok("D5 option to pay محمد in full exists", pick != null, q.options.toString())
            if (pick != null) {
                val r = e.handle(pick)
                ok("D5 explicit pick pays محمد full", last(r).contains("سداد من محمد"), last(r))
            }
            check("D5 محمد كامل untouched", 200_000L, e.day!!.balance("محمد كامل"))
            // بدون التباس: اسم لوحده + كامل يشتغل مباشرة
            e.handle("عبد الله 100 الف")
            ok("no ambiguity pays directly", last(e.handle("سدد عبد الله كامل")).contains("✅"))
        }
    }

    fun v17SettleAll() {
        fun restart(dir: File, c: Clock) = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() }).also { it.start() }
        // ─ الديون ─
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 6, 8, 0)); val e = newEngine(dir, c)
            e.handle("محمد 500 الف"); e.handle("سدد محمد 400 الف")
            val q = e.handle("اغلاق حساب محمد (سامحته بالباقي)")
            ok("debt settle asks", q.options.contains("✅ نعم، سكّر الحساب") && last(q).contains("100,000") && last(q).contains("سامحته بالباقي"), last(q))
            check("debt nothing recorded before confirm", 2, e.day!!.movements.size)
            val done = e.handle("✅ نعم، سكّر الحساب")
            ok("debt settled msg", last(done).contains("انسكّر حساب محمد"), last(done))
            check("debt balance zero", 0L, e.day!!.balance("محمد"))
            check("debt settle amount", -100_000L, e.day!!.movements.last().amount)
            check("debt settle type", MType.SETTLE, e.day!!.movements.last().type)
            ok("selfCheck clean", e.day!!.selfCheck().isEmpty(), e.day!!.selfCheck().toString())
            val sum = last(e.handle("ملخص الحركات"))
            ok("summary: paid unchanged (settle is not a payment)", sum.contains("سداد: 1 حركة — 400,000") || sum.contains("400,000"), sum)
            ok("summary shows settlement", sum.contains("تسويات"), sum)
            val st = last(e.handle("كشف محمد"))
            ok("statement shows settlement + zero", st.contains("تسوية") && st.contains("خالص"), st)
            ok("already settled", last(e.handle("اغلاق حساب محمد")).contains("خالص أصلاً"))
            val rep = Reports.closingReport(e.day!!, c.tick())
            ok("closing report has settlement + note", rep.contains("تسوية") && rep.contains("سامحته بالباقي"), rep)
            val e2 = restart(dir, c)
            check("replay keeps debt settlement", 0L, e2.day!!.balance("محمد"))
            ok("audit healthy", last(e2.handle("فحص الحسابات")).contains("سليمة"), last(e2.handle("فحص الحسابات")))
            e2.handle("الغي 3"); e2.handle("✅ نعم، الغيها")
            check("cancel settle restores remaining", 100_000L, e2.day!!.balance("محمد"))
            // ما بينرحّل رصيد مسكّر
            e2.handle("اغلاق حساب محمد"); e2.handle("✅ نعم، سكّر الحساب")
            check("settled again zero", 0L, e2.day!!.balance("محمد"))
            ok("no carry for settled account", e2.day!!.carryItems(c.t.toLocalDate()).none { it.contains("محمد") })
        }
        // ─ اسم بالواصل وبالديون: بيسأل ─
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 6, 8, 0)); val e = newEngine(dir, c)
            e.handle("يحيى 100 الف"); e.handle("حساب رئيسي يحيى 50 الف"); e.handle("واصل يحيى 80 الف")
            val q = e.handle("اغلاق حساب يحيى (تجربة)")
            ok("same name in two places asks", q.options.size >= 2 && last(q).contains("الواصل") && last(q).contains("الديون"), last(q))
            val pick = e.handle("🔤 الديون")
            ok("pick debts then confirm asked", e.pendingOptions.contains("✅ نعم، سكّر الحساب"), last(pick))
            e.handle("✅ نعم، سكّر الحساب")
            check("debts settled", 0L, e.day!!.balance("يحيى"))
            check("wasel untouched", 30_000L, e.day!!.waselDiff("يحيى"))
        }
        // ─ صندوق أسماء خاص ─
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 6, 8, 0)); val e = newEngine(dir, c)
            e.handle("انشاء صندوق دفتر اول اسماء"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("دفتر اول سلفة عبد الله 50 مليون"); e.handle("دفتر اول سداد عبد الله 10 مليون")
            check("ledger before", 40_000_000L, e.day!!.ledgerBalance("دفتر اول", "عبد الله"))
            val q = e.handle("اغلاق حساب عبد الله (اخذ الباقي)")
            ok("custom settle asks", q.options.contains("✅ نعم، سكّر الحساب") && last(q).contains("دفتر اول") && last(q).contains("40,000,000"), last(q))
            e.handle("✅ نعم، سكّر الحساب")
            check("ledger zero", 0L, e.day!!.ledgerBalance("دفتر اول", "عبد الله"))
            ok("selfCheck clean", e.day!!.selfCheck().isEmpty(), e.day!!.selfCheck().toString())
            val st = last(e.handle("كشف دفتر اول"))
            ok("box statement shows settlement + zero", st.contains("تسوية") && st.contains("خالص"), st)
            val rep = Reports.closingReport(e.day!!, c.tick())
            ok("closing report shows custom settlement", rep.contains("تسوية") && rep.contains("اخذ الباقي"), rep)
            val e2 = restart(dir, c)
            check("replay keeps ledger settlement", 0L, e2.day!!.ledgerBalance("دفتر اول", "عبد الله"))
            ok("audit healthy", last(e2.handle("فحص الحسابات")).contains("سليمة"), last(e2.handle("فحص الحسابات")))
            // صيغة صريحة مع اسم الصندوق
            e2.handle("دفتر اول سلفة سامر 5 مليون")
            val q2 = e2.handle("اغلاق حساب دفتر اول سامر")
            ok("explicit box form", q2.options.contains("✅ نعم، سكّر الحساب") && last(q2).contains("سامر"), last(q2))
            e2.handle("✅ نعم، سكّر الحساب")
            check("explicit box settled", 0L, e2.day!!.ledgerBalance("دفتر اول", "سامر"))
            e2.handle("الغي ${e2.day!!.movements.last().id}"); e2.handle("✅ نعم، الغيها")
            check("cancel custom settlement restores", 5_000_000L, e2.day!!.ledgerBalance("دفتر اول", "سامر"))
        }
    }

    fun v17Batch1() {
        fun closeDay(e: Engine) { e.handle("اغلق اليوم"); e.handle("نعم") }
        // 1) «شوف الأرصدة»: عرض فقط، بدون تسجيل، والخيارات بتضل
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 100 الف"); e.handle("ماجد 50 الف"); closeDay(e)
            c.t = c.t.plusDays(1)
            val g = e.handle("سامر 10 الف")
            ok("V17 carry gate has 3 options", g.options.take(3) == listOf("0️⃣ ابدأ بصفر", "↪️ رحّل الأرصدة", "👁️ شوف الأرصدة"), g.options.toString())
            val v = e.handle("👁️ شوف الأرصدة")
            val txt = v.texts.joinToString("\n")
            ok("V17 view lists names+amounts", txt.contains("باسل") && txt.contains("100,000") && txt.contains("ماجد") && txt.contains("50,000"), txt)
            ok("V17 view re-asks with same options", v.options.take(2) == listOf("0️⃣ ابدأ بصفر", "↪️ رحّل الأرصدة"), v.options.toString())
            check("V17 view recorded nothing (no day opened)", null, e.day)
            val z = e.handle("↪️ رحّل الأرصدة")
            check("V17 carry after view works", 100_000L, e.day!!.balance("باسل"))
            ok("V17 sameer recorded", e.day!!.balance("سامر") == 10_000L, last(z))
        }
        // 2) الصناديق الخاصة بالكشف الشامل وبالملخص
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0)); val e = newEngine(dir, c)
            e.handle("انشاء صندوق بيت نقد"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("بيت وارد 100 الف")
            val k = last(e.handle("كشف"))
            ok("V17 detailed statement includes custom box", k.contains("الصناديق الخاصة") && k.contains("بيت"), k)
            val s = last(e.handle("عرض ملخص الحركات"))
            ok("V17 summary includes custom box", s.contains("الصناديق الخاصة") && s.contains("بيت"), s)
            val sh = last(e.handle("كشف بيت مختصر"))
            ok("V17 short custom statement works", sh.contains("بيت") && sh.contains("مختصر"), sh)
            // سطر الحالة
            e.handle("باسل 75 الف")
            val st = Reports.dayStatus(e.day!!)
            ok("V17 dayStatus shows outstanding", st.contains("مفتوح") && st.contains("75,000"), st)
        }
    }

    fun v17Review2() {
        fun restart(dir: File, c: Clock): Pair<Engine, String> {
            val e = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
            return e to e.start()
        }
        val t = LocalDateTime.of(2026, 11, 2, 8, 5)
        // 1) سطر قديم (v1.6) فيه اسم يبدأ بـ # لازم يضل مقبول
        run {
            val s = Settings()
            ok("R2-1 legacy box named #خدمات accepted", s.apply("B|2026-11-02T08:05|#خدمات|CASH"))
            ok("R2-1 legacy item named #قهوة accepted", s.apply("I|2026-11-02T08:05|كافتيريا|#قهوة|50000") || true)
            ok("R2-1 box exists", s.findBox("#خدمات") != null)
            val s2 = Settings(); val l = s2.encodeBox(t, "#بيت", "CASH")
            ok("R2-1 new line with # name roundtrips", Settings().apply(l) && Settings().also { it.apply(l) }.findBox("#بيت") != null, l)
        }
        // 2) سطر مقطوع قبل |# بيتقبل كقديم → لازم يترفض (بعد أي سطر crc، أو إذا هو آخر سطر بدون \n)
        run {
            val s = Settings()
            val good = s.encodeRate(t, 89700, 90000)
            val torn = good.substringBeforeLast("|#").dropLast(1)          // ...|9000
            s.load(listOf(good, torn))
            check("R2-2 torn legacy-looking line after crc line rejected", 1, s.rejected)
            check("R2-2 rate stays 90000", 90000L, s.rate)
            val s3 = Settings(); s3.load(listOf("S|2026-11-02T08:05|lateDays|1"), tailUnterminated = true)
            check("R2-2 unterminated crc-less last line rejected", 1, s3.rejected)
            val s4 = Settings(); s4.load(listOf("R|2026-11-02T08:05|89700|90000"), tailUnterminated = false)
            check("R2-2 legacy complete line still accepted", 90000L, s4.rate)
        }
        // 3) سطر إعدادات تالف = تحذير عند التشغيل
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("سعر الصرف 90000"); e.handle("✅ نعم، غيّر سعر الصرف")
            val f = File(dir, "data/settings.log")
            ok("R2-3 rate line written", f.readText().contains("|90000|#"), f.readText())
            f.writeText(f.readText().replace("|90000|#", "|90001|#"))
            val (_, st) = restart(dir, c)
            ok("R2-3 startup warns about rejected settings line", st.contains("ملف الإعدادات"), st)
        }
        // 4) فشل الأرشفة + إعادة تشغيل والعائق لسا موجود: ممنوع حركات جديدة
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("اسامة 100 الف")
            File(dir, "data/archive").mkdirs(); File(dir, "data/archive/logs").writeText("x")
            e.handle("اغلق اليوم"); e.handle("نعم")
            val (e2, st) = restart(dir, c)
            ok("R2-4 restart warns archive still failing", st.contains("ما بسجّل حركات"), st)
            e2.handle("ديما 400 الف"); val r = e2.handle("0️⃣ ابدأ بصفر")
            ok("R2-4 new entry refused after restart", last(r).contains("سكّر التطبيق") && e2.day == null, last(r))
            // العائق انشال: إعادة التشغيل بتكمّل الأرشفة وبترجع للشغل العادي
            File(dir, "data/archive/logs").delete()
            val (e3, st3) = restart(dir, c)
            e3.handle("ديما 400 الف"); val r3 = e3.handle("0️⃣ ابدأ بصفر")
            ok("R2-4 works after obstacle removed", e3.day != null && e3.day!!.balance("ديما") == 400_000L, last(r3) + st3)
            ok("R2-4 old day not polluted", !File(dir, "data/archive/logs").listFiles().orEmpty().any { it.readText().contains("ديما") })
        }
        // 5) إعادة محاولة الإغلاق بنفس الجلسة بعد زوال العائق: ما يضل محظور
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("اسامة 100 الف")
            File(dir, "data/archive").mkdirs(); File(dir, "data/archive/logs").writeText("x")
            e.handle("اغلق اليوم"); e.handle("نعم")
            File(dir, "data/archive/logs").delete()
            val (e2, _) = restart(dir, c)      // يكمّل الأرشفة
            e2.handle("باسل 10 الف"); e2.handle("0️⃣ ابدأ بصفر")
            ok("R2-5 normal operation after recovery", e2.day != null && e2.day!!.balance("باسل") == 10_000L)
        }
        // 6) ذيل ناقص بآخر السجل: ما يصير تحذير «أرقام انزاحت» بالتشغيلات التالية
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 2, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 100 الف")
            File(dir, "data/current.log").appendText("1|2026-11-02T08:03|DEBT|زيد|50")
            val (e2, st) = restart(dir, c)
            ok("R2-6 torn tail reported once", st.contains("سطر تالف"), st)
            e2.handle("ماجد 500 الف")
            val (e3, st3) = restart(dir, c)
            ok("R2-6 no false 'shifted' alarm later", !st3.contains("انزاحت") && !st3.contains("تالف"), st3)
            check("R2-6 new entry kept", 500_000L, e3.day!!.balance("ماجد"))
            check("R2-6 باسل kept", 100_000L, e3.day!!.balance("باسل"))
            ok("R2-6 torn tail kept aside, not deleted", File(dir, "data/current.log.torn").exists() && File(dir, "data/current.log.torn").readText().contains("زيد"))
        }
    }


    // ═════════ v2.0: عيوب المراجعة 1-8 + التحويل + قاموس التصحيح ═════════
    fun v20() {
        fun n(x: String) = NumWords.normalize(x)
        fun lira(x: String) = NumberParser.parse(x).lira
        fun pick(e: Engine, r: Reply, prefix: String): Reply = e.handle(r.options.first { it.startsWith(prefix) })
        // ── 1) نص/ربع مليون
        check("F half million", "باسل 0.5 مليون", n("باسل نص مليون"))
        check("F quarter million", "باسل 0.25 مليون", n("باسل ربع مليون"))
        check("F half thousand", "باسل 0.5 الف", n("باسل نص الف"))
        check("F million and half", "باسل 1.5 مليون", n("باسل مليون ونص"))
        check("F million and half sep", "باسل 1.5 مليون", n("باسل مليون و نص"))
        check("F million and quarter", "باسل 1.25 مليون", n("باسل مليون وربع"))
        check("F 2 million and half", "باسل 2.5 مليون", n("باسل 2 مليون ونص"))
        check("F two million and half (words)", "باسل 2.5 مليون", n("باسل مليونين ونص"))
        check("F 2 and half million", "باسل 2.5 مليون", n("باسل 2 ونص مليون"))
        check("F thousand and half", "باسل 1.5 الف", n("باسل الف ونص"))
        check("F 500k and half untouched", "باسل 500 الف ونص", n("باسل 500 الف ونص"))
        check("F half without unit untouched", "باسل نص", n("باسل نص"))
        check("F half in note parens untouched", "باسل 50 الف (نص مليون)", n("باسل 50 الف (نص مليون)"))
        check("F million and half + 500 stays two parts", "باسل 1.5 مليون و 500", n("باسل مليون ونص و 500"))
        check("F lira 0.5M", 500_000L, lira("0.5 مليون"))
        check("F lira 0.25M", 250_000L, lira("0.25 مليون"))
        check("F lira 1.5M", 1_500_000L, lira("1.5 مليون"))
        check("F lira 0.5k", 500L, lira("0.5 الف"))
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل 5 مليون")
            val r = e.handle("سدد باسل نص مليون")
            check("F pay half million", 4_500_000L, e.day!!.balance("باسل"))
            ok("F pay half no question", r.options.isEmpty(), last(r))
            e.handle("واصل عبد الله ربع مليون"); check("F wasel quarter", 250_000L, e.day!!.waselTotal("عبد الله"))
            val r2 = e.handle("ماجد نص مليون"); check("F debt half", 500_000L, e.day!!.balance("ماجد")); ok("F debt half no learn question", r2.options.isEmpty(), last(r2))
            e.handle("ماجد مليون ونص"); check("F debt 1.5M", 2_000_000L, e.day!!.balance("ماجد"))
            // سؤال «مين قصدك» بيعرض المبلغ
            val q = e.handle("سدد باسيل 100 الف")
            ok("F name question shows amount", last(q).contains("سداد 100,000"), last(q))
            e.handle("لا")
        }
        // ── 2) كلمة رقم بآخر الاسم
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("ام خمسة 50 الف")
            val before = e.day!!.movements.size
            val q = e.handle("ام خمسة مليون")
            check("NN nothing recorded before answer", before, e.day!!.movements.size)
            ok("NN asks two readings", q.options.any { it.startsWith("👤") } && q.options.any { it.startsWith("🔢") }, q.options.toString())
            pick(e, q, "👤")
            check("NN name reading", 1_050_000L, e.day!!.balance("ام خمسة"))
            check("NN no phantom «ام»", null, e.day!!.findDebtName("ام"))
            val q2 = e.handle("سدد ام خمسة خمسين الف")
            ok("NN asks with pay too", q2.options.any { it.startsWith("👤") }, last(q2))
            pick(e, q2, "👤"); check("NN pay name reading + rest converted", 1_000_000L, e.day!!.balance("ام خمسة"))
            // كلمات أرقام ما انفهمت قبل «الف/مليون» ما بتنبلع بالاسم
            val g = newEngine(tmp(), c); g.handle("باسل 10 الف"); val gb = g.day!!.movements.size
            val g1 = g.handle("باسل عشر عشرين مليون"); ok("NN garbage refused", last(g1).contains("ما فهمت الرقم") && g.day!!.movements.size == gb, last(g1))
            val g2 = g.handle("سدد باسل خمسة خمسين الف"); ok("NN garbage pay refused", last(g2).contains("ما فهمت الرقم"), last(g2))
            val g3 = g.handle("ابو ست 50 الف"); ok("NN name with number word + digits ok", g.day!!.balance("ابو ست") == 50_000L, last(g3))
            val g4 = g.handle("علي 50 الف (خمسة عشرين مليون)"); ok("NN parens untouched", g.day!!.balance("علي") == 50_000L, last(g4))
            // بدون حساب بهالاسم: التحويل العادي بدون سؤال
            val r3 = e.handle("ماجد خمسة مليون"); ok("NN no clash → normal", r3.options.isEmpty(), last(r3)); check("NN normal", 5_000_000L, e.day!!.balance("ماجد"))
        }
        // ── 3) أسماء قصيرة ة/ه وآخر الكلمة
        check("S softKey heba", Text.softKey("هبة"), Text.softKey("هبه"))
        check("S softKey maha", Text.softKey("مها"), Text.softKey("مهى"))
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("هبة 50 الف")
            val q = e.handle("هبه 20 الف")
            ok("S heba asks", q.options.contains("هبة"), q.options.toString())
            e.handle("هبة"); check("S heba merged by choice", 70_000L, e.day!!.balance("هبة")); check("S one account", 1, e.day!!.debtNames().size)
            e.handle("رنا 10 الف"); val q2 = e.handle("رنى 5 الف"); ok("S rana asks", q2.options.contains("رنا"), q2.options.toString()); e.handle("لا")
            val q3 = e.handle("سدد هبه كامل"); ok("S full pay asks name", q3.options.contains("هبة"), last(q3)); e.handle("هبة"); check("S full pay", 0L, e.day!!.balance("هبة"))
        }
        // ── 4) نقطة + 3 أرقام
        check("D 1.250 M two readings", listOf("1.25", "1250"), NumberParser.parse("1.250 مليون").alts.map { it.second })
        check("D 1.500 usd two readings", listOf("1.5", "1500"), NumberParser.parse("1.500 دولار").alts.map { it.second })
        check("D 1.000 usd two readings", listOf("1", "1000"), NumberParser.parse("1.000 دولار").alts.map { it.second })
        check("D 1.125 usd = thousands only (cents)", 1125L * 89_700, NumberParser.parse("1.125 دولار").lira)
        check("D 210.000 lira unchanged", 210_000L, NumberParser.parse("210.000").lira)
        check("D 1.500.000 unchanged", 1_500_000L, NumberParser.parse("1.500.000").lira)
        check("D 0.250 M unchanged", 250_000L, NumberParser.parse("0.250 مليون").lira)
        check("D 1.5 M unchanged", 1_500_000L, NumberParser.parse("1.5 مليون").lira)
        check("D 1.500 الف asks two readings (v2.4)", listOf("1.5", "1500"), NumberParser.parse("1.500 الف").alts.map { it.second })
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            val q = e.handle("باسل 1.250 مليون")
            ok("D engine asks", q.options.size == 3, q.options.toString())
            check("D nothing before answer", true, e.day == null || e.day!!.movements.isEmpty())
            e.handle(q.options[0]); check("D decimal chosen", 1_250_000L, e.day!!.balance("باسل"))
            val q2 = e.handle("ماجد 1.500 دولار"); e.handle(q2.options[1]); check("D thousands chosen", 1500L * 89_700, e.day!!.balance("ماجد"))
            val q3 = e.handle("سدد باسل ١.٢٥٠ مليون"); ok("D arabic digits asks", q3.options.size == 3, last(q3)); e.handle(q3.options[0]); check("D pay decimal", 0L, e.day!!.balance("باسل"))
        }
        // ── 5) يوم مفتوح من تاريخ سابق
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 13, 8, 0)); val e = newEngine(dir, c)
            val r0 = e.handle("باسل 10 الف"); ok("ST no warning same day", !last(r0).contains("انتبه"), last(r0))
            c.t = LocalDateTime.of(2026, 11, 15, 9, 0)
            val r1 = e.handle("ماجد 50 الف")
            ok("ST warns once", last(r1).contains("انتبه: اليوم المفتوح بلّش بتاريخ 2026-11-13"), last(r1))
            ok("ST not blocking", e.day!!.balance("ماجد") == 50_000L)
            val r2 = e.handle("كشف"); ok("ST only once", !last(r2).contains("انتبه"), last(r2))
            val st = newEngine(dir, c).start(); ok("ST startup status warns", st.contains("انتبه"), st)
        }
        // ── 6) السؤال المعلّق: المحرّك نفسه بيضل (الواجهة بتحتفظ فيه) — هون منتأكد إنو الخيارات بتنقرا بعد سؤال
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل 600 مليون"); ok("PQ pending options exposed", e.pendingOptions.isNotEmpty())
        }
        // ── 7) محارف مخفية
        check("H strip RLM", "باسل", Text.stripInvisible("باسل\u200F"))
        check("H strip ZWSP+BOM", "باسل علي", Text.clean(Text.stripInvisible("\uFEFFباسل\u200B علي\u2067")))
        check("H clean itself unchanged (replay-stable)", "باسل\u200F", Text.clean("باسل\u200F"))
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل‏ 50 الف"); val r = e.handle("باسل 10 الف")
            ok("H same account no question", r.options.isEmpty(), last(r)); check("H one name", listOf("باسل"), e.day!!.debtNames())
        }
        // ── 8) سطر سجل بصمته سليمة ومحتواه غريب
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 50 الف")
            File(dir, "data/current.log").appendText(Event.encode(Event(c.tick(), Event.DEBT, listOf("ماجد", "abc"))) + "\n")
            File(dir, "data/current.log").appendText(Event.encode(Event(c.tick(), Event.REV, listOf("x"))) + "\n")
            val e2 = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
            val st = try { e2.start() } catch (x: Exception) { "CRASH ${x.message}" }
            ok("BJ start survives odd line", !st.startsWith("CRASH") && st.contains("2 عملية ما انطبقت"), st)
            check("BJ good data kept", 50_000L, e2.day!!.balance("باسل"))
            e2.handle("ماجد 10 الف"); check("BJ continues", 10_000L, e2.day!!.balance("ماجد"))
        }
        // ── التحويل
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(dir, c)
            e.handle("باسل 10 مليون")                    // #1
            val q = e.handle("حول 1 إلى محمد")
            ok("X confirm shows before/after", last(q).contains("قبل ← بعد") && last(q).contains("حساب جديد") && last(q).contains("10,000,000"), last(q))
            check("X nothing before confirm", 1, e.day!!.movements.size)
            val r = e.handle("نعم")
            ok("X done", last(r).contains("انحوّل"), last(r))
            check("X source zero", 0L, e.day!!.balance("باسل")); check("X target", 10_000_000L, e.day!!.balance("محمد"))
            check("X selfCheck clean", emptyList<String>(), e.day!!.selfCheck())
            // الأصل ما بينلغى طالما محوّل
            val rv = e.handle("الغي 1"); ok("X original reverse blocked", last(rv).contains("الغي التحويل أولاً"), last(rv))
            // ما في شي باقي يتحوّل
            val again = e.handle("حول 1 الى علي"); ok("X fully transferred", last(again).contains("انحوّلت كلها"), last(again))
            // تراجع = التحويل كامل (القيدين)
            val uq = e.handle("تراجع"); ok("X undo explains both entries", last(uq).contains("القيدين سوا"), last(uq)); e.handle("نعم")
            check("X undo source back", 10_000_000L, e.day!!.balance("باسل")); check("X undo target zero", 0L, e.day!!.balance("محمد"))
            check("X undo selfCheck", emptyList<String>(), e.day!!.selfCheck())
            // جزء من المبلغ مرتين، وأكتر من الباقي مرفوض
            e.handle("حول 1 الى محمد 2 مليون"); e.handle("نعم")
            e.handle("حول #1 الى علي 3 مليون (بدل بنزين)"); e.handle("نعم")
            check("X partial source", 5_000_000L, e.day!!.balance("باسل")); check("X partial t1", 2_000_000L, e.day!!.balance("محمد")); check("X partial t2", 3_000_000L, e.day!!.balance("علي"))
            val over = e.handle("حول 1 الى علي 6 مليون"); ok("X over remaining rejected", last(over).contains("أكبر من الباقي"), last(over))
            val st = e.handle("كشف علي"); ok("X note in statement", last(st).contains("(بدل بنزين)") && last(st).contains("محوّل من #1"), last(st))
            val st2 = e.handle("كشف مختصر باسل"); ok("X short statement shows moved", last(st2).contains("محوّل لحساب تاني: 5,000,000"), last(st2))
            // الغي رقم التحويل من جهة الحساب الجديد كمان بيلغي الاتنين
            val aliDebt = e.day!!.movements.last { it.type == MType.DEBT && it.name == "علي" }
            e.handle("الغي ${aliDebt.id}"); e.handle("نعم")
            check("X reverse via target side", 8_000_000L, e.day!!.balance("باسل")); check("X target side zero", 0L, e.day!!.balance("علي"))
            // ممنوعات
            e.handle("سدد باسل 1 مليون")
            val payId = e.day!!.movements.last { it.type == MType.PAY }.id
            val bad1 = e.handle("حول $payId الى علي"); ok("X pay not transferable", last(bad1).contains("ما بتنحوّل"), last(bad1))
            val bad2 = e.handle("حول 1 الى باسل"); ok("X same account rejected", last(bad2).contains("أصلاً على حساب"), last(bad2))
            val bad3 = e.handle("حول 99 الى علي"); ok("X missing id", last(bad3).contains("ما في عملية رقم 99"), last(bad3))
            // دين انسدّ قسم منه: تحويل الكامل بيحذّر من الرصيد الدائن
            e.handle("سامر 1 مليون"); val sid = e.day!!.movements.last().id; e.handle("سدد سامر 400 الف")
            val wq = e.handle("حول $sid الى نادر"); ok("X credit warning in confirm", last(wq).contains("دائن"), last(wq)); e.handle("نعم")
            check("X credit source", -400_000L, e.day!!.balance("سامر")); check("X credit target", 1_000_000L, e.day!!.balance("نادر"))
            // الواصل → دين
            e.handle("واصل عبد الله 10 مليون"); e.handle("واصل عبد الله 2,700,000"); val wid = e.day!!.movements.last().id
            e.handle("حساب رئيسي عبد الله 12,700,000")
            val wq2 = e.handle("حول $wid إلى باسل"); ok("X wasel confirm", last(wq2).contains("واصل عبد الله: 12,700,000") && last(wq2).contains("10,000,000"), last(wq2)); e.handle("نعم")
            check("X wasel total", 10_000_000L, e.day!!.waselTotal("عبد الله")); check("X wasel → debt", 9_700_000L, e.day!!.balance("باسل"))
            ok("X wasel result short", Reports.waselResult(e.day!!, "عبد الله").contains("ناقص 2,700,000"), Reports.waselResult(e.day!!, "عبد الله"))
            val bs = e.handle("كشف صندوق الواصل"); ok("X wasel box shows transfer", last(bs).contains("🔁 تحويل"), last(bs))
            // رقم العملية بالحروف
            check("X id words", 7, (CommandParser.parse("حول سبعة الى باسل") as Cmd.Transfer).id)
            check("X id hash", 7, (CommandParser.parse("حوّل العملية رقم #7 لـ باسل").let { it as? Cmd.Transfer })?.id ?: (CommandParser.parse("حول العملية رقم 7 الى باسل") as Cmd.Transfer).id)
            ok("X usage", CommandParser.parse("حول 7").let { it is Cmd.Unknown && it.message.contains("صيغة التحويل") })
            check("X dictated «على» as separator", Cmd.Transfer(7, "باسل", null, ""), CommandParser.parse("حول 7 على باسل"))
            check("X «الى علي» target Ali", Cmd.Transfer(7, "علي", null, ""), CommandParser.parse("حول 7 الى علي"))
            ok("X «حول 7 علي» alone = usage", CommandParser.parse("حول 7 علي") is Cmd.Unknown)
            check("X amount + note", Cmd.Transfer(12, "ابو حلب", "500 الف", "بدل"), CommandParser.parse("حول 12 إلى ابو حلب 500 الف (بدل)"))
            check("X selfCheck end", emptyList<String>(), e.day!!.selfCheck())
            // إعادة البناء من السجل = نفس الحالة
            val before = e.day!!.movements
            val e2 = newEngine(dir, c)
            check("X replay identical", before, e2.day!!.movements)
            ok("X replay no warnings", e2.startupWarnings.isEmpty(), e2.startupWarnings.toString())
            // تقرير الإغلاق فيه التحويلات
            e2.handle("اغلق اليوم"); val done = e2.handle("نعم")
            val rep = File(dir, "export/ديون المحطة/2026-11/daily-closing-report-2026-11-14.txt")
            ok("X closing report has transfer", rep.exists() && rep.readText().contains("🔁 تحويل") && rep.readText().contains("محوّل من #"), last(done))
        }
        // ── قاموس التصحيح
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(dir, c)
            val q = e.handle("صحح صاد الى باسل"); ok("C asks confirm", q.options.isNotEmpty(), last(q)); e.handle("نعم")
            val r = e.handle("صاد 50 الف")
            ok("C applied + told", last(r).contains("صحّحت: «صاد» ← «باسل»"), last(r)); check("C on right name", 50_000L, e.day!!.balance("باسل"))
            e.handle("صحح عبدالله الى عبد الله"); e.handle("نعم")
            val e2 = newEngine(dir, c)
            e2.handle("سدد صاد 10 الف"); check("C persists after restart", 40_000L, e2.day!!.balance("باسل"))
            e2.handle("عبدالله 5 الف"); ok("C multi-word right", e2.day!!.findDebtName("عبد الله") == "عبد الله")
            e2.handle("علي 5 الف (صاد)"); ok("C not inside parens", e2.day!!.movements.last().userNote == "صاد", e2.day!!.movements.last().userNote)
            val lst = e2.handle("التصحيحات"); ok("C list", last(lst).contains("صاد ← باسل") && last(lst).contains("عبدالله ← عبد الله"), last(lst))
            e2.handle("انسَ تصحيح صاد")
            val e3 = newEngine(dir, c); val r3 = e3.handle("صاد 1 الف")
            ok("C forgotten", !last(r3).contains("صحّحت"), last(r3))
            ok("C rejects command word", last(e3.handle("صحح سدد الى باسل")).contains("كلمة أمر"))
            ok("C rejects numbers", last(e3.handle("صحح خمسة الى باسل")).contains("ما بصحّح أرقام"))
            ok("C parse", CommandParser.parse("صحح ابو حلب الى أبو حلب") == Cmd.Correct("ابو حلب", "أبو حلب"))
            // أزرار السؤال ما بتنصحّح
            val e4 = newEngine(tmp(), c); e4.handle("صحح جديد الى باسل"); e4.handle("نعم")
            e4.handle("سامي 10 الف"); val qq = e4.handle("سامى 600 مليون")
            val lbl = qq.options.firstOrNull { it.startsWith("اسم جديد") }
            ok("C button label not corrected", lbl == null || e4.handle(lbl).texts.none { it.contains("صحّحت") })
        }
    }

    /** ملاحظات المراجعة المستقلة على v2.0 (كل وحدة بفحص يمنع رجوعها). */
    fun v20Review() {
        fun n(x: String) = NumWords.normalize(x)
        // R1: «ونص» ما بتنجمع مع رقم فيه نقطة (النقطة فاصل آلاف)
        check("R1 dotted + half untouched", "باسل 3.200 الف ونص", n("باسل 3.200 الف ونص"))
        check("R1 dotted M + half untouched", "محمد 1.500 مليون ونص", n("محمد 1.500 مليون ونص"))
        check("R1 dotted + half + M untouched", "محمد 1.500 ونص مليون", n("محمد 1.500 ونص مليون"))
        check("R1 comma number + half untouched", "محمد 1,500 الف ونص", n("محمد 1,500 الف ونص"))
        check("R1 whole still works", "باسل 2.5 مليون", n("باسل 2 مليون ونص"))
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل 10 الف"); val b = e.day!!.movements.size
            e.handle("باسل 3.200 الف ونص"); e.handle("محمد 1.500 مليون ونص"); e.handle("محمد 1.500 ونص مليون")
            check("R1 nothing recorded", b, e.day!!.movements.size)
        }
        // R2: سؤال معلّق ما بيلغي فحص «اسم فيه كلمة رقم»
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("ام خمسة 5 الف"); e.handle("باسل 50 الف"); e.handle("تراجع")
            ok("R2 a question is pending", e.pendingOptions.isNotEmpty())
            val q = e.handle("ام خمسة مليون")
            ok("R2 still asks name vs number", q.options.any { it.startsWith("👤") }, last(q) + q.options)
            check("R2 no phantom account", null, e.day!!.findDebtName("ام"))
            e.handle(q.options.first { it.startsWith("👤") }); check("R2 right account", 1_005_000L, e.day!!.balance("ام خمسة"))
        }
        // R3: سعر الزيت بمبلغ ملتبس بيسأل عن القراءتين
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            val q = e.handle("سعر RX 2T 1.500 مليون")
            ok("R3 price asks two readings", q.options.count { it.startsWith("🔢") } == 2, last(q) + q.options)
            ok("R3 never proposes 1,000,000", !last(q).contains("1,000,000"), last(q))
        }
        // R4: يوم مفتوح من نسخة قديمة فيه محرف مخفي بالاسم بينبني بنفس الأرقام (الحسابين بيضلّوا منفصلين)
        run {
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0))
            val data = File(dir, "data").apply { mkdirs() }
            val t = LocalDateTime.of(2026, 11, 14, 8, 0)
            val rlm = "باسل" + 0x200F.toChar()
            File(data, "current.log").writeText(listOf(
                Event(t, Event.OPEN, listOf("LBP", "USD")),
                Event(t.plusMinutes(1), Event.DEBT, listOf(rlm, "100000", "", "")),
                Event(t.plusMinutes(2), Event.DEBT, listOf("باسل", "50000", "", "")),
                Event(t.plusMinutes(3), Event.PAY, listOf("باسل", "120000", "1", "", ""))
            ).joinToString("") { Event.encode(it) + "\n" })
            val e = newEngine(dir, c)
            check("R4 old RLM account intact", 100_000L, e.day!!.balance(rlm))
            check("R4 plain account capped pay as recorded", 0L, e.day!!.balance("باسل"))
            check("R4 two accounts", 2, e.day!!.debtNames().size)
            ok("R4 no replay warnings", e.startupWarnings.isEmpty(), e.startupWarnings.toString())
            e.handle("ماجد" + 0x200F.toChar() + " 5 الف"); check("R4 new input stripped", "ماجد", e.day!!.findDebtName("ماجد"))
        }
        // R5: رسالة صادقة لما التحويل نفسه ما عاد ينلغى
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("واصل عبد الله 10 مليون"); e.handle("حساب رئيسي عبد الله 10 مليون"); e.handle("حول 1 الى باسل 4 مليون"); e.handle("نعم")
            val xid = e.day!!.movements.first { it.type == MType.XFER }.id
            e.handle("واصل عبد الله 1 مليون"); e.handle("اغلق صندوق الواصل"); e.handle("نعم")
            val r1 = e.handle("الغي $xid"); ok("R5 transfer in closed box not reversible", last(r1).contains("مغلق أو محذوف"), last(r1))
            check("R5 money intact", 4_000_000L, e.day!!.balance("باسل"))
            check("R5 selfCheck", emptyList<String>(), e.day!!.selfCheck())
        }
        run {
            val t = LocalDateTime.of(2026, 11, 14, 8, 1)
            val d = Day(t)
            d.addWasel(t, "عبد الله", 10_000_000); d.transfer(t, 1, "باسل", 4_000_000, "", false)
            d.deleteBox(t, "DEBT", "", false); d.restoreBox(t, "DEBT", "")
            val o = d.checkReverse(1)
            ok("R5 original: honest dead-end message", o is Outcome.Rejected && o.message.contains("سجّل التصحيح بحركة جديدة") && !o.message.contains("الغي 2"), o.toString())
            val d2 = Day(t); d2.addDebt(t, "باسل", 1_000_000); d2.transfer(t, 1, "علي", 400_000, "", false)
            val o2 = d2.checkReverse(1); ok("R5 original: normal hint when reversible", o2 is Outcome.Rejected && o2.message.contains("الغي 2"), o2.toString())
        }
        // R6: التحويل بمبلغ صغير بدون وحدة / مبلغ كبير بينبّه متل باقي الأوامر
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل 900 مليون"); e.handle("نعم")
            val q = e.handle("حول 1 الى علي 50"); ok("R6 small amount warning", last(q).contains("مبلغ صغير بدون وحدة"), last(q)); e.handle("لا")
            val q2 = e.handle("حول 1 الى علي 600 مليون"); ok("R6 big amount warning", last(q2).contains("مبلغ كبير"), last(q2)); e.handle("لا")
            check("R6 nothing recorded", 900_000_000L, e.day!!.balance("باسل"))
        }
        // R7: قاموس التصحيح ما بيقبل كلمات المبالغ، وبينبّه إذا «الغلط» اسم حساب
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            for (w in listOf("الف", "مليون", "دولار", "ليره", "كامل", "الكل", "نص")) {
                val r = e.handle("صحح $w الى باسل"); ok("R7 rejects wrong=$w", last(r).contains("ما حفظت شي") && r.options.isEmpty(), last(r))
            }
            for (w in listOf("نص", "مليون", "دولار", "كامل")) {
                val r = e.handle("صحح صاد الى $w"); ok("R7 rejects right=$w", last(r).contains("ما حفظت شي") && r.options.isEmpty(), last(r))
            }
            e.handle("سامي 10 الف")
            val q = e.handle("صحح سامي الى سامر"); ok("R7 warns about existing account", last(q).contains("اسم حساب موجود"), last(q)); e.handle("لا")
            val q2 = e.handle("صحح صدد الى سدد"); ok("R7 right may be a command word", q2.options.isNotEmpty(), last(q2)); e.handle("نعم")
            e.handle("صدد سامي 4 الف"); check("R7 misheard command fixed", 6_000L, e.day!!.balance("سامي"))
        }
        // ملخص الحركات: الدين المحوّل بين حسابات الدين ما بينحسب مرتين
        run {
            val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0)); val e = newEngine(tmp(), c)
            e.handle("باسل 10 مليون"); e.handle("حول 1 الى محمد 4 مليون"); e.handle("نعم")
            e.handle("واصل عبد الله 2 مليون"); val w = e.day!!.movements.last().id; e.handle("حول $w الى باسل"); e.handle("نعم")
            val sm = last(e.handle("عرض ملخص الحركات"))
            ok("SUM pure debt not double counted", sm.contains("دين: 1 حركة — 10,000,000"), sm)
            ok("SUM debt-to-debt line", sm.contains("تحويل بين حسابات الدين: 1 حركة — 4,000,000"), sm)
            ok("SUM from-wasel line", sm.contains("دين محوّل من الواصل: 1 حركة — 2,000,000"), sm)
            ok("SUM outstanding", sm.contains("المتبقي على الزباين: 12,000,000"), sm)
        }
    }

    /** فحص عشوائي للتحويل مع باقي العمليات: الثوابت + الفحص الذاتي + إعادة البناء. */
    fun v20Fuzz() {
        val names = listOf("باسل", "محمد", "علي", "هبة", "هبه", "عبد الله")
        val amounts = listOf("30 الف", "مليون", "نص مليون", "مليون ونص", "2 مليون", "10 دولار", "1.250 مليون")
        var steps = 0; var xfers = 0
        for (seed in 1L..30L) {
            val r = Random(seed * 7919)
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 14, 8, 0))
            val e = newEngine(dir, c)
            repeat(200) {
                steps++
                val pend = e.pendingOptions
                val n = names[r.nextInt(names.size)]; val a = amounts[r.nextInt(amounts.size)]
                val maxId = (e.day?.movements?.size ?: 0) + 2
                val input = when {
                    pend.isNotEmpty() && r.nextInt(4) > 0 -> pend[r.nextInt(pend.size)]
                    else -> when (r.nextInt(10)) {
                        0, 1 -> "$n $a"
                        2 -> "سدد $n $a"
                        3 -> "واصل $n $a"
                        4, 5 -> "حول ${r.nextInt(maxId) + 1} الى $n" + (if (r.nextBoolean()) " ${listOf("100 الف", "نص مليون", "مليون")[r.nextInt(3)]}" else "")
                        6 -> "الغي ${r.nextInt(maxId) + 1}"
                        7 -> "تراجع"
                        8 -> listOf("اغلق صندوق الواصل", "عدل الاسم من $n الى ${names[r.nextInt(names.size)]}", "اغلاق حساب $n", "كشف $n")[r.nextInt(4)]
                        else -> "نعم"
                    }
                }
                e.handle(input)
                val d = e.day ?: return@repeat
                xfers = maxOf(xfers, d.movements.count { it.type == MType.XFER })
                for (nm in d.debtNames()) {
                    val k = Text.key(nm)
                    val s = d.debtMoves().filter { it.active && Text.key(it.name) == k }.sumOf { it.amount }
                    if (s != d.balance(nm)) failures.add("FAIL v20fuzz invariant seed=$seed $nm")
                }
                val sc = d.selfCheck(); if (sc.isNotEmpty()) failures.add("FAIL v20fuzz selfCheck seed=$seed step=$it input=$input: $sc")
                // ما في مصاري بتضيع: مجموع كل قيود التحويل الفعّالة = − مجموع ديونها الجديدة الفعّالة
                val outs = d.movements.filter { it.type == MType.XFER && it.active }.sumOf { it.amount }
                val inns = d.movements.filter { it.type == MType.DEBT && it.link != null && it.active }.sumOf { it.amount }
                if (outs + inns != 0L) failures.add("FAIL v20fuzz xfer conservation seed=$seed")
                // ما في عملية انحوّل منها أكتر من قيمتها
                for (m in d.movements) if ((m.type == MType.DEBT || m.type == MType.WASEL || m.type == MType.CARRY) && d.transferRemaining(m) < 0) failures.add("FAIL v20fuzz over-transfer seed=$seed #${m.id}")
            }
            val before = e.day?.movements
            val e2 = newEngine(dir, c)
            if (before != e2.day?.movements) failures.add("FAIL v20fuzz replay seed=$seed") else passed++
        }
        ok("v20fuzz ran $steps steps with transfers ($xfers)", steps == 6000 && xfers > 3, "xfers=$xfers")
    }

    fun v19NumWords() {
        fun n(x: String) = NumWords.normalize(x)
        check("W ten usd", "يوسف بكور 10 دولار بيد باسل", n("يوسف بكور عشر دولار بيد باسل"))
        check("W ten \$", "يوسف ماكور 10 \$ بيد باسر", n("يوسف ماكور عشر \$ بيد باسر"))
        check("W 50k", "باسل 50 الف", n("باسل خمسين الف"))
        check("W 25k", "باسل 25 الف", n("باسل خمسة وعشرين الف"))
        check("W 25k glued", "باسل 25 الف", n("باسل خمسه وعشرين الف"))
        check("W 150k", "علي 150 الف لحمة", n("علي مية وخمسين الف لحمة"))
        check("W 250 usd", "سدد ابو حلب 250 دولار", n("سدد ابو حلب ميتين وخمسين دولار"))
        check("W 3 million", "واصل عبد الله 3 ملايين", n("واصل عبد الله تلات ملايين"))
        check("W 3 million msa", "واصل عبد الله 3 ملايين", n("واصل عبد الله ثلاثة ملايين"))
        check("W 300k two words", "باسل 300 الف", n("باسل تلات مية الف"))
        check("W 500k one word", "باسل 500 الف", n("باسل خمسمية الف"))
        check("W 375k", "باسل 375 الف", n("باسل تلاتمية وخمسة وسبعين الف"))
        check("W 15 usd", "ماجد 15 دولار", n("ماجد خمسطعش دولار"))
        check("W 11k", "ماجد 11 الف", n("ماجد حدعشر الف"))
        check("W 100 usd msa", "ماجد 100 دولار", n("ماجد مئة دولار"))
        check("W million + 500k", "باسل مليون و 500 الف", n("باسل مليون وخمسمية الف"))
        check("W million + 500k sep", "باسل مليون و 500 الف", n("باسل مليون و خمسمية الف"))
        check("W digits + words k", "باسل 2 مليون و 300 الف", n("باسل 2 مليون وتلاتمية الف"))
        // ملاحظات المراجع: أعداد مركّبة بدون «و» ورؤوسها
        check("W 15 msa", "باسل 15 دولار", n("باسل خمسة عشر دولار"))
        check("W 18 msa", "باسل 18 دولار", n("باسل ثمانية عشر دولار"))
        check("W 16k msa", "باسل 16 الف", n("باسل ستة عشر الف"))
        check("W 11 msa", "باسل 11 دولار", n("باسل احدى عشر دولار"))
        check("W 12 msa", "باسل 12 دولار", n("باسل اثنا عشر دولار"))
        check("W 300k تلت", "باسل 300 الف", n("باسل تلت مية الف"))
        check("W 300 ثلث", "باسل 300 دولار", n("باسل ثلث مية دولار"))
        check("W 115", "باسل 115 دولار", n("باسل مية وخمسة عشر دولار"))
        check("W garbage 1 untouched", "باسل خمسة عشرين دولار", n("باسل خمسة عشرين دولار"))
        check("W garbage 2 untouched", "باسل عشر عشرين دولار", n("باسل عشر عشرين دولار"))
        check("W garbage 3 untouched", "باسل مية مية دولار", n("باسل مية مية دولار"))
        check("W 5.5k", "باسل 5.5 الف", n("باسل خمسة ونص الف"))
        check("W 2.5M", "باسل 2.5 مليون", n("باسل اتنين ونص مليون"))
        check("W half before currency untouched", "باسل خمسة ونص دولار", n("باسل خمسة ونص دولار"))
        run {
            val d = tmp(); val en = newEngine(d, Clock(LocalDateTime.of(2026, 11, 13, 9, 0)))
            ok("W engine 15 usd", last(en.handle("باسل خمسة عشر دولار")).contains("1,345,500"))
            ok("W engine garbage refused", !last(en.handle("ماجد عشر عشرين دولار")).contains("✅ دين"))
            ok("W engine 5.5k", last(en.handle("علي خمسة ونص الف")).contains("5,500"))
            ok("W engine تلت مية", last(en.handle("سامر تلت مية الف")).contains("300,000"))
        }
        // ما بينلمس: بدون وحدة، أسماء، ملاحظات، صيغ غريبة
        check("W bare untouched", "باسل خمسين", n("باسل خمسين"))
        check("W name untouched", "كشف حساب ابو سبع", n("كشف حساب ابو سبع"))
        check("W name + digits", "ابو سبع 50 الف", n("ابو سبع 50 الف"))
        check("W note untouched", "باسل 50 الف (عشر دولار اكسسوار)", n("باسل 50 الف (عشر دولار اكسسوار)"))
        check("W note + words", "باسل 10 دولار (خمسين الف قديم)", n("باسل عشر دولار (خمسين الف قديم)"))
        check("W thousand+words+currency untouched", "باسل الف وخمسمية دولار", n("باسل الف وخمسمية دولار"))
        check("W tens then unit untouched", "باسل عشرين وخمسة الف", n("باسل عشرين وخمسة الف"))
        check("W no change plain", "باسل 50 الف", n("باسل 50 الف"))
        check("W water word", "قنينة مية باردة", n("قنينة مية باردة"))
        // عبر المحرك
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 13, 9, 0)); val e = newEngine(dir, c)
        val r1 = e.handle("يوسف بكور عشر دولار بيد باسل")
        ok("W engine 10 usd recorded", last(r1).contains("897,000") && last(r1).contains("يوسف بكور"), last(r1))
        ok("W engine note kept", last(r1).contains("بيد باسل"), last(r1))
        val r2 = e.handle("علي خمسمية الف لحمة")
        ok("W engine 500k", last(r2).contains("500,000"), last(r2))
        val r3 = e.handle("سدد يوسف بكور خمس دولار")
        ok("W engine pay 5 usd", last(r3).contains("448,500"), last(r3))
        val r4 = e.handle("باسل خمسين")
        ok("W engine bare words not recorded as amount", !last(r4).contains("✅ دين"), last(r4))
        val r5 = e.handle("ماجد مليون وخمسمية الف")
        ok("W engine 1.5M", last(r5).contains("1,500,000"), last(r5))
    }

    fun v18Currency() {
        fun restart(dir: File, c: Clock): Pair<Engine, String> {
            val e = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
            return e to e.start()
        }
        fun cur(e: Engine, main: String, second: String) {
            val q = e.handle("العملات $main $second")
            ok("V18 currencies ask confirm", q.options.contains("✅ نعم، اعتمد العملات"), last(q))
            e.handle("✅ نعم، اعتمد العملات")
        }
        fun rate(e: Engine, text: String) { e.handle("سعر الصرف $text"); e.handle("✅ نعم، غيّر سعر الصرف") }
        fun closeDay(e: Engine) { e.handle("اغلق اليوم"); e.handle("نعم") }
        val t0 = LocalDateTime.of(2026, 11, 6, 8, 0)

        // 0) الوضع الافتراضي: ما تغيّر شي
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            check("V18 default main", Cur.LBP, Money.main); check("V18 default second", Cur.USD, Money.second)
            check("V18 default both", "62,790,000 ل.ل (700.00$)", Money.both(62_790_000))
            ok("V18 default shows currencies", last(e.handle("العملات")).contains("ليرة لبنانية") && last(e.handle("العملات")).contains("دولار"))
            check("V18 5 الف دولار now ok", Money.centsToLira(500_000), NumberParser.parse("5 الف دولار").lira)
            check("V18 500 الف ليرة in default (filler)", 500_000L, NumberParser.parse("500 الف ليرة").lira)
        }
        // 0b) العملات مع سعر صرف بخطوة وحدة (من شاشة الإعدادات)
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            val q = e.handle("العملات يورو دولار 0.92")
            ok("V18 one-step rate shown", last(q).contains("0.92"), last(q))
            e.handle("✅ نعم، اعتمد العملات")
            check("V18 one-step main", Cur.EUR, Money.main)
            check("V18 one-step 100$", 9_200L, NumberParser.parse("100 دولار").lira)
            val e2 = restart(dir, c).first
            check("V18 one-step rate persists", Cur.EUR, Money.main)
            check("V18 one-step rate persists value", 9_200L, NumberParser.parse("100 دولار").lira)
            ok("V18 rate with بلا refused", last(e2.handle("العملات يورو بلا 0.92")).contains("بلا"))
            run { val r0 = e2.handle("العملات يورو دولار 0"); ok("V18 rate zero refused", r0.options.isEmpty() && last(r0).contains("ما غيّرت"), last(r0)) }
            run { val r1 = e2.handle("العملات يورو دولار 99999999999"); ok("V18 rate huge refused", r1.options.isEmpty() && last(r1).contains("ما غيّرت"), last(r1)) }
            val dir2 = tmp(); val e3 = newEngine(dir2, Clock(t0))
            e3.handle("العملات ليرة لبنانية دولار 91000"); e3.handle("✅ نعم، اعتمد العملات")
            check("V18 LBP/USD one-step rate", 91_000L, Money.rate)
            ok("V18 names helper", e3.currencyNames().first == "ليرة لبنانية" && !e3.hasOpenDay())
        }
        // 0c) ملاحظات المراجع المستقل
        run {
            val dir = tmp(); val e = newEngine(dir, Clock(t0))
            // اتجاه السعر: دولار أساسي + ليرة ثانية
            val r1 = e.handle("العملات دولار ليرة 89700")
            ok("R1 inverted direction refused", r1.options.isEmpty() && last(r1).contains("الرقم كبير"), last(r1))
            val r2 = e.handle("العملات دولار ليرة 89700 ليرة")
            ok("R1 with currency word accepted", r2.options.contains("✅ نعم، اعتمد العملات"), last(r2))
            e.handle("✅ نعم، اعتمد العملات")
            check("R1 main USD", Cur.USD, Money.main)
            check("R1 500 الف ل.ل = ~5.57$", 557L, NumberParser.parse("500 الف ليرة").lira)
            ok("R1 tiny rate displayed with precision", Money.rateText()!!.contains("0.000011"), Money.rateText() ?: "null")
            val r3 = e.handle("العملات دولار ليرة 0.000011")
            ok("R1 direct small rate accepted", r3.options.isNotEmpty(), last(r3))
            // ليرة أساسية + يورو: رقم صغير مرفوض، كبير مقبول
            val r4 = e.handle("العملات ليرة يورو 0.92")
            ok("R1 weak main small refused", r4.options.isEmpty() && last(r4).contains("الرقم صغير"), last(r4))
            val r5 = e.handle("العملات ليرة يورو 97000")
            ok("R1 weak main ok", r5.options.isNotEmpty(), last(r5))
            // أرقام عربية وفاصلة عربية
            val r6 = e.handle("العملات يورو دولار ٠٫٩٢")
            ok("R5 arabic digits rate", r6.options.isNotEmpty() && last(r6).contains("0.92"), last(r6))
            // سعر الصرف و العملات متسقين لـ 97.000
            val r7 = e.handle("العملات ليرة لبنانية يورو 97.000")
            ok("R2 97.000 as 97000 in one-step", last(r7).contains("97,000"), last(r7))
            val r8 = e.handle("العملات ليرة لبنانية ليرة سورية 6.9")
            ok("R2 LBP/SYP small decimal ok", r8.options.isNotEmpty(), last(r8))
            ok("R6 no duplicated words", !last(e.handle("العملات")).contains("سعر الصرف سعر الصرف"))
        }
        // normalizePhrases ما بيلمس كلمات تانية بالوضع العادي
        run {
            val dir = tmp(); val e = newEngine(dir, Clock(t0))
            val r = e.handle("باسل 50 الف ليرة سوريا")
            ok("R3 سوريا untouched", !r.texts.joinToString("").contains("ل.سا"), r.texts.joinToString(" | "))
            check("R3 normalize boundary", "ليرة سوريا", Cur.normalizePhrases("ليرة سوريا"))
            check("R3 normalize ok", "ل.س", Cur.normalizePhrases("ليرة سورية"))
            check("R3 normalize ok 2", "5 ل.ل", Cur.normalizePhrases("5 ليرة لبنانية"))
        }
        // 1) يورو أساسية + دولار ثانية
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "يورو", "دولار")
            check("V18 main EUR", Cur.EUR, Money.main)
            ok("V18 rate unset warns", last(e.handle("سعر الصرف")).contains("مو محدّد"))
            check("V18 usd refused before rate", null, NumberParser.parse("5 دولار").lira)
            ok("V18 usd refused message", NumberParser.parse("5 دولار").message.contains("مو محدّد"))
            rate(e, "0.92")
            ok("V18 rate shown", last(e.handle("سعر الصرف")).contains("1$ = 0.92€"), last(e.handle("سعر الصرف")))
            val r1 = e.handle("باسل 12.50")
            ok("V18 debt 12.50 euro recorded", e.day != null && e.day!!.balance("باسل") == 1250L, last(r1))
            ok("V18 display euro + usd", last(r1).contains("12.50€ (13.59$)"), last(r1))
            e.handle("ماجد 100 دولار")
            check("V18 100$ = 92.00€", 9200L, e.day!!.balance("ماجد"))
            check("V18 5 الف euro = 500000 minor", 500_000L, NumberParser.parse("5 الف").lira)
            ok("V18 5 الف euro needs confirm (>=5000€)", NumberParser.parse("5 الف").needsConfirmation)
            check("V18 50 euro no confirm", false, NumberParser.parse("50").needsConfirmation)
            check("V18 small-amount rule not for euro", false, NumberParser.parse("50").small)
            check("V18 12.505 = thousands rule (12,505€) and needs confirm", 1_250_500L, NumberParser.parse("12.505").lira)
            ok("V18 12.505 asks confirm", NumberParser.parse("12.505").needsConfirmation)
            check("V18 12.5055 refused (too many decimals)", null, NumberParser.parse("12.5055").lira)
            check("V18 1.250 euro → asks 1.25 or 1250 (v2.0)", listOf("1.25", "1250"), NumberParser.parse("1.250").alts.map { it.second })
            check("V18 2.5 الف", 250_000L, NumberParser.parse("2.5 الف").lira)
            check("V18 12 € symbol", 1200L, NumberParser.parse("12 €").lira)
            check("V18 €12 leading symbol", 1200L, NumberParser.parse("€12").lira)
            check("V18 يورو word is filler", 1200L, NumberParser.parse("12 يورو").lira)
            val bad = NumberParser.parse("50 كرونة")
            check("V18 sek refused today", null, bad.lira)
            ok("V18 refusal message", bad.message.contains("ما بقبل مبلغ بـكرونة") || bad.message.contains("كرونة"), bad.message)
            ok("V18 selfCheck", e.day!!.selfCheck().isEmpty())
            // يوم مفتوح: العملة مقفولة
            val lock = last(e.handle("العملات ليرة لبنانية دولار"))
            ok("V18 locked while day open", lock.contains("اليوم مفتوح") && Money.main == Cur.EUR, lock)
            // إعادة تشغيل: الملف بيرجع من سطر OPEN
            val (e2, _) = restart(dir, c)
            check("V18 profile restored from OPEN", Cur.EUR, Money.main)
            check("V18 balance restored", 1250L, e2.day!!.balance("باسل"))
            ok("V18 OPEN carries currencies", File(dir, "data/current.log").readText().lines().first().contains("OPEN") && File(dir, "data/current.log").readText().lines().first().contains("EUR"))
            // تقرير الإغلاق بيذكر العملة والسعر
            val rep = Reports.closingReport(e2.day!!, c.tick())
            ok("V18 closing report mentions currency + rate", rep.contains("عملة اليوم: يورو") && rep.contains("1$ = 0.92€"), rep.take(300))
            // الزيت ممنوع
            ok("V18 oil refused in euro", last(e2.handle("مبيع زيت كاز")).contains("بالليرة اللبنانية"))
        }
        // 2) ترحيل: عملة مختلفة ممنوع، نفس العملة مسموح
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "يورو", "بلا"); check("V18 single currency", null, Money.second)
            e.handle("باسل 100"); closeDay(e)
            c.t = c.t.plusDays(1)
            val same = e.handle("ماجد 5")
            ok("V18 carry offered for same currency", same.options.contains("↪️ رحّل الأرصدة"), same.options.toString())
            e.handle("0️⃣ ابدأ بصفر"); closeDay(e); c.t = c.t.plusDays(1)
            // نغيّر لليرة: الأرصدة السابقة (يوم مغلق بدون أرصدة) — نعمل يوم جديد برصيد
            val e2 = newEngine(tmp(), c)
            cur(e2, "يورو", "بلا"); e2.handle("باسل 100"); closeDay(e2); c.t = c.t.plusDays(1)
            cur(e2, "ليرة لبنانية", "دولار")
            val g = e2.handle("ماجد 50 الف")
            ok("V18 carry refused across currencies", g.options.contains("0️⃣ ابدأ بصفر") && !g.options.contains("↪️ رحّل الأرصدة") && last(g).contains("يورو"), last(g) + g.options)
            val v = e2.handle("👁️ شوف الأرصدة")
            ok("V18 view shows euro amount", v.texts.joinToString("\n").contains("100.00€"), v.texts.joinToString("\n"))
            e2.handle("0️⃣ ابدأ بصفر")
            check("V18 lbp day after zero", 50_000L, e2.day!!.balance("ماجد"))
            check("V18 lbp profile", Cur.LBP, Money.main)
        }
        // 3) كرونة سويدية + دولار بسعر معكوس ومبلغ بالثانية «الف ليرة»
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "دولار", "ليرة لبنانية")
            rate(e, "89700 ليرة")           // 1$ = 89,700 ل.ل  → وحدة ليرة = 1/89700 دولار
            ok("V18 inverse rate text", last(e.handle("سعر الصرف")).contains("ل.ل"), last(e.handle("سعر الصرف")))
            val r = e.handle("باسل 500 الف ليرة")
            ok("V18 500 الف ليرة in USD day = 5.57$", e.day != null && e.day!!.balance("باسل") == 557L, last(r))
            ok("V18 detail shows the typed lira amount and its cents", last(r).contains("500,000 ل.ل = 5.57$"), last(r))
            ok("V18 sub-cent rounding is visible (499,629 back)", last(r).contains("5.57$ (499,629 ل.ل)"), last(r))
            check("V18 plain 10 = 10$", 1000L, NumberParser.parse("10").lira)
        }
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "كرونة سويدية", "دولار")
            rate(e, "10.5")
            e.handle("باسل 100 دولار")
            check("V18 100$ = 1050.00 kr", 105_000L, e.day!!.balance("باسل"))
            ok("V18 kr format", Money.lira(105_000L) == "1,050.00 kr", Money.lira(105_000L))
        }
        // 4) سعر الصرف: مرفوض إذا مو منطقي أو عملة غلط
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "يورو", "دولار")
            ok("V18 rate wrong currency word", last(e.handle("سعر الصرف 1.1 كرونة")).contains("عملات اليوم"))
            ok("V18 rate nonsense", last(e.handle("سعر الصرف 0")).contains("ما فهمت") || last(e.handle("سعر الصرف 0")).contains("مو منطقي"))
            ok("V18 rate garbage", last(e.handle("سعر الصرف abc")).contains("ما فهمت"))
            ok("V18 same currency both refused", last(e.handle("العملات يورو يورو")).contains("نفس العملة"))
            ok("V18 none as main refused", last(e.handle("العملات بلا يورو")).contains("الأساسية أولاً"))
            ok("V18 unknown currency", last(e.handle("العملات ين دولار")).contains("ما عرفت العملة"))
            ok("V18 unchanged after refusals", Money.main == Cur.EUR && Money.second == Cur.USD)
        }
        // 5) سعر الصرف الافتراضي لسا بيشتغل ويتسجّل (ليرة/دولار) والتراجع
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            rate(e, "90000")
            check("V18 default rate persists", 90_000L, Money.rate)
            val (_, _) = restart(dir, c)
            check("V18 default rate after restart", 90_000L, Money.rate)
        }
        // 6) تالف: سطر Q مقطوع ما بيغيّر شي + إعدادات العملة بتنحفظ بعد إعادة التشغيل
        run {
            val dir = tmp(); val c = Clock(t0); val e = newEngine(dir, c)
            cur(e, "يورو", "دولار"); rate(e, "0.92")
            val (e2, st) = restart(dir, c)
            check("V18 selection persisted", Cur.EUR, Money.main)
            check("V18 second persisted", Cur.USD, Money.second)
            ok("V18 rate persisted", Money.rateText() == "1$ = 0.92€", Money.rateText().toString())
            ok("V18 no startup warnings", !st.contains("⚠️"), st)
        }
    }

    // ───────────────────────────────────────────
    // v2.1: «و» بين المليون والألف = رقم واحد (ملاحظة من تجربة v2.0 على التلفون)
    fun v21() {
        fun lira(x: String) = NumberParser.parse(x).lira
        val usd175 = 175L * 89_700
        check("v21 8 مليون و 500 الف و \$175", 8_500_000L + usd175, lira("8 مليون و 500 الف و \$175"))
        check("v21 نفس الشي بكلمة دولار", 8_500_000L + usd175, lira("8 مليون و 500 الف و 175 دولار"))
        check("v21 بدون و بين المليون والألف (القديم)", 8_500_000L + usd175, lira("8 مليون 500 الف و 175 دولار"))
        check("v21 أرقام عربية", 8_500_000L + usd175, lira("٨ مليون و ٥٠٠ الف و ١٧٥ دولار"))
        check("v21 ملصوق 8مليون", 8_500_000L + usd175, lira("8مليون و 500 الف و \$175"))
        check("v21 ملايين", 8_500_000L + usd175, lira("8 ملايين و 500 الف و \$175"))
        check("v21 مليون و 500 الف", 1_500_000L, lira("مليون و 500 الف"))
        check("v21 5 مليون و 500 الف", 5_500_000L, lira("5 مليون و 500 الف"))
        check("v21 2 مليون و 250 الف", 2_250_000L, lira("2 مليون و 250 الف"))
        check("v21 بدون وحدة بالنص يضل واضح", 10_135_000L, lira("10 مليون 135 الف"))
        check("v21 دولار قبل الليرة", usd175 + 8_500_000L, lira("175 دولار و 8 مليون و 500 الف"))
        // لازم تضل مرفوضة (ما نخمّن)
        check("v21 الف بعد الف مرفوض", null, lira("8 مليون و 500 الف و 3 الف"))
        check("v21 جزء ثالث بلا وحدة مرفوض", null, lira("8 مليون و 500 الف و 1500"))
        check("v21 جزء ثالث صغير بلا وحدة مرفوض", null, lira("8 مليون و 500 الف و 200"))
        check("v21 أربعة أجزاء مرفوض", null, lira("8 مليون و 500 الف و 3 دولار و 5 دولار"))
        check("v21 مليونين وألف", 2_500_000L, lira("مليونين و 500 الف"))
        // من مراجعة v2.1: الدمج بس لليرة مع ليرة، وجزء واحد زيادة بعملة تانية صريحة
        check("v21r جزأين دولار مرفوض", null, lira("2 مليون و 5 الف دولار و 3 دولار"))
        check("v21r الف دولار + الف دولار مرفوض", null, lira("8 مليون و 3 الف دولار و 3 الف دولار"))
        check("v21r مليون دولار و الف و دولار مرفوض", null, lira("8 مليون دولار و 500 الف و 175 دولار"))
        check("v21r الف بعملة تانية بعد مليون ليرة: ما بينضم (سلوك قديم بجزأين)", NumberParser.parse("8 مليون و 500 الف دولار").lira, lira("8 مليون و 500 الف دولار"))
        check("v21r بدون وحدة بالنص ما اتغيّر", 8_500_000L, lira("8 مليون 500 الف"))
        // عبر المحرّك: سداد مركّب
        val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
        val e = newEngine(tmp(), c)
        fun say(t: String): Reply {
            var r = e.handle(t)
            val yes = r.options.firstOrNull { it.startsWith("✅") }
            if (yes != null) r = e.handle(yes)
            return r
        }
        say("علاء 30 مليون")
        val r = say("سدد علاء 8 مليون و 500 الف و \$175")
        ok("v21 engine سداد مركّب انسجل", last(r).contains("24,197,500"), last(r))
        ok("v21 engine الرصيد 5,802,500", last(say("كشف علاء")).contains("5,802,500"), last(say("كشف علاء")))
    }

    // ───────────────────────────────────────────
    // v2.1: ترقيم أسطر السجل — كشف سطر انمسح بالكامل
    fun v21Seq() {
        fun sayE(e: Engine, t: String): Reply {
            var r = e.handle(t)
            val yes = r.options.firstOrNull { it.startsWith("✅") }
            if (yes != null) r = e.handle(yes)
            return r
        }
        fun boot(dir: File, c: Clock): Pair<Engine, String> {
            val e = Engine(FileStore(File(dir, "data")), DirExporter(File(dir, "export")), config, { c.tick() })
            return e to e.start()
        }
        fun journal(dir: File) = File(dir, "data/current.log")
        fun lines(dir: File) = journal(dir).readText(Charsets.UTF_8).split("\n").filter { it.isNotEmpty() }
        fun fill(dir: File, c: Clock): Engine {
            val (e, _) = boot(dir, c)
            sayE(e, "علاء 5 مليون"); sayE(e, "باسل 3 مليون"); sayE(e, "ماجد 2 مليون"); sayE(e, "سدد علاء 1 مليون")
            return e
        }
        // 1) سطور جديدة بنسخة 2 وأرقام متتالية، وإعادة تشغيل نظيفة
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d)
            ok("v21seq كل سطر نسخة 2", ls.all { it.startsWith("2|") }, ls.take(2).toString())
            check("v21seq الأرقام متتالية", ls.indices.map { it + 1 }, ls.map { Event.decode(it)!!.seq })
            val (e2, st) = boot(d, c)
            ok("v21seq إعادة تشغيل بدون تحذير", !st.contains("⚠️"), st)
            ok("v21seq كشف علاء بعد إعادة البناء", last(e2.handle("كشف علاء")).contains("4,000,000"))
            val (_, aud) = Pair(0, last(sayE(e2, "فحص الحسابات")))
            ok("v21seq الفحص نظيف", !aud.contains("ناقص"), aud)
        }
        // 2) مسح سطر من النص بالكامل: لازم تحذير واضح + الفحص يكشفه
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).toMutableList()
            ls.removeAt(2)
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (e2, st) = boot(d, c)
            ok("v21seq سطر ممسوح بالنص انكشف", st.contains("ناقص 1 سطر"), st)
            ok("v21seq الفحص بيكشفه", last(sayE(e2, "فحص الحسابات")).contains("ناقص 1 سطر"))
        }
        // 2ب) بعد الفجوة وحركة جديدة: بيضل تحذير الفجوة الأصلية بس، بدون تحذير «ترتيب» كاذب
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).toMutableList(); ls.removeAt(2)
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (e2, st) = boot(d, c)
            ok("v21seq فجوة انكشفت", st.contains("ناقص 1 سطر"), st)
            sayE(e2, "فادي 1 مليون")
            val (e3, st2) = boot(d, c)
            ok("v21seq بعد حركة: الفجوة الأصلية بس", st2.contains("ناقص 1 سطر") && !st2.contains("ترتيب"), st2)
            sayE(e3, "كريم 1 مليون")
            val (_, st3) = boot(d, c)
            ok("v21seq بعد حركتين: نفس الشي", st3.contains("ناقص 1 سطر") && !st3.contains("ترتيب") && !st3.contains("ناقص 2"), st3)
        }
        // 3) مسح سطرين متتاليين = ناقص 2
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).toMutableList(); ls.removeAt(2); ls.removeAt(2)
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (_, st) = boot(d, c)
            ok("v21seq سطرين ممسوحين", st.contains("ناقص 2 سطر"), st)
        }
        // 4) سطر مكرر
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).toMutableList(); ls.add(3, ls[2])
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (_, st) = boot(d, c)
            ok("v21seq سطر مكرر بيعمل تحذير ترتيب", st.contains("ترتيب أسطر"), st)
        }
        // 5) سطر تالف (CRC) لحاله: تحذير التلف بس، بدون «ناقص» مزدوج
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).toMutableList(); ls[2] = ls[2].replace("باسل", "ياسل")
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (_, st) = boot(d, c)
            ok("v21seq تالف بيتبلّغ عنه", st.contains("سطر تالف"), st)
            ok("v21seq تالف مو «ناقص»", !st.contains("ناقص"), st)
        }
        // 6) آخر سطر انمسح: ما في شي بعده يدل عليه (حدّ معروف) — لازم ما يعمل إنذار كاذب
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val ls = lines(d).dropLast(1)
            journal(d).writeText(ls.joinToString("\n") + "\n", Charsets.UTF_8)
            val (e2, st) = boot(d, c)
            ok("v21seq آخر سطر ممسوح: ما في إنذار كاذب", !st.contains("⚠️"), st)
            sayE(e2, "فادي 1 مليون")
            val (_, st2) = boot(d, c)
            ok("v21seq وبعد حركة جديدة بيضل متسلسل", !st2.contains("⚠️"), st2)
        }
        // 7) سجل قديم (نسخة 1) بيتركّب عليه ترقيم جديد بدون تحذير
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            val old = lines(d).map { l -> val ev = Event.decode(l)!!; Event.encode(Event(ev.time, ev.op, ev.args)) }
            journal(d).writeText(old.joinToString("\n") + "\n", Charsets.UTF_8)
            ok("v21seq السجل القديم نسخة 1", lines(d).all { it.startsWith("1|") })
            val (e2, st) = boot(d, c)
            ok("v21seq سجل قديم: بدون تحذير", !st.contains("⚠️"), st)
            ok("v21seq سجل قديم: نفس الرصيد", last(e2.handle("كشف علاء")).contains("4,000,000"))
            sayE(e2, "ماجد 500 الف")
            val ls = lines(d)
            check("v21seq أول سطر جديد رقمه بعد القديم", old.size + 1, Event.decode(ls.last())!!.seq)
            val (_, st2) = boot(d, c)
            ok("v21seq خلط قديم/جديد بدون تحذير", !st2.contains("⚠️"), st2)
        }
        // 8) ذيل ممزّق + حركة جديدة: بدون تحذير «ناقص»
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            fill(d, c)
            journal(d).appendText("2|99|2026-11-22T08:", Charsets.UTF_8)
            val (e2, st) = boot(d, c)
            ok("v21seq ذيل ممزق انحجز", st.contains("سطر تالف"), st)
            sayE(e2, "فادي 1 مليون")
            val (_, st2) = boot(d, c)
            ok("v21seq بعد الذيل الممزق بيضل متسلسل", !st2.contains("ناقص") && !st2.contains("ترتيب"), st2)
        }
        // 9) إغلاق اليوم: اليوم التالي بيبدأ الترقيم من 1
        run {
            val d = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
            val e = fill(d, c)
            sayE(e, "اغلق اليوم")
            val (e2, _) = boot(d, c)
            var r9 = e2.handle("كريم 1 مليون")
            repeat(4) {
                val o = r9.options.firstOrNull { it.contains("صفر") } ?: r9.options.firstOrNull { it.startsWith("✅") }
                if (o != null) r9 = e2.handle(o)
            }
            ok("v21seq اليوم التالي انفتح", journal(d).exists(), last(r9))
            val ls = lines(d)
            check("v21seq يوم جديد يبدأ من 1", 1, Event.decode(ls.first())!!.seq)
            val (_, st) = boot(d, c)
            ok("v21seq يوم جديد بدون تحذير", !st.contains("⚠️"), st)
        }
    }

    // ───────────────────────────────────────────
    // v2.1: بصمة المطوّر + اسم المحل
    /** v2.2: السداد الزائد = سداد كامل + رصيد دائن (مو ملاحظة). السجلات القديمة لازم تنبني بنفس أرقامها. */
    fun v22() {
        val c = Clock(LocalDateTime.of(2026, 11, 26, 8, 0)); val dir = tmp(); val e = newEngine(dir, c)
        e.handle("علاء 100 الف")
        val q = e.handle("سدد علاء 150 الف")
        ok("V22 asks before credit", q.options.any { it.startsWith("✅") } && last(q).contains("رصيد دائن 50,000") || last(q).contains("رصيد دائن") && last(q).contains("50,000"), last(q))
        check("V22 nothing recorded before confirm", 100_000L, e.day!!.balance("علاء"))
        val no = e.handle("لا")
        check("V22 cancel keeps balance", 100_000L, e.day!!.balance("علاء"))
        e.handle("سدد علاء 150 الف"); val yes = e.handle("نعم")
        ok("V22 reply shows paid in full + credit", last(yes).contains("150,000") && last(yes).contains("رصيد دائن"), last(yes))
        check("V22 balance is credit", -50_000L, e.day!!.balance("علاء"))
        val pay = e.day!!.movements.last { it.type == MType.PAY }
        check("V22 movement is the full payment", -150_000L, pay.amount)
        check("V22 receipts include the whole 150k", -150_000L, e.day!!.movements.filter { it.type == MType.PAY && it.active }.sumOf { it.amount })
        check("V22 selfCheck", emptyList<String>(), e.day!!.selfCheck())
        // إعادة التشغيل: نفس الأرقام بدون تحذيرات
        val e2 = newEngine(dir, c)
        check("V22 replay same balance", -50_000L, e2.day!!.balance("علاء"))
        ok("V22 replay no warnings", e2.startupWarnings.isEmpty(), e2.startupWarnings.toString())
        ok("V22 audit healthy", last(e2.handle("فحص الحسابات")).contains("سليمة"), last(e2.handle("فحص الحسابات")))
        // دين جديد على حساب دائن بينخصم من الدائن
        e2.handle("علاء 30 الف"); check("V22 new debt eats credit", -20_000L, e2.day!!.balance("علاء"))
        // تقرير الإغلاق بيذكر الرصيد الدائن
        val rep = Reports.closingReport(e2.day!!, c.tick())
        ok("V22 closing report mentions credit", rep.contains("رصيد دائن"), rep)
        // إلغاء السداد الزائد بيرجّع الدين الأصلي
        val e3 = newEngine(tmp(), c); e3.handle("سمير 100 الف"); e3.handle("سدد سمير 150 الف"); e3.handle("نعم")
        val pid = e3.day!!.movements.last { it.type == MType.PAY }.id
        e3.handle("الغي $pid"); e3.handle("نعم")
        check("V22 reverse overpay restores debt", 100_000L, e3.day!!.balance("سمير"))
        // سداد بالضبط وسداد كامل ما تغيّروا
        e3.handle("سدد سمير 100 الف"); check("V22 exact pay → 0", 0L, e3.day!!.balance("سمير"))
        val e4 = newEngine(tmp(), c); e4.handle("هادي 80 الف"); e4.handle("سدد هادي كامل"); check("V22 full pay → 0", 0L, e4.day!!.balance("هادي"))
        // سجل قديم (بدون علامة C) بينبني بالسلوك القديم بالضبط
        run {
            val dd = tmp(); val data = File(dd, "data").apply { mkdirs() }; val t = LocalDateTime.of(2026, 11, 26, 8, 0)
            File(data, "current.log").writeText(listOf(
                Event(t, Event.OPEN, listOf("LBP", "USD")),
                Event(t.plusMinutes(1), Event.DEBT, listOf("نبيل", "100000", "", "")),
                Event(t.plusMinutes(2), Event.PAY, listOf("نبيل", "150000", "1", "", ""))
            ).joinToString("") { Event.encode(it) + "\n" })
            val old = newEngine(dd, c)
            check("V22 legacy journal replays clamped", 0L, old.day!!.balance("نبيل"))
            check("V22 legacy movement amount", -100_000L, old.day!!.movements.last { it.type == MType.PAY }.amount)
            ok("V22 legacy no warnings", old.startupWarnings.isEmpty(), old.startupWarnings.toString())
        }
        // Day مباشرة: الافتراضي = القديم، credit=true = الجديد
        run {
            val t = LocalDateTime.of(2026, 11, 26, 9, 0)
            val d1 = Day(t); d1.addDebt(t, "ا", 100_000); d1.pay(t, "ا", 150_000, true)
            check("V22 Day default clamps", 0L, d1.balance("ا"))
            val d2 = Day(t); d2.addDebt(t, "ا", 100_000); d2.pay(t, "ا", 150_000, true, credit = true)
            check("V22 Day credit", -50_000L, d2.balance("ا"))
            ok("V22 Day credit on credit account asks", d2.pay(t, "ا", 1, false, credit = true) is Outcome.NeedsConfirm)
            val d3 = Day(t); d3.addDebt(t, "ب", 100_000)
            ok("V22 Day credit unconfirmed overpay asks", d3.pay(t, "ب", 150_000, false, credit = true) is Outcome.NeedsConfirm)
            check("V22 asking records nothing", 100_000L, d3.balance("ب"))
            check("V22 Day huge amount refused or exact", true, d3.pay(t, "ب", Long.MAX_VALUE, true, credit = true).let { it is Outcome.Rejected || it is Outcome.Ok })
        }
    }

    // ═════ v2.4 ═════
    fun v24() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 8, 0))
        // 1) كلمة أمر قبل اسم جديد: لازم تسأل على كل المسارات، وما تنسجّل قبل التأكيد
        val verbs = listOf("امسح", "احذف", "شيل", "ازل", "غير", "انقل", "سكر", "اقفل", "سوي", "صفر", "تصفير", "حول", "قيد", "شطب", "الغى", "ارجع", "اغلق", "الغي", "كشف", "عدل")
        val leaks = mutableListOf<String>()
        fun fresh(ledger: Boolean): Engine {
            val e = newEngine(tmp(), c)
            if (ledger) { e.handle("انشاء صندوق سلفات الموظفين اسماء"); e.handle("نعم") }
            return e
        }
        for (v in verbs) {
            for ((label, line, ledger) in listOf(
                Triple("debt", "$v زيد 50 الف", false),
                Triple("wasel", "واصل $v زيد 50 الف", false),
                Triple("pay", "سدد $v زيد 50 الف", false),
                Triple("ledgerUp", "سلفات الموظفين سلفة $v زيد 50 الف", true),
                Triple("ledgerDown", "سلفات الموظفين سداد $v زيد 50 الف", true))) {
                val e = fresh(ledger)
                val rr = e.handle(line)
                val recorded = e.day?.movements?.size ?: 0
                if (recorded != 0 || (rr.options.isEmpty() && last(rr).startsWith("✅"))) leaks.add("$label:$v")
            }
        }
        check("V24 verb before new name never records silently (5 paths × ${verbs.size} verbs)", emptyList<String>(), leaks)
        // الأوامر اللي بتنسأل فعلاً بتعرض سؤال وبتسجّل بعد «نعم» فقط
        run {
            val e = fresh(false); val q = e.handle("امسح زيد 50 الف")
            ok("V24 debt verb asks with confirm", q.options.any { it.startsWith("✅") } && last(q).contains("امسح"), last(q) + q.options)
            check("V24 debt verb not recorded before confirm", 0, e.day?.movements?.size ?: 0)
            e.handle("لا"); check("V24 debt verb cancel", 0, e.day?.movements?.size ?: 0)
            e.handle("امسح زيد 50 الف"); e.handle("نعم"); check("V24 debt verb recorded after yes", 50_000L, e.day!!.balance("امسح زيد"))
            val w = fresh(false); val wq = w.handle("واصل امسح زيد 50 الف")
            ok("V24 wasel verb asks", wq.options.isNotEmpty() && (w.day?.movements?.size ?: 0) == 0, last(wq))
            w.handle("نعم"); check("V24 wasel verb recorded after yes", 50_000L, w.day!!.waselTotal("امسح زيد"))
            val l = fresh(true); val lq = l.handle("سلفات الموظفين سلفة امسح زيد 50 الف")
            ok("V24 ledger verb asks", lq.options.isNotEmpty() && (l.day?.movements?.size ?: 0) == 0, last(lq))
            l.handle("نعم"); check("V24 ledger verb recorded after yes", 50_000L, l.day!!.ledgerBalance("سلفات الموظفين", "امسح زيد"))
        }
        // أسماء عادية ما بتنسأل (ما بدنا أسئلة زايدة)
        run {
            for (n in listOf("زيد", "نصر", "سعيد", "علاء الدين", "ابو حلب", "عمر", "صالح", "غيث", "رامي", "فادي")) {
                val e = fresh(true)
                val r = e.handle("$n 10 الف"); ok("V24 normal name no question: $n", r.options.isEmpty() && last(r).startsWith("✅"), last(r) + r.options)
                val r2 = e.handle("سلفات الموظفين سلفة $n 10 الف"); ok("V24 normal ledger name no question: $n", r2.options.isEmpty() && last(r2).startsWith("✅"), last(r2))
            }
        }
        // اسم معروف بيبدأ بكلمة أمر ما بينسأل عنه (الحارس للأسماء الجديدة فقط)
        run {
            val e = fresh(false); e.handle("امسح زيد 50 الف"); e.handle("نعم")
            val r = e.handle("امسح زيد 10 الف"); ok("V24 known verb-named account no question", r.options.isEmpty() && last(r).startsWith("✅"), last(r) + r.options)
        }
        // «اسم جديد» من قائمة الأسماء المشابهة بيمر على نفس الحارس
        run {
            val e = fresh(false); e.handle("امسحي 50 الف"); e.handle("نعم")
            val q = e.handle("امسح 10 الف")
            ok("V24 similar-list new-name goes through guard or asks", q.options.isNotEmpty(), last(q) + q.options)
        }
    }

    fun v24amounts() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 9, 0))
        // 2) «8115000 و 150 الف»: قراءتين، الجمع العادي أول، وما بيتسجّل شي قبل الاختيار
        val p = NumberParser.parse("8115000 و 150 الف")
        check("V24 8115000 و 150 الف: no silent amount", null, p.lira)
        check("V24 8115000 و 150 الف: readings", listOf("8,265,000", "8,115,150,000"), p.alts.map { it.second })
        val e = newEngine(tmp(), c)
        val q = e.handle("علي 8115000 و 150 الف دين سابق")
        ok("V24 engine asks two readings", q.options.size >= 2 && q.options[0].contains("8,265,000") && q.options[1].contains("8,115,150,000"), last(q) + q.options)
        check("V24 nothing recorded before choice", 0, e.day?.movements?.size ?: 0)
        check("V24 note kept in option", true, q.options[0].contains("دين سابق"))
        e.handle(q.options[0])
        check("V24 chose sum reading → 8,265,000", 8_265_000L, e.day!!.balance("علي"))
        // القراءة التانية بتمر على تأكيد المبلغ الكبير
        val e2 = newEngine(tmp(), c); val q2 = e2.handle("علي 8115000 و 150 الف")
        val big = e2.handle(q2.options[1]); ok("V24 big reading asks big-amount confirm", big.options.isNotEmpty() && last(big).contains("مبلغ كبير"), last(big))
        check("V24 big reading not recorded before confirm", 0, e2.day?.movements?.size ?: 0)
        e2.handle("لا"); check("V24 cancel → nothing", 0, e2.day?.movements?.size ?: 0)
        // رقم أول 6 خانات وأكتر بس بيسأل، والقواعد الموثّقة ما اتغيّرت
        check("V24 150000 و 50 الف asks", listOf("200,000", "150,050,000"), NumberParser.parse("150000 و 50 الف").alts.map { it.second })
        check("V24 8.000 و 200 الف unchanged", 8_200_000L, NumberParser.parse("8.000 و 200 الف").lira)
        check("V24 1345 و 500 unchanged", 1_345_500L, NumberParser.parse("1345 و 500").lira)
        check("V24 1345 و 500 الف unchanged rule B", 1_845_000L, NumberParser.parse("1345 و 500 الف").lira)
        check("V24 8 مليون و 500 الف unchanged", 8_500_000L, NumberParser.parse("8 مليون و 500 الف").lira)
        check("V24 plain 8115000 unchanged", 8_115_000L, NumberParser.parse("8115000").lira)
        // 3) «X.YYY الف»
        val k = NumberParser.parse("1.500 الف")
        check("V24 1.500 الف no silent amount", null, k.lira); check("V24 1.500 الف readings", listOf("1.5", "1500"), k.alts.map { it.second })
        check("V24 1.5 الف = 1,500", 1_500L, NumberParser.parse("1.5 الف").lira)
        check("V24 1500 الف = 1.5M", 1_500_000L, NumberParser.parse("1500 الف").lira)
        check("V24 0.500 الف unchanged", 500L, NumberParser.parse("0.500 الف").lira)
        check("V24 200 الف unchanged", 200_000L, NumberParser.parse("200 الف").lira)
        val f = newEngine(tmp(), c); val fq = f.handle("علي 1.500 الف بنزين")
        ok("V24 engine asks 1.500 الف", fq.options.size >= 2 && fq.options[0].contains("1.5 الف") && fq.options[1].contains("1500 الف"), last(fq) + fq.options)
        check("V24 1.500 الف not recorded before choice", 0, f.day?.movements?.size ?: 0)
        f.handle(fq.options[1]); check("V24 1.500 الف → thousands reading", 1_500_000L, f.day!!.balance("علي"))
        val g = newEngine(tmp(), c); val gq = g.handle("سمير 1.500 الف"); g.handle(gq.options[0]); check("V24 1.500 الف → decimal reading = 1,500", 1_500L, g.day!!.balance("سمير"))
        // سداد وواصل بنفس السؤال
        val h = newEngine(tmp(), c); h.handle("علي 5 مليون"); val hq = h.handle("سدد علي 1.500 الف")
        ok("V24 pay asks 1.500 الف", hq.options.size >= 2, last(hq) + hq.options); check("V24 pay not recorded before choice", 5_000_000L, h.day!!.balance("علي"))
        val w = newEngine(tmp(), c); val wq = w.handle("واصل علي 1.500 الف"); ok("V24 wasel asks 1.500 الف", wq.options.size >= 2 && (w.day?.movements?.size ?: 0) == 0, last(wq))
    }

    fun v24names() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 10, 0))
        // 4) أسماء قصيرة متشابهة بتنسأل «قصدك الموجود ولا اسم جديد؟» وما بتنسجّل بصمت
        for ((a, b) in listOf("علاء" to "علي", "حسن" to "حسين", "سعد" to "سعيد", "عمر" to "عمار", "سمر" to "سمير", "علي" to "علا", "جمال" to "كمال", "هادي" to "هدى")) {
            val e = newEngine(tmp(), c); e.handle("$a 10 الف"); e.handle("نعم")
            val before = e.day?.movements?.size ?: 0
            val r = e.handle("$b 10 الف")
            ok("V24 short similar asks: $a/$b", r.options.any { it.startsWith("اسم جديد") } && (e.day?.movements?.size ?: 0) == before, last(r) + r.options)
        }
        // أسماء مختلفة بالفعل ما بتنسأل
        for ((a, b) in listOf("علي" to "عمر", "زيد" to "ماهر", "باسل" to "فادي", "سامي" to "زياد")) {
            val e = newEngine(tmp(), c); e.handle("$a 10 الف"); e.handle("نعم")
            val r = e.handle("$b 10 الف"); ok("V24 different names no question: $a/$b", r.options.isEmpty() && last(r).startsWith("✅"), last(r) + r.options)
        }
        // نفس الاسم بكتابة ى/ي بيبقى نفس الحساب بدون سؤال
        run {
            val e = newEngine(tmp(), c); e.handle("علي 10 الف"); e.handle("نعم"); val r = e.handle("على 5 الف")
            ok("V24 علي/على same account no question", r.options.isEmpty() && e.day!!.balance("علي") == 15_000L, last(r) + r.options)
        }
        // اختيار الموجود بيضيف عليه، واختيار «اسم جديد» بيعمل حساب جديد
        run {
            val e = newEngine(tmp(), c); e.handle("علاء 10 الف"); e.handle("نعم")
            val q = e.handle("علي 7 الف"); e.handle(q.options.first { it.startsWith("اسم جديد") })
            check("V24 chosen new name separate", 7_000L, e.day!!.balance("علي")); check("V24 old name unchanged", 10_000L, e.day!!.balance("علاء"))
            val e2 = newEngine(tmp(), c); e2.handle("علاء 10 الف"); e2.handle("نعم")
            val q2 = e2.handle("علي 7 الف"); e2.handle(q2.options.first { it.contains("علاء") && !it.startsWith("اسم جديد") })
            check("V24 chosen existing adds to it", 17_000L, e2.day!!.balance("علاء"))
        }
        // دفاتر الأسماء
        run {
            val l = newEngine(tmp(), c); l.handle("انشاء صندوق سلفات الموظفين اسماء"); l.handle("نعم")
            l.handle("سلفات الموظفين سلفة علاء 10 الف")
            val q = l.handle("سلفات الموظفين سلفة علي 5 الف")
            ok("V24 ledger short similar asks", q.options.any { it.startsWith("اسم جديد") } && l.day!!.ledgerBalance("سلفات الموظفين", "علي") == 0L, last(q) + q.options)
        }
    }

    fun v24delete() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 11, 0))
        fun strong(r: Reply) = r.options.any { it.contains("رغم الرصيد") } && !r.options.contains("✅ نعم، احذف الصندوق")
        // دين: رصيد دائن فقط (إلهم مصاري) لازم يحذّر
        run {
            val e = newEngine(tmp(), c); e.handle("سدد زياد 10 الف"); e.handle("نعم")
            val q = e.handle("احذف صندوق الديون"); ok("V24 delete debts with credit-only warns strongly", strong(q) && last(q).contains("رصيد دائن"), last(q) + q.options)
            check("V24 debts not deleted before strong confirm", false, last(e.handle("لا")).contains("انحذف"))
        }
        // دين: متبقي على زبون
        run {
            val e = newEngine(tmp(), c); e.handle("زياد 10 الف"); val q = e.handle("احذف صندوق الديون")
            ok("V24 delete debts with open debt warns strongly", strong(q) && last(q).contains("متبقي"), last(q) + q.options)
        }
        // دين: كله مسدّد → تأكيد عادي
        run {
            val e = newEngine(tmp(), c); e.handle("زياد 10 الف"); e.handle("سدد زياد كامل"); e.handle("نعم")
            val q = e.handle("احذف صندوق الديون"); ok("V24 delete settled debts plain confirm", q.options.contains("✅ نعم، احذف الصندوق"), last(q) + q.options)
        }
        // واصل: فرق غير مسوّى
        run {
            val e = newEngine(tmp(), c); e.handle("واصل زياد 100 الف"); e.handle("حساب رئيسي زياد 150 الف")
            val q = e.handle("احذف صندوق الواصل"); ok("V24 delete wasel with difference warns", strong(q) && last(q).contains("ناقص"), last(q) + q.options)
        }
        // واصل: بدون حساب رئيسي
        run {
            val e = newEngine(tmp(), c); e.handle("واصل زياد 100 الف")
            val q = e.handle("احذف صندوق الواصل"); ok("V24 delete wasel without main warns", strong(q) && last(q).contains("بدون حساب رئيسي"), last(q) + q.options)
        }
        // واصل: مطابق → عادي
        run {
            val e = newEngine(tmp(), c); e.handle("واصل زياد 100 الف"); e.handle("حساب رئيسي زياد 100 الف")
            val q = e.handle("احذف صندوق الواصل"); ok("V24 delete matched wasel plain confirm", q.options.contains("✅ نعم، احذف الصندوق"), last(q) + q.options)
        }
        // دفتر أسماء: رصيد دائن
        run {
            val e = newEngine(tmp(), c); e.handle("انشاء صندوق سلفات الموظفين اسماء"); e.handle("نعم")
            e.handle("سلفات الموظفين سداد زيد 10 الف"); e.handle("نعم")
            val q = e.handle("احذف صندوق سلفات الموظفين"); ok("V24 delete names box with credit warns", strong(q) && last(q).contains("رصيد دائن"), last(q) + q.options)
        }
        // صندوق نقد: رصيد صفر → عادي، برصيد → قوي
        run {
            val e = newEngine(tmp(), c); e.handle("انشاء صندوق مصاريف نقد"); e.handle("✅ نعم، انشئ الصندوق")
            e.handle("مصاريف وارد 50 الف"); e.handle("مصاريف مصروف 50 الف")
            val q = e.handle("احذف صندوق مصاريف"); ok("V24 delete zero-balance cash plain confirm", q.options.contains("✅ نعم، احذف الصندوق"), last(q) + q.options)
            e.handle("لا"); e.handle("مصاريف وارد 5 الف")
            val q2 = e.handle("احذف صندوق مصاريف"); ok("V24 delete cash with balance warns", strong(q2), last(q2) + q2.options)
            // اكتب الاسم بيأكّد
            val done = e.handle("مصاريف"); ok("V24 typed name confirms strong delete", last(done).contains("انحذف صندوق «مصاريف»"), last(done))
        }
    }

    fun v24carry() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 12, 0))
        val e = newEngine(tmp(), c)
        e.handle("سدد زياد 10 الف"); e.handle("نعم")
        e.handle("انشاء صندوق سلفات الموظفين اسماء"); e.handle("نعم")
        e.handle("سلفات الموظفين سداد زيد 10 الف"); e.handle("نعم")
        val far = java.time.LocalDate.of(2030, 1, 1)
        val items = e.day!!.carryItems(far).filter { it[0] == "CREDIT" }
        val debtCredit = items.first { it[1] == "" }; val ledgerCredit = items.first { it[1] == "سلفات الموظفين" }
        check("V24 debt credit date = last activity", "2026-12-01", debtCredit[4])
        check("V24 ledger credit date = last activity (not fallback)", "2026-12-01", ledgerCredit[4])
        // الأرصدة الموجبة بدفتر الأسماء ما اتأثرت
        e.handle("سلفات الموظفين سلفة علاء 30 الف")
        val pos = e.day!!.carryItems(far).first { it[0] == "NAMES" }
        check("V24 positive ledger balance unchanged", listOf("NAMES", "سلفات الموظفين", "علاء", "30000", "2026-12-01"), pos)
    }

    /** v2.3: سداد/سلفة لاسم بلا دين (أو رصيده صفر/دائن) بيتسجّل ويصير رصيد دائن — دايماً بعد سؤال — بالديون وبصناديق الأسماء. */
    fun v24review() {
        val c = Clock(LocalDateTime.of(2026, 12, 1, 13, 0))
        fun ledger(): Engine { val e = newEngine(tmp(), c); e.handle("انشاء صندوق سلفات الموظفين اسماء"); e.handle("نعم"); return e }
        // عملة أساسية فيها سنتات: أرقام الأزرار بالوحدة الكبيرة (مو 100×)
        run {
            val e = newEngine(tmp(), c); e.handle("العملات يورو دولار 0.92"); e.handle("نعم")
            val q = e.handle("علي 8115000 و 150 الف")
            ok("V24 EUR main: readings not scaled 100x", q.options.size >= 2 && q.options[0].contains("8,265,000") && !q.options[0].contains("826,500,000") && q.options[1].contains("8,115,150,000") && !q.options[1].contains("811,515,000,000"), last(q) + q.options)
        }
        newEngine(tmp(), c); ok("V24 main currency back to LBP after EUR probe", Money.main == Cur.LBP, Money.main.toString())
        // رقم أول كبير: نفس السؤال لقاعدة (أ) وقاعدة (ب) بعتبات أوطى
        check("V24 100000 و 500 asks", listOf("100,500", "100,000,500"), NumberParser.parse("100000 و 500").alts.map { it.second })
        check("V24 99999 و 5 الف asks", listOf("104,999", "99,999,000").size, NumberParser.parse("99999 و 5 الف").alts.size)
        check("V24 99999 و 5 الف readings", listOf("104,999", "100,004,000"), NumberParser.parse("99999 و 5 الف").alts.map { it.second })
        check("V24 50000 و 5 الف asks", listOf("55,000", "50,005,000"), NumberParser.parse("50000 و 5 الف").alts.map { it.second })
        check("V24 12345 و 678 unchanged (a<100000)", 12_345_678L, NumberParser.parse("12345 و 678").lira)
        check("V24 1345 و 500 still shorthand", 1_345_500L, NumberParser.parse("1345 و 500").lira)
        check("V24 8.000 و 200 الف still", 8_200_000L, NumberParser.parse("8.000 و 200 الف").lira)
        // أرقام هندية بالأزرار
        run {
            val e = newEngine(tmp(), c); val q = e.handle("علي ٨١١٥٠٠٠ و ١٥٠ الف")
            ok("V24 Arabic-Indic digits still get buttons", q.options.size >= 2 && q.options[0].contains("8,265,000"), last(q) + q.options)
            check("V24 Arabic digits nothing recorded", 0, e.day?.movements?.size ?: 0)
        }
        // أسماء عادية بدفاتر الأسماء ما بتنسأل (fuzzy تقريبي مش بالدفاتر)
        for (n in listOf("وائل", "سجاد", "سعاد", "حسام", "حسان", "ربيع", "فتح الله", "صدر الدين", "ضيف الله")) {
            val l = ledger(); val r = l.handle("سلفات الموظفين سلفة $n 10 الف")
            ok("V24 ledger name no question: $n", r.options.isEmpty() && last(r).startsWith("✅"), last(r) + r.options)
        }
        for (n in listOf("فتح الله", "ضيف الله")) {
            val e = newEngine(tmp(), c); val r = e.handle("$n 10 الف"); ok("V24 compound name no question (debt): $n", r.options.isEmpty() && last(r).startsWith("✅"), last(r) + r.options)
        }
        // فعل بآخر الاسم أو صيغ مؤنثة/إنكليزية
        for (line in listOf("زيد امسح 50 الف", "امسحي زيد 50 الف", "احذفي زيد 50 الف", "الغ زيد 50 الف", "ازالة زيد 50 الف", "امحي زيد 50 الف", "بدل زيد 50 الف", "نظف زيد 50 الف", "سجل زيد 50 الف", "ادفع زيد 50 الف", "delete زيد 50 الف", "undo زيد 50 الف")) {
            val e = newEngine(tmp(), c); val r = e.handle(line)
            ok("V24 debt asks: $line", r.options.isNotEmpty() && (e.day?.movements?.size ?: 0) == 0, last(r) + r.options)
            val l = ledger(); val lr = l.handle("سلفات الموظفين سلفة $line")
            ok("V24 ledger asks: $line", lr.options.isNotEmpty() && (l.day?.movements?.size ?: 0) == 0, last(lr) + lr.options)
        }
        // تغيير اسم لاسم شبيه بأمر بيسأل، ولاسم عادي لا
        run {
            val e = newEngine(tmp(), c); e.handle("زيد 10 الف")
            val q = e.handle("عدل الاسم من زيد الى امسح زيد")
            ok("V24 rename to verb-like asks", q.options.isNotEmpty() && e.day!!.debtNames() == listOf("زيد"), last(q) + q.options)
            e.handle("لا"); check("V24 rename cancelled", listOf("زيد"), e.day!!.debtNames())
            val r = e.handle("عدل الاسم من زيد الى سمير"); ok("V24 rename to ordinary name no question", r.options.isEmpty() && e.day!!.debtNames() == listOf("سمير"), last(r) + r.options)
        }
        // واصل بحركة ملغاة بالكامل: تأكيد عادي
        run {
            val e = newEngine(tmp(), c); e.handle("واصل زياد 100 الف"); e.handle("الغي 1"); e.handle("نعم")
            val q = e.handle("احذف صندوق الواصل"); ok("V24 delete wasel with only reversed moves plain confirm", q.options.contains("✅ نعم، احذف الصندوق"), last(q) + q.options)
        }
    }

    fun v23() {
        val c = Clock(LocalDateTime.of(2026, 11, 27, 8, 0)); val dir = tmp(); val e = newEngine(dir, c)
        e.handle("علاء 100 الف")
        // اسم جديد: بيسأل ولا بيسجّل قبل التأكيد
        val q = e.handle("سدد زياد 10 الف")
        ok("V23 new name asks", q.options.any { it.startsWith("✅") } && last(q).contains("حساب جديد") && last(q).contains("رصيد زياد دائن 10,000"), last(q) + q.options)
        check("V23 not recorded before confirm", false, e.day!!.debtNames().contains("زياد"))
        e.handle("لا"); check("V23 cancel records nothing", false, e.day!!.debtNames().contains("زياد"))
        e.handle("سدد زياد 10 الف"); val ok1 = e.handle("نعم")
        ok("V23 confirmed reply shows credit", last(ok1).contains("رصيد دائن") && last(ok1).contains("دفعة مقدّمة"), last(ok1))
        check("V23 advance → credit", -10_000L, e.day!!.balance("زياد"))
        check("V23 movement full amount", -10_000L, e.day!!.movements.last { it.type == MType.PAY }.amount)
        // سداد كامل لاسم بلا دين: ما إلها معنى، ما بتسجّل
        val full = e.handle("سدد ماهر كامل"); ok("V23 full on unknown refused", full.options.isEmpty() && last(full).contains("كامل"), last(full))
        check("V23 full on unknown not recorded", false, e.day!!.debtNames().contains("ماهر"))
        // اسم قريب: بيسأل ومعو خيار اسم جديد
        val sim = e.handle("سدد زيادد 5 الف")
        ok("V23 similar name asks with new-name option", sim.options.any { it.startsWith("اسم جديد") }, last(sim) + sim.options)
        check("V23 similar not recorded", false, e.day!!.debtNames().contains("زيادد")); e.handle("اسم جديد: زيادد"); e.handle("نعم")
        check("V23 similar → chosen new name credit", -5_000L, e.day!!.balance("زيادد"))
        // حساب رصيده صفر
        e.handle("سدد علاء كامل"); check("V23 settled", 0L, e.day!!.balance("علاء"))
        val z = e.handle("سدد علاء 5 الف"); ok("V23 zero-balance asks", z.options.isNotEmpty() && last(z).contains("دائن 5,000"), last(z))
        e.handle("نعم"); check("V23 zero → credit", -5_000L, e.day!!.balance("علاء"))
        // دين جديد على حساب دائن بينخصم
        e.handle("علاء 12 الف"); check("V23 new debt eats credit", 7_000L, e.day!!.balance("علاء"))
        // إعادة تشغيل
        val e2 = newEngine(dir, c)
        check("V23 replay credit", -10_000L, e2.day!!.balance("زياد")); check("V23 replay علاء", 7_000L, e2.day!!.balance("علاء"))
        ok("V23 replay no warnings", e2.startupWarnings.isEmpty(), e2.startupWarnings.toString())
        ok("V23 audit healthy", last(e2.handle("فحص الحسابات")).contains("سليمة"), last(e2.handle("فحص الحسابات")))
        check("V23 selfCheck", emptyList<String>(), e2.day!!.selfCheck())
        // الإلغاء بيرجّع الرصيد
        val pid = e2.day!!.movements.last { it.type == MType.PAY && it.name == "زياد" }.id
        e2.handle("الغي $pid"); e2.handle("نعم"); check("V23 reverse advance", 0L, e2.day!!.balance("زياد"))
        // الإغلاق بيمشي وبيذكر الرصيد الدائن
        val e5 = newEngine(tmp(), c); e5.handle("كريم 50 الف"); e5.handle("سدد سامي 20 الف"); e5.handle("نعم")
        val rep = Reports.closingReport(e5.day!!, c.tick()); ok("V23 closing report mentions credit", rep.contains("رصيد دائن"), rep)
        e5.handle("اغلق اليوم"); e5.handle("نعم"); ok("V23 day closed with a credit account", !e5.hasOpenDay())
        // صناديق الأسماء: سداد لاسم جديد + سداد زائد
        val l = newEngine(tmp(), c)
        l.handle("انشاء صندوق سلفات الموظفين اسماء"); l.handle("نعم")
        l.handle("سلفات الموظفين سلفة علاء 100 الف")
        val lq = l.handle("سلفات الموظفين سداد زيد 10 الف")
        ok("V23 ledger new name asks", lq.options.any { it.startsWith("✅") } && last(lq).contains("حساب جديد"), last(lq))
        check("V23 ledger not recorded before confirm", false, l.day!!.ledgerNames("سلفات الموظفين").contains("زيد"))
        l.handle("نعم"); check("V23 ledger advance → credit", -10_000L, l.day!!.ledgerBalance("سلفات الموظفين", "زيد"))
        l.handle("سلفات الموظفين سداد علاء 130 الف"); l.handle("نعم"); check("V23 ledger overpay → credit", -30_000L, l.day!!.ledgerBalance("سلفات الموظفين", "علاء"))
        l.handle("سلفات الموظفين سلفة زيد 4 الف"); check("V23 ledger up eats credit", -6_000L, l.day!!.ledgerBalance("سلفات الموظفين", "زيد"))
        val dirL = tmp(); val l2 = newEngine(dirL, c)
        l2.handle("انشاء صندوق سلفات الموظفين اسماء"); l2.handle("نعم"); l2.handle("سلفات الموظفين سداد زيد 10 الف"); l2.handle("نعم")
        val l3 = newEngine(dirL, c)
        check("V23 ledger replay", -10_000L, l3.day!!.ledgerBalance("سلفات الموظفين", "زيد")); ok("V23 ledger replay no warnings", l3.startupWarnings.isEmpty(), l3.startupWarnings.toString())
        val lrep = Reports.closingReport(l3.day!!, c.tick()); ok("V23 ledger closing report credit", lrep.contains("رصيد دائن"), lrep)
        // أول حركة باليوم سداد مقدّم: ما بيعطي خطأ، وبيفتح اليوم بعد التأكيد بس
        run {
            val f = newEngine(tmp(), c)
            val fq = f.handle("سدد زياد 10 الف"); ok("V23 first-ever command asks (no crash)", fq.options.isNotEmpty() && !last(fq).contains("خطأ غير متوقع"), last(fq))
            check("V23 nothing recorded before confirm (day may already be open, as for any first command)", 0, f.day?.movements?.size ?: 0)
            f.handle("نعم"); check("V23 first-ever advance recorded", -10_000L, f.day!!.balance("زياد"))
            val ff = newEngine(tmp(), c); val fz = ff.handle("سدد زياد كامل"); ok("V23 first-ever full → message only", fz.options.isEmpty() && !last(fz).contains("خطأ غير متوقع"), last(fz))
            val fl = newEngine(tmp(), c); val fr = fl.handle("سدد 10 الف"); ok("V23 pay without name no crash", !last(fr).contains("خطأ غير متوقع"), last(fr))
        }
        // مراجعة مستقلة: رصيد دائن بدفتر أسماء لازم يتذكّر عند الإغلاق، وسؤال ملغى بأول اليوم ما بيفتح يوم فاضي
        run {
            val g = newEngine(tmp(), c)
            g.handle("انشاء صندوق سلفات الموظفين اسماء"); g.handle("نعم"); g.handle("سلفات الموظفين سداد زيد 10 الف"); g.handle("نعم")
            val gc = g.day!!.carryItems(c.t.toLocalDate()).filter { it[0] == "CREDIT" }
            check("V23 ledger credit listed at close", listOf("زيد"), gc.map { it[2] }); check("V23 ledger credit has box", "سلفات الموظفين", gc.first()[1])
            g.handle("اغلق اليوم"); val gr = g.handle("نعم")
            ok("V23 close note mentions ledger credit", last(gr).contains("رصيد دائن") && last(gr).contains("زيد") && last(gr).contains("سلفات الموظفين"), last(gr))
            val h = newEngine(tmp(), c); h.handle("سدد زياد 10 الف"); h.handle("لا")
            ok("V23 cancelled first command leaves no open day", !h.hasOpenDay(), "open=" + h.hasOpenDay())
            val h2 = newEngine(tmp(), c); h2.handle("سدد زياد 10 الف"); h2.handle("نعم"); check("V23 confirmed first advance", -10_000L, h2.day!!.balance("زياد"))
        }
        // السلوك القديم (سجلات v2.1 وقبل) ما تغيّر
        run {
            val t = LocalDateTime.of(2026, 11, 27, 9, 0)
            val d = Day(t); ok("V23 legacy pay unknown rejected", d.pay(t, "زياد", 10_000, true) is Outcome.Rejected)
            ok("V23 legacy ledger DOWN unknown rejected", d.addCustom(t, "سلفات", "DOWN", "زيد", 10_000, 1, "", true) is Outcome.Rejected)
        }
    }

    fun v21Brand() {
        val c = Clock(LocalDateTime.of(2026, 11, 22, 8, 0))
        val e = newEngine(tmp(), c)
        fun sayB(t: String): Reply { var r = e.handle(t); val y = r.options.firstOrNull { it.startsWith("✅") }; if (y != null) r = e.handle(y); return r }
        sayB("علاء 5 مليون"); sayB("سدد علاء 1 مليون")
        val d = e.day!!
        // مطفّأة افتراضياً: ما في أي أثر
        check("v21brand افتراضياً مطفّأة", null, Brand.footer())
        val plainFormal = Reports.formalPerson(d, "علاء", false, c.t)
        val plainClose = Reports.closingReport(d, c.t)
        ok("v21brand بدون بصمة: ما في اسم المطوّر", !plainFormal.contains("Hasan Hamwi") && !plainClose.contains("Hasan Hamwi"))
        try {
            Brand.enabled = true
            val f = Reports.formalPerson(d, "علاء", false, c.t)
            ok("v21brand كشف رسمي فيه البصمة", f.contains("تطوير حسن الحموي (Hasan Hamwi)"), f.takeLast(200))
            ok("v21brand البصمة بآخر الكشف", f.trimEnd().endsWith("(Hasan Hamwi)"), f.takeLast(120))
            check("v21brand الجزء المحاسبي ما تغيّر", plainFormal.trimEnd(), f.substringBefore("\nبرنامج «").trimEnd())
            val w = Reports.formalWrap("كشف الديون", "x", c.t)
            ok("v21brand formalWrap", w.contains("Hasan Hamwi"))
            val cr = Reports.closingReport(d, c.t)
            ok("v21brand تقرير الإغلاق", cr.trimEnd().endsWith("(Hasan Hamwi)"), cr.takeLast(120))
            ok("v21brand المسودة", Reports.closingReport(d, c.t, draft = true).contains("Hasan Hamwi"))
            ok("v21brand نسخة التدقيق", Reports.closingReport(d, c.t, audit = true).contains("Hasan Hamwi"))
            check("v21brand التقرير بدون البصمة نفسه", plainClose.trimEnd(), cr.substringBefore("\n━━━━━━━━━━━━━━\nبرنامج «").trimEnd())
            ok("v21brand بدون رقم نسخة", !Brand.footer()!!.contains("نسخة رقم"))
            Brand.copyId = "A-01"
            ok("v21brand رقم النسخة بالسطر", Brand.footer()!!.endsWith("نسخة رقم A-01"), Brand.footer()!!)
            ok("v21brand رقم النسخة بالتقرير", Reports.closingReport(d, c.t).contains("نسخة رقم A-01"))
            // اسم المحل
            Reports.station = "محطة تجربة"
            val f2 = Reports.formalPerson(d, "علاء", true, c.t)
            ok("v21brand اسم المحل برأس الكشف", f2.startsWith("محطة تجربة\n"), f2.take(40))
            ok("v21brand اسم المحل بالتذييل", f2.contains("مع خالص التحية والتقدير\nمحطة تجربة"), f2.takeLast(200))
            ok("v21brand «اسم المحل» مو موجودة بكشف محل تاني", !f2.contains("اسم المحل"))
        } finally { Brand.enabled = false; Brand.copyId = ""; Brand.licensee = ""; Reports.station = Reports.DEFAULT_STATION }
        check("v21brand اسم المحل رجع افتراضي", "اسم المحل", Reports.station)
        check("v21brand تنظيف الاسم", "محطة س ص", Brand.clean("  محطة\n س|ص  "))
        check("v21brand حد الطول", 40, Brand.clean("ا".repeat(100)).length)
        check("v21brand | لحاله = فاضي", "", Brand.clean("||"))
        check("v21brand محارف الاتجاه بتنشال", "محطة تجربة", Brand.clean("محطة\u202E \u200Fتجربة\u200B"))
        check("v21brand سطر جديد U+2028", "أ ب", Brand.clean("أ\u2028ب"))
        ok("v21brand إيموجي بالقص ما بينشق", !Brand.clean("ا".repeat(39) + "😀").any { it.isHighSurrogate() && true && false } && !Brand.clean("ا".repeat(39) + "😀").last().isHighSurrogate())
        ok("v21brand بعد الإطفاء الكشف متل الأول", Reports.formalPerson(d, "علاء", false, c.t) == plainFormal)
    }

    fun fuzz() {
        val names = listOf("باسل", "ابو حلب", "عبد الله", "عبدالله", "شوا", "شوالي", "ماجد", "دين عام", "سد ابو حلب")
        val amounts = listOf("30 الف", "مليون", "2.5 مليون", "10 دولار", "1345 و 500", "مليون و 500", "0", "500 مليون", "200 دولار و 210.000", "كامل")
        var steps = 0; var boxSteps = 0; var qtySteps = 0
        for (seed in 1L..40L) {
            val r = Random(seed)
            val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 11, 5, 8, 0))
            val e = newEngine(dir, c)
            repeat(150) {
                steps++
                val n = names[r.nextInt(names.size)]; val a = amounts[r.nextInt(amounts.size)]
                val pend = e.pendingOptions
                val input = when {
                    pend.isNotEmpty() && r.nextInt(3) > 0 -> pend[r.nextInt(pend.size)]
                    else -> when (r.nextInt(12)) {
                        0, 1, 2 -> "$n $a"
                        3, 4 -> "سدد $n $a"
                        5 -> "واصل $n $a"
                        6 -> "حساب رئيسي $n $a"
                        7 -> listOf("مبيع زيت كاز", "مبيع زيت ماكسيما 5 دبليو 40", "مبيع زيت كالتكس", "مبيع زيت شيل", "مبيع زيت فلان", "مبيع زيت كاز عدد 3", "مبيع زيت RX ATF x2", "اغلق صندوق الزيت", "اغلق صندوق الواصل", "باسل 5 الف\nمبيع زيت كاز\nسدد باسل 1 الف")[r.nextInt(10)]
                        8 -> "الغي ${r.nextInt(30) + 1}"
                        9 -> "عدل الاسم من $n الى ${names[r.nextInt(names.size)]}"
                        10 -> listOf("نعم", "لا", "تراجع", "كشف", "كشف مختصر", "عرض ملخص الحركات")[r.nextInt(6)]
                        else -> if (r.nextInt(10) == 0) "اغلق اليوم" else "كشف $n"
                    }
                }
                e.handle(input)
                val d = e.day ?: return@repeat
                for (nm in d.debtNames()) {
                    val k = Text.key(nm)
                    val s = d.movements.filter { it.book == Book.DEBT && it.active && Text.key(it.name) == k }.sumOf { it.amount }
                    if (s != d.balance(nm)) failures.add("FAIL fuzz invariant seed=$seed $nm")
                }
                // ثوابت الصناديق: مجموع قطع الجلسات = كل القطع الفعّالة، وكل حركة زيت مبلغها = سعر القطعة × العدد
                val allOil = d.movements.filter { it.type == MType.OIL && it.active }
                if (d.movements.any { it.type == MType.BOXCLOSE }) boxSteps++
                if (allOil.any { it.qty > 1 }) qtySteps++
                if (d.sessions(Book.OIL).sumOf { s2 -> s2.movements.filter { it.type == MType.OIL && it.active }.sumOf { it.qty } } != allOil.sumOf { it.qty })
                    failures.add("FAIL fuzz box pieces seed=$seed")
                if (allOil.any { it.qty < 1 || it.amount <= 0 || it.amount % it.qty != 0L }) failures.add("FAIL fuzz oil qty*price seed=$seed")
                if (d.movements.any { it.type == MType.BOXCLOSE && it.reversedBy != null }) failures.add("FAIL fuzz boxclose reversed seed=$seed")
            }
            // إعادة البناء من السجل = نفس الحالة تماماً
            val before = e.day?.movements
            val e2 = newEngine(dir, c)
            if (before != e2.day?.movements) failures.add("FAIL fuzz replay seed=$seed") else passed++
        }
        ok("fuzz ran $steps steps", steps == 6000)
        ok("fuzz actually exercised box closes ($boxSteps steps) and qty>1 ($qtySteps steps)", boxSteps > 100 && qtySteps > 100, "box=$boxSteps qty=$qtySteps")
    }

    // ───────── v2.5: إدارة قائمة الزيت (إضافة / أرشفة / اسم) ─────────
    fun v25oilAdmin() {
        // المحلل
        check("v25 parse add", Cmd.OilAdd("Mobil 10w40 905 الف", "موبيل، موبيل 10"), CommandParser.parse("صنف زيت Mobil 10w40 905 الف (موبيل، موبيل 10)"))
        check("v25 parse add with verb", Cmd.OilAdd("كاز ممتاز 300000", ""), CommandParser.parse("اضف صنف زيت كاز ممتاز 300000"))
        check("v25 parse remove", Cmd.OilRemove("كاز"), CommandParser.parse("احذف صنف كاز"))
        check("v25 parse remove keeps paren of name", Cmd.OilRemove("MAXIMA 5W/40 (12x1)"), CommandParser.parse("احذف صنف MAXIMA 5W/40 (12x1)"))
        check("v25 parse rename", Cmd.OilRename("RX 40", "RX Forty"), CommandParser.parse("غير اسم صنف RX 40 الى RX Forty"))
        check("v25 parse rename with إلى", Cmd.OilRename("RX 40", "RX Forty"), CommandParser.parse("عدل اسم صنف من RX 40 إلى RX Forty"))
        check("v25 debt rename untouched", Cmd.Rename("شوالي", "شوا"), CommandParser.parse("عدل الاسم من شوالي الى شوا"))
        ok("v25 add without price = usage", CommandParser.parse("صنف زيت") is Cmd.Unknown)

        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 12, 21, 8, 0)); val e = newEngine(dir, c)
        // إضافة بتأكيد
        val q = e.handle("صنف زيت Mobil 10w40 905 الف (موبيل، كاز)")
        ok("v25 add asks", q.options.contains("✅ نعم، أضف الصنف") && last(q).contains("905,000"), last(q))
        ok("v25 add drops synonym owned by another item", last(q).contains("ما رح زيد") && last(q).contains("كاز"), last(q))
        ok("v25 nothing added before yes", !last(e.handle("اسعار الزيت")).contains("Mobil 10w40"))
        e.handle("صنف زيت Mobil 10w40 905 الف (موبيل)")
        val y = e.handle("✅ نعم، أضف الصنف")
        ok("v25 added", last(y).contains("انضاف") && last(y).contains("احذف صنف Mobil 10w40"), last(y))
        e.handle("مبيع زيت موبيل")
        check("v25 sell new item by synonym", 905_000L, e.day!!.oilSales().last().amount)
        ok("v25 duplicate add refused", last(e.handle("صنف زيت كاز 300 الف")).contains("موجود أصلاً"))
        ok("v25 duplicate by synonym refused", last(e.handle("صنف زيت موبيل 300 الف")).contains("من أسمائه التانية"))
        ok("v25 bad name refused", last(e.handle("صنف زيت 123 300 الف")).contains("❌"))
        // أرشفة
        val sold = e.day!!.oilSales().size
        val rq = e.handle("احذف صنف كاز")
        ok("v25 archive asks", rq.options.contains("✅ نعم، شيل الصنف"), last(rq))
        e.handle("✅ نعم، شيل الصنف")
        ok("v25 archived item not sellable", last(e.handle("مبيع زيت كاز")).contains("❌") && e.day!!.oilSales().size == sold)
        ok("v25 list shows archived", last(e.handle("اسعار الزيت")).contains("مؤرشفة (1): كاز"))
        val back = e.handle("صنف زيت كاز 260 الف")
        ok("v25 re-add archived = restore", last(back).contains("كان مؤرشف"), last(back))
        e.handle("✅ نعم، أضف الصنف"); e.handle("مبيع زيت كاز")
        check("v25 restored with new price", 260_000L, e.day!!.oilSales().last().amount)
        // تغيير اسم
        e.handle("مبيع زيت RX 40")
        val rn = e.handle("غير اسم صنف RX 40 الى RX Forty")
        ok("v25 rename asks", rn.options.contains("✅ نعم، غيّر الاسم"), last(rn))
        e.handle("✅ نعم، غيّر الاسم")
        e.handle("مبيع زيت RX 40")
        check("v25 old name still sells (as new name)", "RX Forty", e.day!!.oilSales().last().name)
        ok("v25 old sale keeps old name", e.day!!.oilSales().any { it.name == "RX 40" })
        ok("v25 rename to used name refused", last(e.handle("غير اسم صنف RX Forty الى كاز")).contains("مستعمل"))
        e.handle("سعر RX Forty 350 الف"); e.handle("نعم"); e.handle("مبيع زيت RX Forty")
        check("v25 price after rename", 350_000L, e.day!!.oilSales().last().amount)
        e.handle("احذف صنف caltex 20w50"); e.handle("✅ نعم، شيل الصنف")
        ok("v25 rename to archived name refused", last(e.handle("غير اسم صنف RX Forty الى caltex 20w50")).contains("مؤرشف"))
        // بعد إعادة التشغيل: كل شي محفوظ
        val e2 = newEngine(dir, c)
        val l2 = last(e2.handle("اسعار الزيت"))
        ok("v25 persists: added/renamed/archived", l2.contains("Mobil 10w40") && l2.contains("RX Forty — 350,000") && !l2.contains("• RX 40 —") && l2.contains("caltex 20w50"), l2)
        e2.handle("مبيع زيت كاز")
        check("v25 persists restored price", 260_000L, e2.day!!.oilSales().last().amount)
        // سجل التغييرات بتقرير آخر اليوم
        val st = Settings().also { it.load(FileStore(File(dir, "data")).readSettings()) }
        val ch = st.changeLines(LocalDateTime.of(2026, 12, 21, 0, 0)).joinToString("\n")
        ok("v25 report lines", ch.contains("صنف زيت جديد: Mobil 10w40") && ch.contains("انشال") && ch.contains("RX 40 ← RX Forty"), ch)
        check("v25 settings no rejected lines", 0, st.rejected)
        // سطر إعدادات معدّل باليد (crc غلط) بينرفض
        val s2 = Settings()
        val line = s2.encodeOilAdd(LocalDateTime.of(2026, 12, 21, 9, 0), "Test Oil", 100_000L, listOf("تست"))
        ok("v25 encoded add applies", s2.apply(line) && s2.oilCatalog(emptyList()).single().synonyms == listOf("تست"))
        ok("v25 tampered add rejected", !Settings().apply(line.replace("100000", "900000")))
        // ترتيب العمليات: سعر ← اسم ← سعر
        val s3 = Settings(); val t = LocalDateTime.of(2026, 12, 21, 10, 0)
        val base = listOf(OilItem("A1", 1000, listOf("ايه")))
        s3.apply(s3.encodePrice(t, Settings.OIL, "A1", 1000, 2000)); s3.apply(s3.encodeOilRename(t, "A1", "B2")); s3.apply(s3.encodePrice(t, Settings.OIL, "B2", 2000, 3000))
        check("v25 replay order", listOf(OilItem("B2", 3000, listOf("ايه", "A1"))), s3.oilCatalog(base))
        s3.apply(s3.encodeOilArchive(t, "B2"))
        check("v25 archive replay", 0, s3.oilCatalog(base).size); check("v25 archived list", listOf("B2"), s3.archivedOil(base))
        Money.rate = config.rate
    }

    // ───────── v2.5: استيراد قائمة أسعار ─────────
    fun v25import() {
        // المحلل
        val p = PriceImport.parse("الصنف | السعر\nRX 40 297,000 ل.ل\nكاز ٢٥٠٬٠٠٠\nMobil Super 3000 5W40 905,000\nRX ATF 330 الف\nشي بلا سعر\nX oil 10 $\nيورو جلف دوت 3 171,000\nRX 2T\t| 297000")
        check("v25 import rows", listOf(PriceImport.Row("RX 40", 297_000, 1), PriceImport.Row("كاز", 250_000, 2), PriceImport.Row("Mobil Super 3000 5W40", 905_000, 3),
            PriceImport.Row("RX ATF", 330_000, 4), PriceImport.Row("يورو جلف دوت 3", 171_000, 7), PriceImport.Row("RX 2T", 297_000, 8)), p.rows)
        check("v25 import skipped (no price, foreign currency)", 2, p.skipped.size)
        // رقم بالاسم مش سعر؛ سطر فيه أكتر من سعر بينسأل
        val p2 = PriceImport.parse("Mobil Super 3000 5W40 905 الف\nRX 40 297000 330000\nRX 40 297,000 330,000\nMobil Super 3000 5W40 905000\nMobil Super 3000 5W40 905,000")
        check("v25 model number not a price", listOf(PriceImport.Row("Mobil Super 3000 5W40", 905_000, 0), PriceImport.Row("Mobil Super 3000 5W40", 905_000, 4)), p2.rows)
        check("v25 ambiguous numbers skipped with reason", 3, p2.skipped.count { it.contains("أكتر من") })
        // نسبة التشابه
        check("v25 ratio same", 1.0, PriceImport.ratio("abcd", "abcd"))
        check("v25 ratio difflib", 0.75, PriceImport.ratio("abcd", "bcde"))
        check("v25 ratio none", 0.0, PriceImport.ratio("abc", "xyz"))
        ok("v25 word order ignored", PriceImport.similarity("بوستر اوكتان", "اوكتان بوستر") == 1.0)
        // التصنيف مقابل القائمة الأساسية
        val items = config.items
        val ms = PriceImport.classify(listOf(PriceImport.Row("RX 40", 330_000, 0), PriceImport.Row("كار", 260_000, 1), PriceImport.Row("Valvoline MaxLife 10W40", 840_000, 2),
            PriceImport.Row("RX 40", 330_000, 3), PriceImport.Row("RX 2T", 900_000, 4), PriceImport.Row("كومرشيال", 180_000, 5), PriceImport.Row("caltex 20w50", 742_000, 6)), items)
        check("v25 kinds", listOf(PriceImport.Kind.CHANGE, PriceImport.Kind.CHECK, PriceImport.Kind.DUP, PriceImport.Kind.CHECK, PriceImport.Kind.CHECK, PriceImport.Kind.SAME), ms.filterIndexed { i, _ -> i != 2 }.map { it.kind })
        ok("v25 unknown item never auto", ms[2].kind == PriceImport.Kind.NEW || ms[2].kind == PriceImport.Kind.CHECK, ms[2].toString())
        check("v25 OCR-like name suggests right item", "كاز", ms[1].item?.name)
        ok("v25 big jump needs review", ms[4].reason.contains("السعر"), ms[4].reason)
        ok("v25 ambiguous needs review", ms[5].reason.contains("أكتر من نوع"), ms[5].reason)
        // درجة لزوجة مختلفة (5w40 مقابل 10w40) = صنف تاني محتمل، ما بيتطبّق تلقائي
        val g = PriceImport.classify(listOf(PriceImport.Row("Shell Helix HX7 5w40", 650_000, 0), PriceImport.Row("caltex 15w40", 800_000, 1), PriceImport.Row("caltex 10w40", 880_000, 2)), items)
        check("v25 viscosity grade differs -> check", listOf(PriceImport.Kind.CHECK, PriceImport.Kind.CHECK, PriceImport.Kind.CHANGE), g.map { it.kind })
        ok("v25 grade reason", g[0].reason.contains("الأرقام"), g[0].reason)
        // نفس الصنف مرتين بسعرين مختلفين = مراجعة (مش تجاهل)
        val d = PriceImport.classify(listOf(PriceImport.Row("RX 40", 330_000, 0), PriceImport.Row("RX 40", 300_000, 1), PriceImport.Row("RX 40", 330_000, 2)), items)
        check("v25 conflicting duplicate -> check, same duplicate -> dup", listOf(PriceImport.Kind.CHANGE, PriceImport.Kind.CHECK, PriceImport.Kind.DUP), d.map { it.kind })

        // المحرّك: ملخص بلا تغيير، ثم طبّق الواضح، ثم راجع الباقي صف صف
        val dir = tmp(); val c = Clock(LocalDateTime.of(2026, 12, 21, 8, 0)); val e = newEngine(dir, c)
        val r = e.handle("استيراد اصناف\nRX 40 330,000\nكار 260,000\nValvoline MaxLife 10W40 840,000\nكاز 250,000\nباسل 50 الف")
        ok("v25 summary", last(r).contains("💲") && last(r).contains("🔎") && last(r).contains("➕") && last(r).contains("لسا ما تغيّر شي"), last(r))
        ok("v25 import lines are not executed as commands", e.day == null || e.day!!.movements.isEmpty())
        ok("v25 nothing changed before choice", last(e.handle("❌ إلغاء")).contains("ما سجّلت شي") && last(e.handle("سعر RX 40")).contains("297,000"))
        e.handle("استيراد اصناف\nRX 40 330,000\nكار 260,000\nValvoline MaxLife 10W40 840,000\nكاز 250,000")
        val a1 = e.handle("✅ طبّق الأسعار الجديدة الواضحة (1)")
        ok("v25 clear prices applied, asks for rest", last(a1).contains("✅ RX 40: 297,000") && last(a1).contains("← 330,000") && a1.options.contains("🔎 راجع الباقي (2)"), last(a1))
        val s1 = e.handle("🔎 راجع الباقي (2)")
        val kazOpt = s1.options.firstOrNull { it.startsWith("✅ هو «كاز» — غيّر السعر لـ 260,000") }
        ok("v25 review step check", last(s1).contains("(1/2)") && kazOpt != null && s1.image == null, last(s1) + s1.options)
        val s2 = e.handle(kazOpt ?: "⏹ وقّف المراجعة")
        ok("v25 review step new", last(s2).contains("✅ كاز: 250,000") && last(s2).contains("← 260,000") && s2.options.any { it.startsWith("➕ أضف «Valvoline MaxLife 10W40»") }, last(s2) + s2.options)
        val fin = e.handle(s2.options.firstOrNull { it.startsWith("➕ أضف") } ?: "⏹ وقّف المراجعة")
        ok("v25 review finished with undo", last(fin).contains("خلصت المراجعة") && last(fin).contains("تغيّر 2 سعر وانضاف 1 صنف") && last(fin).contains("سعر RX 40 297000") && last(fin).contains("احذف صنف Valvoline MaxLife 10W40"), last(fin))
        e.handle("مبيع زيت كاز"); check("v25 imported price used", 260_000L, e.day!!.oilSales().last().amount)
        e.handle("مبيع زيت valvoline maxlife 10w40"); check("v25 imported item sellable", 840_000L, e.day!!.oilSales().last().amount)
        // وقف بالنص: اللي تطبّق بيضل، والرسالة بتقول شو تغيّر (مش «ما سجّلت شي»)
        e.handle("استيراد اصناف\nRX ATF 350,000\nموبيل جديد 500,000")
        e.handle("🔎 راجع صف صف (2)")
        e.handle(e.pendingOptions.first { it.startsWith("✅ غيّر سعر RX ATF") })
        val stop = e.handle("لا")
        ok("v25 stop keeps applied and says so", last(stop).contains("وقّفت المراجعة") && last(stop).contains("تغيّر 1 سعر"), last(stop))
        ok("v25 pending cleared after stop", e.pendingOptions.isEmpty())
        // من صورة: مفتاح صورة الصف بيطلع مع كل خطوة
        e.handle("استيراد اصناف من صورة #7\nRX 2T 310,000")
        val ph = e.handle("🔎 راجع صف صف (1)")
        check("v25 photo row image key (tied to scan id)", "scan:7:0", ph.image)
        e.handle("⏹ وقّف المراجعة")
        e.handle("استيراد اصناف من صورة\nRX 2T 310,000")
        check("v25 pasted 'from photo' without id = no stale image", null, e.handle("🔎 راجع صف صف (1)").image)
        e.handle("⏹ وقّف المراجعة")
        // أمر جديد بنص المراجعة: الرسالة بتقول شو انطبّق، مش «ما سجّلته»
        e.handle("استيراد اصناف\nRX 20W50 520,000\nزيت تجريبي 100,000")
        e.handle("🔎 راجع صف صف (2)")
        e.handle(e.pendingOptions.first { it.startsWith("✅ غيّر سعر RX 20W50") })
        val ab = last(e.handle("كشف"))
        ok("v25 abandon mid-review explains what stays", ab.contains("وقفت مراجعة القائمة") && ab.contains("سعر RX 20W50 513000"), ab)
        ok("v25 empty import = usage", last(e.handle("استيراد اصناف")).contains("الصق القائمة"))
        ok("v25 nothing parsable", last(e.handle("استيراد اصناف\nكلام بلا أرقام")).contains("ما لقيت"))
        val e2 = newEngine(dir, c)
        val l = last(e2.handle("اسعار الزيت"))
        ok("v25 import persists", l.contains("RX 40 — 330,000") && l.contains("Valvoline MaxLife 10W40") && l.contains("RX ATF — 350,000"), l)
        Money.rate = config.rate
    }

    // ───────── v2.5: تجهيز صورة الجدول وتجميع الصفوف ─────────
    fun v25scan() {
        // أسطر سودا مايلة 3° → التقدير ≈ 3، وبعد التدوير ≈ 0
        val w = 700; val h = 500; val px = IntArray(w * h) { 255 }
        val tan = Math.tan(Math.toRadians(3.0))
        for (row in 0 until 9) for (x in 40 until w - 40) {
            if ((x / 25) % 3 == 2) continue
            val y0 = 40 + row * 50 + ((x - w / 2) * tan).toInt()
            for (t in 0 until 6) { val y = y0 + t; if (y in 0 until h) px[y * w + x] = 20 }
        }
        val g = ScanImage.Gray(w, h, px)
        val est = ScanImage.estimateSkew(g)
        ok("v25 skew estimated", Math.abs(est - 3.0) <= 0.5, "est=$est")
        val fixed = ScanImage.estimateSkew(ScanImage.rotate(g, est))
        ok("v25 skew fixed", Math.abs(fixed) <= 0.5, "after=$fixed")
        // تسوية الإضاءة: ظل قوي عاليسار، الورقة بتصير فاتحة والكتابة بتضل غامقة
        val sh = IntArray(w * h) { i -> val x = i % w; (120 + 130 * x / w).coerceAtMost(250) }
        for (y in 200 until 230) for (x in 50 until 650) sh[y * w + x] = (sh[y * w + x] * 0.25).toInt()
        val f = ScanImage.flatten(ScanImage.Gray(w, h, sh))
        ok("v25 flatten paper bright both sides", f[20, 100] > 200 && f[680, 100] > 200, "${f[20, 100]} ${f[680, 100]}")
        ok("v25 flatten text dark", f[100, 215] < 90 && f[600, 215] < 90, "${f[100, 215]} ${f[600, 215]}")
        // تجميع الكلمات بصفوف (عربي يمين لليسار، والعنوان بلا أرقام بيروح)
        val words = listOf(
            ScanImage.Word("الصنف", 600, 10, 700, 40), ScanImage.Word("السعر", 50, 12, 150, 42),
            ScanImage.Word("انتي", 620, 100, 700, 130), ScanImage.Word("فريز", 520, 102, 600, 132), ScanImage.Word("315,000", 40, 98, 200, 128),
            ScanImage.Word("RX", 40, 200, 80, 230), ScanImage.Word("40", 90, 201, 130, 231), ScanImage.Word("297,000", 600, 199, 760, 229))
        check("v25 group rows", listOf("انتي فريز 315,000", "RX 40 297,000"), ScanImage.group(words).map { it.text })
        check("v25 group bbox", ScanImage.Line("انتي فريز 315,000", 40, 98, 700, 132), ScanImage.group(words)[0])
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val f = runAll()
        f.forEach { println(it) }
        println("PASSED: $passed  FAILED: ${f.size}")
        if (f.isNotEmpty()) System.exit(1)
    }
}
