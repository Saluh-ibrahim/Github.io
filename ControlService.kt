package com.example.voicecontrol

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/** ينفّذ الأوامر على الشاشة (ضغط، كتابة، تمرير، رجوع...) ويعرض زر الميكروفون العائم. */
class ControlService : AccessibilityService() {
    companion object {
        var instance: ControlService? = null
        const val AUTO_SEND = true // false = تُكتب الرسالة في واتساب وتضغط إرسال بنفسك
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var micButton: TextView? = null
    private var pending: Cmd? = null
    private var pendingAt = 0L

    override fun onServiceConnected() {
        instance = this
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) { tts?.language = Locale.forLanguageTag("ar") }
        }
        showMicButton()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        micButton?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        tts?.shutdown()
        return super.onUnbind(intent)
    }

    private fun showMicButton() {
        val b = TextView(this).apply {
            text = "🎙"; textSize = 24f; gravity = Gravity.CENTER; alpha = 0.85f
            setPadding(32, 24, 32, 24)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1565C0.toInt()) }
            setOnClickListener {
                this@ControlService.startActivity(
                    Intent(this@ControlService, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(b, lp)
        micButton = b
    }

    fun speak(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "reply")
    }

    /** تُنفَّذ بعد لحظة ليعود التطبيق السابق للواجهة وتصبح الشاشة قابلة للقراءة. */
    fun submit(cmd: Cmd) { handler.postDelayed({ speak(handleCmd(cmd)) }, 700) }

    private fun handleCmd(cmd: Cmd): String = when (cmd) {
        is Cmd.Yes -> {
            val p = pending; pending = null
            if (p != null && System.currentTimeMillis() - pendingAt < 30_000) exec(p) else "لا يوجد أمر بانتظار التأكيد"
        }
        is Cmd.No -> { pending = null; "تم الإلغاء" }
        is Cmd.Delete -> { // الحذف لا يتم إلا بعد قول «نعم»
            pending = cmd; pendingAt = System.currentTimeMillis()
            "هل أنت متأكد من الحذف؟ قل نعم للتأكيد"
        }
        else -> { pending = null; exec(cmd) }
    }

    private fun exec(cmd: Cmd): String = when (cmd) {
        is Cmd.Global -> { performGlobalAction(cmd.action); "تم" }
        is Cmd.Tap -> if (clickText(cmd.label, cmd.long)) "تم" else "لم أجد «${cmd.label}» على الشاشة"
        is Cmd.Type -> if (typeText(cmd.text)) "تمت الكتابة" else "لا توجد خانة كتابة نشطة"
        is Cmd.Scroll -> if (scroll(cmd.down)) "تم" else "لا يوجد ما يمكن تمريره"
        is Cmd.Delete -> {
            // الافتراضي «حذف لدي» (الأقل ضررًا)، و«للجميع» فقط إذا قلتها صراحةً
            val labels = if (cmd.everyone) listOf("حذف للجميع", "Delete for everyone")
            else listOf("حذف لدي", "Delete for me", "حذف", "Delete")
            if (labels.any { clickText(it, exact = true) }) "تم" else "لم أجد زر الحذف على الشاشة"
        }
        else -> "لم أفهم الأمر"
    }

    /** بعد فتح محادثة واتساب بالنص الجاهز: ينتظر ظهور زر الإرسال ثم يضغطه (يتأكد أن الشاشة لواتساب). */
    fun pressSendWhenReady(left: Int = 24) {
        if (!AUTO_SEND) return
        val root = rootInActiveWindow
        val sent = root != null && root.packageName?.toString() == "com.whatsapp" && run {
            val btn = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send").firstOrNull()
                ?: listOf("Send", "إرسال").firstNotNullOfOrNull { root.findAccessibilityNodeInfosByText(it).firstOrNull() }
            btn != null && press(btn, false)
        }
        if (!sent && left > 0) handler.postDelayed({ pressSendWhenReady(left - 1) }, 500)
    }

    private fun press(n: AccessibilityNodeInfo, long: Boolean): Boolean {
        var x: AccessibilityNodeInfo? = n
        while (x != null && !(if (long) x.isLongClickable else x.isClickable)) x = x.parent
        return x?.performAction(
            if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        ) == true
    }

    private fun clickText(label: String, long: Boolean = false, exact: Boolean = false): Boolean =
        rootInActiveWindow?.findAccessibilityNodeInfosByText(label).orEmpty()
            .filter { !exact || it.text?.toString().equals(label, true) || it.contentDescription?.toString().equals(label, true) }
            .any { press(it, long) }

    private fun typeText(t: String): Boolean {
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t) }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun scroll(down: Boolean): Boolean {
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
            return null
        }
        val s = find(rootInActiveWindow) ?: return false
        return s.performAction(
            if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }
}
