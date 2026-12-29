package com.magmaslime.promptlauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Something a search found that isn't an app. [icon] is a picture or the number of a symbol. */
class Hit(val title: String, val note: String, val icon: Any, val side: Pair<Int, () -> Unit>? = null, val action: () -> Unit)

/** Pages of apps side by side. Pages are made when they are about to be seen, and then kept. */
@SuppressLint("ViewConstructor")
class Leaves(context: Context, val pages: List<List<App>>, private val rows: Int, private val build: (App) -> FrameLayout, private val onMove: (Float) -> Unit) : ViewGroup(context) {
    private inner class Leaf(val apps: List<App>) : ViewGroup(context) {
        init {
            clipChildren = false
            apps.forEach { addView(build(it)) }
        }

        override fun onMeasure(w: Int, h: Int) {
            val wide = MeasureSpec.getSize(w)
            val high = MeasureSpec.getSize(h)
            setMeasuredDimension(wide, high)
            for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(wide / COLUMNS, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high / rows, MeasureSpec.EXACTLY))
        }

        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) getChildAt(i).let { v ->
                val x = i % COLUMNS * v.measuredWidth
                val y = i / COLUMNS * v.measuredHeight
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            }
        }
    }

    private val made = arrayOfNulls<Leaf>(pages.size)

    /** How many pages were gone down by swiping up, which swiping down then goes back. */
    var depth = 0
        private set
    val spring = Spring(0f, 0.38f) { place(it) }
    val current get() = Math.round(spring.target).coerceIn(0, maxOf(0, pages.lastIndex))
    private val neighbours = Runnable { for (i in current - 1..current + 1) make(i) }

    init {
        clipChildren = false
        make(0)
    }

    private fun make(i: Int): Leaf? {
        if (i !in pages.indices) return null
        return made[i] ?: Leaf(pages[i]).also { l ->
            made[i] = l
            l.visibility = INVISIBLE
            addView(l)
        }
    }

    /** Gets the pages on either side ready while nothing moves. */
    fun prepare() {
        removeCallbacks(neighbours)
        post(neighbours)
    }

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t)
        place(spring.value, tell = false)
    }

    private fun place(at: Float, tell: Boolean = true) {
        for (i in floor(at).toInt()..ceil(at).toInt()) make(i)
        made.forEachIndexed { i, v ->
            v ?: return@forEachIndexed
            v.translationX = (i - at) * width
            v.visibility = if (abs(i - at) < 1f) VISIBLE else INVISIBLE
        }
        if (tell) onMove(at)
    }

    fun go(to: Int, velocity: Float = 0f) {
        depth = 0
        slide(to, velocity)
    }

    /** One page further, or back with -1, for those who scroll down through their apps. */
    fun scroll(by: Int) {
        val to = current + by
        if (to !in pages.indices) return
        slide(to, by * 2f)
        depth = maxOf(0, depth + by)
    }

    private fun slide(to: Int, velocity: Float) {
        val n = to.coerceIn(0, maxOf(0, pages.lastIndex))
        // Far away pages come in from next door, without racing past everything between.
        if (abs(n - spring.value) > 1.5f) spring.snapTo(if (n > spring.value) n - 1f else n + 1f)
        spring.animateTo(n.toFloat(), velocity) { prepare() }
    }

    fun jump(to: Int) {
        depth = 0
        spring.snapTo(to.coerceIn(0, maxOf(0, pages.lastIndex)).toFloat())
    }

    /** Dims everything but the apps for which [keep] is true; null shows all again. */
    fun point(keep: ((App) -> Boolean)?) = made.forEach { l ->
        l?.apps?.forEachIndexed { i, a ->
            val to = if (keep == null || keep(a)) 1f else 0.25f
            l.getChildAt(i).let { if (it.alpha != to) it.animate().alpha(to).setDuration(if (keep == null) 220 else 90).start() }
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(neighbours)
        spring.stop()
        super.onDetachedFromWindow()
    }

    companion object { const val COLUMNS = 4 }
}

/**
 * All apps on pages that go left and right, one kind after another, with the search box within reach of a thumb.
 * The pages stay in sight until something is typed: the keyboard slides over them, with a few suggestions on top of it.
 */
@SuppressLint("ViewConstructor")
class Drawer(context: Context, list: List<App>, height: Int, private val host: Host) : LinearLayout(context) {
    interface Host {
        /** An app as it stands on a page: opens when tapped, can be picked up when held. */
        fun frame(app: App): FrameLayout
        fun wanted(count: Int): List<App>
        fun ranks(): Map<String, Int>
        fun picks(): Map<String, String>
        fun open(app: App, from: View?, query: String)
        /** Things that are found at once. */
        fun quick(query: String): List<Hit>
        /** Things that take a moment. [then] is called on the main thread. */
        fun slow(query: String, top: List<App>, then: (List<Hit>) -> Unit)
        /** Places to take a search that are outside the launcher. */
        fun elsewhere(query: String): List<Pair<String, () -> Unit>>
        fun copy(text: String)
    }

