package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.RectF
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** The folder at [place], opened: it grows out of [from], and its name and apps can be changed right here. */
@SuppressLint("ViewConstructor")
class OpenFolder(private val home: HomeActivity, place: Place.Cell, private val from: RectF) : FrameLayout(home), FolderGrid.Actions {
    /** How far it is open, 0 to 1. */
    val spring = Spring(0f, 0.38f, 0.82f) { place(it) }

    /** Where on the home screen it is, for as long as it is there. */
    private var at: Place.Cell? = place
    val item get() = at?.let { home.screen[it] }?.takeIf { it.type == "folder" }
    private fun inside() = item?.apps.orEmpty().mapNotNull { home.apps[it] }
    private fun placeOf(app: String) = at?.let { Place.InFolder(it.page, it.index, app) }

    private val icons = home.inFront()
    private val title = EditText(home)
    private val grid = FolderGrid(home, this)
    private val list = ScrollView(home)
    private val panel = LinearLayout(home)
    private var bar: View? = null

    init {
        setBackgroundColor(0x59000000)
        inset()
        isFocusableInTouchMode = true
        setOnClickListener { close() }
        title.apply {
            setText(name())
            textSize = 28f
            gravity = Gravity.CENTER
            background = null
            isSingleLine = true
            setTextColor(Color.WHITE)
            contentDescription = "Folder name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(0, 0, 0, dp(14))
            setOnEditorActionListener { _, _, _ -> saveName(); this@OpenFolder.requestFocus(); home.keyboard.hide(); true }
        }
        list.apply {
            background = rounded(0x59FFFFFF, 32 * unit)
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            addView(grid)
        }
        panel.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place(spring.value) }
        }
        addView(panel, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).also { it.setMargins(dp(22), 0, dp(22), 0) })
        alpha = 0f
        refresh()
    }

    private fun name() = item?.text ?: "Folder"

    /** Keeps clear of the bars and the keyboard. */
    fun inset() = setPadding(0, home.insets.top, 0, home.insets.bottom)

    fun open() {
        home.root.addView(this, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        requestFocus()
        spring.animateTo(1f)
    }

    private fun place(at: Float) {
        home.placeHome()
        if (panel.width == 0) return
        val small = from.width() / panel.width
        panel.scaleX = small + (1 - small) * at
        panel.scaleY = panel.scaleX
        panel.translationX = (from.centerX() - (panel.left + panel.width / 2f)) * (1 - at)
        panel.translationY = (from.centerY() - (panel.top + panel.height / 2f)) * (1 - at)
        alpha = (at * 2.2f).coerceIn(0f, 1f)
    }

    fun close() {
        if (spring.target == 0f) return
        home.keyboard.hide()
        saveName()
        spring.animateTo(0f) { drop() }
    }

    /** Gone at once. */
    fun drop() {
        spring.stop()
        home.root.removeView(this)
        home.folderGone()
    }

    // ---- its name

    /** Puts the cursor into the name. */
    fun rename() {
        title.requestFocus()
        title.selectAll()
        title.post { home.keyboard.show(title) }
    }

    private fun saveName() {
        val name = title.text.toString().trim()
        val at = at ?: return
        val item = item ?: return
        if (name.isEmpty() || name == item.text) return
        home.apply(Edit.replace(home.screen, at, item.copy(text = name)), glide = false)
    }

    // ---- its apps

    /** Shows what the folder holds now, and whether things are being edited. */
    fun refresh() {
        val apps = inside()
        grid.fill(apps, home.editing, (home.carry.lifted?.from as? Place.InFolder)?.app)
        list.layoutParams = list.layoutParams.apply { height = minOf(grid.heightFor(apps.size), home.root.height * 6 / 10) }
        bar?.let { removeView(it) }
        bar = if (!home.editing) null else LinearLayout(home).apply {
            setPadding(dp(14), dp(6), dp(14), dp(2))
            addView(home.barButton("Add to folder", R.drawable.ic_plus) { choose() })
            addView(home.barButton("Undo in folder", R.drawable.ic_undo) { home.undo() })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(home.doneButton().apply { contentDescription = "Finish folder" })
        }.also { addView(it, LayoutParams(MATCH_PARENT, dp(52), Gravity.TOP)) }
    }

    /** The screen was changed, and this folder is now [now], wherever that is. */
    fun follow(now: Item) {
        if (item != now) at = Edit.find(home.screen, now)
        if (at == null) close() else refresh()
    }

    /** A change was undone. In the older screen this folder, which was [was], may hold other apps or have another name. */
    fun undone(was: Item?) {
        was?.let { Edit.find(home.screen, it) }?.let { at = it }
        if (item == null) return close()
        title.setText(name())
        refresh()
    }

    override fun build(app: App) = icons.docked(app, labels = true)

    override fun remove(app: String) {
        placeOf(app)?.let { home.remove(it) }
    }

    override fun held(app: String?, frame: FrameLayout?) {
        if (app != null && frame != null) {
            placeOf(app)?.let { home.root.hold(Held(it, Item.app(app), frame, frame.anchor)) }
        } else if (!home.editing) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            home.edit(true)
        }
    }

    private fun choose() {
        saveName()
        val item = item ?: return
        val here = item.apps.toSet()
        val hidden = home.store.hidden
        val others = home.apps.all.filter { it.id !in here && it.id !in hidden }
        lateinit var s: Sheet
        fun title(n: Int) = "${name()} · $n"
        val list = TickList(home, listOf("In this folder" to inside(), "Other apps" to others), here, home::icon, { null }) { s.heading.text = title(it.size) }
        s = home.sheet(title(here.size), list) {
            val now = item.apps.filter { it in list.ticked } + home.apps.all.map { it.id }.filter { it in list.ticked && it !in here }
            val at = at
            if (at == null || now == item.apps) return@sheet
            home.apply(Edit.fillFolder(home.screen, at, now))
            follow(item.copy(apps = now))
        }
    }

    // ---- an app being moved over it

    private var pull = 0

    /** Makes room for [app], held at [x],[y], and returns the new order. Null if that is outside the folder. */
    fun makeRoom(app: String, x: Float, y: Float): List<String>? {
        val r = list.inWindow()
        val near = dp(28).toFloat()
        removeCallbacks(scroller)
        // A little over the edge still counts as inside, so scrolling a long folder doesn't leave it.
        if (x <= r.left - near || x >= r.right + near || y <= r.top - near || y >= r.bottom + near) return null
        val g = grid.inWindow()
        val order = (grid.order - app).toMutableList()
        order.add(grid.positionAt(x - g.left, y - g.top).coerceAtMost(order.size), app)
        grid.arrange(order)
        pull = if (y < r.top + near) -1 else if (y > r.bottom - near) 1 else 0
        if (pull != 0) postDelayed(scroller, 16)
        return order
    }

    /** Scrolls a long folder while an app is held at its top or bottom edge. */
    private val scroller = object : Runnable {
        override fun run() {
            if (home.carry.lifted == null || !list.canScrollVertically(pull)) return
            list.scrollBy(0, pull * dp(5))
            postDelayed(this, 16)
        }
    }
}
