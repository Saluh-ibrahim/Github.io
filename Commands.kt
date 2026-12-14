package com.example.voicecontrol

import android.accessibilityservice.AccessibilityService as A11y

sealed class Cmd {
    data class OpenApp(val name: String) : Cmd()
    data class WhatsApp(val contact: String, val text: String) : Cmd()
    data class Tap(val label: String, val long: Boolean) : Cmd()
    data class Type(val text: String) : Cmd()
    data class Delete(val everyone: Boolean) : Cmd()
    data class Global(val action: Int) : Cmd()
    data class Scroll(val down: Boolean) : Cmd()
    object Yes : Cmd()
    object No : Cmd()
    object Unknown : Cmd()
}

/** يحوّل الجملة المنطوقة إلى أمر. عدّل التعابير هنا لإضافة أوامر أو لتناسب لهجتك. */
object CommandParser {
    private val yes = setOf("نعم", "ايوه", "أيوه", "اي", "اكيد", "أكيد", "تمام", "موافق")
    private val no = setOf("لا", "الغاء", "إلغاء", "الغي", "ألغي")

    // أرسل لأحمد رسالة مرحبا | أرسل رسالة لأحمد تقول مرحبا | أرسل لأحمد مرحبا
    private val sendA = Regex("^[اأإآ]?(?:رسل|بعث)\\s+(?:رسالة\\s+)?(?:ل|الى|إلى)\\s*(.+?)\\s+(?:رسالة|تقول|وقل له|وقول له|يقول|مفادها)\\s+(.+)$")
    private val sendB = Regex("^[اأإآ]?(?:رسل|بعث)\\s+(?:رسالة\\s+)?(?:ل|الى|إلى)\\s*(\\S+)\\s+(.+)$")
    private val tap = Regex("^(?:[اأإآ]ضغط|دوس|[اأإآ]نقر|[اأإآ]ختار|[اأإآ]ختر)\\s+(?:(مطولا|مطول)\\s+)?(?:(?:على|ع)\\s+)?(.+)$")
    private val type = Regex("^[اأإآ]كتب\\s+(.+)$")
    private val del = Regex("^(?:[اأإآ]?حذف|[اأإآ]?مسح)(?:\\s+.*)?$")
    private val open = Regex("^(?:[اأإآ]فتح|شغل|[اأإآ]?دخل|روح)(?:\\s+(?:على|الى|إلى|ل))?\\s+(.+)$")

    private val aliases = mapOf(
        "واتساب" to "whatsapp", "يوتيوب" to "youtube", "كروم" to "chrome", "جيميل" to "gmail",
        "تلغرام" to "telegram", "تلجرام" to "telegram", "تيليجرام" to "telegram",
        "انستغرام" to "instagram", "انستجرام" to "instagram",
        "اعدادات" to "settings", "كاميرا" to "camera", "خرائط" to "maps"
    )

    fun appKey(name: String) = name.replace(Regex("[أإآ]"), "ا").replace("تطبيق", "")
        .trim().removePrefix("ال").replace(" ", "")

    fun alias(key: String): String? = aliases[key]

    fun parse(raw: String): Cmd {
        val t = raw.trim().replace(Regex("[\\u064B-\\u0652\\u0640]"), "") // حذف التشكيل
        if (t in yes) return Cmd.Yes
        if (t in no) return Cmd.No
        (sendA.find(t) ?: sendB.find(t))?.let { return Cmd.WhatsApp(it.groupValues[1], it.groupValues[2]) }
        tap.find(t)?.let { return Cmd.Tap(it.groupValues[2], it.groupValues[1].isNotEmpty()) }
        type.find(t)?.let { return Cmd.Type(it.groupValues[1]) }
        if (del.matches(t)) return Cmd.Delete(t.contains("للجميع"))
        when {
            Regex("^(?:[اأإآ]نزل|نزل|تحت|لتحت|مرر لتحت)$").matches(t) -> return Cmd.Scroll(true)
            Regex("^(?:[اأإآ]طلع|طلع|فوق|لفوق|مرر لفوق)$").matches(t) -> return Cmd.Scroll(false)
            Regex("^(?:[اأإآ]رجع|رجوع|للخلف)$").matches(t) -> return Cmd.Global(A11y.GLOBAL_ACTION_BACK)
            t.contains("الرئيسي") || t == "هوم" -> return Cmd.Global(A11y.GLOBAL_ACTION_HOME)
            Regex("[اأإآ]خير|المهام").containsMatchIn(t) -> return Cmd.Global(A11y.GLOBAL_ACTION_RECENTS)
            t.contains("شعار") -> return Cmd.Global(A11y.GLOBAL_ACTION_NOTIFICATIONS)
        }
        open.find(t)?.let { return Cmd.OpenApp(it.groupValues[1]) }
        return Cmd.Unknown
    }
}
