package com.magmaslime.promptlauncher

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.UserHandle
import android.provider.Settings
import android.widget.TextView
import org.junit.After
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowPendingIntent

/** Apps that offer something when held, with a picture of it. */
@Implements(LauncherApps::class)
class LauncherAppsWithShortcuts : ShadowLauncherApps() {
    @Implementation
    override fun hasShortcutHostPermission() = offered.isNotEmpty()

    @Implementation
    override fun getShortcuts(q: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> {
        fun asked(what: String) = LauncherApps.ShortcutQuery::class.java.getDeclaredField(what).apply { isAccessible = true }.get(q)
        val ids = asked("mShortcutIds") as List<*>?
        return offered[asked("mPackage")].orEmpty().filter { ids == null || it.id in ids }
    }

    @Implementation
    protected fun getShortcutIconDrawable(s: ShortcutInfo, density: Int): Drawable? = if (s.id == "Nobody") null else BitmapDrawable(null, face(s.id))

    @Implementation
    override fun startShortcut(pkg: String, id: String, from: Rect?, options: Bundle?, user: UserHandle) {
        if (id in gone) throw ActivityNotFoundException()
        val own = options?.getBoolean("android:activity.applyMultipleTaskFlagForShortcut") == true
        start(ask(pkg, id).addFlags(if (own) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0))
    }

    @Implementation
    protected fun getShortcutIntent(pkg: String, id: String, options: Bundle?, user: UserHandle): PendingIntent? =
        if (id in gone) null else PendingIntent.getActivity(RuntimeEnvironment.getApplication(), id.hashCode(), ask(pkg, id), PendingIntent.FLAG_IMMUTABLE)

    @Implementation
    protected fun startMainActivity(app: ComponentName, user: UserHandle, from: Rect?, options: Bundle?) = start(Intent.makeMainActivity(app))

    private fun start(i: Intent) = RuntimeEnvironment.getApplication().startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    companion object {
        val offered = HashMap<String, List<ShortcutInfo>>()

        /** What an app offers and can't do any more. */
        val gone = mutableSetOf<String>()

        /** Apps that are asked for what they offer by a link, up to the id. */
        val links = HashMap<String, String>()

        private fun ask(pkg: String, id: String) = (links[pkg]?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it + id)) } ?: Intent("go").putExtra("to", id)).setPackage(pkg)
    }
}

/** Android tells whoever follows a way what was asked for at the end of it. */
@Implements(PendingIntent::class)
class TellingWay : ShadowPendingIntent() {
    @Implementation
    override fun send(from: Context?, code: Int, more: Intent?, then: PendingIntent.OnFinished?, on: Handler?, permission: String?, how: Bundle?) {
        super.send(from, code, more, then, on, permission, how)
        callLastOnFinished(savedIntent, 0, null, null)
    }
}

/** Somebody who doesn't exist. */
fun face(name: String): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
    val c = Canvas(it)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    c.drawColor(Color.HSVToColor(floatArrayOf((name.hashCode() and 0xffff) % 360f, 0.45f, 0.9f)))
    p.color = 0xFF3B2F2F.toInt()
    c.drawCircle(48f, 34f, 20f, p)
    c.drawCircle(48f, 104f, 42f, p)
    p.color = 0xFFF1C9A5.toInt()
    c.drawCircle(48f, 40f, 16f, p)
}

@Config(shadows = [LauncherAppsWithShortcuts::class, TellingWay::class])
abstract class MessengerTest : HomeTest() {
    protected lateinit var listener: Badges
    protected val minute = 60_000L

    protected fun way(app: String): PendingIntent = PendingIntent.getActivity(this.app, app.hashCode(), Intent("open").setPackage(app), PendingIntent.FLAG_IMMUTABLE)

    protected fun waits(pkg: String, number: Int, build: Notification.Builder.() -> Unit) = Notification.Builder(app, "some").setSmallIcon(R.drawable.ic_message).setContentIntent(way("$pkg$number")).setAutoCancel(true)
        .apply(build).build().also { shadowOf(listener).addActiveNotification(pkg, number, it) }

    protected fun chat(pkg: String, number: Int, ago: Int, who: String, words: String, group: String? = null) = waits(pkg, number) {
        val person = Person.Builder().setName(who).setIcon(Icon.createWithBitmap(face(who))).build()
        val then = System.currentTimeMillis() - ago * minute
        style = Notification.MessagingStyle(Person.Builder().setName("Me").build()).setConversationTitle(group).setGroupConversation(group != null)
            .addMessage("Something older", then - minute, person).addMessage(words, then, person)
    }

    /** Takes the place of what waited under the same number, and the launcher hears of it. */
    protected fun post(pkg: String, number: Int, build: Notification.Builder.() -> Unit) {
        drop(pkg, number)
        waits(pkg, number, build)
        listener.onNotificationPosted(listener.activeNotifications.first { it.packageName == pkg && it.id == number })
        settle()
    }

    protected fun drop(pkg: String, number: Int) = listener.activeNotifications.filter { it.packageName == pkg && it.id == number }.forEach { listener.cancelNotification(it.key) }

    /** What a messenger lists: who said what, and how many minutes ago. Nobody is named for what was answered from the notification. */
    protected fun Notification.Builder.lists(vararg lines: Triple<String?, String, Int>, group: String? = null) {
        val now = System.currentTimeMillis()
        style = Notification.MessagingStyle(Person.Builder().setName("Me").build()).setConversationTitle(group).setGroupConversation(group != null).apply {
            for ((who, words, ago) in lines) addMessage(words, now - ago * minute, who?.let { Person.Builder().setName(it).setIcon(Icon.createWithBitmap(face(it))).build() })
        }
    }

    protected fun listen() {
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, Badges::class.java).flattenToString())
        listener = Robolectric.setupService(Badges::class.java)
    }

    protected fun heard() {
        listener.onListenerConnected()
        settle()
    }

    @After fun hush() {
        LauncherAppsWithShortcuts.offered.clear()
        LauncherAppsWithShortcuts.gone.clear()
        LauncherAppsWithShortcuts.links.clear()
        if (this::listener.isInitialized) listener.onListenerDisconnected()
        settle()
    }

    /** What other apps were asked for since the last time: something they offer, a link, the way of a notification, or only to come, maybe with everything closed that was open. */
    protected fun asked() = generateSequence { shadowOf(app).nextStartedActivity }.toList().asReversed()
        .map {
            (it.getStringExtra("to") ?: it.dataString ?: it.`package` ?: it.component!!.packageName) +
                (if (it.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0) " from its start" else "") + if (it.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK != 0) " in a window of its own" else ""
        }

    protected fun hold(name: String) {
        val (x, y) = icon(name)
        touch(x, y, hold = 700)
        settle()
    }

    /** People have a category, for things can be shared with them. */
    protected fun offer(pkg: String, vararg names: String, people: Boolean = true, id: (String) -> String = { it }) {
        val messenger = object : ContextWrapper(app) { override fun getPackageName() = pkg }
        LauncherAppsWithShortcuts.offered[pkg] = names.mapIndexed { i, n ->
            ShortcutInfo.Builder(messenger, id(n)).setShortLabel(n).setRank(i).setIntent(Intent("go")).setCategories(if (people) setOf("share") else emptySet()).build()
        }
    }

    protected fun faces() = until("the pictures") { find { it is TextView && it.text.length == 1 && it.parent.javaClass.simpleName == "Portrait" } == null }
}
