package com.zorvex.assistant.commands

import android.accessibilityservice.AccessibilityService
import com.zorvex.assistant.device.DeviceControlManager
import com.zorvex.assistant.service.ZorvexPhoneControlAccessibilityService
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LocalCommandRouter(private val device: DeviceControlManager) {

    fun pickBestAlternative(alternatives: List<String>): String {
        val cleaned = alternatives.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return ""
        val commandHints = Regex(
            "\\b(torch|flashlight|wifi|wi-fi|settings|youtube|instagram|chrome|battery|time|samay|shomoy|volume|awaaz|awaz|timer|alarm)\\b",
            RegexOption.IGNORE_CASE
        )
        return cleaned.maxByOrNull { candidate ->
            val norm = normalizeMultilingualText(candidate)
            var score = 0
            if (commandHints.containsMatchIn(norm)) score += 20
            if (commandHints.containsMatchIn(candidate)) score += 8
            if (norm.split(Regex("\\s+")).size >= 2) score += 3
            score
        } ?: cleaned.first()
    }

    fun normalizeMultilingualText(rawInput: String): String {
        var text = stripWakePrefix(rawInput).trim()
        val replacements = listOf(
            Regex("टॉर्च|फ्लैशलाइट|टॉच|টর্চ|ফ্ল্যাশলাইট") to "torch",
            Regex("वाइ-?फाई|वाईफाई|ওয়াই-?ফাই|ওয়াইফাই|\\bwi\\s+fi\\b|\\bwhy\\s+fi\\b", RegexOption.IGNORE_CASE) to "wifi",
            Regex("सेटिंग्स|सेटिंग|সেটিংস|সেটিং") to "settings",
            Regex("बैटरी|ব্যাটারি") to "battery",
            Regex("समय|वक्त|टाइम|সময়|কটা বাজে") to "time",
            Regex("वॉल्यूम|आवाज़|आवाज|ভলিউম|আওয়াজ|সাউন্ড") to "volume",
            Regex("बढ़ाओ|तेज करो|বাড়াও|বাড়িয়ে দাও") to "badhao",
            Regex("कम करो|घटाओ|কমাও|কমিয়ে দাও") to "kam karo",
            Regex("बंद करो|অফ করো|বন্ধ করো") to "band karo",
            Regex("चालू करो|ऑन करो|জ্বালাও|অন করো") to "on karo",
            Regex("खोलो|খুলো|খোলো") to "kholo",
            Regex("यूट्यूब|ইউটিউব") to "youtube",
            Regex("इंस्टाग्राम|ইনস্টাগ্রাম|\\binsta\\b", RegexOption.IGNORE_CASE) to "instagram",
            Regex("क्रोम|ক্রোম") to "chrome",
            Regex("व्हाट्सएप|হোয়াটসঅ্যাপ") to "whatsapp",
            Regex("\\b(tourch|torture|torque)\\b", RegexOption.IGNORE_CASE) to "torch",
            Regex("\\bflash\\s*on\\b", RegexOption.IGNORE_CASE) to "flashlight on",
            Regex("\\bflash\\s*off\\b", RegexOption.IGNORE_CASE) to "flashlight off"
        )
        for ((pattern, replacement) in replacements) {
            text = text.replace(pattern, " $replacement ")
        }
        return text.replace(Regex("\\s+"), " ").trim()
    }

    fun detectLanguage(input: String): String {
        if (Regex("[\\u0980-\\u09FF]").containsMatchIn(input)) return "bn-IN"
        if (Regex("[\\u0900-\\u097F]").containsMatchIn(input)) return "hi-IN"
        val lower = input.lowercase(Locale.ROOT)
        if (Regex("\\b(koro|khulo|bondho|koto|barao|komao|shomoy|somoy|amar|tumi)\\b").containsMatchIn(lower)) {
            return "bn-IN"
        }
        if (Regex("\\b(karo|kholo|band|kitna|badhao|kam|baje|samay|waqt|kya|hua|hai|hain|zara)\\b").containsMatchIn(lower)) {
            return "hi-IN"
        }
        return "en-IN"
    }

    fun isUnclear(rawInput: String, confidence: Float): Boolean {
        val cleaned = stripWakePrefix(rawInput).trim()
        if (cleaned.length < 2) return true
        val words = cleaned.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size == 1 && words.first() in FILLER_WORDS) return true
        if (confidence > 0f && confidence < 0.38f) return true
        return false
    }

    fun tryExecute(rawInput: String, confidence: Float = 1.0f, confirmed: Boolean = false): JSONObject? {
        if (isUnclear(rawInput, confidence)) {
            return JSONObject().apply {
                put("ok", false)
                put("unclear", true)
                put("message", "Awaaz clear nahi thi (\"${rawInput.trim()}\"). Kripya saaf dobara bolein.")
                put("actionName", "Ignored unclear speech")
            }
        }

        val normalized = normalizeMultilingualText(rawInput)
        val cleaned = stripWakePrefix(rawInput).trim()
        val lower = normalized.lowercase(Locale.ROOT)
        val lang = detectLanguage(rawInput)
        val isBorderline = confidence > 0f && confidence < 0.68f && !confirmed

        if (lower == "stop" || lower == "cancel" || lower == "ruko" || lower == "thamo" || lower.contains("stop zorvex")) {
            return response(true, "Stopped.", "Stopped active assistant action", lang)
        }

        if (Regex("\\b(wifi|wi-fi)\\b").containsMatchIn(lower) &&
            (Regex("\\b(setting|settings|kholo|khulo|open|dikhao|launch|menu|panel)\\b").containsMatchIn(lower) || lower == "wifi" || lower == "wi-fi")
        ) {
            if (isBorderline) {
                return confirmNeeded(rawInput, "Open Wi-Fi Settings", lang)
            }
            val res = device.openWifiSettings()
            return response(res.optBoolean("ok"), res.optString("message"), "Open Wi-Fi Settings", lang)
        }

        if (Regex("\\bsettings?\\b").containsMatchIn(lower) &&
            !Regex("\\b(zorvex|app)\\s+settings?\\b").containsMatchIn(lower) &&
            Regex("\\b(kholo|khulo|open|koro|karo|dikhao|launch|jao|start)\\b").containsMatchIn(lower)
        ) {
            if (isBorderline) {
                return confirmNeeded(rawInput, "Open Android System Settings", lang)
            }
            val res = device.openDeviceSettings()
            return response(res.optBoolean("ok"), res.optString("message"), "Open Device Settings", lang)
        }

        if (Regex("\\b(torch|flashlight|flash light|flash)\\b").containsMatchIn(lower)) {
            val explicitOff = Regex("\\b(off|band|bandh|bondho|close|disable|bujhao)\\b").containsMatchIn(lower)
            val explicitOn = Regex("\\b(on|chalu|jalao|jolo|enable|open|koro|start)\\b").containsMatchIn(lower) && !explicitOff
            if ((isBorderline || (!explicitOn && !explicitOff)) && !confirmed) {
                return confirmNeeded(rawInput, "Toggle Flashlight", lang)
            }
            val res = device.toggleTorch(!explicitOff)
            return response(res.optBoolean("ok"), res.optString("message"), "Flashlight control", lang, res.optString("needsPermission"))
        }

        if (Regex("\\b(battery|charge|charging|bettery)\\b").containsMatchIn(lower)) {
            val res = device.getBatteryInfo()
            return response(res.optBoolean("ok"), res.optString("statusText", res.optString("message")), "Checked battery", lang)
        }

        if (Regex("\\b(time|baje|samay|shomoy|somoy|waqt|date|tarikh|kota)\\b").containsMatchIn(lower)) {
            val now = Date()
            val timeStr = SimpleDateFormat("hh:mm a", Locale("en", "IN")).format(now)
            val dateStr = SimpleDateFormat("EEE, dd MMM yyyy", Locale("en", "IN")).format(now)
            val msg = if (lang == "bn-IN") "Ekhon $timeStr baje ($dateStr)." else "Abhi $timeStr baje hain ($dateStr)."
            return response(true, msg, "Checked time & date", lang)
        }

        if (Regex("\\b(volume|awaaz|awaz|sound|mute|unmute)\\b").containsMatchIn(lower)) {
            val dir = when {
                lower.contains("unmute") -> "unmute"
                lower.contains("mute") || lower.contains("silent") -> "mute"
                Regex("\\b(down|kam|kom|komao|low|decrease|reduce|ghatao)\\b").containsMatchIn(lower) -> "down"
                else -> "up"
            }
            if (isBorderline) {
                return confirmNeeded(rawInput, "Volume $dir", lang)
            }
            val res = device.adjustVolume(dir)
            return response(res.optBoolean("ok"), res.optString("message"), "Volume ($dir)", lang)
        }

        val timerRegex = Regex("(\\d+)\\s*(second|sec|minute|min|hour|hr|ghanta|ghante|minat)")
        val timerMatch = timerRegex.find(lower)
        if (lower.contains("timer") && timerMatch != null) {
            val value = timerMatch.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
            val unit = timerMatch.groupValues[2]
            val seconds = when {
                unit.startsWith("hour") || unit.startsWith("hr") || unit.startsWith("ghant") -> value * 3600
                unit.startsWith("min") -> value * 60
                else -> value
            }
            val res = device.setTimer(seconds, "$value $unit timer")
            return response(res.optBoolean("ok"), res.optString("message"), "Timer set", lang)
        }

        if (Regex("\\b(scroll\\s+down|neeche\\s+scroll|niche\\s+scroll|scroll\\s+neeche)\\b").containsMatchIn(lower)) {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.scrollCurrentScreen(down = true)
            return response(ok, if (ok) "Scrolled down." else "Cannot scroll down on this screen.", "Scroll down", lang)
        }

        if (Regex("\\b(scroll\\s+up|upar\\s+scroll|oopar\\s+scroll|scroll\\s+upar)\\b").containsMatchIn(lower)) {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.scrollCurrentScreen(down = false)
            return response(ok, if (ok) "Scrolled up." else "Cannot scroll up on this screen.", "Scroll up", lang)
        }

        if (lower == "go back" || lower == "back jao" || lower == "piche jao") {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.performNavigation(AccessibilityService.GLOBAL_ACTION_BACK)
            return response(ok, if (ok) "Navigated back." else "Could not navigate back.", "Go back", lang)
        }

        if (lower == "go home" || lower == "home screen" || lower == "home jao") {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.performNavigation(AccessibilityService.GLOBAL_ACTION_HOME)
            return response(ok, if (ok) "Returned to Home screen." else "Could not go to Home screen.", "Go home", lang)
        }

        if (lower == "open recents" || lower == "recent apps") {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.performNavigation(AccessibilityService.GLOBAL_ACTION_RECENTS)
            return response(ok, if (ok) "Opened recent apps." else "Could not open recent apps.", "Recent apps", lang)
        }

        if (lower == "open notifications" || lower == "notification panel") {
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val ok = svc.performNavigation(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            return response(ok, if (ok) "Opened notifications shade." else "Could not open notifications.", "Open notifications", lang)
        }

        val tapMatch = Regex("^(?:please\\s+)?(?:tap|click|press)\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (tapMatch != null) {
            val target = tapMatch.groupValues[1].trim()
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val (ok, msg) = svc.tapByText(target)
            return response(ok, msg, "Tap: $target", lang)
        }

        val typeMatch = Regex("^(?:please\\s+)?type\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (typeMatch != null) {
            val txt = typeMatch.groupValues[1].trim()
            val svc = ZorvexPhoneControlAccessibilityService.instance
                ?: return response(false, "Enable Phone control (voice assistant) in Android Accessibility Settings first.", "Phone control required", lang)
            val (ok, msg) = svc.typeIntoFocusedField(txt)
            return response(ok, msg, "Type on screen", lang)
        }

        val openHindi = Regex(
            "^(?:please\\s+|zara\\s+|ektu\\s+)?(.+?)\\s+(?:kholo|khulo|khol\\s+do|chalao|chala\\s+do|open\\s+karo|open\\s+koro|open\\s+kar\\s+do|chalu\\s+karo|chalu\\s+koro)$",
            RegexOption.IGNORE_CASE
        ).find(normalized)
        val openEnglish = Regex("^(?:please\\s+)?(?:open|launch|start)\\s+(.+)$", RegexOption.IGNORE_CASE).find(normalized)
        val appTarget = (openHindi?.groupValues?.get(1) ?: openEnglish?.groupValues?.get(1))
            ?.replace(Regex("\\b(app|application|website|site)\\b", RegexOption.IGNORE_CASE), "")
            ?.trim()
        if (!appTarget.isNullOrBlank() && !appTarget.equals("gemini", ignoreCase = true)) {
            if (isBorderline) {
                return confirmNeeded(rawInput, "Open $appTarget", lang)
            }
            val res = device.openInstalledApp(appTarget)
            return response(res.optBoolean("ok"), res.optString("message"), "Open app: $appTarget", lang)
        }

        return null
    }

    private fun stripWakePrefix(input: String): String {
        return input
            .replace(Regex("^(hey\\s+|ok\\s+|hi\\s+|oi\\s+|arre\\s+)?zorvex[\\s,.:!?-]*", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun confirmNeeded(rawInput: String, interpretedAction: String, lang: String): JSONObject {
        return JSONObject().apply {
            put("ok", true)
            put("needsConfirmation", true)
            put("recognizedText", rawInput.trim())
            put("interpretedAction", interpretedAction)
            put("language", lang)
            put("message", "Recognized \"${rawInput.trim()}\" → $interpretedAction. Confirm before executing.")
            put("actionName", "Confirm: $interpretedAction")
        }
    }

    private fun response(
        ok: Boolean,
        message: String,
        actionName: String,
        language: String = "en-IN",
        needsPermission: String = ""
    ): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("message", message)
            put("actionName", actionName)
            put("language", language)
            if (needsPermission.isNotBlank()) put("needsPermission", needsPermission)
        }
    }

    companion object {
        private val FILLER_WORDS = setOf("uh", "um", "umm", "hm", "hmm", "ah", "eh", "oh", "haan", "ha", "hello", "hey", "hi", "ok", "okay")
    }
}
