package org.daftardayn.app

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.net.Uri
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.view.inputmethod.InputMethodManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import java.security.MessageDigest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.TextUtils
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.SeekBar
import android.media.AudioManager
import org.daftardayn.app.core.NumWords
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.ImageView
import org.daftardayn.app.core.Brand
import org.daftardayn.app.core.ConfigLoader
import org.daftardayn.app.core.Engine
import org.daftardayn.app.core.Reply
import org.daftardayn.app.core.FileStore
import org.daftardayn.app.core.Reports
import org.daftardayn.app.core.Speech
import java.io.File
import java.time.LocalDateTime

/**
 * شاشة واحدة على شكل محادثة (من اليمين لليسار):
 * سجل الرسائل، أزرار الاختيار عند السؤال، أزرار سريعة، وخانة الكتابة.
 * كل المنطق بالمحرّك (Engine)؛ هنا عرض فقط.
 */
class MainActivity : Activity() {

    private var engine: Engine? = null
    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private lateinit var optionsBox: LinearLayout
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var lockLayer: LinearLayout
    private lateinit var lockInput: EditText
    private var exporter: MediaStoreExporter? = null
    private var pausedAt = 0L

    private val bg = Color.parseColor("#ECE5DD")
    private val userBubble = Color.parseColor("#DCF8C6")
    private val appBubble = Color.WHITE
    private val noteBubble = Color.parseColor("#FFF3CD")
    private val accent = Color.parseColor("#075E54")

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initBrand()
        buildUi()
        try {
            val cfgText = assets.open("station_config.txt").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val config = ConfigLoader.parse(cfgText)
            val ex = MediaStoreExporter(applicationContext)
            exporter = ex
            // المحرّك بيضل نفسه إذا انعادت الشاشة (تدوير، وضع ليلي…) حتى ما يضيع سؤال معلّق أو أوامر ناطرة
            val old = kept
            val e = old ?: Engine(FileStore(File(filesDir, "ledger")), ex, config) { LocalDateTime.now() }
            val startStatus = if (old != null) (if (old.pendingOptions.isNotEmpty()) "↩ كمّلنا من حيث وقفنا — السؤال الأخير لسا ناطر جوابك 👇" else "↩ كمّلنا من حيث وقفنا.") else e.start()
            engine = e
            kept = e
            val history = e.transcript()
            // زر 🔊 تحت كل مجموعة ردود، حتى بالرسائل القديمة
            val appRun = mutableListOf<String>()
            history.takeLast(MAX_BUBBLES).forEach { (isUser, txt) ->
                if (isUser) { if (appRun.isNotEmpty()) { addSpeakButton(appRun.toList()); appRun.clear() }; addBubble(txt, Kind.USER) }
                else { addBubble(txt, Kind.APP); appRun.add(txt) }
            }
            if (appRun.isNotEmpty()) addSpeakButton(appRun.toList())
            if (history.isEmpty()) addBubble("أهلاً ${Brand.licensee.ifEmpty { "أبو إبراهيم" }} 👋\n" + Engine.HELP, Kind.NOTE)
            addBubble(startStatus, Kind.NOTE)
        } catch (ex: Exception) {
            addBubble("⚠️ ما قدرت شغّل التطبيق: ${ex.message}", Kind.NOTE)
        }
        refreshOptions(engine?.pendingOptions ?: emptyList())
        updateStatus()
        scrollToEnd()
        if (pinEnabled()) showLock()
        else showWelcomeOnce()
    }

    override fun onPause() { pausedAt = System.currentTimeMillis(); super.onPause() }

    override fun onResume() {
        super.onResume()
        // الرقم السري (إذا مفعّل): بيرجع يقفل بعد دقيقتين برا التطبيق
        if (pinEnabled() && pausedAt > 0 && System.currentTimeMillis() - pausedAt > LOCK_AFTER_MS) showLock()
    }

    // ───────── بناء الواجهة ─────────
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(accent)
            setPadding(dp(14), dp(10), dp(8), dp(8))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            // العنوان + رقم النسخة (حتى تعرف إذا تحدّثت)
            val sb = SpannableStringBuilder("${Brand.APP_NAME}  v${appVersion()}")
            val vStart = sb.length - ("v" + appVersion()).length
            sb.setSpan(RelativeSizeSpan(0.7f), vStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = sb
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        })
        status = TextView(this).apply {
            setTextColor(Color.parseColor("#D9FDD3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        titleCol.addView(status)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(headerButton("📷") { showScanChooser() })
        header.addView(headerButton("⚙️") { showSettings() })
        header.addView(headerButton("☰") { showCommandsMenu() })   // آخر عنصر = الزاوية اليسار (الواجهة RTL)
        root.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        scroll = ScrollView(this).apply { isFillViewport = true }
        // خلفية باهتة (شعار عام) للمحادثة (إذا فشل لأي سبب بتضل الخلفية العادية)
        try {
            val bmp = BitmapFactory.decodeResource(resources, R.drawable.bg_logo)
            if (bmp != null) {
                val logo = BitmapDrawable(resources, bmp).apply { gravity = Gravity.CENTER; alpha = 46 }
                scroll.background = LayerDrawable(arrayOf(ColorDrawable(bg), logo))
            }
        } catch (_: Throwable) { }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        scroll.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        optionsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setBackgroundColor(Color.parseColor("#F7F7F7"))
            visibility = View.GONE
        }
        root.addView(optionsBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(4), dp(6), dp(6))
            gravity = Gravity.BOTTOM
        }
        input = object : EditText(this@MainActivity) {
            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
                val ic = super.onCreateInputConnection(outAttrs)
                // Enter دايماً سطر جديد (مو «تم/إرسال/التالي») مهما كان نوع الكيبورد
                outAttrs.imeOptions = (outAttrs.imeOptions and EditorInfo.IME_MASK_ACTION.inv()) or EditorInfo.IME_FLAG_NO_ENTER_ACTION
                return ic
            }
        }.apply {
            id = INPUT_ID   // بيخلّي النص المكتوب يضل إذا انعادت الشاشة
            hint = "اكتب أمرك… (Enter = سطر جديد)"
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_ENTER) { if (ev.action == KeyEvent.ACTION_DOWN) insertNewline(); true } else false
            }
            setOnEditorActionListener { _, _, _ -> insertNewline(); true }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            // متعدد الأسطر: زر Enter ينزّل سطر جديد، والإرسال بزر «إرسال»
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setHorizontallyScrolling(false)
            maxLines = 8
            minLines = 1
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            background = rounded(Color.WHITE, 22)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val clearBtn = Button(this).apply {
            text = "✖"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            background = rounded(Color.WHITE, 22)
            minWidth = 0
            minimumWidth = dp(40)
            setOnClickListener { input.setText("") }
        }
        val clp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        clp.marginStart = dp(6)
        inputRow.addView(clearBtn, clp)
        val micBtn = Button(this).apply {
            text = "🎤"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            background = rounded(Color.WHITE, 22)
            minWidth = 0
            minimumWidth = dp(48)
            setOnClickListener { startDictation() }
        }
        val mlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        mlp.marginStart = dp(6)
        inputRow.addView(micBtn, mlp)
        val sendBtn = Button(this).apply {
            text = "إرسال"
            setTextColor(Color.WHITE)
            background = rounded(accent, 22)
            setOnClickListener { sendFromInput() }
        }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.marginStart = dp(6)
        inputRow.addView(sendBtn, lp)
        root.addView(inputRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val frame = FrameLayout(this)
        frame.addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        lockLayer = buildLockLayer()
        frame.addView(lockLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun chip(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(accent)
        background = rounded(Color.WHITE, 18)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        minHeight = 0
        minimumHeight = 0
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4); marginEnd = dp(4)
        }
        setOnClickListener { onClick() }
    }

    private fun headerButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isClickable = true
        setOnClickListener { onClick() }
    }

    // ───────── القائمة المنسدلة ☰: كل الأوامر الجاهزة (بتتحدّث حسب الصناديق الموجودة) ─────────
    /** fill = بينكتب بخانة الكتابة وبتكمّل أنت · send = بيتنفّذ مباشرة (الأوامر الخطرة بتسأل تأكيد بالمحادثة). */
    private class MenuItem(val label: String, val fill: String? = null, val send: String? = null, val hint: String = "", val action: (() -> Unit)? = null)

    private fun menuSections(): List<Pair<String, List<MenuItem>>> {
        val e = engine
        val out = mutableListOf<Pair<String, List<MenuItem>>>()
        fun restore(book: String, label: String) = MenuItem("🆕 إعادة إنشاء صندوق $label (محذوف)", send = "انشاء صندوق $label")
        out.add("📒 الديون" to (if (e != null && e.isBuiltinDeleted("DEBT")) listOf(restore("DEBT", "الديون")) else listOf(
            MenuItem("➕ دين جديد (اسم + مبلغ)", fill = "", hint = "اكتب: اسم ومبلغ، مثال: باسل 50 الف"),
            MenuItem("سداد", fill = "سدد "),
            MenuItem("إغلاق حساب (إسقاط المتبقي)", fill = "اغلاق حساب "),
            MenuItem("كشف شامل (ديون + واصل + زيت + خاصة)", send = "كشف"),
            MenuItem("كشف مختصر (الديون)", send = "كشف مختصر"),
            MenuItem("كشف حساب شخص", fill = "كشف حساب "),
            MenuItem("الديون المتأخرة", send = "الديون المتأخرة"),
            MenuItem("تعديل اسم", fill = "عدل الاسم من "),
        )))
        out.add("💵 الواصل" to (if (e != null && e.isBuiltinDeleted("WASEL")) listOf(restore("WASEL", "الواصل")) else listOf(
            MenuItem("واصل", fill = "واصل "),
            MenuItem("حساب رئيسي", fill = "حساب رئيسي "),
            MenuItem("إغلاق حساب (تسوية الفرق)", fill = "اغلاق حساب "),
            MenuItem("كشف صندوق الواصل", send = "كشف صندوق الواصل"),
            MenuItem("اغلق صندوق الواصل", send = "اغلق صندوق الواصل"),
            MenuItem("افتح صندوق واصل جديد", send = "افتح صندوق الواصل"),
        )))
        out.add("🛢️ الزيت" to (if (e != null && e.isBuiltinDeleted("OIL")) listOf(restore("OIL", "الزيت")) else listOf(
            MenuItem("مبيع كاز", send = "مبيع زيت كاز"),
            MenuItem("مبيع زيت (صنف)", fill = "مبيع زيت "),
            MenuItem("أسعار الزيت", send = "اسعار الزيت"),
            MenuItem("تعديل سعر صنف", fill = "سعر "),
            MenuItem("📷 تصوير جدول أسعار (قراءة القائمة من صورة)", action = { showScanChooser() }),
            MenuItem("📋 لصق قائمة أسعار (نص)", fill = "استيراد اصناف\n", hint = "الصق تحت هالسطر: كل صنف بسطر (الاسم والسعر)"),
            MenuItem("➕ صنف زيت جديد", fill = "صنف زيت ", hint = "اكتب الاسم وبعده السعر، مثال: صنف زيت Mobil 10w40 905 الف"),
            MenuItem("✏️ تغيير اسم صنف", fill = "غير اسم صنف ", hint = "مثال: غير اسم صنف RX 40 الى RX 40 جديد"),
            MenuItem("🗑️ حذف صنف (أرشفة)", fill = "احذف صنف "),
            MenuItem("كشف صندوق الزيت", send = "كشف صندوق الزيت"),
            MenuItem("اغلق صندوق الزيت", send = "اغلق صندوق الزيت"),
            MenuItem("افتح صندوق زيت جديد", send = "افتح صندوق الزيت"),
        )))
        // صندوق خاص: أوامره بتظهر بس طالما موجود (إذا انحذف بتختفي)
        for ((name, type) in e?.customBoxList() ?: emptyList()) {
            val items = mutableListOf<MenuItem>()
            when (type) {
                "CASH" -> { items.add(MenuItem("وارد", fill = "$name وارد ")); items.add(MenuItem("مصروف", fill = "$name مصروف ")) }
                "NAMES" -> { items.add(MenuItem("سلفة", fill = "$name سلفة ")); items.add(MenuItem("سداد", fill = "$name سداد ")); items.add(MenuItem("إغلاق حساب (إسقاط المتبقي)", fill = "اغلاق حساب $name ")) }
                else -> {
                    items.add(MenuItem("تعريف صنف", fill = "$name صنف "))
                    items.add(MenuItem("بيع صنف", fill = "$name "))
                    items.add(MenuItem("تعديل سعر صنف", fill = "$name سعر "))
                    items.add(MenuItem("الأصناف", send = "$name الاصناف"))
                }
            }
            items.add(MenuItem("كشف $name", send = "كشف $name"))
            items.add(MenuItem("كشف مختصر $name", send = "كشف $name مختصر"))
            items.add(MenuItem("🗑️ حذف الصندوق", send = "احذف صندوق $name"))
            out.add("🗃️ $name" to items)
        }
        out.add("⚙️ عام" to listOf(
            MenuItem("ملخص الحركات", send = "عرض ملخص الحركات"),
            MenuItem("تراجع (آخر حركة)", send = "تراجع"),
            MenuItem("الغي حركة برقمها", fill = "الغي "),
            MenuItem("🔁 حوّل عملية لحساب تاني", fill = "حول "),
            MenuItem("📝 صحّح كلمة إملاء", fill = "صحح "),
            MenuItem("📝 قاموس التصحيح", send = "التصحيحات"),
            MenuItem("صدّر الملف", send = "صدر الملف"),
            MenuItem("اغلق اليوم", send = "اغلق اليوم"),
            MenuItem("فحص الحسابات", send = "فحص الحسابات"),
            MenuItem("💱 عملة اليوم (عرض)", send = "العملات"),
            MenuItem("سعر الصرف", fill = "سعر الصرف "),
            MenuItem("إنشاء صندوق خاص", fill = "انشاء صندوق "),
            MenuItem("حذف صندوق", fill = "احذف صندوق "),
            MenuItem("مساعدة (كل الأوامر)", send = "مساعدة"),
        ))
        return out
    }

    private fun showCommandsMenu() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        var dialog: AlertDialog? = null
        for ((title, items) in menuSections()) {
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            for (mi in items) {
                body.addView(TextView(this).apply {
                    text = mi.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setPadding(dp(22), dp(10), dp(12), dp(10))
                    isClickable = true
                    setOnClickListener {
                        dialog?.dismiss()
                        runMenuItem(mi)
                    }
                })
            }
            box.addView(TextView(this).apply {
                text = "$title  ▾"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                setPadding(dp(8), dp(12), dp(8), dp(8))
                isClickable = true
                setOnClickListener { body.visibility = if (body.visibility == View.GONE) View.VISIBLE else View.GONE }
            })
            box.addView(body)
        }
        val sv = ScrollView(this).apply { addView(box) }
        dialog = AlertDialog.Builder(this).setTitle("☰ الأوامر").setView(sv).setNegativeButton("إغلاق", null).show()
    }

    private fun runMenuItem(mi: MenuItem) {
        mi.action?.let { it(); return }
        val cmd = mi.send
        if (cmd != null) { send(cmd); return }
        val t = mi.fill ?: return
        input.setText(t)
        input.setSelection(input.text.length)
        input.requestFocus()
        if (mi.hint.isNotEmpty()) Toast.makeText(this, mi.hint, Toast.LENGTH_LONG).show()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        input.postDelayed({ imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }, 150)
    }

    private enum class Kind { USER, APP, NOTE }

    private fun addBubble(text: String, kind: Kind) {
        if (text.isEmpty()) return
        val tv = TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(Color.parseColor("#111111"))
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(
                when (kind) { Kind.USER -> userBubble; Kind.APP -> appBubble; Kind.NOTE -> noteBubble }, 12
            )
            maxWidth = (resources.displayMetrics.widthPixels * 0.86).toInt()
            // لمسة على رسالتك = بترجع للخانة (تعدّلها وتعيد الإرسال) — ما بتنبعت لحالها
            if (kind == Kind.USER) setOnClickListener {
                input.setText(text)
                input.setSelection(input.text.length)
                Toast.makeText(this@MainActivity, "رجّعت النص للخانة — عدّله وابعته", Toast.LENGTH_SHORT).show()
            }
        }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4); bottomMargin = dp(4)
            gravity = when (kind) { Kind.USER -> Gravity.END; Kind.APP -> Gravity.START; Kind.NOTE -> Gravity.CENTER_HORIZONTAL }
        }
        list.addView(tv, lp)
        while (list.childCount > MAX_BUBBLES) list.removeViewAt(0)
    }

    // ───────── القالب الرسمي: زر واحد جنب الكشف → نسخ / مشاركة / طباعة ─────────
    private var printView: WebView? = null

    private fun addFormalButton(text: String) {
        val b = chip("📄 نسخة رسمية (نسخ · مشاركة · طباعة)") { showFormal(text) }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2); bottomMargin = dp(6); gravity = Gravity.START
        }
        list.addView(b, lp)
    }

    private fun showFormal(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.parseColor("#111111"))
            setTextIsSelectable(true)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val sv = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle("النسخة الرسمية")
            .setView(sv)
            .setPositiveButton("نسخ") { _, _ -> copyText(text) }
            .setNeutralButton("مشاركة") { _, _ -> shareText(text) }
            .setNegativeButton("طباعة") { _, _ -> printText(text) }
            .show()
    }

    private fun copyText(text: String) {
        try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("كشف حساب", text))
            Toast.makeText(this, "اننسخ الكشف — الصقه وين ما بدك", Toast.LENGTH_SHORT).show()
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت انسخ: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    // المشاركة بتفتح قائمة التطبيقات والإرسال دايماً بإيدك أنت؛ التطبيق ما بيبعت شي لحاله.
    private fun shareText(text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(i, "مشاركة الكشف"))
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت افتح المشاركة: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun printText(text: String) {
        try {
            val w = WebView(this)
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    try {
                        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                        val name = "كشف حساب"
                        pm.print(name, view.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
                    } catch (ex: Exception) {
                        Toast.makeText(this@MainActivity, "ما قدرت اطبع: ${ex.message}", Toast.LENGTH_LONG).show()
                    }
                    printView = null
                }
            }
            printView = w
            val body = TextUtils.htmlEncode(text).replace("\n", "<br>")
            val html = "<html dir=\"rtl\"><head><meta charset=\"utf-8\"></head><body style=\"font-family:sans-serif;font-size:15px;line-height:1.8;direction:rtl;text-align:right\">$body</body></html>"
            w.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت اطبع: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ───────── الإملاء الصوتي 🎤: نص الإملاء بيدخل لخانة الكتابة بس، والإرسال دايماً بإيدك ─────────
    private fun startDictation() {
        try {
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-LB")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "احكي الأمر…")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_DICTATION)
        } catch (ex: ActivityNotFoundException) {
            Toast.makeText(this, "ما في خدمة إملاء صوتي عالجوال (جرّب تفعّل الكتابة الصوتية من كيبورد Google)", Toast.LENGTH_LONG).show()
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت افتح الإملاء: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_DEVICE_UNLOCK) { if (resultCode == RESULT_OK) hideLock(); return }
        if (requestCode == REQ_SCAN_CAMERA) { if (resultCode == RESULT_OK) runScan(ScanPhotoProvider.uri(this), fromCamera = true); return }
        if (requestCode == REQ_SCAN_PICK) { val u = data?.data; if (resultCode == RESULT_OK && u != null) runScan(u, fromCamera = false); return }
        if (requestCode != REQ_DICTATION || resultCode != RESULT_OK) return
        val heard0 = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (heard0.isEmpty()) return
        // الإملاء مرات بيكتب الرقم بالحروف («عشر دولار») — منحوّله لأرقام لتشوفه قبل الإرسال
        val heard = try { NumWords.normalize(heard0) } catch (_: Exception) { heard0 }
        val cur = input.text.toString().trimEnd()
        input.setText(if (cur.isEmpty()) heard else "$cur $heard")
        input.setSelection(input.text.length)
        input.requestFocus()
        Toast.makeText(this, "راجع النص وبعدين اضغط إرسال", Toast.LENGTH_SHORT).show()
    }

    // ───────── القراءة بصوت عالي 🔊: بالضغط على الزر لكل رد، مو تلقائي ─────────
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsPending: String? = null

    private fun addSpeakButton(texts: List<String>) {
        val joined = texts.joinToString("\n")
        if (joined.isBlank()) return
        val b = chip("🔊 اقرأ") { speak(joined) }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(0); bottomMargin = dp(4); gravity = Gravity.START
        }
        list.addView(b, lp)
    }

    private fun speak(raw: String) {
        val text = Speech.prepare(raw)
        if (text.isEmpty()) return
        val t = tts
        if (t != null && ttsReady) {
            if (t.isSpeaking) { t.stop(); return }
            say(t, text)
            return
        }
        ttsPending = text
        if (t != null) return // قيد التهيئة
        tts = TextToSpeech(this) { status ->
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                Toast.makeText(this, "خدمة القراءة الصوتية مو متوفرة عالجوال", Toast.LENGTH_LONG).show()
                tts = null
                return@TextToSpeech
            }
            val r = engine.setLanguage(Locale("ar"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                Toast.makeText(this, "صوت العربي مو منزّل (إعدادات الجوال ← تحويل النص إلى كلام ← نزّل العربية)", Toast.LENGTH_LONG).show()
                engine.shutdown(); tts = null
                return@TextToSpeech
            }
            ttsReady = true
            ttsPending?.let { p -> ttsPending = null; say(engine, p) }
        }
    }

    private val ttsPrefs by lazy { getSharedPreferences("tts", Context.MODE_PRIVATE) }
    private fun ttsRate() = ttsPrefs.getInt("rate", 85).coerceIn(50, 150)      // بالمئة (85 = أبطأ شوي من العادي، أوضح)
    private fun ttsPitch() = ttsPrefs.getInt("pitch", 100).coerceIn(60, 140)

    private fun say(engine: TextToSpeech, text: String) {
        try {
            engine.setSpeechRate(ttsRate() / 100f)
            engine.setPitch(ttsPitch() / 100f)
            val max = (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtLeast(500)
            var first = true
            for (chunk in text.chunked(max)) {
                engine.speak(chunk, if (first) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "r")
                first = false
            }
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت اقرأ: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        // طلعة حقيقية من التطبيق (زر الرجوع): المحرّك ما بينحفظ، فالمرة الجاية بتبدأ نضيفة بدون سؤال قديم معلّق
        if (isFinishing) kept = null
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null
        super.onDestroy()
    }

    private fun insertNewline() {
        val s = input.selectionStart.coerceAtLeast(0)
        val e = input.selectionEnd.coerceAtLeast(0)
        input.text.replace(minOf(s, e), maxOf(s, e), "\n")
    }

    // ───────── حفظ التقرير على درايف / مشاركته (قائمة المشاركة؛ التطبيق نفسه ما عنده إنترنت) ─────────
    private fun addExportButton() {
        val b = chip("☁️ حفظ على درايف / مشاركة الملف") { shareExported() }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2); bottomMargin = dp(6); gravity = Gravity.START
        }
        list.addView(b, lp)
    }

    private fun shareExported() {
        val ex = exporter
        val uri: Uri? = ex?.lastUri
        val content = ex?.lastContent
        if (ex == null || (uri == null && content == null)) {
            Toast.makeText(this, "ما في ملف مصدَّر لسا — اكتب «صدر الملف» أو سكّر اليوم أولاً", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, ex.lastName ?: "تقرير المحطة")
                if (uri != null) {
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(ex.lastName ?: "تقرير", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else putExtra(Intent.EXTRA_TEXT, content)
            }
            startActivity(Intent.createChooser(i, "احفظ على درايف أو شارك"))
        } catch (ex2: Exception) {
            try { shareText(content ?: "") } catch (_: Exception) {}
            Toast.makeText(this, "ما قدرت أشارك الملف: ${ex2.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ───────── الرقم السري (اختياري، مطفّى افتراضياً) ─────────
    private val prefs by lazy { getSharedPreferences("app_lock", Context.MODE_PRIVATE) }
    private fun pinEnabled() = prefs.getString("hash", null) != null
    private fun hashPin(pin: String, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun setPin(pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("salt", salt).putString("hash", hashPin(pin, salt)).apply()
    }
    private fun clearPin() { prefs.edit().remove("hash").remove("salt").apply() }
    private fun checkPin(pin: String): Boolean {
        val h = prefs.getString("hash", null) ?: return false
        return hashPin(pin, prefs.getString("salt", "") ?: "") == h
    }

    private fun buildLockLayer(): LinearLayout {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(accent)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isClickable = true
            visibility = View.GONE
        }
        l.addView(TextView(this).apply {
            text = "🔒 التطبيق مقفل"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER
        })
        lockInput = EditText(this).apply {
            hint = "الرقم السري"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            background = rounded(Color.WHITE, 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        l.addView(lockInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        val openBtn = Button(this).apply {
            text = "فتح"
            isAllCaps = false
            setOnClickListener {
                if (checkPin(lockInput.text.toString())) hideLock()
                else { lockInput.setText(""); Toast.makeText(this@MainActivity, "الرقم غلط", Toast.LENGTH_SHORT).show() }
            }
        }
        l.addView(openBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        val forgot = Button(this).apply {
            text = "نسيت الرقم؟ افتح بقفل الجوال"
            isAllCaps = false
            setOnClickListener { unlockWithDevice() }
        }
        l.addView(forgot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        return l
    }

    private fun showLock() {
        lockInput.setText("")
        lockLayer.visibility = View.VISIBLE
        lockLayer.bringToFront()
    }

    private fun hideLock() {
        lockLayer.visibility = View.GONE
        lockInput.setText("")
        pausedAt = 0L
    }

    @Suppress("DEPRECATION")
    private fun unlockWithDevice() {
        try {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val i = km.createConfirmDeviceCredentialIntent(Brand.APP_NAME, "أكّد هويتك بقفل الجوال")
            if (i == null) { Toast.makeText(this, "الجوال ما عليه قفل (بصمة/رقم/نمط) — ما في طريقة استرجاع غير الرقم", Toast.LENGTH_LONG).show(); return }
            startActivityForResult(i, REQ_DEVICE_UNLOCK)
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت افتح قفل الجوال: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSettings() {
        val items = mutableListOf<String>()
        val acts = mutableListOf<() -> Unit>()
        if (!pinEnabled()) { items.add("🔒 تفعيل الرقم السري (مطفّى حالياً)"); acts.add { showSetPin() } }
        else {
            items.add("🔁 تغيير الرقم السري"); acts.add { showSetPin() }
            items.add("🔓 إلغاء الرقم السري"); acts.add { showClearPin() }
        }
        items.add("🔄 تحديث التطبيق (النسخة ${appVersion()})"); acts.add { showUpdate() }
        items.add("💱 العملات (${currencySummary()})"); acts.add { showCurrencies() }
        items.add("🔊 صوت القراءة (سرعة ${ttsRate()}٪)"); acts.add { showVoiceSettings() }
        items.add("⏰ أيام الدين المتأخر (الحالي ${engine?.lateDays ?: 7})"); acts.add { showLateDays() }
        items.add("🏷️ اسم المحل (${Reports.station})"); acts.add { showStationName() }
        items.add("📋 عرض كل الإعدادات"); acts.add { send("اعدادات") }
        items.add("ℹ️ عن البرنامج"); acts.add { showAbout() }
        AlertDialog.Builder(this).setTitle("⚙️ الإعدادات")
            .setItems(items.toTypedArray()) { _, which -> acts[which]() }
            .setNegativeButton("إغلاق", null).show()
    }

    // ───────── زر التحديث: بيفتح صفحة آخر نسخة بالمتصفح (بدون أي صلاحية إنترنت أو تثبيت بالتطبيق) ─────────
    @Suppress("DEPRECATION")
    private fun appVersion(): String =
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "؟" } catch (_: Exception) { "؟" }

    private fun showUpdate() {
        if (Brand.copyId.isNotEmpty()) {
            // نسخة مرقّمة (اختياري، من متغيرات البناء)
            AlertDialog.Builder(this).setTitle("🔄 التحديثات")
                .setMessage("نسختك: ${appVersion()} (رقم ${Brand.copyId})\n\nما في تحديث تلقائي. لما يطلع تحديث جديد، نزّل الملف الجديد من صفحة الإصدارات. قبل ما تثبّته ابعت «صدر الملف» بالمحادثة، وثبّته فوق القديم بدون ما تمسح شي.")
                .setPositiveButton("تمام", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("🔄 تحديث التطبيق")
            .setMessage(
                "نسختك الحالية: ${appVersion()}\n\n" +
                    "1) زر «صدّر وافتح التحديث» بيحفظ مسودة اليوم (اليوم بيضل مفتوح) وبعدين بيفتح صفحة آخر نسخة بالمتصفح.\n" +
                    "2) اضغط على ملف الـ APK ونزّله، وبعدين ثبّته فوق القديم (بدون ما تمسح شي).\n\n" +
                    "إذا رقم النسخة بالصفحة هو نفسه نسختك الحالية، ما في تحديث جديد."
            )
            .setPositiveButton("صدّر وافتح التحديث") { _, _ -> exportThenOpenUpdate() }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun exportThenOpenUpdate() {
        val e = engine
        if (e == null || e.day == null) { openUpdatePage(); return }   // ما في يوم مفتوح = ما في شي لتصديره
        val r = send("صدر الملف")
        if (r != null && r.exported) openUpdatePage()
        else Toast.makeText(this, "ما انصدّر الملف — شوف الرد بالمحادثة وجرّب من جديد (ما فتحت التحديث)", Toast.LENGTH_LONG).show()
    }

    private fun openUpdatePage() {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UPDATE_URL))) }
        catch (ex: Exception) { Toast.makeText(this, "ما قدرت أفتح المتصفح — الرابط: $UPDATE_URL", Toast.LENGTH_LONG).show() }
    }

    private val curChoices = arrayOf("ليرة لبنانية", "دولار", "يورو", "كرونة سويدية", "ليرة تركية", "ليرة سورية")

    private fun currencySummary(): String {
        val n = engine?.currencyNames() ?: return "؟"
        return if (n.second == "بلا") n.first else "${n.first} + ${n.second}"
    }

    private fun showCurrencies() {
        val e = engine ?: return
        val names = e.currencyNames()
        if (e.hasOpenDay()) {
            AlertDialog.Builder(this).setTitle("💱 العملات")
                .setMessage("اليوم مفتوح بعملة: ${currencySummary()}\n\nالعملة بتنقفل طول ما اليوم مفتوح. سكّر اليوم أول، وبعدين غيّرها قبل ما تفتح اليوم الجاي.")
                .setPositiveButton("تمام", null).show()
            return
        }
        fun spinner(opts: Array<String>, selected: String) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, opts)
            setSelection(opts.indexOf(selected).coerceAtLeast(0))
        }
        val s1 = spinner(curChoices, names.first)
        val s2 = spinner(arrayOf("بلا") + curChoices, names.second)
        fun label(t: String) = TextView(this).apply { text = t; textSize = 14f; setPadding(0, dp(10), 0, dp(2)) }
        val rate = EditText(this).apply {
            hint = "سعر الصرف (اتركه فاضي إذا ما بدك تغيّره)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val note = TextView(this).apply {
            textSize = 12f; setPadding(0, dp(6), 0, 0)
            text = "السعر = كم وحدة من العملة الأساسية بتساوي 1 من الثانية. مثال: أساسي يورو وثانية دولار، السعر 0.92 يعني 1$ = 0.92€."
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(label("العملة الأساسية (كل المبالغ فيها)")); addView(s1)
            addView(label("العملة الثانية بين قوسين (اختياري)")); addView(s2)
            addView(label("سعر الصرف")); addView(rate); addView(note)
        }
        val sv = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this).setTitle("💱 العملات")
            .setView(sv)
            .setPositiveButton("تطبيق") { _, _ ->
                val m = s1.selectedItem.toString(); val sec = s2.selectedItem.toString()
                if (m == sec) { Toast.makeText(this, "الأساسية والثانية لازم يختلفوا", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                val r = rate.text.toString().trim()
                if (r.isNotEmpty() && sec == "بلا") { Toast.makeText(this, "ما في سعر صرف مع «بلا» — شيل الرقم", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                send("العملات $m $sec" + (if (r.isNotEmpty()) " $r" else ""))   // بيسأل بالمحادثة «متأكد؟» قبل ما يعتمد
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showVoiceSettings() {
        val am = try { getSystemService(Context.AUDIO_SERVICE) as AudioManager } catch (_: Exception) { null }
        val maxVol = try { am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0 } catch (_: Exception) { 0 }
        fun label(t: String) = TextView(this).apply { text = t; textSize = 14f; setPadding(0, dp(12), 0, dp(2)) }
        val rateLbl = label(""); val pitchLbl = label(""); val volLbl = label("قوة الصوت (صوت الوسائط بالجوال)")
        val rate = SeekBar(this).apply { max = 100; progress = ttsRate() - 50 }
        val pitch = SeekBar(this).apply { max = 80; progress = ttsPitch() - 60 }
        val vol = SeekBar(this).apply { max = maxVol.coerceAtLeast(1); progress = try { am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0 } catch (_: Exception) { 0 } }
        fun refresh() {
            rateLbl.text = "سرعة الكلام: ${rate.progress + 50}٪ (أقل = أبطأ وأوضح)"
            pitchLbl.text = "حدّة الصوت: ${pitch.progress + 60}٪ (أقل = أتخن، أكتر = أرفع)"
        }
        refresh()
        val onMove = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                refresh()
                if (sb === vol && fromUser) try { am?.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0) } catch (_: Exception) { }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        rate.setOnSeekBarChangeListener(onMove); pitch.setOnSeekBarChangeListener(onMove); vol.setOnSeekBarChangeListener(onMove)
        fun save() { ttsPrefs.edit().putInt("rate", rate.progress + 50).putInt("pitch", pitch.progress + 60).apply() }
        val tryBtn = Button(this).apply {
            text = "▶️ جرّب الصوت"
            setOnClickListener { save(); try { tts?.stop() } catch (_: Exception) { }; speak("دين على باسل: 500,000 ل.ل ($5.57). الرصيد: 1,250,000 ل.ل") }
        }
        val sysBtn = Button(this).apply {
            text = "⚙️ أصوات الجوال (تنزيل/تغيير الصوت العربي)"
            setOnClickListener {
                try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                catch (_: Exception) { Toast.makeText(this@MainActivity, "افتح: إعدادات الجوال ← إخراج النص إلى كلام", Toast.LENGTH_LONG).show() }
            }
        }
        val note = TextView(this).apply {
            textSize = 12f; setPadding(0, dp(8), 0, 0)
            text = "الصوت نفسه (رجّال/مرا، وضوحه) بيجي من محرك الجوال: من زر «أصوات الجوال» ← ⚙️ جنب المحرك ← تثبيت بيانات الصوت ← العربية، واختار صوت تاني إذا متوفر."
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(4))
            addView(rateLbl); addView(rate); addView(pitchLbl); addView(pitch)
            if (am != null && maxVol > 0) { addView(volLbl); addView(vol) }
            addView(tryBtn); addView(sysBtn); addView(note)
        }
        AlertDialog.Builder(this).setTitle("🔊 صوت القراءة")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("حفظ") { _, _ -> save() }
            .setNeutralButton("الوضع الأصلي") { _, _ -> ttsPrefs.edit().remove("rate").remove("pitch").apply() }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showLateDays() {
        val cur = engine?.lateDays ?: 7
        val f = EditText(this).apply {
            hint = "عدد الأيام (من 1 لـ 365)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(cur.toString())
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)); addView(f) }
        AlertDialog.Builder(this).setTitle("⏰ الدين المتأخر")
            .setMessage("الدين بيعتبر متأخر لما يمرّ عليه هالعدد من الأيام بدون أي حركة (دين أو سداد). أنت بتختار الرقم. الحالي: $cur يوم.")
            .setView(box)
            .setPositiveButton("تغيير") { _, _ ->
                val n = f.text.toString().trim().toIntOrNull()
                if (n == null || n !in 1..365) Toast.makeText(this, "اكتب رقم من 1 لـ 365", Toast.LENGTH_LONG).show()
                else if (n == cur) Toast.makeText(this, "هيك أصلاً: $n يوم", Toast.LENGTH_SHORT).show()
                else send("ايام التذكير $n")   // بيسأل بالمحادثة «متأكد؟» قبل ما يغيّر
            }
            .setNegativeButton("إلغاء", null).show()
    }

    // ───────── بصمة المطوّر + اسم المحل ─────────
    private val brandPrefs by lazy { getSharedPreferences("brand", Context.MODE_PRIVATE) }

    /** بيشغّل البصمة (رقم النسخة وصاحبها من وقت البناء) ويحمّل اسم المحل المحفوظ قبل ما ينبني المحرّك. */
    private fun initBrand() {
        Brand.enabled = true
        Brand.copyId = BuildConfig.COPY_ID
        Brand.licensee = BuildConfig.COPY_NAME
        try { Reports.station = brandPrefs.getString("station", null)?.let { Brand.clean(it) }?.ifEmpty { null } ?: Reports.DEFAULT_STATION } catch (_: Exception) {}
    }

    private fun showStationName() {
        val f = EditText(this).apply {
            hint = "اسم المحل / المحطة"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(Reports.station)
            setSelection(text.length)
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)); addView(f) }
        AlertDialog.Builder(this).setTitle("🏷️ اسم المحل")
            .setMessage("هالاسم بيطلع بأول وآخر الكشوفات الرسمية (اللي بتنسخها أو بتشاركها). ما بيغيّر أي حساب أو حركة.")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val n = Brand.clean(f.text.toString())
                if (n.isEmpty()) Toast.makeText(this, "اكتب اسم", Toast.LENGTH_SHORT).show()
                else {
                    Reports.station = n
                    brandPrefs.edit().putString("station", n).apply()
                    Toast.makeText(this, "انحفظ: $n", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showAbout() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        box.addView(ImageView(this).apply {
            setImageResource(R.drawable.brand_logo)
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(dp(240), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        val lines = mutableListOf(
            "${Brand.APP_NAME}  ·  v${appVersion()}",
            "تطوير: ${Brand.OWNER_AR}  —  ${Brand.OWNER_EN}",
        )
        if (Brand.copyId.isNotEmpty()) lines.add("نسخة رقم: ${Brand.copyId}" + (if (Brand.licensee.isNotEmpty()) "  ·  مرخّصة لـ: ${Brand.licensee}" else ""))
        lines.add("© 2026 ${Brand.OWNER_AR}. برنامج مفتوح المصدر بموجب رخصة Apache-2.0، بدون أي ضمان.")
        lines.add("بيشتغل بدون إنترنت وبدون أي صلاحيات. بياناتك على جهازك بس.")
        box.addView(TextView(this).apply {
            text = lines.joinToString("\n\n")
            textSize = 14f
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, 0)
        })
        AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("تمام", null).show()
    }

    /** أول فتح للتطبيق: شاشة «عن البرنامج» مرة وحدة بس، حتى ما تبطّأ شغلك اليومي. */
    private fun showWelcomeOnce() {
        try {
            if (brandPrefs.getBoolean("welcomed", false)) return
            brandPrefs.edit().putBoolean("welcomed", true).apply()
            showAbout()
        } catch (_: Exception) {}
    }

    private fun showSetPin() {
        val secure = try { (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure } catch (_: Exception) { false }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        fun field(h: String) = EditText(this).apply {
            hint = h
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val a = field("الرقم السري (4 إلى 8 أرقام)")
        val b = field("أعد كتابة الرقم")
        box.addView(a); box.addView(b)
        AlertDialog.Builder(this).setTitle("🔒 الرقم السري")
            .setMessage(
                "بيطلب الرقم عند فتح التطبيق وبعد دقيقتين برا التطبيق.\n" +
                    if (secure) "إذا نسيته: زر «نسيت الرقم» بيفتح بقفل الجوال (بصمة/رقم/نمط)."
                    else "⚠️ جوالك ما عليه قفل — إذا نسيت الرقم ما في استرجاع. فعّل قفل للجوال أولاً أو احفظ الرقم منيح."
            )
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val p = a.text.toString()
                if (p.length !in 4..8 || !p.all { it.isDigit() }) Toast.makeText(this, "الرقم لازم من 4 لـ 8 أرقام", Toast.LENGTH_LONG).show()
                else if (p != b.text.toString()) Toast.makeText(this, "الرقمين مو متطابقين — ما انحفظ شي", Toast.LENGTH_LONG).show()
                else { setPin(p); Toast.makeText(this, "تم تفعيل الرقم السري", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showClearPin() {
        val f = EditText(this).apply { hint = "اكتب الرقم الحالي"; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
        AlertDialog.Builder(this).setTitle("🔓 إلغاء الرقم السري").setView(f)
            .setPositiveButton("إلغاء الرقم") { _, _ ->
                if (checkPin(f.text.toString())) { clearPin(); Toast.makeText(this, "انلغى الرقم السري", Toast.LENGTH_SHORT).show() }
                else Toast.makeText(this, "الرقم غلط — ما تغيّر شي", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("رجوع", null).show()
    }

    // ───────── 📷 قراءة جدول الأسعار من صورة (على الجوال، بدون إنترنت ولا صلاحيات) ─────────
    private fun showScanChooser() {
        val items = arrayOf("📷 صوّر جدول الأسعار هلّق", "🖼️ اختار صورة من الجوال", "📋 لصق القائمة كنص")
        AlertDialog.Builder(this)
            .setTitle("📷 قراءة قائمة أسعار الزيت")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startScanCamera()
                    1 -> startScanPick()
                    else -> runMenuItem(MenuItem("", fill = "استيراد اصناف\n", hint = "الصق تحت هالسطر: كل صنف بسطر (الاسم والسعر)"))
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
        Toast.makeText(this, "للصورة: ضو منيح، الجدول معبّي الصورة، والجوال موازي للورقة", Toast.LENGTH_LONG).show()
    }

    private fun startScanCamera() {
        try {
            val f = ScanPhotoProvider.photoFile(this); f.delete()
            val uri = ScanPhotoProvider.uri(this)
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri("", uri)
            }
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_SCAN_CAMERA)
        } catch (ex: ActivityNotFoundException) {
            Toast.makeText(this, "ما لقيت تطبيق كاميرا — اختار صورة من الجوال بدالها", Toast.LENGTH_LONG).show()
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت افتح الكاميرا: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun startScanPick() {
        try {
            val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_SCAN_PICK)
        } catch (ex: Exception) {
            Toast.makeText(this, "ما قدرت افتح الصور: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun runScan(uri: android.net.Uri, fromCamera: Boolean) {
        if (scanning) { Toast.makeText(this, "في صورة عم تنقرا — استنى شوي", Toast.LENGTH_SHORT).show(); return }
        scanning = true
        addBubble("⏳ عم إقرأ الصورة… (ممكن تاخد لحد دقيقة)", Kind.NOTE)
        scrollToEnd()
        val app = applicationContext
        Thread {
            val result = try { Result.success(TableScanner(app).scan(uri)) } catch (t: Throwable) { Result.failure(t) }
            if (fromCamera) try { ScanPhotoProvider.photoFile(app).delete() } catch (_: Exception) {}
            runOnUiThread {
                scanning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { r ->
                    if (r.lines.isEmpty()) {
                        addBubble("ما لقيت ولا سطر فيه سعر بالصورة.\nجرّب: ضو أقوى، قرّب الجوال لحد ما الجدول يعبّي الصورة، وخلّيه موازي للورقة. أو الصق القائمة كنص من ☰.", Kind.NOTE)
                        scrollToEnd()
                    } else {
                        scanSeq++
                        scanCrops = scanSeq to r.crops
                        send("استيراد اصناف من صورة #$scanSeq\n" + r.lines.joinToString("\n"))
                    }
                }.onFailure { t ->
                    addBubble("⚠️ ما قدرت إقرأ الصورة: ${t.message ?: t.javaClass.simpleName}\nما تغيّر شي.", Kind.NOTE)
                    scrollToEnd()
                }
            }
        }.start()
    }

    /** صورة صف من الجدول جنب سؤال المراجعة (للمقارنة بالعين). */
    private fun addScanImage(key: String) {
        val parts = key.removePrefix("scan:").split(":")
        val id = parts.getOrNull(0)?.toIntOrNull() ?: return
        val idx = parts.getOrNull(1)?.toIntOrNull() ?: return
        if (scanCrops.first != id) return
        val bmp = scanCrops.second[idx] ?: return
        val iv = ImageView(this).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            maxWidth = (resources.displayMetrics.widthPixels * 0.86).toInt()
            background = rounded(Color.WHITE, 8)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = "صورة الصف من الجدول"
        }
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2); bottomMargin = dp(6); gravity = Gravity.START
        }
        list.addView(iv, lp)
    }

    private fun refreshOptions(options: List<String>) {
        optionsBox.removeAllViews()
        if (options.isEmpty()) { optionsBox.visibility = View.GONE; return }
        for (o in options) {
            val b = Button(this).apply {
                text = o
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(if (o.startsWith("❌")) Color.parseColor("#B00020") else accent)
                background = rounded(Color.WHITE, 14)
                setOnClickListener { send(o) }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3); bottomMargin = dp(3)
            }
            optionsBox.addView(b, lp)
        }
        optionsBox.visibility = View.VISIBLE
    }

    private fun updateStatus() {
        val d = engine?.day
        status.text = if (d == null) "ما في يوم مفتوح — أول حركة بتفتح يوم جديد"
        else Reports.dayStatus(d)
    }

    private fun scrollToEnd() { scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }

    private fun sendFromInput() {
        val t = input.text.toString()
        if (t.isBlank()) return
        input.setText("")
        send(t)
    }

    private fun send(text: String): Reply? {
        val e = engine ?: return null
        addBubble(text.trim(), Kind.USER)
        val r = e.handle(text)
        r.texts.forEach { addBubble(it, Kind.APP) }
        r.image?.let { addScanImage(it) }
        r.formal?.let { addFormalButton(it) }
        if (r.exported) addExportButton()
        addSpeakButton(r.texts)
        refreshOptions(r.options)
        updateStatus()
        scrollToEnd()
        return r
    }

    companion object {
        /** نفس المحرّك طول ما التطبيق شغّال (إعادة إنشاء الشاشة ما بتضيّع السؤال المعلّق). */
        private var kept: Engine? = null
        private const val INPUT_ID = 0x00FA0001
        private const val MAX_BUBBLES = 400
        private const val REQ_DICTATION = 7301
        private const val REQ_DEVICE_UNLOCK = 7302
        private const val REQ_SCAN_CAMERA = 7303
        private const val REQ_SCAN_PICK = 7304
        /** صور صفوف آخر جدول انقرا (للمراجعة)؛ بتضل إذا انعادت الشاشة. */
        private var scanCrops: Pair<Int, Map<Int, Bitmap>> = 0 to emptyMap()
        /** رقم آخر صورة انقرت (بيربط صور الصفوف بقراءتها بس). */
        private var scanSeq = 0
        @Volatile private var scanning = false
        private const val LOCK_AFTER_MS = 120_000L
        // صفحة آخر نسخة (صفحة الإصدارات العامة). التطبيق نفسه ما بيتصل بالإنترنت.
        private const val UPDATE_URL = "https://github.com/hassanhamwi-spec/daftar-dayn/releases/latest"
    }
}
