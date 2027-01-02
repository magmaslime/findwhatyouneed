package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface

/** The lettering used everywhere: Inter, or the phone's own font for writing it doesn't cover, such as Japanese. */
@SuppressLint("StaticFieldLeak") // the application's context
object Face {
    private var context: Context? = null
    private val made = HashMap<Int, Typeface>()

    fun start(c: Context) { context = c.applicationContext }

    private fun get(font: Int, otherwise: String): Typeface = made[font] ?: try {
        context!!.resources.getFont(font).also { made[font] = it }
    } catch (_: Exception) {
        Typeface.create(otherwise, Typeface.NORMAL)
    }

    val light get() = get(R.font.inter_light, "sans-serif-light")
    val regular get() = get(R.font.inter_regular, "sans-serif")
    val medium get() = get(R.font.inter_medium, "sans-serif-medium")
    val bold get() = get(R.font.inter_bold, "sans-serif-medium")
    val black get() = get(R.font.inter_black, "sans-serif-black")
}
