package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

// Changing the home screen in words: straight from here with an API key, or by way of the Claude app without one.

fun HomeActivity.askClaude() {
    allApps.close()
    val key = store.apiKey
    val field = EditText(this).apply {
        hint = "e.g. Put the clock at the bottom and make everything green"
        minLines = 2
        maxLines = 6
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }
    val status = TextView(this).apply {
        setPadding(dp(4), dp(8), dp(4), 0)
        text = if (key.isNotEmpty()) "" else "To change the screen from right here, add an API key in Settings. Without one, use the Claude app: " +
            "it opens with your request, then you copy the reply and choose Paste a Layout."
    }
    val dialog = AlertDialog.Builder(this).setTitle("What should change?")
        .setView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(field)
            addView(status)
        })
        .setPositiveButton(if (key.isEmpty()) "Add key" else "Change it", null)
        .setNeutralButton("Claude app", null)
        .setNegativeButton("Close", null)
        .create()
    var client: ClaudeClient? = null
    dialog.setOnDismissListener { client?.cancel() }
    @Suppress("DEPRECATION")
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    dialog.show()
    field.requestFocus()

    /** What was typed, or null with a word about it. */
    fun asked() = field.text.toString().trim().ifEmpty { status.text = "Type what you want first."; null }

    val other = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
    other.setOnClickListener {
        asked()?.let {
            dialog.dismiss()
            handOver(it)
        }
    }
    val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    if (key.isEmpty()) return send.setOnClickListener {
        dialog.dismiss()
        claudeSettings()
    }
    fun waiting(yes: Boolean) {
        send.isEnabled = !yes
        field.isEnabled = !yes
    }
    send.setOnClickListener {
        val ask = asked() ?: return@setOnClickListener
        waiting(true)
        status.text = "Claude is rearranging your screen…"
        val request = Prompt.request(ask, screen, apps.names, mostUsed(), store.recent)
        val known = apps.ids.toSet()
        val c = ClaudeClient(key, store.model).also { client = it }
        thread {
            val result = runCatching { c.ask(request, known) }
            main.post {
                if (c.cancelled || isDestroyed) return@post
                waiting(false)
                val answer = result.getOrElse {
                    status.text = if (it is ClaudeError) it.message else "Something went wrong. Try again."
                    return@post
                }
                status.text = answer.message
                if (answer.layout == null) return@post
                store.recent += ask
                apply(answer.layout)
                field.setText("")
                field.hint = "Anything else?"
                // Undo takes the place of the way to the Claude app until the dialog closes.
                other.text = "Undo"
                other.setOnClickListener { undo(); status.text = "Undone." }
            }
        }
    }
}

private fun HomeActivity.mostUsed() = store.mostUsed().filter { it in apps.ids }

/** No API key needed: sends the request to the Claude app. The answer comes back with the clipboard. */
private fun HomeActivity.handOver(ask: String) {
    val text = Prompt.forChat(ask, screen, apps.names, mostUsed())
    toClipboard("Launcher request", text)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    if (startSafely(Intent(send).setPackage(CLAUDE))) toast("Copy Claude's reply, then hold an empty spot on the home screen, tap ••• and choose Paste a Layout")
    else startSafely(Intent.createChooser(send, "Send to Claude"))
}

/** Takes the layout out of whatever was copied. */
fun HomeActivity.paste() {
    val clip = getSystemService(ClipboardManager::class.java).primaryClip
    val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
    val json = Layout.extractJson(text) ?: return toast("There's no layout on the clipboard. Copy Claude's whole reply first.")
    val parsed = Layout.parse(json, apps.ids)
    apply(parsed.layout)
    toast(if (parsed.problems.isEmpty()) "New layout applied" else "Applied. ${parsed.problems.size} thing(s) didn't fit and were moved or left out.")
}

/** The API key, and which model answers. */
fun HomeActivity.claudeSettings() {
    val key = EditText(this).apply {
        hint = if (store.apiKey.isEmpty()) "Claude API key (sk-ant-…)" else "Key saved. Type here to replace it"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    val models = RadioGroup(this).apply {
        Store.MODELS.forEachIndexed { i, (id, name) ->
            addView(RadioButton(context).apply { this.id = i + 1; text = name; isChecked = id == store.model })
        }
    }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(key)
        addView(TextView(context).apply {
            text = "Get a key at platform.claude.com. It is billed per use, separately from a Claude subscription, and is stored encrypted on this phone. " +
                "Each request sends Anthropic your words, your layout, the names of your installed apps and which ones you open most from here."
            setPadding(dp(4), dp(4), dp(4), dp(12))
        })
        addView(models)
        if (store.apiKey.isNotEmpty()) addView(Button(context).apply {
            text = "Forget the API key"
            setOnClickListener { store.apiKey = ""; toast("Key removed"); visibility = View.GONE }
        })
    }
    AlertDialog.Builder(this).setTitle("Claude")
        .setView(ScrollView(this).apply { addView(box) })
        .setPositiveButton("Save") { _, _ ->
            Store.MODELS.getOrNull(models.checkedRadioButtonId - 1)?.let { store.model = it.first }
            val typed = key.text.toString().trim()
            if (typed.isNotEmpty()) try {
                store.apiKey = typed
            } catch (_: Exception) {
                toast("This phone couldn't store the key safely, so it wasn't saved")
            }
        }
        .setNegativeButton("Close", null).show()
}
