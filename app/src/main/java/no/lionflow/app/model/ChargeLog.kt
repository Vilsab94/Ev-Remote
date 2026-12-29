package no.lionflow.app.model

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import no.lionflow.app.api.Http
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A place where you charge: Home or one of up to 5 known chargers. Price per kWh (0 = free). */
data class ChargePlace(
    val id: String,          // "home" or "k1".."k5"
    val name: String,
    val address: String,
    val lat: Double?,
    val lon: Double?,
    val price: Double,       // per kWh, 0 = free
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("address", address)
        .put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL).put("price", price)

    companion object {
        fun fromJson(j: JSONObject) = ChargePlace(
            j.optString("id"), j.optString("name"), j.optString("address"),
            if (j.isNull("lat")) null else j.optDouble("lat"), if (j.isNull("lon")) null else j.optDouble("lon"),
            j.optDouble("price", 0.0),
        )
    }
}

data class PlacesConfig(
    val home: ChargePlace? = null,
    val known: List<ChargePlace> = emptyList(),   // up to 5
    val publicAcPrice: Double = 0.0,              // estimate for unknown AC chargers, 0 = don't estimate
    val publicDcPrice: Double = 0.0,              // estimate for unknown fast chargers
    val currency: String = "kr",
)

/** One charging session, built from the car's own status reports. */
data class ChargeSession(
    val id: Long,
    val start: Long,
    val end: Long,
    val startPct: Double,
    val endPct: Double,
    val kwh: Double,
    val peakKw: Double?,
    val mode: String?,        // Slow (AC) | Quick (DC)
    val lat: Double?,
    val lon: Double?,
    val address: String?,     // looked up from the car's position
    val source: String?,      // charger name/operator if a known public charger is right there
    /** True when [kwh] comes from the energy the car reported in the battery (not from % × battery size). */
    val measured: Boolean = false,
    /** EV Remote: set by hand: "home", a saved place's id, or "other" ([placeName]); null = from the position. */
    val place: String? = null,
    val placeName: String? = null,
    /** EV Remote: what the session cost in all, or its price per kWh, when filled in by hand. */
    val paid: Double? = null,
    val pricePerKwh: Double? = null,
) {
    val hours: Double get() = (end - start) / 3_600_000.0
    val avgKw: Double? get() = if (hours > 0.05) kwh / hours else null

    fun toJson(): JSONObject = JSONObject().put("id", id).put("start", start).put("end", end)
        .put("startPct", startPct).put("endPct", endPct).put("kwh", kwh)
        .put("peakKw", peakKw ?: JSONObject.NULL).put("mode", mode ?: JSONObject.NULL)
        .put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL)
        .put("address", address ?: JSONObject.NULL).put("source", source ?: JSONObject.NULL).put("measured", measured)
        .put("place", place ?: JSONObject.NULL).put("placeName", placeName ?: JSONObject.NULL)
        .put("paid", paid ?: JSONObject.NULL).put("pricePerKwh", pricePerKwh ?: JSONObject.NULL)

    companion object {
        fun fromJson(j: JSONObject) = ChargeSession(
            j.getLong("id"), j.getLong("start"), j.getLong("end"), j.getDouble("startPct"), j.getDouble("endPct"),
            j.getDouble("kwh"), if (j.isNull("peakKw")) null else j.optDouble("peakKw"),
            if (j.isNull("mode")) null else j.optString("mode"),
            if (j.isNull("lat")) null else j.optDouble("lat"), if (j.isNull("lon")) null else j.optDouble("lon"),
            if (j.isNull("address")) null else j.optString("address"), if (j.isNull("source")) null else j.optString("source"),
            j.optBoolean("measured", false),
            if (j.isNull("place")) null else j.optString("place"), if (j.isNull("placeName")) null else j.optString("placeName"),
            if (j.isNull("paid")) null else j.optDouble("paid"), if (j.isNull("pricePerKwh")) null else j.optDouble("pricePerKwh"),
        )

        /**
         * Battery health worked out from charging sessions: how many kWh went into the battery per 100 %, compared
         * with the battery's size when new ([newKwh]). Uses sessions where the car reported the energy in the battery
         * and the level rose by at least 15 %; needs 3 of them. Returns (health %, sessions used), or null.
         * Not an official number: it depends on how exactly the car reports energy and level.
         */
        fun healthEstimate(sessions: List<ChargeSession>, newKwh: Double?): Pair<Double, Int>? {
            if (newKwh == null || newKwh < 5) return null
            // The 20 newest usable sessions, so the figure follows the battery as it ages.
            val caps = sessions.filter { it.measured && it.endPct - it.startPct >= 15 && it.kwh > 0 }
                .sortedByDescending { it.start }
                .map { it.kwh / ((it.endPct - it.startPct) / 100.0) }
                .filter { it in newKwh * 0.5..newKwh * 1.15 }
                .take(20)
            if (caps.size < 3) return null
            val sorted = caps.sorted()
            val median = if (sorted.size % 2 == 1) sorted[sorted.size / 2] else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2
            return (median / newKwh * 100).coerceAtMost(100.0) to caps.size
        }
    }
}

