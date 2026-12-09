package com.magmaslime.findwhatyouneed

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity(), SensorEventListener {

    companion object {
        private const val UNIT_STEPS = 0
        private const val UNIT_M = 1
        private const val UNIT_FT = 2
        private const val STEP_M = 0.75f          // average step length
        private const val ARRIVE_M = 30f          // "treasure found" radius
        private const val LOCK_DEG = 10f          // needle counts as lined up within this
        private const val UNLOCK_DEG = 25f        // must swing this far off before buzzing again
        private const val CACHE_MAX_AGE_MS = 12 * 3600_000L
        private const val REFRESH_MS = 15 * 60_000L
        private const val RESEARCH_AFTER_M = 150f     // look again after walking this far
        private const val SAVED_SPOT_MAX_AGE_MS = 7 * 24 * 3600_000L
        private const val DETECTOR_M = 100f           // metal-detector beeps start here
    }

    // colors
    private val bg = Color.rgb(0x0C, 0x0D, 0x10)
    private val card = Color.rgb(0x1A, 0x1C, 0x21)
    private val dim = Color.rgb(0x7E, 0x83, 0x8C)
    private val faint = Color.rgb(0x4A, 0x4E, 0x57)
    private val fg = Color.rgb(0xF2, 0xF3, 0xF5)
    private val red = Color.rgb(0xFF, 0x45, 0x3A)
    private val hiddenBlocks = "█".repeat(14)

    // views
    private lateinit var compass: CompassView
    private lateinit var categoryText: TextView
    private lateinit var drunkText: TextView
    private lateinit var distanceText: TextView
    private lateinit var revealBox: TextView
    private lateinit var revealHint: TextView
    private lateinit var headingValue: TextView
    private lateinit var bearingValue: TextView
    private lateinit var unitValue: TextView
    private lateinit var quipText: TextView
    private lateinit var footerText: TextView

    // system
    private lateinit var prefs: SharedPreferences
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private var vibrator: Vibrator? = null
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // state
    private var desire = Desire.BOTH
    private var unit = UNIT_STEPS
    private var drunkMode = true
    private var here: Location? = null
    private var declination = 0f
    private var headingX = 1f
    private var headingY = 0f
    private var trueHeading = 0f
    private var headingReady = false
    private var places: List<Place> = emptyList()
    private var pick = 0
    private var revealedTarget: Place? = null
    private var arrivedAt: Place? = null
    private var lockArmed = true
    private var fetching = false
    private var refetchWanted = false
    private var fetchedAt: Location? = null
    private var fetchedFor: Desire? = null
    private var fetchedTime = 0L
    private var askedPermission = false
    private var lastNumbersNs = 0L
    private var lastSaved: Location? = null
    private lateinit var sfx: Sfx
    private lateinit var soundText: TextView
    private var lastResultWasNothing = false
    /** False while we only have a remembered/old position: no buzzing or "found it" on a guess. */
    private var liveFix = false

    private val rot = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orient = FloatArray(3)
    private var gravity: FloatArray? = null
    private var geomag: FloatArray? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onNewLocation(location)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
        }

        override fun onProviderEnabled(provider: String) {
        }

        override fun onProviderDisabled(provider: String) {
        }
    }

    /** Once a minute: update drunk mode for the time of night and refresh stale results. */
    private val minuteTick = object : Runnable {
        override fun run() {
            refreshDrunk()
            maybeFetch()
            main.postDelayed(this, 60_000L)
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getPreferences(MODE_PRIVATE)
        desire = Desire.values().getOrNull(prefs.getInt("desire", 0)) ?: Desire.BOTH
        unit = prefs.getInt("unit", UNIT_STEPS).coerceIn(UNIT_STEPS, UNIT_FT)
        drunkMode = prefs.getBoolean("drunk", true)
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        vibrator = findVibrator()
        sfx = Sfx(this)
        sfx.enabled = prefs.getBoolean("sound", true)
        setContentView(buildUi())
        refreshSound()
        // load the bundled shop map first; searches queue up behind it on the same thread
        io.execute {
            OfflineShops.load(applicationContext)
            main.post { if (!isDestroyed) refreshFooter() }
        }
        refreshCategory()
        refreshDrunk()
        refreshFooter()
        places = loadCache(desire)
        quip(Quips.locating())
        if (restoreSavedSpot()) quip(Quips.fromSavedSpot())
        renderTarget()
    }

    override fun onResume() {
        super.onResume()
        startSensors()
        startLocation()
        main.removeCallbacks(minuteTick)
        main.post(minuteTick)
        main.removeCallbacks(detectorTick)
        main.postDelayed(detectorTick, 1000L)
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        main.removeCallbacks(minuteTick)
        main.removeCallbacks(detectorTick)
        try {
            locations.removeUpdates(locationListener)
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        sfx.release()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(bg)
            setPadding(dp(20), dp(20), dp(20), dp(12))
        }

        root.addView(label("WHAT YOU WANT MOST", 11f, dim, spacing = 0.3f), wrap())
        categoryText = label("", 18f, fg, bold = true)
        root.addView(categoryText, wrap(top = 4))
        val toggles = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        drunkText = label("", 10f, dim, spacing = 0.2f).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { toggleDrunk() }
        }
        soundText = label("", 10f, dim, spacing = 0.2f).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { toggleSound() }
        }
        toggles.addView(drunkText, wrap())
        toggles.addView(label("|", 10f, faint), wrap())
        toggles.addView(soundText, wrap())
        root.addView(toggles, wrap(top = 2))

        compass = CompassView(this).apply {
            setOnClickListener {
                shake()
                sfx.play(Sfx.Sound.SPIN)
                quip(Quips.shaken())
            }
        }
        root.addView(compass, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        distanceText = label("···", 54f, fg).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            maxLines = 1
        }
        root.addView(distanceText, wrap())

        revealBox = label(hiddenBlocks, 16f, faint, bold = true).apply {
            background = rounded(card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { onRevealTapped() }
        }
        root.addView(revealBox, full(top = 6))
        revealHint = label("TAP TO REVEAL", 10f, dim, spacing = 0.25f)
        root.addView(revealHint, wrap(top = 6))

        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        headingValue = stat(stats, "HEADING")
        bearingValue = stat(stats, "BEARING")
        unitValue = stat(stats, "UNIT")
        (unitValue.parent as View).setOnClickListener { cycleUnits() }
        root.addView(stats, full(top = 14))

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val change = label("‹  CHANGE CATEGORY", 11f, dim, spacing = 0.2f).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(12))
            setOnClickListener { changeCategory() }
        }
        val next = label("NEXT SPOT  ›", 11f, dim, spacing = 0.2f).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(12))
            setOnClickListener { nextSpot() }
        }
        buttons.addView(change, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(next, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons, full(top = 4))

        quipText = label("", 13f, dim).apply {
            setTypeface(typeface, Typeface.ITALIC)
            setOnClickListener { if (!hasLocationPermission()) openAppSettings() }
        }
        root.addView(quipText, full(top = 2))

        footerText = label("", 9f, faint)
        root.addView(footerText, wrap(top = 8))
        return root
    }

    private fun refreshFooter() {
        val map = if (OfflineShops.ready) {
            val month = SimpleDateFormat("MMM yyyy", Locale.US).format(Date(OfflineShops.builtAtMs))
            String.format(Locale.US, "%,d shops saved on phone (%s)", OfflineShops.count, month)
        } else {
            "online shop map"
        }
        footerText.text = "Pirates 20+ only · $map · © OpenStreetMap contributors"
    }

    private fun stat(row: LinearLayout, name: String): TextView {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(card)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        box.addView(label(name, 9f, dim, spacing = 0.2f), wrap())
        val value = label("—", 16f, fg, bold = true)
        box.addView(value, wrap(top = 2))
        val params = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        if (row.childCount > 0) params.marginStart = dp(8)
        row.addView(box, params)
        return value
    }

    private fun label(
        text: String,
        sp: Float,
        color: Int,
        bold: Boolean = false,
        spacing: Float = 0f
    ): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        letterSpacing = spacing
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10).toFloat()
    }

    private fun wrap(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).also { it.topMargin = dp(top) }

    private fun full(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).also { it.topMargin = dp(top) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun quip(text: String) {
        quipText.text = text
    }

    private fun refreshCategory() {
        categoryText.text = "${desire.emoji}  ${desire.label.uppercase(Locale.US)}"
    }

    private fun target(): Place? = places.getOrNull(pick)

    private fun renderTarget() {
        val t = target()
        val me = here
        if (t == null || me == null) {
            compass.bearing = null
            compass.locked = false
            val searchedAndEmpty = fetchedAt != null && fetchedFor == desire && places.isEmpty() && !fetching
            setDistance(if (searchedAndEmpty) "∞" else "···", fg)
            revealBox.text = hiddenBlocks
            revealBox.setTextColor(faint)
            revealHint.text = "TAP TO REVEAL"
            bearingValue.text = "—"
        } else {
            compass.bearing = norm(me.bearingTo(t.location()))
            if (revealedTarget == t) {
                revealBox.text = t.name
                revealBox.setTextColor(fg)
                val parts = listOf(t.kind.uppercase(Locale.US), t.hoursLabel(), "TAP TO NAVIGATE")
                revealHint.text = parts.filter { it.isNotEmpty() }.joinToString("  ·  ")
            } else {
                revealBox.text = hiddenBlocks
                revealBox.setTextColor(faint)
                revealHint.text = "TAP TO REVEAL"
            }
        }
        updateNumbers(throttled = false)
        checkLockAndArrival()
    }

    private fun updateNumbers(throttled: Boolean) {
        val now = System.nanoTime()
        if (throttled && now - lastNumbersNs < 200_000_000L) return
        lastNumbersNs = now
        headingValue.text = "${trueHeading.roundToInt() % 360}°"
        unitValue.text = when (unit) {
            UNIT_M -> "M"
            UNIT_FT -> "FT"
            else -> "STEPS"
        }
        val t = target() ?: return
        val me = here ?: return
        val b = norm(me.bearingTo(t.location()))
        bearingValue.text = "${b.roundToInt() % 360}°"
        val meters = me.distanceTo(t.location())
        if (meters <= ARRIVE_M) setDistance("FOUND IT", red) else setDistance(formatDistance(meters), fg)
    }

    private fun setDistance(text: String, color: Int) {
        if (distanceText.text.toString() != text) {
            distanceText.text = text
            distanceText.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (text.length > 9) 42f else 54f)
        }
        distanceText.setTextColor(color)
    }

    private fun formatDistance(meters: Float): String = when (unit) {
        UNIT_FT -> {
            val feet = meters * 3.28084f
            if (feet < 1000f) "${feet.roundToInt()}ft" else String.format(Locale.US, "%.1fmi", meters / 1609.344f)
        }
        UNIT_M -> {
            if (meters < 1000f) "${meters.roundToInt()}m" else String.format(Locale.US, "%.1fkm", meters / 1000f)
        }
        else -> {
            val steps = (meters / STEP_M).roundToInt()
            String.format(Locale.US, "%,d %s", steps, if (steps == 1) "step" else "steps")
        }
    }

    // ---------------------------------------------------------------- lock-on buzz + treasure found

    private fun checkLockAndArrival() {
        val t = target()
        val me = here
        if (t == null || me == null || !liveFix) {
            compass.locked = false
            return
        }
        val meters = me.distanceTo(t.location())
        if (meters <= ARRIVE_M) {
            compass.locked = false
            if (arrivedAt != t) {
                arrivedAt = t
                revealedTarget = t
                compass.celebrate()
                sfx.play(Sfx.Sound.FANFARE)
                buzz(longArrayOf(0, 90, 70, 90, 70, 450))
                quip(Quips.arrived(desire))
                renderTarget()
            }
            return
        }
        if (arrivedAt == t && meters > ARRIVE_M * 3) arrivedAt = null
        if (!headingReady) return
        val off = abs(angleDiff(norm(me.bearingTo(t.location())), trueHeading))
        if (off < LOCK_DEG) {
            compass.locked = true
            if (lockArmed) {
                lockArmed = false
                sfx.play(Sfx.Sound.LOCK, 0.8f)
                buzz(longArrayOf(0, 35, 70, 35))
            }
        } else {
            compass.locked = false
            if (off > UNLOCK_DEG) lockArmed = true
        }
    }

    @Suppress("DEPRECATION")
    private fun findVibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
    } catch (e: Exception) {
        null
    }

    @Suppress("DEPRECATION")
    private fun buzz(pattern: LongArray) {
        val v = vibrator ?: return
        try {
            if (!v.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(pattern, -1)
            }
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- drunk mode

    private fun drunkLevel(hour: Int): Float = when (hour) {
        in 6..17 -> 0f
        18 -> 0.1f
        19 -> 0.2f
        20 -> 0.3f
        21 -> 0.45f
        22 -> 0.55f
        23 -> 0.7f
        0 -> 0.8f
        1 -> 0.9f
        2, 3, 4 -> 1f
        5 -> 0.6f
        else -> 0f
    }

    private fun drunkName(level: Float): String = when {
        level <= 0f -> "SOBER"
        level < 0.35f -> "WARMING UP"
        level < 0.65f -> "TIPSY"
        level < 0.95f -> "WOBBLY"
        else -> "LEGLESS"
    }

    private fun refreshDrunk() {
        val level = if (drunkMode) drunkLevel(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) else 0f
        compass.wobble = level
        sfx.drunk = level
        drunkText.text = if (drunkMode) "DRUNK MODE · ${drunkName(level)}" else "DRUNK MODE · OFF"
    }

    private fun toggleDrunk() {
        drunkMode = !drunkMode
        prefs.edit().putBoolean("drunk", drunkMode).apply()
        refreshDrunk()
        sfx.play(if (drunkMode) Sfx.Sound.GLUG else Sfx.Sound.TICK)
        quip(if (drunkMode) Quips.drunkOn() else Quips.drunkOff())
    }

    // ---------------------------------------------------------------- sound

    private fun refreshSound() {
        soundText.text = if (sfx.enabled) "SOUND · ON" else "SOUND · OFF"
    }

    private fun toggleSound() {
        sfx.enabled = !sfx.enabled
        prefs.edit().putBoolean("sound", sfx.enabled).apply()
        refreshSound()
        sfx.play(Sfx.Sound.CHIME, 0.7f)
        quip(if (sfx.enabled) Quips.soundOn() else Quips.soundOff())
    }

    /** Metal detector: beeps faster the closer you get, inside the last 100 m. */
    private val detectorTick = object : Runnable {
        override fun run() {
            var wait = 1000L
            val t = target()
            val me = here
            if (sfx.enabled && liveFix && t != null && me != null) {
                val meters = me.distanceTo(t.location())
                if (meters > ARRIVE_M && meters < DETECTOR_M) {
                    val closeness = (meters - ARRIVE_M) / (DETECTOR_M - ARRIVE_M) // 0 = there, 1 = far
                    sfx.play(Sfx.Sound.BEEP, 0.35f + 0.4f * (1f - closeness))
                    wait = (220 + 1400 * closeness).toLong()
                }
            }
            main.postDelayed(this, wait)
        }
    }

    // ---------------------------------------------------------------- actions

    private fun onRevealTapped() {
        val t = target()
        if (t == null) {
            compass.shake()
            sfx.play(Sfx.Sound.SPIN, 0.6f)
            quip(Quips.patience())
            return
        }
        if (revealedTarget != t) {
            revealedTarget = t
            sfx.play(Sfx.Sound.REVEAL)
            renderTarget()
            quip(Quips.revealed())
            return
        }
        val uri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=${t.lat},${t.lon}&travelmode=walking"
        )
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            quip("No map app aboard. Just follow the needle.")
        }
    }

    private fun changeCategory() {
        desire = desire.next()
        prefs.edit().putInt("desire", desire.ordinal).apply()
        places = loadCache(desire)
        val me = here
        if (me != null) places = places.sortedBy { me.distanceTo(it.location()) }
        pick = 0
        revealedTarget = null
        refreshCategory()
        sfx.play(
            when (desire) {
                Desire.BEER -> Sfx.Sound.BEER
                Desire.CIGGIES -> Sfx.Sound.CIGGIES
                Desire.BOTH -> Sfx.Sound.BOTH
            }
        )
        quip(Quips.searching())
        renderTarget()
        maybeFetch(force = true)
    }

    private fun nextSpot() {
        if (places.size < 2) {
            compass.shake()
            sfx.play(Sfx.Sound.SPIN, 0.6f)
            quip(if (places.isEmpty()) Quips.patience() else "This is the only one. Destiny.")
            return
        }
        sfx.play(Sfx.Sound.TICK)
        pick = (pick + 1) % min(places.size, 10)
        quip(Quips.next(pick + 1))
        renderTarget()
    }

    private fun cycleUnits() {
        unit = (unit + 1) % 3
        prefs.edit().putInt("unit", unit).apply()
        renderTarget()
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- heading

    private fun startSensors() {
        val rotation = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotation != null) {
            sensors.registerListener(this, rotation, SensorManager.SENSOR_DELAY_GAME)
            return
        }
        val acc = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val mag = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (acc != null && mag != null) {
            sensors.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
            sensors.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME)
        } else {
            quip("This phone has no compass. Face north and hope.")
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val e = event ?: return
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                updateHeading()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                gravity = e.values.clone()
                headingFromAccelMag()
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                geomag = e.values.clone()
                headingFromAccelMag()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE && sensor?.type != Sensor.TYPE_ACCELEROMETER) {
            quip("Compass is confused. Wave the phone in a figure 8.")
        }
    }

    private fun headingFromAccelMag() {
        val g = gravity ?: return
        val m = geomag ?: return
        if (SensorManager.getRotationMatrix(rot, null, g, m)) updateHeading()
    }

    private fun updateHeading() {
        SensorManager.getOrientation(rot, orient)
        var azimuth = orient[0]
        if (abs(orient[1]) > 0.87f) {
            // phone held upright: measure where the back of the phone faces instead
            SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
            SensorManager.getOrientation(remapped, orient)
            azimuth = orient[0]
        }
        // smooth on the unit circle so 359° -> 1° doesn't swing all the way round
        val k = 0.12f
        headingX += (cos(azimuth) - headingX) * k
        headingY += (sin(azimuth) - headingY) * k
        val magnetic = Math.toDegrees(atan2(headingY, headingX).toDouble()).toFloat()
        trueHeading = norm(magnetic + declination)
        headingReady = true
        compass.heading = trueHeading
        updateNumbers(throttled = true)
        checkLockAndArrival()
    }

    // ---------------------------------------------------------------- location

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasLocationPermission()) {
            if (!askedPermission) {
                askedPermission = true
                requestPermissions(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    7
                )
            } else {
                quip("No location, no treasure. Tap here to allow it.")
            }
            return
        }
        // 1) instant: the freshest position any app on the phone got recently
        val lastKnown = ArrayList<Location>()
        for (provider in listOf(
            LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER
        ) + fusedProvider()) {
            try {
                locations.getLastKnownLocation(provider)?.let { lastKnown.add(it) }
            } catch (e: Exception) {
            }
        }
        lastKnown.sortedBy { it.time }.forEach { onNewLocation(it) }

        // 2) live: Wi-Fi/cell (fast, rough) + fused (phone's best guess) + GPS (slow, precise)
        var anyOn = false
        for (provider in listOf(LocationManager.NETWORK_PROVIDER) + fusedProvider() + LocationManager.GPS_PROVIDER) {
            try {
                if (!locations.isProviderEnabled(provider)) continue
                anyOn = true
                locations.requestLocationUpdates(provider, 1000L, 2f, locationListener, Looper.getMainLooper())
            } catch (e: Exception) {
                // provider missing or permission only coarse: fine, use the others
            }
        }
        if (!anyOn) quip("Location is switched off. Turn it on, landlubber.")
    }

    private fun fusedProvider(): List<String> =
        if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()

    /** Start from where the phone was last time, so the needle can point before GPS wakes up. */
    private fun restoreSavedSpot(): Boolean {
        val time = prefs.getLong("spot_time", 0L)
        if (time == 0L || System.currentTimeMillis() - time > SAVED_SPOT_MAX_AGE_MS) return false
        val loc = Location("saved").apply {
            latitude = Double.fromBits(prefs.getLong("spot_lat", 0L))
            longitude = Double.fromBits(prefs.getLong("spot_lon", 0L))
            this.time = time
        }
        lastSaved = loc
        onNewLocation(loc)
        return true
    }

    private fun saveSpot(loc: Location) {
        if (loc.provider == "saved") return
        val prev = lastSaved
        if (prev != null && loc.time - prev.time < 30_000L && loc.distanceTo(prev) < 25f) return
        lastSaved = loc
        prefs.edit()
            .putLong("spot_lat", loc.latitude.toRawBits())
            .putLong("spot_lon", loc.longitude.toRawBits())
            .putLong("spot_time", loc.time)
            .apply()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            quip(Quips.searching())
            startLocation()
        } else {
            quip("No location, no treasure. Tap here to allow it.")
        }
    }

    private fun onNewLocation(loc: Location) {
        val prev = here
        if (prev != null) {
            if (loc.time < prev.time - 60_000L) return
            val muchWorse = loc.hasAccuracy() && prev.hasAccuracy() && loc.accuracy > prev.accuracy * 2f
            if (muchWorse && loc.time - prev.time < 10_000L) return
        }
        here = loc
        liveFix = loc.provider != "saved" && System.currentTimeMillis() - loc.time < 120_000L
        saveSpot(loc)
        declination = GeomagneticField(
            loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), System.currentTimeMillis()
        ).declination
        if (places.isNotEmpty() && fetchedFor != desire) {
            // remembered spots from another town are no use
            val nearest = places.minOf { loc.distanceTo(it.location()) }
            if (nearest > 20_000f) places = emptyList()
        }
        if (pick == 0 && places.isNotEmpty()) {
            places = places.sortedBy { loc.distanceTo(it.location()) }
        }
        renderTarget()
        maybeFetch()
    }

    // ---------------------------------------------------------------- searching

    private fun maybeFetch(force: Boolean = false) {
        val loc = here ?: return
        if (fetching) {
            refetchWanted = true
            return
        }
        val last = fetchedAt
        val fresh = System.currentTimeMillis() - fetchedTime < REFRESH_MS
        if (!force && last != null && fetchedFor == desire && fresh && last.distanceTo(loc) < RESEARCH_AFTER_M) return
        fetching = true
        val wanted = desire
        io.execute {
            val result = PlaceFinder.find(loc.latitude, loc.longitude, wanted)
            main.post { onFetched(loc, wanted, result) }
        }
    }

    private fun onFetched(loc: Location, wanted: Desire, result: FindResult) {
        if (isDestroyed) return
        fetching = false
        if (wanted != desire) {
            refetchWanted = false
            maybeFetch(force = true)
            return
        }
        when (result) {
            is FindResult.Found -> {
                fetchedAt = loc
                fetchedFor = wanted
                fetchedTime = System.currentTimeMillis()
                val me = here ?: loc
                val wasEmpty = places.isEmpty()
                val oldTarget = target()
                places = result.places.sortedBy { me.distanceTo(it.location()) }
                // if you chose "next spot", keep pointing at that one after a re-search
                val kept = if (pick != 0 && oldTarget != null) places.indexOf(oldTarget) else -1
                pick = if (kept >= 0) kept else 0
                saveCache(wanted, places)
                if (wasEmpty || oldTarget != target()) {
                    quip(Quips.found(wanted))
                    sfx.play(Sfx.Sound.CHIME, 0.7f)
                }
                lastResultWasNothing = false
            }
            is FindResult.NothingNearby -> {
                fetchedAt = loc
                fetchedFor = wanted
                fetchedTime = System.currentTimeMillis()
                places = emptyList()
                pick = 0
                saveCache(wanted, places)
                quip(Quips.nothing())
                if (!lastResultWasNothing) sfx.play(Sfx.Sound.TROMBONE)
                lastResultWasNothing = true
            }
            is FindResult.Failed -> {
                // only happens outside the bundled map (not Japan/Mongolia)
                quip("Outside the saved map and the online maps are down. Retrying…")
                main.postDelayed({ maybeFetch(force = true) }, 15_000L)
            }
        }
        renderTarget()
        if (refetchWanted) {
            refetchWanted = false
            maybeFetch()
        }
    }

    // ---------------------------------------------------------------- remembered spots

    private fun saveCache(d: Desire, list: List<Place>) {
        try {
            val arr = JSONArray()
            for (p in list) arr.put(p.toJson())
            val o = JSONObject().put("t", System.currentTimeMillis()).put("places", arr)
            prefs.edit().putString("cache_${d.name}", o.toString()).apply()
        } catch (e: Exception) {
        }
    }

    private fun loadCache(d: Desire): List<Place> {
        val raw = prefs.getString("cache_${d.name}", null) ?: return emptyList()
        return try {
            val o = JSONObject(raw)
            if (System.currentTimeMillis() - o.optLong("t") > CACHE_MAX_AGE_MS) {
                emptyList()
            } else {
                val arr = o.getJSONArray("places")
                (0 until arr.length())
                    .mapNotNull { Place.fromJson(arr.getJSONObject(it)) }
                    .filter { it.openState() != OpeningHours.State.CLOSED }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun angleDiff(target: Float, current: Float): Float {
        var d = (target - current) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    private fun norm(a: Float): Float = ((a % 360f) + 360f) % 360f
}
