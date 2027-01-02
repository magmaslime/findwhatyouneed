package com.magmaslime.promptlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.LauncherApps
import android.os.Bundle

/** Answers other apps' "Add to home screen", such as a website from the browser or a chat. */
class PinActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val request = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        val s = request?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT && it.isValid }?.shortcutInfo
        val store = Store(this)
        val layout = store.layout()
        if (s == null || layout == null) {
            finish()
            return
        }
        val name = (s.shortLabel ?: s.id).toString()
        AlertDialog.Builder(this).setTitle("Add to Home Screen?").setMessage(name)
            .setPositiveButton("Add") { _, _ ->
                val new = Edit.add(layout, Item("shortcut", 0, 0, 1, 1, app = s.`package`, text = name, shortcut = s.id), 0)
                if (new != null && request.accept()) {
                    store.save(new, undoable = layout)
                    Store.changedElsewhere = true
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { finish() }
            .show()
    }
}