/** Where a session happened and what it cost. */
data class PlaceMatch(val kind: String, val label: String, val price: Double?)   // kind: home | known | public | unknown

/**
 * Charging log. The car has no charging history API, so LionFlow watches its status reports
 * (app, widget, Android Auto and a background check every ~10 min while charging) and turns
 * "charging started → stopped" into sessions. Everything stays on the phone.
 */
object ChargeLog {
    /** The currencies to pick from for charging and fuel prices. */
    val CURRENCIES = listOf("€", "kr", "£", "$", "CHF", "zł", "Kč", "Ft", "lei")

    private var prefs: SharedPreferences? = null
    private var cacheDir: File? = null
    private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessions = MutableStateFlow<List<ChargeSession>>(emptyList())
    val sessions: StateFlow<List<ChargeSession>> = _sessions

    private val _active = MutableStateFlow<ChargeSession?>(null)
    /** The session in progress (end = last report so far). */
    val active: StateFlow<ChargeSession?> = _active

    private val _places = MutableStateFlow(PlacesConfig())
    val places: StateFlow<PlacesConfig> = _places

    private var vin = ""
    private fun k(name: String) = if (vin.isEmpty()) name else "${name}_$vin"

    fun init(ctx: Context, currentVin: String?) {
        prefs = ctx.getSharedPreferences("charge_log", Context.MODE_PRIVATE)
        cacheDir = ctx.cacheDir
        appCtx = ctx.applicationContext
        vin = currentVin.orEmpty()
        // Older versions kept one log; it belongs to the car that was selected then.
        val p = prefs!!
        if (vin.isNotEmpty() && !p.contains(k("sessions")) && p.contains("sessions")) {
            p.edit().putString(k("sessions"), p.getString("sessions", "[]")).remove("sessions")
                .apply { p.getString("active", null)?.let { putString(k("active"), it) } }.remove("active").apply()
        }
        _sessions.value = loadSessions()
        _active.value = loadActive()?.let { activeToSession(it) }
        _places.value = loadPlaces()
        fillPhonePositions()
        fillAddresses()
    }

    private var realPrefs: SharedPreferences? = null
    private var realVin = ""

