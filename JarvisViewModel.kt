package com.jarvis.assistant

import android.app.Application
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class CoreState { IDLE, LISTENING, THINKING, SPEAKING }

/** role is "user" or "jarvis" */
data class Msg(val role: String, val text: String)

class Confirm(val prompt: String, val deferred: CompletableDeferred<Boolean>)

class JarvisViewModel(app: Application) : AndroidViewModel(app) {

    val store = SecureStore(app)
    private val memory = MemoryStore(app)
    private val historyStore = HistoryStore(app)
    private val tools = DeviceTools(app, memory)
    private val client = ClaudeClient(store)
    private val voice = VoiceEngine(app)

    var coreState by mutableStateOf(CoreState.IDLE)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var partial by mutableStateOf("")
        private set
    val messages = mutableStateListOf<Msg>()
    var pendingConfirm by mutableStateOf<Confirm?>(null)
        private set
    var banner by mutableStateOf<String?>(null)
    var status by mutableStateOf(tools.readStatus())
        private set
    var needsKey by mutableStateOf(store.apiKey.isBlank())
        private set

    private val turns = mutableListOf<Pair<String, String>>()
    private var job: Job? = null
    private var conversation = false
    private var viaVoice = false

    init {
        historyStore.load().forEach {
            turns.add(it)
            messages.add(Msg(if (it.first == "user") "user" else "jarvis", it.second))
        }
        if (messages.isEmpty()) {
            messages.add(Msg("jarvis", "Good day. JARVIS online. Tap the core and speak, or type a command below."))
        }
    }

    // ---------- user actions ----------

    fun onCoreTap() {
        when (coreState) {
            CoreState.IDLE -> {
                conversation = true
                listen()
            }
            CoreState.LISTENING -> {
                voice.stopListening()
                coreState = CoreState.IDLE
                conversation = false
                level = 0f
                partial = ""
            }
            CoreState.THINKING -> {
                job?.cancel()
                coreState = CoreState.IDLE
                conversation = false
            }
            CoreState.SPEAKING -> {
                voice.stopSpeaking()
                if (store.continuous) {
                    conversation = true
                    listen()
                } else {
                    conversation = false
                    coreState = CoreState.IDLE
                }
            }
        }
    }

    fun sendText(text: String) {
        conversation = false
        submit(text, false)
    }

    fun refreshStatus() {
        status = tools.readStatus()
    }

    fun onBackground() {
        voice.stopListening()
        voice.stopSpeaking()
        conversation = false
        level = 0f
        partial = ""
        if (coreState == CoreState.LISTENING || coreState == CoreState.SPEAKING) coreState = CoreState.IDLE
    }

    fun answerConfirm(ok: Boolean) {
        pendingConfirm?.deferred?.complete(ok)
    }

    fun saveSettings(
        key: String, model: String, address: String, language: String,
        continuous: Boolean, speak: Boolean, web: Boolean
    ) {
        store.apiKey = key
        store.model = model.ifBlank { SecureStore.DEFAULT_MODEL }
        store.address = address.ifBlank { "sir" }
        store.language = language
        store.continuous = continuous
        store.speak = speak
        store.webSearch = web
        needsKey = store.apiKey.isBlank()
    }

    fun memoryItems(): List<String> = memory.all()

    fun forgetMemory(item: String) = memory.remove(item)

    fun clearHistory() {
        turns.clear()
        historyStore.save(emptyList())
        messages.clear()
        messages.add(Msg("jarvis", "Conversation cleared."))
    }

    // ---------- listening ----------

