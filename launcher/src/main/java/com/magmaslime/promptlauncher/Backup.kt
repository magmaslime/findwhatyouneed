package com.magmaslime.promptlauncher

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
        for (id in listOf("") + Focus.MODES.map { it.id }) store.layoutOf(id)?.let { layouts.put(id.ifEmpty { "everyday" }, it.toJson()) }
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
        val layouts = (listOf("") + Focus.MODES.map { it.id }).mapNotNull { id ->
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
