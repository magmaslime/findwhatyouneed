package com.magmaslime.promptlauncher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone

/** Finds people in the phone's contacts. What it reads stays in memory for as long as the result is shown. */
object People {
    class Person(val name: String, val number: String, val face: Bitmap?)

    /** Something to do with a person, as in "call Mum". */
    private val ASK = Regex("(call|ring|phone|text|message|sms)\\s+(.+)", RegexOption.IGNORE_CASE)

    /** The name in [q], and whether a message was asked for. */
    fun ask(q: String): Pair<String, Boolean>? = ASK.matchEntire(q.trim())?.let { it.groupValues[2] to (it.groupValues[1].lowercase() in setOf("text", "message", "sms")) }

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Not for the main thread. */
    fun find(c: Context, name: String, most: Int = 3): List<Person> = try {
        val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(name))
        val what = arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI)
        c.contentResolver.query(uri, what, null, null, "${Phone.STARRED} DESC, ${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.DISPLAY_NAME}")?.use { q ->
            val seen = HashSet<Long>()
            val found = ArrayList<Person>()
            while (found.size < most && q.moveToNext()) {
                val number = q.getString(2) ?: continue
                if (seen.add(q.getLong(0))) found += Person(q.getString(1) ?: number, number, q.getString(3)?.let { face(c, Uri.parse(it)) })
            }
            found
        }.orEmpty()
    } catch (_: Exception) {
        emptyList()
    }

    private fun face(c: Context, uri: Uri): Bitmap? = try {
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }?.let { b ->
            val side = minOf(b.width, b.height)
            Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawCircle(side / 2f, side / 2f, side / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) })
            }
        }
    } catch (_: Exception) {
        null
    }
}
