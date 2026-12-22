package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread
import kotlin.math.abs

class HomeActivity : Activity(), Blocks.Actions {
    private lateinit var apps: Apps
    private lateinit var store: Store
    private lateinit var screen: Layout
    private lateinit var blocks: Blocks
    private lateinit var root: Root
    private lateinit var home: LinearLayout
    private lateinit var pager: FrameLayout
    private var pageView: PageView? = null
    private var drawer: View? = null
    private var page = 0
    private var editing = false
    private val main = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private val reload = Runnable {
        apps.reload()
        closeDrawer()
        render()
    }
    private val appChanges = object : LauncherApps.Callback() {
        private fun changed() {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 500)
        }

        override fun onPackageRemoved(p: String, u: UserHandle) = changed()
        override fun onPackageAdded(p: String, u: UserHandle) = changed()
        override fun onPackageChanged(p: String, u: UserHandle) = changed()
        override fun onPackagesAvailable(p: Array<String>, u: UserHandle, r: Boolean) = changed()
        override fun onPackagesUnavailable(p: Array<String>, u: UserHandle, r: Boolean) = changed()
    }

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        apps = Apps(this).apply { reload() }
        screen = store.layout() ?: Layout.starter(apps.favourites(), apps.all.map { it.id }).also { store.save(it, null) }

        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        root = Root()
        root.setOnApplyWindowInsetsListener { v, i ->
            v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        home = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        render()
        apps.watch(appChanges)
    }

    override fun onDestroy() {
        apps.unwatch(appChanges)
        main.removeCallbacks(reload)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The Home button was pressed.
        closeDrawer()
        editing = false
        page = 0
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer != null -> closeDrawer()
            editing -> { editing = false; render() }
            page != 0 -> { page = 0; render() }
        }
    }

    // ---- drawing the home screen

    private fun render(slide: Int = 0) {
        page = page.coerceIn(0, screen.pages.lastIndex)
        val theme = screen.theme
        blocks = Blocks(this, apps, theme, this)
        val top = Color.parseColor(theme.background)
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, theme.background2?.let { Color.parseColor(it) } ?: top),
        )

        home.removeAllViews()
        pager = FrameLayout(this).apply { setPadding(dp(10), dp(6), dp(10), 0) }
        home.addView(pager, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val view = PageView(this, screen.pages[page], blocks::build)
        view.editing = editing
        view.onDrop = ::drop
        view.onPick = ::pick
        pageView = view
        pager.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (slide != 0) {
            view.translationX = slide * root.width / 2f
            view.alpha = 0f
            view.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }

        if (screen.pages.size > 1) home.addView(TextView(this).apply {
            text = screen.pages.indices.joinToString(" ") { if (it == page) "●" else "○" }
            contentDescription = "Page ${page + 1} of ${screen.pages.size}"
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(theme.text))
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(18)))

        if (editing) home.addView(editBar(), LinearLayout.LayoutParams(MATCH_PARENT, dp(84)))
        else {
            val dock = screen.dock.mapNotNull { apps[it] }
            if (dock.isNotEmpty()) home.addView(LinearLayout(this).apply {
                setPadding(dp(10), 0, dp(10), dp(4))
                dock.forEach { addView(blocks.appView(it, null, labels = false), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(80)))
        }
    }

    private fun apply(new: Layout) {
        store.save(new, undoable = screen)
        screen = new
        render()
    }

    private fun undo() {
        val old = store.undo()
        if (old == null) toast("Nothing to undo") else {
            screen = old
            render()
        }
    }

    // ---- Blocks.Actions

    override fun open(app: App) = apps.open(app)
    override fun ask() = showAsk()
    override fun drawer(search: Boolean) = openDrawer(search)
    override fun openFolder(item: Item) {
        lateinit var dialog: AlertDialog
        val inside = item.apps.mapNotNull { apps[it] }
        val grid = appGrid({ inside }) { dialog.dismiss(); open(it) }
        dialog = AlertDialog.Builder(this).setTitle(item.text ?: "Folder").setView(grid).show()
    }

    // ---- gestures

    private fun gesture(name: String) {
        when (val a = screen.gestures[name] ?: "none") {
            "drawer" -> openDrawer(false)
            "ask" -> showAsk()
            "none" -> Unit
            else -> apps[a.removePrefix("app:")]?.let { open(it) }
        }
    }

    private fun turn(by: Int) {
        if (page + by !in screen.pages.indices) return
        page += by
        render(slide = by)
    }

    /** Watches every touch for swipes and long presses, and takes it away from the views below once it is one. */
    @SuppressLint("ViewConstructor")
    private inner class Root : FrameLayout(this@HomeActivity) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var taken = false
        private var downX = 0f
        private var downY = 0f
        private val active get() = drawer == null && !editing

        private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (!active) return
                taken = true
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                showMenu()
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (active) gesture("doubleTap")
                return true
            }
        })

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                taken = false
                downX = ev.x
                downY = ev.y
            }
            if (active) {
                detector.onTouchEvent(ev)
                if (ev.actionMasked == MotionEvent.ACTION_UP && !taken) swipe(ev)
            }
            super.dispatchTouchEvent(ev)
            return true
        }

        private fun swipe(ev: MotionEvent) {
            val dx = ev.x - downX
            val dy = ev.y - downY
            if (maxOf(abs(dx), abs(dy)) < dp(48)) return
            taken = true
            post {
                if (abs(dx) > abs(dy)) turn(if (dx < 0) 1 else -1)
                else gesture(if (dy < 0) "swipeUp" else "swipeDown")
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!active) return false
            if (ev.actionMasked == MotionEvent.ACTION_MOVE && maxOf(abs(ev.x - downX), abs(ev.y - downY)) > slop) {
                return true
            }
            return taken
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent) = true
    }

    private fun showMenu() {
        val options = listOf<Pair<String, () -> Unit>>(
            "Ask Claude" to { showAsk() },
            "Move things by hand" to { editing = true; render() },
            "Undo last change" to { undo() },
            "Paste a layout" to { paste() },
            "Change wallpaper" to { startSafely(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
            "Settings" to { showSettings() },
        )
        AlertDialog.Builder(this).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }.show()
    }

    private fun startSafely(i: Intent) = try {
        startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    // ---- editing by hand

    private fun editBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(0xCC26221E.toInt())
        addView(TextView(context).apply {
            text = "Drag to move. Tap to resize or remove."
            setTextColor(Color.WHITE)
            setPadding(dp(16), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(Button(context).apply {
            text = "Done"
            setOnClickListener { editing = false; render() }
        })
    }

    private fun setItems(change: (Page) -> Page?) {
        val new = change(screen.pages[page])
        if (new == null) toast("There's no room for that") else
            apply(screen.copy(pages = screen.pages.mapIndexed { i, p -> if (i == page) new else p }))
    }

    private fun drop(i: Int, x: Int, y: Int) {
        val p = screen.pages[page]
        val item = p.items[i]
        val moved = item.copy(x = x.coerceIn(0, p.cols - item.w), y = y.coerceIn(0, p.rows - item.h))
        if (moved == item) return
        val hit = p.items.withIndex().filter { (j, o) -> j != i && o.overlaps(moved) }
        setItems {
            when {
                hit.isEmpty() -> p.copy(items = p.items.mapIndexed { j, o -> if (j == i) moved else o })
                // Dropped on something the same size: trade places.
                hit.size == 1 && hit[0].value.w == item.w && hit[0].value.h == item.h -> {
                    val o = hit[0]
                    p.copy(items = p.items.mapIndexed { j, k ->
                        when (j) {
                            i -> item.copy(x = o.value.x, y = o.value.y)
                            o.index -> k.copy(x = item.x, y = item.y)
                            else -> k
                        }
                    })
                }
                else -> null
            }
        }
    }

    private fun pick(i: Int) {
        fun resize(dw: Int, dh: Int) = setItems { p ->
            val new = p.items[i].let { it.copy(w = it.w + dw, h = it.h + dh) }
            if (p.fits(new, ignore = i)) p.copy(items = p.items.mapIndexed { j, o -> if (j == i) new else o }) else null
        }
        val options = arrayOf("Wider", "Narrower", "Taller", "Shorter", "Remove")
        AlertDialog.Builder(this).setItems(options) { _, o ->
            when (o) {
                0 -> resize(1, 0)
                1 -> resize(-1, 0)
                2 -> resize(0, 1)
                3 -> resize(0, -1)
                else -> setItems { p -> p.copy(items = p.items.filterIndexed { j, _ -> j != i }) }
            }
        }.show()
    }

    // ---- all apps

    private fun appGrid(shown: () -> List<App>, open: (App) -> Unit) = GridView(this).apply {
        numColumns = 4
        verticalSpacing = dp(8)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        clipToPadding = false
        val look = Blocks(context, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0), this@HomeActivity)
        adapter = object : BaseAdapter() {
            override fun getCount() = shown().size
            override fun getItem(i: Int) = shown()[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val app = shown()[i]
                return look.appView(app, null, labels = true).apply {
                    layoutParams = android.widget.AbsListView.LayoutParams(MATCH_PARENT, dp(88))
                    setOnClickListener { open(app) }
                    setOnLongClickListener { appMenu(app); true }
                }
            }
        }
    }

    private fun openDrawer(search: Boolean) {
        if (drawer != null) return
        var shown = apps.all
        val grid = appGrid({ shown }) { closeDrawer(); open(it) }
        val field = EditText(this).apply {
            hint = "Search apps"
            setTextColor(Color.WHITE)
            setHintTextColor(0x99FFFFFF.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable) {
                    val q = s.toString().trim()
                    // Names that start with the search come first.
                    shown = apps.all.filter { it.label.contains(q, true) }.sortedBy { !it.label.startsWith(q, true) }
                    (grid.adapter as BaseAdapter).notifyDataSetChanged()
                }
            })
            setOnEditorActionListener { _, _, _ ->
                shown.firstOrNull()?.let { closeDrawer(); open(it) }
                true
            }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xE61A1715.toInt())
            isClickable = true
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(16), dp(12), dp(16), dp(4)) })
            addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        home.visibility = View.INVISIBLE
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        drawer = panel
        if (search) {
            field.requestFocus()
            field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
        }
    }

    private fun closeDrawer() {
        val d = drawer ?: return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(d.windowToken, 0)
        root.removeView(d)
        drawer = null
        home.visibility = View.VISIBLE
    }

    private fun appMenu(app: App) {
        AlertDialog.Builder(this).setTitle(app.label)
            .setItems(arrayOf("Add to home screen", "App info", "Uninstall")) { _, i ->
                when (i) {
                    0 -> {
                        closeDrawer()
                        setItems { p -> p.place(Item("app", 0, 0, 1, 1, app = app.id))?.let { p.copy(items = p.items + it) } }
                    }
                    1 -> apps.details(app)
                    else -> apps.uninstall(app)
                }
            }.show()
    }

    // ---- asking Claude

    private fun showAsk() {
        closeDrawer()
        val key = store.apiKey
        val field = EditText(this).apply {
            hint = "e.g. Put the clock at the bottom and make everything green"
            minLines = 2
            maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val status = TextView(this).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
            text = if (key.isEmpty()) "To change the screen from right here, add an API key in Settings. Without one, use the Claude app: " +
                "it opens with your request, then you copy the reply and choose Paste a layout." else ""
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(field)
            addView(status)
        }
        val dialog = AlertDialog.Builder(this).setTitle("What should change?").setView(box)
            .setPositiveButton(if (key.isEmpty()) "Add key" else "Change it", null)
            .setNeutralButton("Claude app", null)
            .setNegativeButton("Close", null)
            .create()
        var client: ClaudeClient? = null
        dialog.setOnDismissListener { client?.cancel() }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        dialog.show()
        field.requestFocus()

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val ask = field.text.toString().trim()
            if (ask.isEmpty()) status.text = "Type what you want first." else {
                dialog.dismiss()
                handOver(ask)
            }
        }
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            if (key.isEmpty()) {
                dialog.dismiss()
                showSettings()
                return@setOnClickListener
            }
            val ask = field.text.toString().trim()
            if (ask.isEmpty()) {
                status.text = "Type what you want first."
                return@setOnClickListener
            }
            send.isEnabled = false
            field.isEnabled = false
            status.text = "Claude is rearranging your screen…"
            val request = Prompt.request(ask, screen, apps.names, store.recent)
            val known = apps.ids.toSet()
            val c = ClaudeClient(key, store.model).also { client = it }
            thread {
                val result = runCatching { c.ask(request, known) }
                main.post {
                    if (c.cancelled || isDestroyed) return@post
                    send.isEnabled = true
                    field.isEnabled = true
                    result.onSuccess { answer ->
                        status.text = answer.message
                        if (answer.layout != null) {
                            store.recent += ask
                            apply(answer.layout)
                            field.setText("")
                            field.hint = "Anything else?"
                            // Undo sits in the same place as the hand-over button until the dialog closes.
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
                                text = "Undo"
                                setOnClickListener { undo(); status.text = "Undone." }
                            }
                        }
                    }.onFailure { status.text = if (it is ClaudeError) it.message else "Something went wrong. Try again." }
                }
            }
        }
    }

    /** No API key needed: send the request to the Claude app and bring the answer back with the clipboard. */
    private fun handOver(ask: String) {
        val text = Prompt.forChat(ask, screen, apps.names)
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Launcher request", text))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (startSafely(Intent(send).setPackage("com.anthropic.claude"))) {
            toast("Copy Claude's reply, then long-press the home screen and choose Paste a layout")
        } else {
            startSafely(Intent.createChooser(send, "Send to Claude"))
        }
    }

    private fun paste() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        val json = Layout.extractJson(text)
        if (json == null) {
            toast("There's no layout on the clipboard. Copy Claude's whole reply first.")
            return
        }
        val parsed = Layout.parse(json, apps.ids)
        apply(parsed.layout)
        toast(if (parsed.problems.isEmpty()) "New layout applied" else "Applied. ${parsed.problems.size} thing(s) didn't fit and were moved or left out.")
    }

    // ---- settings

    private fun showSettings() {
        val key = EditText(this).apply {
            hint = if (store.apiKey.isEmpty()) "Claude API key (sk-ant-…)" else "Key saved. Type here to replace it"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val models = RadioGroup(this).apply {
            Store.MODELS.forEachIndexed { i, (id, name) ->
                addView(RadioButton(context).apply { this.id = i + 1; text = name; isChecked = id == store.model })
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(key)
            addView(TextView(context).apply {
                text = "Get a key at platform.claude.com. It is billed per use, separately from a Claude subscription, and is stored encrypted on this phone. " +
                    "Each request sends Anthropic your words, your layout and the names of your installed apps."
                setPadding(dp(4), dp(4), dp(4), dp(12))
            })
            addView(models)
            addView(Button(context).apply { text = "Make this my home screen"; setOnClickListener { becomeDefault() } })
            addView(Button(context).apply {
                text = "Start over with the first layout"
                setOnClickListener {
                    apply(Layout.starter(apps.favourites(), apps.all.map { it.id }))
                    toast("Done. Undo brings your old screen back.")
                }
            })
            if (store.apiKey.isNotEmpty()) addView(Button(context).apply {
                text = "Forget the API key"
                setOnClickListener { store.apiKey = ""; toast("Key removed"); visibility = View.GONE }
            })
        }
        AlertDialog.Builder(this).setTitle("Settings")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                store.model = Store.MODELS.getOrNull(models.checkedRadioButtonId - 1)?.first ?: store.model
                val typed = key.text.toString().trim()
                if (typed.isNotEmpty()) try {
                    store.apiKey = typed
                } catch (_: Exception) {
                    toast("This phone couldn't store the key safely, so it wasn't saved")
                }
            }
            .setNegativeButton("Close", null).show()
    }

    @Suppress("DEPRECATION")
    private fun becomeDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
                return
            }
        }
        startSafely(Intent(Settings.ACTION_HOME_SETTINGS))
    }
}
