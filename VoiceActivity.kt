package com.example.voicecontrol

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/** نافذة شفافة تستمع لأمرك ثم تغلق نفسها وتترك التنفيذ لـ ControlService. */
class VoiceActivity : Activity() {
    private lateinit var status: TextView
    private var recognizer: SpeechRecognizer? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        status = TextView(this).apply {
            text = "…"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setBackgroundColor(0xB3000000.toInt()); setOnClickListener { finish() }
        }
        setContentView(status)
        val perms = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS)
        if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) requestPermissions(perms, 1)
        else listen()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen() else finish()
    }

    private fun listen() {
        if (ControlService.instance == null) {
            toast("فعّل خدمة «مساعد الصوت» من إمكانية الوصول ثم ارجع")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); finish(); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("التعرّف على الصوت غير متاح"); finish(); return }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { status.text = "تكلّم الآن…" }
                override fun onResults(res: Bundle?) {
                    handle(res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                }
                override fun onError(error: Int) { toast("لم أسمعك، حاول مرة أخرى"); finish() }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            r.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA") // غيّرها للهجتك: ar-EG, ar-AE ...
            )
        }
    }

    private fun handle(text: String?) {
        val svc = ControlService.instance
        if (text.isNullOrBlank() || svc == null) { finish(); return }
        status.text = text
        // فتح التطبيقات يتم هنا (النافذة ظاهرة)، والضغط والكتابة تنفّذها الخدمة بعد إغلاق هذه النافذة
        when (val c = CommandParser.parse(text)) {
            is Cmd.OpenApp -> svc.speak(if (openApp(c.name)) "تم" else "لم أجد تطبيق ${c.name}")
            is Cmd.WhatsApp -> svc.speak(sendWhatsApp(c, svc))
            else -> svc.submit(c)
        }
        finish()
    }

    private fun openApp(name: String): Boolean {
        val key = CommandParser.appKey(name).lowercase()
        val alias = CommandParser.alias(key)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val app = packageManager.queryIntentActivities(launcher, 0).firstOrNull {
            val label = it.loadLabel(packageManager).toString().lowercase().replace(" ", "")
            label.contains(key) || (alias != null && label.contains(alias))
        } ?: return false
        startActivity(packageManager.getLaunchIntentForPackage(app.activityInfo.packageName) ?: return false)
        return true
    }

    private fun sendWhatsApp(c: Cmd.WhatsApp, svc: ControlService): String {
        // "لؤي" قد تُفهم "ل" + "ؤي"، لذلك نجرّب الاسم بالحرفين
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return "أعطني صلاحية جهات الاتصال أولًا"
        val number = findNumber(c.contact) ?: findNumber("ل" + c.contact)
            ?: return "لم أجد ${c.contact} في جهات الاتصال"
        return try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=" + Uri.encode(c.text)))
                    .setPackage("com.whatsapp")
            )
            svc.pressSendWhenReady()
            "جارٍ إرسال الرسالة إلى ${c.contact}"
        } catch (e: Exception) {
            "واتساب غير مثبّت"
        }
    }

    /** مطابقة تامة للاسم أولًا، وإلا أول اسم يحتويه. */
    private fun findNumber(name: String): String? {
        val rows = mutableListOf<Pair<String, String>>()
        contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            "${Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null
        )?.use { while (it.moveToNext()) rows += it.getString(0) to it.getString(1) }
        val raw = (rows.firstOrNull { it.first == name } ?: rows.firstOrNull())?.second ?: return null
        val country = getSystemService(TelephonyManager::class.java)?.simCountryIso.orEmpty()
            .ifBlank { Locale.getDefault().country }.uppercase()
        return (PhoneNumberUtils.formatNumberToE164(raw, country) ?: raw).filter { it.isDigit() }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    override fun onDestroy() { recognizer?.destroy(); super.onDestroy() }
}
