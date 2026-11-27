package com.jarvis.assistant

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.view.KeyEvent
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

data class DeviceStatus(
    val battery: Int,
    val charging: Boolean,
    val ramUsedPct: Int,
    val ramFreeGb: Double,
    val storageFreeGb: Double,
    val network: String
)

/**
 * Everything JARVIS can actually do on the phone. Each tool is described to Claude in [definitions]
 * and executed in [run]. Tools that change stored data or draft messages ask the user first via `confirm`.
 */
class DeviceTools(private val ctx: Context, private val memory: MemoryStore) {

    // ---------- live status (also drives the status panel) ----------

    fun readStatus(): DeviceStatus {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val st = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1

        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        val usedPct = if (mi.totalMem > 0) (100 - mi.availMem * 100 / mi.totalMem).toInt() else 0

        val storage = StatFs(Environment.getDataDirectory().path).availableBytes / 1e9

        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val net = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
            else -> "Online"
        }
        return DeviceStatus(pct, charging, usedPct, mi.availMem / 1e9, storage, net)
    }

    private fun describeStatus(): String {
        val s = readStatus()
        return "Battery ${s.battery}%${if (s.charging) " (charging)" else ""}; " +
            "memory ${s.ramUsedPct}% used, ${String.format(Locale.US, "%.1f", s.ramFreeGb)} GB free; " +
            "storage ${String.format(Locale.US, "%.1f", s.storageFreeGb)} GB free; network ${s.network}. " +
            "CPU usage is not available to Android apps."
    }

    // ---------- tool schemas sent to Claude ----------

    private fun tool(name: String, description: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()) =
        JSONObject().put("name", name).put("description", description).put(
            "input_schema",
            JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required))
        )

    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)
    private fun bool(desc: String) = JSONObject().put("type", "boolean").put("description", desc)

    fun definitions(): JSONArray = JSONArray().apply {
        put(tool("get_device_status", "Read the phone's battery level, charging state, memory use, free storage and network type."))
        put(tool("open_app", "Open an installed app by its name, for example Spotify or Camera.",
            JSONObject().put("name", str("App name as shown on the phone")), listOf("name")))
        put(tool("open_url", "Open a web page (http or https) in the phone's browser. To search the web for the user to read, open a Google search URL.",
            JSONObject().put("url", str("Full https URL")), listOf("url")))
        put(tool("set_timer", "Start a countdown timer in the phone's clock app.",
            JSONObject().put("seconds", num("Length in seconds, 1 to 86400")).put("label", str("Short label")), listOf("seconds")))
        put(tool("set_alarm", "Set an alarm in the phone's clock app for a time of day (24-hour clock). Also use this for reminders at a clock time.",
            JSONObject().put("hour", num("0 to 23")).put("minute", num("0 to 59")).put("label", str("Short label")), listOf("hour", "minute")))
        put(tool("media_control", "Control whatever media app is currently playing.",
            JSONObject().put("action", str("One of: play_pause, next, previous, stop").put("enum", JSONArray(listOf("play_pause", "next", "previous", "stop")))),
            listOf("action")))
        put(tool("set_volume", "Set the media volume to a percentage.",
            JSONObject().put("percent", num("0 to 100")), listOf("percent")))
        put(tool("change_volume", "Turn the media volume up or down one step.",
            JSONObject().put("direction", str("up or down").put("enum", JSONArray(listOf("up", "down")))), listOf("direction")))
        put(tool("flashlight", "Turn the phone's flashlight on or off.",
            JSONObject().put("on", bool("true for on, false for off")), listOf("on")))
        put(tool("dial_number", "Open the phone dialer with a number filled in. The user presses call themselves.",
            JSONObject().put("number", str("Phone number")), listOf("number")))
        put(tool("draft_text_message", "Open the messaging app with a text message prepared. The user must approve and press send themselves.",
            JSONObject().put("number", str("Phone number")).put("text", str("Message text")), listOf("number", "text")))
        put(tool("remember", "Save a lasting fact about the user (a preference, routine or name). The user is asked to approve. Never save passwords or secrets.",
            JSONObject().put("fact", str("The fact, in one short sentence")), listOf("fact")))
        put(tool("forget", "Delete saved facts that contain the given text. The user is asked to approve.",
            JSONObject().put("text", str("Text to match")), listOf("text")))
    }

    // ---------- execution ----------

    suspend fun run(name: String, a: JSONObject, confirm: suspend (String) -> Boolean): String {
        return try {
            when (name) {
                "get_device_status" -> describeStatus()
                "open_app" -> openApp(a.getString("name"))
                "open_url" -> openUrl(a.getString("url"))
                "set_timer" -> setTimer(a.getInt("seconds"), a.optString("label", "Timer"))
                "set_alarm" -> setAlarm(a.getInt("hour"), a.getInt("minute"), a.optString("label", "Alarm"))
                "media_control" -> media(a.getString("action"))
                "set_volume" -> setVolume(a.getInt("percent"))
                "change_volume" -> changeVolume(a.getString("direction"))
                "flashlight" -> flashlight(a.getBoolean("on"))
                "dial_number" -> dial(a.getString("number"))
                "draft_text_message" -> {
                    val number = a.getString("number")
                    val text = a.getString("text")
                    if (confirm("Prepare a text to $number saying:\n\"$text\"\n\nYou will still need to press send.")) {
                        draftSms(number, text)
                    } else {
                        "The user declined. Nothing was prepared."
                    }
                }
                "remember" -> {
                    val fact = a.getString("fact")
                    if (confirm("Remember this?\n\"$fact\"")) {
                        memory.add(fact)
                        "Saved."
                    } else {
                        "The user declined. Nothing was saved."
                    }
                }
                "forget" -> {
                    val text = a.getString("text")
                    if (confirm("Delete saved facts containing \"$text\"?")) {
                        "Deleted ${memory.removeMatching(text)} saved fact(s)."
                    } else {
                        "The user declined. Nothing was deleted."
                    }
                }
                else -> "Unknown tool: $name"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "That failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    private fun openApp(query: String): String {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val q = query.trim().lowercase()
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: return "No installed app matches \"$query\"."
        val intent = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return "That app cannot be launched."
        launch(intent)
        return "Opened ${hit.loadLabel(pm)}."
    }

    private fun openUrl(url: String): String {
        val uri = Uri.parse(url.trim())
        if (uri.scheme != "https" && uri.scheme != "http") return "Only http and https links can be opened."
        launch(Intent(Intent.ACTION_VIEW, uri))
        return "Opened the link in the browser."
    }

    private fun setTimer(seconds: Int, label: String): String {
        if (seconds !in 1..86400) return "Seconds must be between 1 and 86400."
        launch(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        return "Timer started for $seconds seconds."
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): String {
        if (hour !in 0..23 || minute !in 0..59) return "That is not a valid time."
        launch(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        return "Alarm set for ${String.format(Locale.US, "%02d:%02d", hour, minute)}."
    }

    private fun audio() = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun media(action: String): String {
        val code = when (action) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return "Unknown media action."
        }
        val am = audio()
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Sent $action to the active media app. This only works if a media app is currently active."
    }

    private fun setVolume(percent: Int): String {
        val am = audio()
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val p = percent.coerceIn(0, 100)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (p * max / 100f).roundToInt(), 0)
        return "Media volume set to $p%."
    }

    private fun changeVolume(direction: String): String {
        val dir = if (direction == "down") AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE
        audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
        return "Volume turned $direction one step."
    }

    private fun flashlight(on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "This device has no flashlight."
        cm.setTorchMode(id, on)
        return "Flashlight turned ${if (on) "on" else "off"}."
    }

    private fun dial(number: String): String {
        val digits = number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (digits.isEmpty()) return "That is not a phone number."
        launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(digits))))
        return "Dialer opened with $digits. The user must press call."
    }

    private fun draftSms(number: String, text: String): String {
        val digits = number.filter { it.isDigit() || it == '+' }
        if (digits.isEmpty()) return "That is not a phone number."
        launch(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$digits")).putExtra("sms_body", text))
        return "Message prepared in the messaging app. The user must press send."
    }
}