    private val unit = resources.displayMetrics.density
    private fun dp(v: Int) = (v * unit).toInt()
    var apps: List<App> = emptyList()
        private set
    var high = 0
        private set
    private var byId: Map<String, App> = emptyMap()
    private var entries: List<Search.Entry> = emptyList()

    /** Name, and which page it begins on. */
    private val sections = ArrayList<Pair<String, Int>>()
    lateinit var leaves: Leaves
        private set
    private val letters = Scrubber(context, { to(it) }) { postDelayed(undim, 500) }
    private val undim = Runnable { leaves.point(null) }
    private val marks = FrameLayout(context)
    private var dots: Dots? = null
    private val chips = LinearLayout(context)
    private val chipRow = strip(chips)
    private val pills = LinearLayout(context)
    private val pillRow = strip(pills)
    private val found = LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.BOTTOM; clipChildren = false }
    private val results = ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; clipChildren = false; visibility = View.GONE }
    private val stage = Stage()

    /** Letters and dots; kinds or places to search; the likeliest apps. */
    private val shelf = FrameLayout(context)
    private val hints = LinearLayout(context).apply { orientation = VERTICAL; clipChildren = false; visibility = View.GONE }
    private val frames = HashMap<String, FrameLayout>()
    private var section = -1
    private var best: (() -> Unit)? = null
    val field = EditText(context)
    val query get() = field.text.toString().trim()

    /** Something is typed, so what was found has taken the place of the pages. */
    val searching get() = query.isNotEmpty()

    /** The cursor is in the box. */
    val typing get() = field.isFocused

    /** How tall the pages are without a keyboard, how much of the drawer the keyboard covers, and whether that leaves room for more. */
    private var room = 0
    private var covered = 0
    private var roomy = true

    /** The height of everything under the pages. */
    private val below = dp(MARKS) + dp(SHELF) + dp(6) + dp(BOX) + dp(12)

    /** Open, or on its way there. */
    var awake = false
        private set

    /** How far it has come up, 0 to 1. */
    var open = 0f
    private var deaf = false

    init {
        orientation = VERTICAL
        setBackgroundColor(0xE6121216.toInt())
        isClickable = true
        defaultFocusHighlightEnabled = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        clipChildren = false
        clipToPadding = false // the box rides on the keyboard, through the space kept free for it

        results.addView(found)
        stage.addView(results, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).also { it.setMargins(dp(8), dp(8), dp(8), 0) })
        addView(stage, LayoutParams(MATCH_PARENT, 0, 1f))
        marks.clipChildren = false
        marks.addView(letters, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(marks, LayoutParams(MATCH_PARENT, dp(MARKS)))
        shelf.addView(chipRow, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        shelf.addView(pillRow, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        addView(shelf, LayoutParams(MATCH_PARENT, dp(SHELF)))
        addView(hints, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(box(), LayoutParams(MATCH_PARENT, dp(BOX)).also { it.setMargins(dp(16), dp(6), dp(16), dp(12)) })
        fill(list, height)
    }

    /** Takes in the apps there are now, on a screen this high. Whoever has the drawer open stays on their page, with what they typed. */
    fun fill(list: List<App>, height: Int) {
        val old = if (::leaves.isInitialized) leaves else null
        apps = list
        high = height
        byId = apps.associateBy { it.id }
        entries = apps.map { Search.Entry(it.id, it.label) }
        frames.clear()
        sections.clear()
        // On a small screen the keyboard leaves no room for more than the pages.
        roomy = height >= dp(600)
        val rows = ((height - below - dp(12)) / dp(98)).coerceIn(3, 7)
        val size = rows * Leaves.COLUMNS
        val pages = ArrayList<List<App>>()
        fun add(name: String, list: List<App>) {
            if (list.isEmpty()) return
            sections += name to pages.size
            pages += list.chunked(size)
        }
        add("All", apps)
        val since = System.currentTimeMillis() - 14 * 86_400_000L
        val new = apps.map { it to installed(it.info) }.filter { it.second > since }.sortedByDescending { it.second }.map { it.first }
        // On a new phone everything is new, which says nothing.
        if (new.size < apps.size / 2) add("New", new.take(size))
        val kinds = apps.groupBy { Categories.of(it.id, it.label, try { it.info.applicationInfo.category } catch (_: Exception) { -1 }) }
        for (k in Categories.ORDER) add(k, kinds[k].orEmpty())
        leaves = Leaves(context, pages, rows, host::frame) { moved(it) }
        old?.let { stage.removeView(it) }
        stage.addView(leaves, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).also { it.setMargins(dp(8), dp(8), dp(8), 0) })
        letters.letters = apps.map { Scrubber.letter(it.label) }.distinct()
        chips.removeAllViews()
        sections.forEachIndexed { i, (name, first) -> chips.addView(chip(name) { leaves.go(first) }.also { it.tag = i }) }
        section = -1
        leaves.jump(old?.current ?: 0)
        if (old != null) leaves.prepare()
        hints.visibility = View.GONE
        look()
    }

    /**
     * Shut or shutting, taps are for the home screen. On its way up they are for nobody: whoever taps then
     * still means what was there before, and would open an app they never saw.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) deaf = !awake || open < 0.6f
        return if (deaf) awake else super.dispatchTouchEvent(ev)
    }

    override fun onMeasure(w: Int, h: Int) {
        room = MeasureSpec.getSize(h) - paddingTop - (paddingBottom - covered) - below
        super.onMeasure(w, h)
    }

    /** Keeps clear of the bars and of the keyboard, which covers [keyboard] on top of what the bars do. */
    fun inset(safe: Rect, keyboard: Int) {
        covered = keyboard
        setPadding(safe.left, safe.top, safe.right, safe.bottom)
    }

    /** While the keyboard slides, the box rides on it: [by] is how far that still is from its place. */
    fun ride(by: Float) {
        for (v in listOf(results, marks, shelf, hints, field)) v.translationY = by
        stage.slack = by
    }

    /** Holds the pages. The keyboard slides over them and doesn't squeeze them, so no icon moves when it comes or goes. */
    private inner class Stage : FrameLayout(context) {
        var slack = 0f
            set(v) {
                field = v
                trim()
            }
        private val cut get() = height < room
        private val soften = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            addUpdateListener { invalidate() }
        }

        init {
            clipChildren = false
            setWillNotDraw(false)
            setFadingEdgeLength(dp(26))
        }

        override fun onMeasure(w: Int, h: Int) {
            leaves.layoutParams.height = maxOf(0, room - dp(8))
            super.onMeasure(w, h)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            trim()
        }

        /** Only what goes on behind the box fades towards it. Results end above it. */
        fun trim() {
            val fade = cut && slack == 0f && !searching
            if (fade != isVerticalFadingEdgeEnabled) {
                isVerticalFadingEdgeEnabled = fade
                if (fade) soften.start() else soften.cancel()
            }
            clipBounds = if (cut || slack < 0f) Rect(-width, -height, 2 * width, height + slack.toInt()) else null
        }

        override fun getTopFadingEdgeStrength() = 0f
        override fun getBottomFadingEdgeStrength() = if (cut) soften.animatedValue as Float else 0f
    }

    private fun installed(i: LauncherActivityInfo) = try { i.firstInstallTime } catch (_: Exception) { 0L }

    private fun strip(row: LinearLayout) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(16), 0, dp(8), 0)
        addView(row)
    }

    private fun words(s: String, sp: Float, colour: Int, face: Typeface = Face.regular) = TextView(context).apply {
        text = s
        textSize = sp
        typeface = face
        setTextColor(colour)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun chip(name: String, action: () -> Unit) = words(name, 14f, Color.WHITE, Face.medium).apply {
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply { setColor(0x24FFFFFF); cornerRadius = 17 * unit }
        layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.marginEnd = dp(8) }
        setOnClickListener { action() }
    }

    private fun box() = field.apply {
        hint = "Search apps, people, settings"
        typeface = Face.regular
        setTextColor(Color.WHITE)
        setHintTextColor(0x99FFFFFF.toInt())
        background = context.frosted(25 * unit, smoky = false).apply { colors = intArrayOf(0x33FFFFFF, 0x24FFFFFF) }
        setPadding(dp(16), 0, dp(18), 0)
        gravity = Gravity.CENTER_VERTICAL
        textSize = 16.5f
        val glass = context.getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(19), dp(19)); setTint(0xB3FFFFFF.toInt()) }
        setCompoundDrawablesRelative(glass, null, null, null)
        compoundDrawablePadding = dp(10)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) = look()
        })
        onFocusChangeListener = OnFocusChangeListener { _, _ -> if (awake) look() }
        setOnEditorActionListener { _, _, _ -> best?.invoke(); true }
    }

    // ---- pages

    private fun sectionOf(page: Int) = sections.indexOfLast { it.second <= page }

    private fun moved(at: Float) {
        val page = Math.round(at).coerceIn(0, maxOf(0, leaves.pages.lastIndex))
        if (sections.isEmpty()) return
        val s = sectionOf(page)
        if (s != section) {
            section = s
            for (i in 0 until chips.childCount) (chips.getChildAt(i) as TextView).let { c ->
                c.setTextColor(if (i == s) 0xFF121216.toInt() else Color.WHITE)
                (c.background as GradientDrawable).setColor(if (i == s) Color.WHITE else 0x24FFFFFF)
            }
            chips.getChildAt(s)?.let { c -> chipRow.smoothScrollTo(c.left - (chipRow.width - c.width) / 2, 0) }
            letters.visibility = if (s == 0) View.VISIBLE else View.INVISIBLE
            dots?.let { marks.removeView(it) }
            val count = (sections.getOrNull(s + 1)?.second ?: leaves.pages.size) - sections[s].second
            dots = if (s == 0 || count < 2) null else Dots(context, count, Color.WHITE).also { marks.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        }
        dots?.at = at - sections[s].second
        if (s == 0) letters.here = leaves.pages[page].map { Scrubber.letter(it.label) }.toSet()
    }

    private fun to(letter: String) {
        removeCallbacks(undim)
        val i = apps.indexOfFirst { Scrubber.letter(it.label) == letter }
        if (i < 0) return
        leaves.jump(i / leaves.pages[0].size)
        leaves.point { Scrubber.letter(it.label) == letter }
    }

    /** Whether a sideways swipe that begins here belongs to something else than the pages. */
    fun keeps(x: Float, y: Float): Boolean = listOf(marks, shelf, field).any { v -> v.isShown && over(v, x, y) }
    fun overLetters(x: Float, y: Float) = letters.isShown && over(letters, x, y)

    private fun over(v: View, x: Float, y: Float): Boolean {
        val p = IntArray(2)
        v.getLocationInWindow(p)
        return x >= p[0] && x < p[0] + v.width && y >= p[1] && y < p[1] + v.height
    }

    fun canPull() = !results.isShown || !results.canScrollVertically(-1)

    // ---- the cursor

    /** Opening: whichever way it came up, it begins with all apps, and the box may be typed in. */
    fun wake() {
        if (awake) return
        reset()
        awake = true
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
    }

    /**
     * Shutting. From here on nothing inside can have the cursor. Android brings the keyboard up by itself for whatever has it
     * when home comes back to the front, and the next one to open the drawer would find it in the middle of a search.
     */
    fun sleep() {
        awake = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        rest()
    }

    /** Takes the cursor out of the box. With nothing typed, that is back to all apps. */
    fun rest() {
        if (!typing) return
        // Older versions of Android look for somewhere else to put it, and would find the box again.
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        field.clearFocus()
        if (awake) descendantFocusability = FOCUS_BEFORE_DESCENDANTS
    }

    /** All apps from the first page, nothing typed. */
    fun reset() {
        rest()
        if (field.text.isNotEmpty()) field.text.clear() else look()
        leaves.point(null)
        leaves.jump(0)
        leaves.prepare()
        chipRow.scrollTo(0, 0)
    }

    // ---- searching

    private var turn = 0

    private fun look() {
        val q = query
        val now = ++turn
        val on = searching
        // Nothing typed yet: all apps stay, and suggestions take the place of letters and kinds.
        val ready = typing && !on
        leaves.visibility = if (on) View.INVISIBLE else View.VISIBLE
        results.visibility = if (on) View.VISIBLE else View.GONE
        stage.trim()
        sight(marks, !on && !ready)
        sight(shelf, !ready)
        chipRow.visibility = if (on) View.GONE else View.VISIBLE
        pillRow.visibility = if (on) View.VISIBLE else View.GONE
        if (!ready) sight(hints, false) else if (hints.visibility != View.VISIBLE) suggest()
        if (!on) {
            best = null
            found.removeAllViews()
            return
        }
        val list = Search.rank(q, entries, host.ranks(), host.picks()).take(8).mapNotNull { byId[it] }
        val answer = Search.answer(q)
        val quick = host.quick(q)
        pills.removeAllViews()
        val away = host.elsewhere(q)
        away.forEach { (name, go) -> pills.addView(chip(name, go)) }
        pillRow.scrollTo(0, 0)
        best = when {
            answer != null -> ({ host.copy(answer.text) })
            list.isNotEmpty() -> ({ host.open(list[0], null, q) })
            quick.isNotEmpty() -> quick[0].action
            else -> away.firstOrNull()?.second
        }
        show(q, list, answer, quick)
        host.slow(q, list) { more ->
            if (now != turn || more.isEmpty()) return@slow
            if (list.isEmpty() && answer == null) best = more[0].action
            show(q, list, answer, more + quick)
        }
    }

    private fun suggest() {
        hints.removeAllViews()
        val list = if (roomy) host.wanted(Leaves.COLUMNS) else emptyList()
        if (list.isEmpty()) return
        hints.addView(words("Suggestions", 13f, 0x99FFFFFF.toInt()), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.setMargins(dp(20), dp(8), 0, dp(6)) })
        hints.addView(line(list) { null }, LayoutParams(MATCH_PARENT, dp(94)).also { it.setMargins(dp(8), 0, dp(8), 0) })
        sight(hints, true)
    }

    /** Rows come softly, for whoever is looking, and leave at once. */
    private fun sight(v: View, on: Boolean) {
        val to = if (on) View.VISIBLE else View.GONE
        if (v.visibility == to) return
        v.visibility = to
        v.animate().cancel()
        v.alpha = if (on && open > 0.6f) 0f else 1f
        if (v.alpha < 1f) v.animate().alpha(1f).setDuration(180).start()
    }

    /** One row of apps, each on what [back] gives for it. */
    private fun line(list: List<App>, back: (App) -> GradientDrawable?) = LinearLayout(context).apply {
        clipChildren = false
        list.forEach { app ->
            val f = frames.getOrPut(app.id) { host.frame(app) }
            (f.parent as? ViewGroup)?.removeView(f)
            f.background = back(app)
            addView(f, LayoutParams(0, MATCH_PARENT, 1f))
        }
        repeat(Leaves.COLUMNS - list.size) { addView(View(context), LayoutParams(0, 1, 1f)) }
    }

    /** The best is lowest, right above the box; what is less likely stacks up from there. */
    private fun show(q: String, list: List<App>, answer: Search.Answer?, hits: List<Hit>) {
        found.removeAllViews()
        if (hits.isNotEmpty()) found.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = 22 * unit }
            clipToOutline = true
            hits.take(6).reversed().forEachIndexed { i, h ->
                if (i > 0) addView(View(context).apply { setBackgroundColor(0x1AFFFFFF) }, LayoutParams(MATCH_PARENT, 1).also { it.marginStart = dp(62) })
                addView(row(h))
            }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(8), dp(8), dp(8), dp(10)) })
        if (answer != null) found.addView(LinearLayout(context).apply {
            orientation = VERTICAL
            contentDescription = "Answer"
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = 22 * unit }
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(words(answer.note + "  ·  tap to copy", 13f, 0x99FFFFFF.toInt()))
            addView(words(answer.text, 28f, Color.WHITE, Face.bold))
            setOnClickListener { host.copy(answer.text) }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(8), 0, dp(8), dp(10)) })
        if (list.isEmpty() && answer == null && hits.isEmpty()) found.addView(words("Nothing here for “$q”. Look elsewhere:", 14f, 0x99FFFFFF.toInt()), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.setMargins(dp(12), 0, 0, dp(10)) })
        // The row with the best match is the lower one.
        list.chunked(Leaves.COLUMNS).reversed().forEach { some ->
            found.addView(line(some) { if (answer == null && it === list[0]) GradientDrawable().apply { setColor(0x2EFFFFFF); cornerRadius = 20 * unit } else null }, LayoutParams(MATCH_PARENT, dp(94)))
        }
        results.post { results.scrollTo(0, found.height) }
    }

    private fun row(h: Hit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = h.title
        setPadding(dp(12), dp(8), dp(6), dp(8))
        minimumHeight = dp(56)
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        addView(ImageView(context).apply {
            if (h.icon is Bitmap) setImageBitmap(h.icon) else {
                setImageResource(h.icon as Int)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { setColor(0x2EFFFFFF); cornerRadius = 11 * unit }
            }
        }, LayoutParams(dp(38), dp(38)).also { it.marginEnd = dp(12) })
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(words(h.title, 16f, Color.WHITE))
            if (h.note.isNotEmpty()) addView(words(h.note, 12.5f, 0x99FFFFFF.toInt()))
        }, LayoutParams(0, WRAP_CONTENT, 1f))
        h.side?.let { (icon, go) ->
            addView(ImageView(context).apply {
                setImageResource(icon)
                contentDescription = "Message ${h.title}"
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener { go() }
            }, LayoutParams(dp(46), dp(46)))
        }
        setOnClickListener { h.action() }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(undim)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val MARKS = 34
        const val SHELF = 44
        const val BOX = 50
    }
}