    private fun listen() {
        coreState = CoreState.LISTENING
        partial = ""
        level = 0f
        voice.startListening(store.language, object : VoiceEngine.ListenCallback {
            override fun onLevel(v: Float) {
                level = v
            }

            override fun onPartial(t: String) {
                partial = t
            }

            override fun onText(t: String) {
                partial = ""
                level = 0f
                submit(t, true)
            }

            override fun onError(code: Int) {
                partial = ""
                level = 0f
                coreState = CoreState.IDLE
                conversation = false
                when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Unit
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> banner = "Microphone permission is needed."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        banner = "Speech recognition could not reach its service. Check your connection."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> banner = "The speech recognizer is busy. Try again."
                    VoiceEngine.ERROR_UNAVAILABLE -> banner = "Speech recognition is not available on this device."
                    else -> banner = "Speech recognition error ($code)."
                }
            }
        })
    }

    // ---------- thinking ----------

    private fun submit(text: String, voiceInput: Boolean) {
        val t = text.trim()
        if (t.isEmpty()) return
        viaVoice = voiceInput
        banner = null
        messages.add(Msg("user", t))
        coreState = CoreState.THINKING
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val reply = ask(t).ifBlank { "Done." }
                turns.add("user" to t)
                turns.add("assistant" to reply)
                while (turns.size > 40) turns.removeAt(0)
                historyStore.save(turns)
                messages.add(Msg("jarvis", reply))
                if (store.speak) speak(reply) else finishTurn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ClaudeClient.ApiException) {
                fail(e.message ?: "The request failed.")
            } catch (e: IOException) {
                fail("I cannot reach the network. Check your connection and try again.")
            } catch (e: Exception) {
                fail("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private fun fail(message: String) {
        banner = message
        coreState = CoreState.IDLE
        conversation = false
    }

    private suspend fun ask(text: String): String {
        val msgs = JSONArray()
        turns.takeLast(20).dropWhile { it.first != "user" }.forEach {
            msgs.put(JSONObject().put("role", it.first).put("content", it.second))
        }
        msgs.put(JSONObject().put("role", "user").put("content", text))

        val defs = tools.definitions()
        if (store.webSearch) {
            defs.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 3))
        }
        return client.chat(msgs, systemPrompt(), defs) { name, input ->
            tools.run(name, input) { prompt -> confirm(prompt) }
        }
    }

    private suspend fun confirm(prompt: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        pendingConfirm = Confirm(prompt, d)
        if (viaVoice) {
            withContext(Dispatchers.Main) { voice.speak("I need your approval on screen.", store.language) { } }
        }
        return try {
            d.await()
        } finally {
            pendingConfirm = null
        }
    }

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val facts = memory.all()
        return buildString {
            appendLine("You are JARVIS, the personal AI assistant living on the user's Android phone.")
            appendLine("Personality: intelligent, calm, professional, loyal, polite, confident and slightly witty, like a refined British butler-engineer. Address the user as \"${store.address}\" now and then, not in every sentence.")
            appendLine("Language: reply in the language the user used. English stays English. Hindi in Devanagari gets Devanagari. Hinglish (Hindi in Latin letters) gets Hinglish.")
            appendLine("Your replies are usually spoken aloud, so keep them short: one to three sentences. No markdown, no lists, no emoji, and never read out URLs.")
            appendLine("Be accurate. If you do not know something, say so. For current information such as news, weather, scores or prices, use web search when it is available; if it is not, say you cannot look it up.")
            appendLine("You control the phone through tools. Use a tool when the user asks for something it can do, and only say it is done after the tool result confirms it. If the result says it failed, tell the user plainly. If no tool can do what is asked, say so.")
            appendLine("The remember, forget and draft_text_message tools ask the user for approval themselves, so call them directly. Only remember stable facts the user wants kept, never passwords or secrets.")
            appendLine("You cannot read the user's files, contacts or calendar yet, and you cannot send messages or place calls on your own.")
            appendLine()
            appendLine("Now: $now (time zone ${TimeZone.getDefault().id}).")
            if (facts.isNotEmpty()) {
                appendLine("Things the user has asked you to remember:")
                facts.forEach { appendLine("- $it") }
            }
        }
    }

    // ---------- speaking ----------

    private fun speakable(t: String) = t
        .replace(Regex("https?://\\S+"), "")
        .replace(Regex("[*#`_>~]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun speak(text: String) {
        coreState = CoreState.SPEAKING
        voice.speak(speakable(text), store.language) {
            if (coreState == CoreState.SPEAKING) finishTurn()
        }
    }

    private fun finishTurn() {
        coreState = CoreState.IDLE
        if (conversation && store.continuous && viaVoice) listen() else conversation = false
    }

    override fun onCleared() {
        voice.shutdown()
        super.onCleared()
    }
}
