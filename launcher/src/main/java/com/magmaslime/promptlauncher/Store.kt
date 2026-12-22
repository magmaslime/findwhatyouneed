package com.magmaslime.promptlauncher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

    /** The [Preset.VERSION] this phone has already been given. */
    var preset: Int
        get() = prefs.getInt("preset", 0)
        set(v) = prefs.edit().putInt("preset", v).apply()

    /** Counts opens from this launcher, so Claude can put the apps that matter within reach. */
    fun opened(id: String) {
        val o = read("opens") ?: JSONObject()
        val log = (prefs.getString("log", "").orEmpty().lines() + "$id ${System.currentTimeMillis()}").filter { it.isNotEmpty() }.takeLast(600)
        prefs.edit().putString("opens", o.put(id, o.optInt(id) + 1).toString()).putString("log", log.joinToString("\n")).apply()
    }

    fun opens(): List<Opened> = prefs.getString("log", "").orEmpty().lines().mapNotNull { l ->
        l.substringAfterLast(' ').toLongOrNull()?.let { Opened(l.substringBeforeLast(' '), it) }
    }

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

    /** Whether [Preset.upgrade] has been run. */
    var upgraded: Boolean
        get() = prefs.getBoolean("upgraded", false)
        set(v) = prefs.edit().putBoolean("upgraded", v).apply()

    /** The last redesign this phone was given. */
    var design: Int
        get() = prefs.getInt("design", 0)
        set(v) = prefs.edit().putInt("design", v).apply()

    /** Widgets on the screen or that undo could bring back. */
    fun widgets(): Set<Int> = Regex("\"widget\":(\\d+)")
        .findAll(prefs.getString("layout", "") + prefs.getString("history", "")).map { it.groupValues[1].toInt() }.toSet()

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
