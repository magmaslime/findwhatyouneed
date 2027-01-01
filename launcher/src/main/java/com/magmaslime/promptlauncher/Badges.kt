package com.magmaslime.promptlauncher

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View

/** Counts waiting notifications per app for the red badges. What they say is only read for the menu of an app that is held, and never kept. */
class Badges : NotificationListenerService() {
    override fun onListenerConnected() {
        listener = this
        count()
    }

    override fun onListenerDisconnected() = gone()
    override fun onNotificationPosted(n: StatusBarNotification) = later()
    override fun onNotificationRemoved(n: StatusBarNotification) = later()
    override fun onDestroy() {
        if (again === counting) again = null
        main.removeCallbacks(counting)
        gone()
        super.onDestroy()
    }

    private fun gone() {
        if (listener !== this) return
        listener = null
        show(emptyMap())
    }

    private val counting = Runnable { count() }

    /** Downloads and players post many times a second, so counting waits for a pause, and for someone to see it. */
    private fun later() {
        again = counting
        if (!seen) return
        main.removeCallbacks(counting)
        main.postDelayed(counting, 250)
    }

    private fun count() {
        val now = try {
            val ranking = Ranking()
            activeNotifications.orEmpty().filter {
                val hidden = currentRanking.getRanking(it.key, ranking) && !ranking.canShowBadge()
                !hidden && !it.isOngoing && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
            }.groupBy({ it.packageName }, { it.key })
        } catch (_: Exception) {
            return
        }
        show(now)
    }

    companion object {
        /** Android's names for the notifications of each app. */
        private var waiting: Map<String, List<String>> = emptyMap()
        private val views = Watchers()
        private val main = Handler(Looper.getMainLooper())

        /** Set by the home screen while it is in front. Coming back counts what was missed. */
        var seen = false
            set(v) {
                field = v
                if (v) again?.let { again = null; it.run() }
            }
        private var again: Runnable? = null

        /** While Android lets it listen. */
        private var listener: Badges? = null

        fun show(new: Map<String, List<String>>) {
            main.post {
                if (new == waiting) return@post
                waiting = new
                views.redraw()
            }
        }

        /** What the notifications of [packages] say, the newest first. */
        fun messages(packages: List<String>): List<Message> {
            val keys = packages.flatMap { waiting[it].orEmpty() }.ifEmpty { return emptyList() }
            return try {
                listener?.getActiveNotifications(keys.toTypedArray()).orEmpty().map { Message(it) }.filter { it.title.isNotEmpty() || it.text.isNotEmpty() }.sortedByDescending { it.time }
            } catch (_: Exception) {
                emptyList()
            }
        }

        /** Takes one off the phone's list. */
        fun clear(key: String) {
            try { listener?.cancelNotification(key) } catch (_: Exception) { }
        }

        fun allowed(context: Context) = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }

        /** Draws a badge on [view]'s corner whenever one of [packages] has something waiting. */
        fun attach(view: View, packages: List<String>) {
            views.add(view)
            view.foreground = Dot(view.unit) { packages.sumOf { waiting[it]?.size ?: 0 } }
        }
    }

    private class Dot(private val unit: Float, private val number: () -> Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Face.medium
            textSize = 12.5f * unit
        }

        override fun draw(canvas: Canvas) {
            val n = number()
            if (n <= 0) return
            val words = if (n > 99) "99+" else "$n"
            val h = 20 * unit
            val w = maxOf(h, paint.measureText(words) + 11 * unit)
            val x = bounds.right - w * 0.62f
            val y = bounds.top - h * 0.38f
            paint.color = 0xFFFF3B30.toInt()
            canvas.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, paint)
            paint.color = -1
            canvas.drawText(words, x + w / 2, y + h / 2 - (paint.ascent() + paint.descent()) / 2, paint)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
