package com.magmaslime.findwhatyouneed

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity(), SensorEventListener {

    // colors
    private val bg = Color.rgb(0x0C, 0x0D, 0x10)
    private val card = Color.rgb(0x1A, 0x1C, 0x21)
    private val dim = Color.rgb(0x7E, 0x83, 0x8C)
    private val faint = Color.rgb(0x4A, 0x4E, 0x57)
    private val fg = Color.rgb(0xF2, 0xF3, 0xF5)
    private val hiddenBlocks = "█".repeat(14)

    // views
    private lateinit var compass: CompassView
    private lateinit var categoryText: TextView
    private lateinit var distanceText: TextView
    private lateinit var revealBox: TextView
    private lateinit var revealHint: TextView
    private lateinit var headingValue: TextView
    private lateinit var bearingValue: TextView
    private lateinit var unitValue: TextView
    private lateinit var quipText: TextView

    // system
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // state
    private var desire = Desire.BOTH
    private var imperial = false
    private var here: Location? = null
    private var declination = 0f
    private var headingX = 1f
    private var headingY = 0f
    private var trueHeading = 0f
    private var places: List<Place> = emptyList()
    private var pick = 0
    private var revealedTarget: Place? = null
    private var fetching = false
    private var refetchWanted = false
    private var fetchedAt: Location? = null
    private var fetchedFor: Desire? = null
    private var askedPermission = false
    private var lastNumbersNs = 0L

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

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val prefs = getPreferences(MODE_PRIVATE)
        desire = Desire.values().getOrNull(prefs.getInt("desire", 0)) ?: Desire.BOTH
        imperial = prefs.getBoolean("imperial", false)
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        setContentView(buildUi())
        refreshCategory()
        renderTarget()
        quip(Quips.searching())
    }

    override fun onResume() {
        super.onResume()
        startSensors()
        startLocation()
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        try {
            locations.removeUpdates(locationListener)
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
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

        compass = CompassView(this).apply {
            setOnClickListener {
                shake()
                quip(Quips.shaken())
            }
        }
        root.addView(compass, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        distanceText = label("···", 54f, fg).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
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
        (unitValue.parent as View).setOnClickListener { toggleUnits() }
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

        root.addView(
            label("Pirates 20+ only · Map data © OpenStreetMap contributors", 9f, faint),
            wrap(top = 8)
        )
        return root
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
            val searchedAndEmpty = fetchedAt != null && fetchedFor == desire && places.isEmpty() && !fetching
            distanceText.text = if (searchedAndEmpty) "∞" else "···"
            revealBox.text = hiddenBlocks
            revealBox.setTextColor(faint)
            revealHint.text = "TAP TO REVEAL"
            bearingValue.text = "—"
        } else {
            compass.bearing = norm(me.bearingTo(t.location()))
            if (revealedTarget == t) {
                revealBox.text = t.name
                revealBox.setTextColor(fg)
                revealHint.text = "${t.kind.uppercase(Locale.US)}  ·  TAP TO NAVIGATE"
            } else {
                revealBox.text = hiddenBlocks
                revealBox.setTextColor(faint)
                revealHint.text = "TAP TO REVEAL"
            }
        }
        updateNumbers(throttled = false)
    }

    private fun updateNumbers(throttled: Boolean) {
        val now = System.nanoTime()
        if (throttled && now - lastNumbersNs < 200_000_000L) return
        lastNumbersNs = now
        headingValue.text = "${trueHeading.roundToInt() % 360}°"
        unitValue.text = if (imperial) "FT" else "M"
        val t = target() ?: return
        val me = here ?: return
        val b = norm(me.bearingTo(t.location()))
        bearingValue.text = "${b.roundToInt() % 360}°"
        distanceText.text = formatDistance(me.distanceTo(t.location()))
    }

    private fun formatDistance(meters: Float): String = if (imperial) {
        val feet = meters * 3.28084f
        if (feet < 1000f) "${feet.roundToInt()}ft" else String.format(Locale.US, "%.1fmi", meters / 1609.344f)
    } else {
        if (meters < 1000f) "${meters.roundToInt()}m" else String.format(Locale.US, "%.1fkm", meters / 1000f)
    }

    // ---------------------------------------------------------------- actions

    private fun onRevealTapped() {
        val t = target()
        if (t == null) {
            compass.shake()
            quip(Quips.patience())
            return
        }
        if (revealedTarget != t) {
            revealedTarget = t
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
        getPreferences(MODE_PRIVATE).edit().putInt("desire", desire.ordinal).apply()
        places = emptyList()
        pick = 0
        revealedTarget = null
        refreshCategory()
        quip(Quips.searching())
        renderTarget()
        maybeFetch(force = true)
    }

    private fun nextSpot() {
        if (places.size < 2) {
            compass.shake()
            quip(if (places.isEmpty()) Quips.patience() else "This is the only one. Destiny.")
            return
        }
        pick = (pick + 1) % min(places.size, 10)
        quip(Quips.next(pick + 1))
        renderTarget()
    }

    private fun toggleUnits() {
        imperial = !imperial
        getPreferences(MODE_PRIVATE).edit().putBoolean("imperial", imperial).apply()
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
        compass.heading = trueHeading
        updateNumbers(throttled = true)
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
        var anyOn = false
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (!locations.isProviderEnabled(provider)) continue
                anyOn = true
                locations.requestLocationUpdates(provider, 2000L, 5f, locationListener, Looper.getMainLooper())
                locations.getLastKnownLocation(provider)?.let { onNewLocation(it) }
            } catch (e: Exception) {
                // provider missing or permission only coarse: fine, use the other one
            }
        }
        if (!anyOn) quip("Location is switched off. Turn it on, landlubber.")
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
        declination = GeomagneticField(
            loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), System.currentTimeMillis()
        ).declination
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
        if (!force && last != null && fetchedFor == desire && last.distanceTo(loc) < 300f) return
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
                val me = here ?: loc
                places = result.places.sortedBy { me.distanceTo(it.location()) }
                pick = 0
                quip(Quips.found(wanted))
            }
            is FindResult.NothingNearby -> {
                fetchedAt = loc
                fetchedFor = wanted
                places = emptyList()
                pick = 0
                quip(Quips.nothing())
            }
            is FindResult.Failed -> {
                quip("Map servers failed: ${result.reason}. Retrying…")
                main.postDelayed({ maybeFetch(force = true) }, 15_000L)
            }
        }
        renderTarget()
        if (refetchWanted) {
            refetchWanted = false
            maybeFetch()
        }
    }

    private fun norm(a: Float): Float = ((a % 360f) + 360f) % 360f
}
