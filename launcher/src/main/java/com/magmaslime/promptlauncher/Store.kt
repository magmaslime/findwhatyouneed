package com.magmaslime.promptlauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.time.LocalDateTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Everything the launcher remembers: the layout, its undo history, the API key and recent requests. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** Null on first run or if the saved text is unreadable. */
    fun layout(): Layout? = read("layout")?.let { Layout.parse(it, null).layout }

    fun save(layout: Layout, undoable: Layout?) {
        val e = prefs.edit().putString("layout", layout.toJson().toString())
        if (undoable != null) {
            val old = history()
            val kept = (maxOf(0, old.length() - 29) until old.length()).map { old.getJSONObject(it) }
            e.putString("history", JSONArray(kept).put(undoable.toJson()).toString())
        }
        e.apply()
    }

    /** Takes the previous layout off the history, or null if there is none. */
    fun undo(): Layout? {
        val h = history()
        if (h.length() == 0) return null
        val last = h.getJSONObject(h.length() - 1)
        h.remove(h.length() - 1)
        prefs.edit().putString("history", h.toString()).putString("layout", last.toString()).apply()
        return Layout.parse(last, null).layout
    }

    /** The [Focus] screen in use; empty for the everyday one. "layout" and "history" always belong to it. */
    val mode: String get() = prefs.getString("mode", "").orEmpty()

    fun layoutOf(id: String): Layout? = if (id == mode) layout() else read("layout@$id")?.let { Layout.parse(it, null).layout }

    /** Puts the screen in use aside, with its undo history, and takes out [id]'s, or [first] if it has never been used. */
    fun switchTo(id: String, first: () -> Layout): Layout {
        val was = mode
        if (id == was) return layout() ?: first()
        val next = layoutOf(id) ?: first()
        prefs.edit()
            .putString("layout@$was", prefs.getString("layout", null)).putString("history@$was", prefs.getString("history", null))
            .putString("layout", next.toJson().toString()).putString("history", prefs.getString("history@$id", null))
            .remove("layout@$id").remove("history@$id").putString("mode", id).apply()
        return next
    }

    /** Replaces a screen that is not in use; null forgets it. */
    fun setAside(id: String, layout: Layout?) {
        check(id != mode)
        prefs.edit().putString("layout@$id", layout?.toJson()?.toString()).remove("history@$id").apply()
    }

    var plans: Map<String, Focus.Plan>
        get() = Focus.plans(read("plans"))
        set(v) = prefs.edit().putString("plans", JSONObject().also { o -> v.forEach { (id, p) -> o.put(id, p.toJson()) } }.toString()).apply()

    /** The mode the clock last asked for. A screen chosen by hand stays until the clock asks for another. */
    var due: String
        get() = prefs.getString("due", "").orEmpty()
        set(v) = prefs.edit().putString("due", v).apply()

    /** The theme home will have once it is looked at again, if the clock has asked for another screen since. */
    fun coming(now: LocalDateTime = LocalDateTime.now()): Theme? {
        val id = Focus.due(plans, now)
        if (id == due || id == mode) return null
        return (layoutOf(id) ?: layoutOf("")?.let { Focus.first(id, it, emptyMap(), emptyList()) })?.theme
    }

    private fun history(): JSONArray = try {
        JSONArray(prefs.getString("history", "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun read(key: String): JSONObject? = try {
        prefs.getString(key, null)?.let { JSONObject(it) }
    } catch (_: Exception) {
        null
    }

    var model: String
        get() = prefs.getString("model", null) ?: MODELS[0].first
        set(v) = prefs.edit().putString("model", v).apply()

    var recent: List<String>
        get() = prefs.getString("recent", "").orEmpty().split('\u0000').filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("recent", v.takeLast(5).joinToString("\u0000")).apply()

    /** Counts opens from this launcher, so Claude can put the apps that matter within reach. */
    fun opened(id: String) {
        val o = read("opens") ?: JSONObject()
        val log = (prefs.getString("log", "").orEmpty().lines() + "$id ${System.currentTimeMillis()}").filter { it.isNotEmpty() }.takeLast(600)
        prefs.edit().putString("opens", o.put(id, o.optInt(id) + 1).toString()).putString("log", log.joinToString("\n")).apply()
    }

    fun opens(): List<Opened> = prefs.getString("log", "").orEmpty().lines().mapNotNull { l ->
        l.substringAfterLast(' ').toLongOrNull()?.let { Opened(l.substringBeforeLast(' '), it) }
    }

    /** What was opened for each search, so that the same letters find it first next time. */
    val picks: Map<String, String>
        get() = read("picks")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty()

    fun picked(query: String, id: String) {
        val q = Search.plain(query)
        if (q.isEmpty() || q.length > 30) return
        // The newest go last, and the oldest are forgotten.
        val new = (picks - q).entries.map { it.key to it.value }.takeLast(99) + (q to id)
        prefs.edit().putString("picks", JSONObject().also { o -> new.forEach { (k, v) -> o.put(k, v) } }.toString()).apply()
    }

    /** Whether the search has offered to include people. */
    var offeredPeople: Boolean
        get() = prefs.getBoolean("offeredPeople", false)
        set(v) = prefs.edit().putBoolean("offeredPeople", v).apply()

    /** What was seen to open chats in some apps, as a link with marks in place of what is different from chat to chat. */
    var likes: Map<String, String>
        get() = read("likes")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty()
        set(v) = prefs.edit().putString("likes", JSONObject(v).toString()).apply()

    /** Kept out of the app list, and out of suggestions. */
    var hidden: Set<String>
        get() = prefs.getStringSet("hidden", null).orEmpty().toSet()
        set(v) = prefs.edit().putStringSet("hidden", v).apply()

    /** Not to be suggested, though otherwise visible. */
    var unsuggested: Set<String>
        get() = prefs.getStringSet("unsuggested", null).orEmpty().toSet()
        set(v) = prefs.edit().putStringSet("unsuggested", v).apply()

    /** Package of the icon pack in use; empty for the apps' own icons. */
    var iconPack: String
        get() = prefs.getString("iconPack", "").orEmpty()
        set(v) = prefs.edit().putString("iconPack", v).apply()

    /** Widgets on the screen or that undo could bring back. */
    fun widgets(): Set<Int> = Regex("\"widget\":(\\d+)")
        .findAll(prefs.all.filterKeys { it.startsWith("layout") || it.startsWith("history") }.values.joinToString()).map { it.groupValues[1].toInt() }.toSet()

    fun mostUsed(): List<String> {
        val o = read("opens") ?: return emptyList()
        return o.keys().asSequence().sortedByDescending { o.optInt(it) }.take(20).toList()
    }

    /** Encrypted with a key held in the phone's secure keystore. Empty means no key. */
    var apiKey: String
        get() = try {
            val (iv, data) = prefs.getString("key", null)?.split(':')?.map { Base64.decode(it, Base64.NO_WRAP) } ?: return ""
            val c = Cipher.getInstance(CIPHER)
            c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, iv))
            String(c.doFinal(data))
        } catch (_: Exception) {
            ""
        }
        set(v) {
            if (v.isEmpty()) {
                prefs.edit().remove("key").apply()
                return
            }
            val c = Cipher.getInstance(CIPHER)
            c.init(Cipher.ENCRYPT_MODE, secret())
            val data = c.doFinal(v.toByteArray())
            prefs.edit().putString("key", listOf(c.iv, data).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()
        }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("api", null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder("api", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }

    companion object {
        /** Set when something other than the home screen saved a layout. */
        var changedElsewhere = false

        private const val CIPHER = "AES/GCM/NoPadding"
        val MODELS = listOf(
            "claude-opus-5-6" to "Opus 5.6 (best)",
            "claude-sonnet-5-6" to "Sonnet 5.6 (cheaper)",
            "claude-haiku-5-5" to "Haiku 5.5 (cheapest)",
        )
    }
}
