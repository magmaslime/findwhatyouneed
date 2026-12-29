package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDate
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * The whole setup as one file: every screen, the focus times and the small choices.
 * It never holds the API key, nor the record of which apps are opened when.
 */
object Backup {
    private const val KIND = "prompt-launcher-backup"

    class Read(val layouts: Map<String, Layout>, val plans: JSONObject?, val hidden: Set<String>, val unsuggested: Set<String>, val iconPack: String, val city: String, val missing: Int)

    /** [owner] names the app widget behind a number, so that the number isn't mistaken for another widget later. */
    fun write(store: Store, city: String, owner: (Int) -> String?): JSONObject {
        val layouts = JSONObject()
        for (id in Focus.IDS) store.layoutOf(id)?.let { layouts.put(id.ifEmpty { "everyday" }, it.toJson()) }
        val owners = JSONObject()
        store.widgets().forEach { n -> owner(n)?.let { owners.put("$n", it) } }
        return JSONObject().put("kind", KIND).put("version", 1).put("layouts", layouts).put("widgets", owners)
            .put("focus", JSONObject().also { o -> store.plans.forEach { (id, p) -> o.put(id, p.toJson()) } })
            .put("hidden", JSONArray(store.hidden.sorted())).put("unsuggested", JSONArray(store.unsuggested.sorted()))
            .put("iconPack", store.iconPack).put("city", city)
    }

    /** Null if [text] is not a backup. What this phone doesn't have is left out and counted. */
    fun read(text: String, installed: Set<String>, owner: (Int) -> String?): Read? {
        val o = try { JSONObject(text) } catch (_: Exception) { return null }
        if (o.optString("kind") != KIND) return null
        val all = o.optJSONObject("layouts") ?: return null
        val owners = o.optJSONObject("widgets") ?: JSONObject()
        val gone = HashSet<String>()
        val layouts = Focus.IDS.mapNotNull { id ->
            val json = all.optJSONObject(id.ifEmpty { "everyday" }) ?: return@mapNotNull null
            val whole = Layout.parse(json, null).layout
            gone += Edit.apps(whole) - installed
            val l = Layout.parse(json, installed).layout
            id to l.copy(pages = l.pages.map { p ->
                p.copy(items = p.items.filter { i ->
                    val n = i.widget ?: return@filter true
                    (owner(n) != null && owner(n) == owners.optString("$n")).also { if (!it) gone += "widget $n" }
                })
            })
        }.toMap()
        if ("" !in layouts) return null
        fun set(key: String) = o.optJSONArray(key).let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.toSet() }
        return Read(layouts, o.optJSONObject("focus"), set("hidden"), set("unsuggested"), o.optString("iconPack"), o.optString("city"), gone.size)
    }
}

// ---- its place in the launcher

fun HomeActivity.backUp() = request(
    Request.BACKUP, "There's no app to save files with",
    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "prompt-launcher-${LocalDate.now()}.json"),
)

fun HomeActivity.writeBackup(uri: Uri) {
    val text = Backup.write(store, Weather.city(this), widgets::owner).toString(2)
    thread {
        // "wt" empties the file first, for when an older, longer backup is replaced.
        val done = try { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }; true } catch (_: Exception) { false }
        main.post { toast(if (done) "Backed up" else "The backup couldn’t be saved there") }
    }
}

/** Some file apps don't know what kind of file a backup is, so all kinds are shown. */
fun HomeActivity.pickBackup() = request(Request.RESTORE, "There's no app to open files with", Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"))

fun HomeActivity.readBackup(uri: Uri) = thread {
    val text = try {
        contentResolver.openInputStream(uri)!!.use { it.upTo(4_000_000).toString(Charsets.UTF_8) }
    } catch (_: Exception) {
        ""
    }
    main.post {
        if (isDestroyed) return@post
        val b = Backup.read(text, apps.ids, widgets::owner) ?: return@post toast("That file isn’t a Prompt Launcher backup")
        AlertDialog.Builder(this).setTitle("Restore this backup?")
            .setMessage("It replaces your screens, focus times and settings." + if (b.missing > 0) "\n\n${b.missing} apps or widgets in it aren’t on this phone and will be left out." else "")
            .setPositiveButton("Restore") { _, _ -> restore(b) }
            .setNegativeButton("Cancel", null).show()
    }
}

/** At most [most] bytes, however long the file is. */
private fun InputStream.upTo(most: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val part = ByteArray(16_384)
    while (out.size() < most) {
        val n = read(part)
        if (n < 0) break
        out.write(part, 0, n)
    }
    return out.toByteArray()
}

private fun HomeActivity.restore(b: Backup.Read) {
    showing?.dismiss(atOnce = true)
    switchMode("")
    for (m in Focus.MODES) store.setAside(m.id, b.layouts[m.id])
    store.plans = Focus.plans(b.plans)
    store.due = ""
    store.hidden = b.hidden
    store.unsuggested = b.unsuggested
    if (b.iconPack.isEmpty() || IconPack.installed(this).any { it.first == b.iconPack }) {
        store.iconPack = b.iconPack
        apps.usePack(b.iconPack)
    }
    if (b.city.isNotEmpty() && b.city != Weather.city(this)) Weather.choose(this, b.city)
    toFirstPage()
    apply(b.layouts.getValue(""))
    followClock(now = true)
    toast("Restored")
}
