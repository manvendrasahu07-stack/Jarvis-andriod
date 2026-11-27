package com.jarvis.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The brain. Talks to the Anthropic Messages API directly and runs the tool loop:
 * Claude asks for a tool, we run it on the phone, we send the result back, until Claude answers.
 */
class ClaudeClient(private val store: SecureStore) {

    class ApiException(message: String) : Exception(message)

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    /**
     * [messages] is the API message list ending on the user's turn; assistant and tool turns are appended to it.
     * Returns the final spoken-style answer.
     */
    suspend fun chat(
        messages: JSONArray,
        system: String,
        tools: JSONArray,
        runTool: suspend (String, JSONObject) -> String
    ): String = withContext(Dispatchers.IO) {
        var answer = ""
        for (round in 0 until MAX_ROUNDS) {
            val body = JSONObject()
                .put("model", store.model)
                .put("max_tokens", 1024)
                .put("system", system)
                .put("messages", messages)
                .put("tools", tools)
            val resp = post(body)
            val content = resp.getJSONArray("content")
            messages.put(JSONObject().put("role", "assistant").put("content", content))

            val text = StringBuilder()
            val results = JSONArray()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                when (block.optString("type")) {
                    "text" -> text.append(block.optString("text"))
                    "tool_use" -> {
                        val output = runTool(block.getString("name"), block.optJSONObject("input") ?: JSONObject())
                        results.put(
                            JSONObject()
                                .put("type", "tool_result")
                                .put("tool_use_id", block.getString("id"))
                                .put("content", output)
                        )
                    }
                }
            }
            if (text.isNotBlank()) answer = text.toString().trim()

            when (resp.optString("stop_reason")) {
                "tool_use" -> messages.put(JSONObject().put("role", "user").put("content", results))
                "pause_turn" -> { /* server-side tool (web search) paused; send the same turn back to continue */ }
                else -> return@withContext answer
            }
        }
        answer
    }

    private fun post(body: JSONObject): JSONObject {
        if (store.apiKey.isBlank()) {
            throw ApiException("There is no API key yet. Open Settings and paste your Anthropic API key.")
        }
        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", store.apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ApiException(explain(r.code, raw))
            return JSONObject(raw)
        }
    }

    private fun explain(code: Int, raw: String): String {
        val detail = try {
            JSONObject(raw).getJSONObject("error").optString("message")
        } catch (e: Exception) {
            ""
        }
        return when {
            code == 401 -> "The API key was rejected. Check it in Settings."
            code == 403 -> "This API key is not allowed to do that. $detail"
            code == 429 -> "Too many requests, or the usage limit was reached. Try again shortly."
            code >= 500 -> "The AI service is busy. Try again in a moment."
            detail.contains("web_search", ignoreCase = true) ->
                "Web search is not enabled for this API account. Turn it off in Settings, or enable it in the Anthropic Console."
            detail.contains("model", ignoreCase = true) -> "The selected model was not accepted: $detail"
            else -> "The request failed ($code). $detail"
        }
    }

    companion object {
        private const val MAX_ROUNDS = 8
    }
}
