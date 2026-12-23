package com.magmaslime.promptlauncher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ClaudeError(message: String) : Exception(message)

/** [layout] is null when Claude only answered in words. */
class Answer(val layout: Layout?, val message: String)

/** One prompt to the Claude Messages API. Blocking; run it off the main thread. */
class ClaudeClient(
    private val key: String,
    private val model: String,
    private val endpoint: String = "https://api.anthropic.com/v1/messages",
) {
    @Volatile private var open: HttpURLConnection? = null
    @Volatile var cancelled = false
        private set

    fun cancel() {
        cancelled = true
        open?.disconnect()
    }

    fun ask(request: String, known: Set<String>): Answer {
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", request))
        for (attempt in 1..TRIES) {
            val reply = post(messages)
            val content = reply.optJSONArray("content") ?: JSONArray()
            val blocks = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            val words = blocks.filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }.trim()

            when (val stop = reply.optString("stop_reason")) {
                "tool_use" -> Unit
                "end_turn" -> return Answer(null, words.ifEmpty { "Claude didn't suggest a change. Try saying it another way." })
                "max_tokens" -> throw ClaudeError("The new layout was too long to finish. Try a smaller change.")
                "refusal" -> throw ClaudeError("Claude declined this request. Try wording it differently.")
                else -> throw ClaudeError("Claude stopped early ($stop). Try again.")
            }

            val call = blocks.firstOrNull { it.optString("type") == "tool_use" && it.optString("name") == "set_layout" }
                ?: throw ClaudeError("Claude's reply had no layout. Try again.")
            val input = call.optJSONObject("input") ?: JSONObject()
            val json = input.optJSONObject("layout")
            val parsed = json?.let { Layout.parse(it, known) }
            val problems = parsed?.problems ?: listOf("layout: missing or not an object")

            if (parsed != null && (problems.isEmpty() || attempt == TRIES)) {
                val note = if (problems.isEmpty()) "" else "\n(${problems.size} small thing(s) didn't fit and were moved or left out.)"
                return Answer(parsed.layout, input.optString("summary").ifEmpty { words }.ifEmpty { "Done." } + note)
            }
            // Let Claude see what was wrong and fix it itself.
            messages.put(JSONObject().put("role", "assistant").put("content", content))
            messages.put(
                JSONObject().put("role", "user").put(
                    "content",
                    JSONArray().put(
                        JSONObject().put("type", "tool_result").put("tool_use_id", call.optString("id"))
                            .put("is_error", true)
                            .put("content", "Not applied. Fix these and call set_layout again:\n" + problems.take(40).joinToString("\n")),
                    ),
                ),
            )
        }
        throw ClaudeError("Claude couldn't produce a working layout. Try again.")
    }

    private fun post(messages: JSONArray): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 16000)
            .put("system", Prompt.system)
            .put("tools", JSONArray().put(Prompt.tool))
            .put("tool_choice", JSONObject().put("type", "auto").put("disable_parallel_tool_use", true))
            .put("output_config", JSONObject().put("effort", "medium"))
            .put("messages", messages)
        // If a safety check declines the request, another model answers it. Haiku has no such option.
        val fallback = !model.contains("haiku")
        if (fallback) body.put("fallbacks", "default")

        if (cancelled) throw ClaudeError("Cancelled.")
        val c = URL(endpoint).openConnection() as HttpURLConnection
        open = c
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 300_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-api-key", key)
            c.setRequestProperty("anthropic-version", "2026-10-21")
            if (fallback) c.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw ClaudeError(explain(code, text))
            return JSONObject(text)
        } catch (e: IOException) {
            throw ClaudeError(if (cancelled) "Cancelled." else "Couldn't reach Claude. Check your internet connection.")
        } catch (e: JSONException) {
            throw ClaudeError("Claude's reply couldn't be read. Try again.")
        } finally {
            open = null
            c.disconnect()
        }
    }

    private fun explain(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: JSONException) {
            ""
        }
        return when (code) {
            401 -> "The API key wasn't accepted. Check it in Settings."
            429 -> "Too many requests right now. Wait a minute and try again."
            529, 500, 502, 503, 504 -> "Claude is busy right now. Try again in a moment."
            else -> "Claude returned an error ($code). $detail".trim()
        }
    }

    private companion object {
        const val TRIES = 3
    }
}