    /** Demo mode: use a separate, throw-away store filled with sample data. The real log is untouched. */
    fun enterDemo(ctx: Context, demoVin: String, sessions: List<ChargeSession>, places: PlacesConfig) {
        if (realPrefs == null) { realPrefs = prefs; realVin = vin }
        prefs = ctx.getSharedPreferences("charge_log_demo", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        vin = demoVin
        save(sessions)
        savePlaces(places)
        _active.value = null
    }

    fun exitDemo() {
        val p = realPrefs ?: return
        prefs = p; vin = realVin; realPrefs = null
        _sessions.value = loadSessions()
        _active.value = loadActive()?.let { activeToSession(it) }
        _places.value = loadPlaces()
    }

    /** Show another car's log. */
    fun setVin(v: String) {
        vin = v
        _sessions.value = loadSessions()
        _active.value = loadActive()?.let { activeToSession(it) }
    }

    /**
     * EV Remote: the Mokka-e sends no position, so a session gets the phone's: the end of the newest route recorded
     * before it started (route tracking stops when the phone leaves the car's Bluetooth), up to 3 days back.
     * Not when the car was driven since ([OdoLog]): then it stands somewhere else (someone else drove).
     * Kept on the phone only; never shown as coordinates.
     */
    private fun phonePosition(t: Long): Pair<Double, Double>? = try {
        val ctx = appCtx
        if (ctx == null) null else no.lionflow.app.route.Routes.list(ctx)
            .filter { it.endMillis <= t + 10 * 60_000L && it.endMillis >= t - 3 * 86_400_000L }
            .maxByOrNull { it.endMillis }
            ?.takeIf { !OdoLog.movedSince(it.startMillis, it.endMillis, it.km, t) }
            ?.let { no.lionflow.app.route.Routes.points(it.file).lastOrNull() }?.let { it.first to it.second }
    } catch (_: Exception) { null }

    /** EV Remote: sessions saved without a position get the phone's (see [phonePosition]). */
    private fun fillPhonePositions() {
        scope.launch {
            val list = loadSessions()
            var changed = false
            val filled = list.map { s ->
                if (s.lat != null || s.place != null) s else phonePosition(s.start)?.let { (la, lo) -> changed = true; s.copy(lat = la, lon = lo) } ?: s
            }
            if (changed) { save(filled); fillAddresses() }
        }
    }

    private fun fillAddresses() {
        // Fill in any addresses that couldn't be looked up earlier (offline).
        _sessions.value.filter { it.address == null && it.lat != null }.take(3).forEach { lookupAddress(it.id) }
    }

    // ---------------- session detection ----------------

    @Synchronized
    fun observe(st: VehicleStatus) {
        val p = prefs ?: return
        val pct = st.batteryPct ?: return
        val t = st.energyAtMillis ?: st.updatedAtMillis ?: System.currentTimeMillis()
        var a = loadActive()

        // A session left open for over a day (phone off, car asleep) is closed first.
        if (a != null && t - a.getLong("lastT") > 24 * 3_600_000L) { finish(a, null, null); a = null }

        if (st.isCharging) {
            val kw = ChargePower.reading(st)?.takeIf { it.measured }?.kw
            // EV Remote: no position from the car → the phone's, where it left the car before this session.
            val pos = if (st.lat != null && st.lon != null) st.lat to st.lon
                else if (a == null || a.isNull("lat")) phonePosition(a?.optLong("start") ?: t) else null
            val fromPhone = st.lat == null || st.lon == null
            // The trip list can come in later and show that the car was driven since the phone's route: forget that spot.
            if (a != null && a.optBoolean("phonePos") && phonePosition(a.getLong("start")) == null)
                a.put("lat", JSONObject.NULL).put("lon", JSONObject.NULL).put("phonePos", false)
            if (a == null) {
                a = JSONObject().put("start", t).put("startPct", pct).put("startKwh", st.residualKwh ?: JSONObject.NULL)
                    .put("lat", pos?.first ?: JSONObject.NULL).put("lon", pos?.second ?: JSONObject.NULL)
                    .put("mode", st.chargingMode ?: JSONObject.NULL).put("peak", kw ?: JSONObject.NULL)
                    .put("usable", ChargePower.usableKwh(st)).put("phonePos", pos != null && fromPhone)
            } else {
                if (a.isNull("lat") && pos != null) a.put("lat", pos.first).put("lon", pos.second).put("phonePos", fromPhone)
                if (kw != null && (a.isNull("peak") || kw > a.optDouble("peak"))) a.put("peak", kw)
                if (st.chargingMode == "Quick") a.put("mode", "Quick")
                a.put("usable", ChargePower.usableKwh(st)) // corrected battery size applies to a session already running
            }
            if (t >= a.optLong("lastT", 0L)) a.put("lastT", t).put("lastPct", pct).put("lastKwh", st.residualKwh ?: JSONObject.NULL)
            p.edit().putString(k("active"), a.toString()).apply()
            _active.value = activeToSession(a)
        } else if (a != null) {
            // Charging stopped. If this report shows a higher level (finished while we weren't looking), use it.
            val higher = pct > a.optDouble("lastPct") && t > a.getLong("lastT")
            finish(a, if (higher) pct else null, if (higher) t else null, if (higher) st.residualKwh else null)
        }
    }

    private fun finish(a: JSONObject, endPct: Double?, endT: Long?, endKwh: Double? = null) {
        val p = prefs ?: return
        p.edit().remove(k("active")).apply()
        _active.value = null
        val s = activeToSession(a, endPct, endT, endKwh)
        if (s.kwh < 0.3 || s.end - s.start < 2 * 60_000L && s.endPct - s.startPct < 1) return
        val list = (listOf(s) + loadSessions()).take(500)
        save(list)
        lookupAddress(s.id)
    }

    private fun activeToSession(a: JSONObject, endPct: Double? = null, endT: Long? = null, endKwh: Double? = null): ChargeSession {
        val startPct = a.getDouble("startPct")
        val lastPct = endPct ?: a.optDouble("lastPct", startPct)
        val startKwh = if (a.isNull("startKwh")) null else a.optDouble("startKwh")
        val lastKwh = endKwh ?: if (a.isNull("lastKwh")) null else a.optDouble("lastKwh")
        val usable = ChargePower.userKwh() ?: a.optDouble("usable", 73.0)
        val byPct = ChargePower.userKwh() != null   // EV Remote: always level % × the set battery size
        val kwh = if (!byPct && startKwh != null && lastKwh != null && lastKwh > startKwh) lastKwh - startKwh
        else ((lastPct - startPct) / 100.0 * usable).coerceAtLeast(0.0)
        val lat = if (a.isNull("lat")) null else a.optDouble("lat")
        val lon = if (a.isNull("lon")) null else a.optDouble("lon")
        val near = if (lat != null && lon != null) nearbyCharger(lat, lon) else null
        return ChargeSession(
            id = a.getLong("start"), start = a.getLong("start"), end = endT ?: a.optLong("lastT", a.getLong("start")),
            startPct = startPct, endPct = lastPct, kwh = kwh,
            peakKw = if (a.isNull("peak")) null else a.optDouble("peak"),
            mode = if (a.isNull("mode")) null else a.optString("mode"),
            lat = lat, lon = lon, address = null, source = near,
            measured = !byPct && startKwh != null && lastKwh != null && lastKwh > startKwh,
        )
    }

    // ---------------- places ----------------

    /**
     * EV Remote: sessions within this distance of a saved place count as that place (upstream 50 m home, 75 m others;
     * 30 m for both was too tight). Home is wider: without a position from the car, the spot comes from the phone's GPS
     * (where its route ended), which can be some way off where the car stands.
     */
    const val PLACE_RADIUS_M = 50.0
    const val HOME_RADIUS_M = 100.0
    /** EV Remote: how many places besides Home can be saved (was 5). */
    const val MAX_KNOWN = 12

    /** Where [s] charged and its price per kWh; a cost filled in by hand counts before the place's price. */
    fun match(s: ChargeSession, cfg: PlacesConfig = _places.value): PlaceMatch {
        val m = placeOf(s, cfg)
        val price = s.paid?.takeIf { s.kwh > 0 }?.let { it / s.kwh } ?: s.pricePerKwh ?: return m
        return m.copy(price = price)
    }

    private fun placeOf(s: ChargeSession, cfg: PlacesConfig): PlaceMatch {
        if (s.place == "home") return PlaceMatch("home", "Home", cfg.home?.price?.takeIf { it >= 0 })
        if (s.place != null) cfg.known.firstOrNull { it.id == s.place }?.let { k ->
            return PlaceMatch("known", k.name.ifBlank { "Known charger" }, k.price.takeIf { it >= 0 })
        }
        val lat = s.lat; val lon = s.lon
        if (lat != null && lon != null) {
            // EV Remote: a negative price means "no price set" (0 = free).
            cfg.home?.let { h -> if (h.lat != null && h.lon != null && distanceM(lat, lon, h.lat, h.lon) <= HOME_RADIUS_M) return PlaceMatch("home", "Home", h.price.takeIf { it >= 0 }) }
            cfg.known.filter { it.lat != null && it.lon != null }.minByOrNull { distanceM(lat, lon, it.lat!!, it.lon!!) }
                ?.takeIf { distanceM(lat, lon, it.lat!!, it.lon!!) <= PLACE_RADIUS_M }
                ?.let { k -> return PlaceMatch("known", k.name.ifBlank { "Known charger" }, k.price.takeIf { it >= 0 }) }
        }
        val dc = s.mode == "Quick"
        val price = (if (dc) cfg.publicDcPrice else cfg.publicAcPrice).takeIf { it > 0 }
        if (s.place != null) return PlaceMatch("public", s.placeName?.takeIf { it.isNotBlank() } ?: "Other place", price)
        val label = s.source ?: s.address ?: if (lat == null) "Unknown place" else "Away"
        return PlaceMatch(if (lat == null) "unknown" else "public", label, price)
    }

    /**
     * EV Remote: a session's place and cost, set by hand. [place]: "home", a saved place's id, "other" (with [name]), or
     * null to leave the place as it is. [paid] = the whole session, [perKwh] = per kWh; both null = the place's price.
     */
    @Synchronized
    fun edit(id: Long, place: String?, name: String?, paid: Double?, perKwh: Double?) {
        val cfg = _places.value
        save(loadSessions().map { s ->
            if (s.id != id) return@map s
            val e = s.copy(paid = paid, pricePerKwh = perKwh)
            if (place == null) return@map e
            val p = if (place == "home") cfg.home else cfg.known.firstOrNull { it.id == place }
            e.copy(place = place, placeName = p?.name ?: name?.trim(), lat = p?.lat, lon = p?.lon, address = null, source = null)
        })
    }

    /**
     * EV Remote: saves the spot where [s] charged as a place (Home, or a named one), with an optional price per kWh
     * (null = no price). The coordinates come from the session; they are never shown.
     */
    fun addPlaceFrom(s: ChargeSession, name: String, home: Boolean, price: Double?) {
        val lat = s.lat ?: return; val lon = s.lon ?: return
        val cfg = _places.value
        val p = ChargePlace(if (home) "home" else "k" + System.currentTimeMillis(), if (home) "Home" else name.trim().ifBlank { "Charger" },
            "", lat, lon, price ?: -1.0)
        savePlaces(if (home) cfg.copy(home = p) else cfg.copy(known = (cfg.known + p).take(MAX_KNOWN)))
    }

    fun savePlaces(cfg: PlacesConfig) {
        _places.value = cfg
        prefs?.edit()?.putString("places", JSONObject()
            .put("home", cfg.home?.toJson() ?: JSONObject.NULL)
            .put("known", JSONArray(cfg.known.map { it.toJson() }))
            .put("publicAc", cfg.publicAcPrice).put("publicDc", cfg.publicDcPrice).put("currency", cfg.currency)
            .toString())?.apply()
    }

    private fun loadPlaces(): PlacesConfig = try {
        val j = JSONObject(prefs?.getString("places", null) ?: return PlacesConfig())
        val ka = j.optJSONArray("known") ?: JSONArray()
        PlacesConfig(
            home = j.optJSONObject("home")?.let { ChargePlace.fromJson(it) },
            known = (0 until ka.length()).map { ChargePlace.fromJson(ka.getJSONObject(it)) },
            publicAcPrice = j.optDouble("publicAc", 0.0), publicDcPrice = j.optDouble("publicDc", 0.0),
            currency = j.optString("currency", "kr"),
        )
    } catch (_: Exception) { PlacesConfig() }

    // ---------------- storage ----------------

    private fun loadSessions(): List<ChargeSession> = try {
        val a = JSONArray(prefs?.getString(k("sessions"), "[]") ?: "[]")
        val b = ChargePower.userKwh()
        (0 until a.length()).map { ChargeSession.fromJson(a.getJSONObject(it)) }
            // EV Remote: sessions saved with the server's energy figures are shown as level % × the set battery size.
            .map { s -> if (b == null) s else s.copy(kwh = ((s.endPct - s.startPct) / 100.0 * b).coerceAtLeast(0.0), measured = false) }
    } catch (_: Exception) { emptyList() }

    private fun loadActive(): JSONObject? = try { prefs?.getString(k("active"), null)?.let { JSONObject(it) } } catch (_: Exception) { null }

    @Synchronized
    private fun save(list: List<ChargeSession>) {
        _sessions.value = list
        prefs?.edit()?.putString(k("sessions"), JSONArray(list.map { it.toJson() }).toString())?.apply()
    }

    fun delete(id: Long) = save(loadSessions().filter { it.id != id })

    fun clearAll() {
        prefs?.edit()?.remove(k("sessions"))?.remove(k("active"))?.apply()
        _sessions.value = emptyList(); _active.value = null
    }

    // ---------------- addresses ----------------

    private fun lookupAddress(id: Long) {
        scope.launch {
            val s = _sessions.value.firstOrNull { it.id == id } ?: return@launch
            val lat = s.lat ?: return@launch; val lon = s.lon ?: return@launch
            val addr = try { reverseGeocode(lat, lon) } catch (_: Exception) { null } ?: return@launch
            save(loadSessions().map { if (it.id == id) it.copy(address = addr) else it })
        }
    }

    /** OpenStreetMap Nominatim (free). Returns "Street 12, City". */
    suspend fun reverseGeocode(lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&lat=$lat&lon=$lon"
        val j = JSONObject(Http.text(Request.Builder().url(url).header("User-Agent", Http.CONTACT_AGENT).build()))
        val a = j.optJSONObject("address") ?: return@withContext j.optString("display_name").takeIf { it.isNotBlank() }
        val street = listOf(a.optString("road"), a.optString("house_number")).filter { it.isNotBlank() }.joinToString(" ")
        val city = listOf("city", "town", "village", "municipality", "suburb").map { a.optString(it) }.firstOrNull { it.isNotBlank() } ?: ""
        listOf(street, city).filter { it.isNotBlank() }.joinToString(", ").ifBlank { j.optString("display_name") }
    }

    /** Address → coordinates (Nominatim). */
    suspend fun geocode(address: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=" + URLEncoder.encode(address, "UTF-8")
        val a = JSONArray(Http.text(Request.Builder().url(url).header("User-Agent", Http.CONTACT_AGENT).build()))
        if (a.length() == 0) null else a.getJSONObject(0).let { it.getString("lat").toDouble() to it.getString("lon").toDouble() }
    }

    /** Name of a public charger within 120 m, from the chargers LionFlow already loaded for the map. */
    private fun nearbyCharger(lat: Double, lon: Double): String? = try {
        val j = JSONObject(File(cacheDir, "chargers.json").readText())
        val items = j.getJSONArray("items")
        var best: Pair<Double, String>? = null
        for (i in 0 until items.length()) {
            val c = items.getJSONObject(i)
            val d = distanceM(lat, lon, c.optDouble("lat"), c.optDouble("lon"))
            if (d <= 120 && (best == null || d < best.first)) best = d to c.optString("name")
        }
        best?.second?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    fun distanceM(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6_371_000.0
        val dLa = Math.toRadians(la2 - la1); val dLo = Math.toRadians(lo2 - lo1)
        val h = sin(dLa / 2).let { it * it } + cos(Math.toRadians(la1)) * cos(Math.toRadians(la2)) * sin(dLo / 2).let { it * it }
        return 2 * r * asin(sqrt(h))
    }
}
