package no.lionflow.app.model

import no.lionflow.app.api.num
import no.lionflow.app.api.obj
import no.lionflow.app.api.objects
import no.lionflow.app.api.str
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class Program(val slot: Int, val days: List<String>, val hour: Int, val minute: Int, val enabled: Boolean)

data class VehicleStatus(
    val raw: JSONObject,
    val batteryPct: Double?,
    val rangeKm: Double?,
    val plugged: Boolean,
    val chargingStatus: String?,      // InProgress | Finished | Stopped | Disconnected | Failure
    val chargingMode: String?,        // Slow | Quick | No
    val chargingRateKmh: Double?,
    val remainingMinutes: Int?,
    val nextDelayedHour: Int?,
    val nextDelayedMinute: Int?,
    val batteryHealthPct: Double?,
    val odometerKm: Double?,
    val locked: Boolean?,
    val openDoors: List<String>,
    val outsideTempC: Double?,
    val preconditioningOn: Boolean,
    val programs: List<Program>,
    val lat: Double?,
    val lon: Double?,
    val ignition: String?,
    val moving: Boolean,
    val updatedAtMillis: Long?,
    val kmToService: Double?,
    val daysToService: Double?,
    val residualKwh: Double? = null,   // energy in the battery now
    val capacityKwh: Double? = null,   // usable capacity reported by the car
    val energyAtMillis: Long? = null,  // when the battery reading was taken
    val rangeEstimated: Boolean = false,

    val chargeType: String? = null,
    val energyType: String = "Electric", // Electric | Fuel | Hybrid
    val fuelPct: Double? = null,
    val fuelRangeKm: Double? = null,
    val isMildHybrid: Boolean = false,
    // More of what the car reports. Surfacing these came from lionCar, the iPhone port of LionFlow.
    val heading: Double? = null,                    // the way the car points, in degrees (0 = north)
    val privacyState: String? = null,               // None | Geolocation | Full
    val fogLightsOn: List<String> = emptyList(),    // "Front", "Rear" … for each fog light that is on
    val alarmOn: Boolean? = null,
    val fuelTotalRaw: Double? = null,               // the car's lifetime fuel counter, in its own (undocumented) unit
    val positionAtMillis: Long? = null,             // EV Remote: when the position was taken (lastPosition properties.updatedAt)
    val positionSource: String? = null,             // EV Remote: null = from the car; "trip" = end of the last trip; "phone" = phone GPS (route tracking)
    val positionOld: Boolean = false,              // EV Remote: that fallback spot is from before the last drive
    val preheatGuess: String? = null,               // EV Remote: why pre-heating is probably on although the car reports it off (unplugged), else null
) {
    val isCharging: Boolean get() = chargingStatus == "InProgress"
    /** EV Remote: pre-heating as reported, or probably on (the car reports it off while it heats unplugged). */
    val preheating: Boolean get() = preconditioningOn || preheatGuess != null
    /** Privacy mode in the car: it blocks remote commands and can hide the position. */
    val privacyOn: Boolean get() = !privacyState.isNullOrBlank() && privacyState != "None"

    /** The program block the remote-preconditioning command expects. */
    fun programsJson(): JSONObject = programsJsonOf(programs)

    companion object {
        /**
         * EV Remote: the battery's "health" objects, in the order they are used: energies[] (type Electric) →
         * extension.electric.battery.health (where LionFlow reads it), else energy[] → battery.health.
         */
        fun healthObjects(j: JSONObject): List<JSONObject> =
            j.optJSONArray("energies")?.objects().orEmpty().filter { it.optString("type") == "Electric" }
                .mapNotNull { it.obj("extension", "electric", "battery", "health") } +
            j.optJSONArray("energy")?.objects().orEmpty()
                .mapNotNull { it.obj("battery", "health") ?: it.obj("extension", "electric", "battery", "health") }

        /**
         * EV Remote: SoH (%) and where it came from: health.capacity, else health.resistance (the Mokka-e only sends
         * resistance = 93, which an OBD reader confirmed as 93 % SoH). Both energies[] and energy[] are looked at.
         */
        fun sohSourceOf(j: JSONObject): Pair<Double, String>? {
            val h = healthObjects(j)
            for (field in listOf("capacity", "resistance"))
                h.firstNotNullOfOrNull { it.num(field)?.takeIf { v -> v > 0 && v <= 110 } }?.let { return it to field }
            return null
        }

        fun sohOf(j: JSONObject): Double? = sohSourceOf(j)?.first

        /** EV Remote: one log line with both health values as the server sent them. */
        fun healthLog(j: JSONObject): String {
            val h = healthObjects(j)
            if (h.isEmpty()) return "health: not in the status"
            return h.joinToString(" | ") { "health: capacity=${it.opt("capacity")}, resistance=${it.opt("resistance")}" }
        }

        /** EV Remote: the raw answer of the separate lastPosition request, put into the status JSON (see StellantisApi). */
        const val LAST_POSITION_KEY = "evRemoteLastPosition"

        /**
         * EV Remote: a GeoJSON Feature with usable coordinates ([lon, lat, alt]), from a Feature or the first
         * feature of a FeatureCollection; null when there is none (or it is 0,0).
         */
        fun positionFeature(o: JSONObject?): JSONObject? {
            val f = o?.optJSONArray("features")?.optJSONObject(0) ?: o ?: return null
            val c = f.obj("geometry")?.optJSONArray("coordinates") ?: return null
            if (c.length() < 2) return null
            val lon = c.optDouble(0); val lat = c.optDouble(1)
            if (lat.isNaN() || lon.isNaN() || (lat == 0.0 && lon == 0.0) || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return f
        }

        /** The car's 4 schedule slots. An empty slot is sent as 34:07, off (as MyPeugeot does). */
        fun programsJsonOf(programs: List<Program>): JSONObject {
            val out = JSONObject()
            for (slot in 1..4) {
                val p = programs.firstOrNull { it.slot == slot }
                val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").map { if (p != null && it in p.days) 1 else 0 }
                out.put("program$slot", JSONObject()
                    .put("day", JSONArray(days))
                    .put("hour", p?.hour ?: 34)
                    .put("minute", p?.minute ?: 7)
                    .put("on", if (p?.enabled == true) 1 else 0))
            }
            return out
        }

        /**
         * The battery level of the electric part. Some plug-in hybrids (seen on a 2017 DS 7) report "100 %" with
         * 0 km of electric range while the battery is actually empty: a full plug-in battery always gives some
         * range, so 100 % with 0 km (and not charging) is shown as empty.
         */
        private fun hybridLevel(electric: JSONObject, fuel: JSONObject?, charging: JSONObject?): Double? {
            val level = electric.num("level") ?: return if (fuel != null) 0.0 else null
            val plugged = charging?.optBoolean("plugged") == true || charging?.str("status") == "InProgress"
            if (fuel != null && !plugged && level >= 95 && electric.num("autonomy") == 0.0) return 0.0
            return level
        }

        fun parse(
            j: JSONObject,
            maintenance: JSONObject?,
            mildHybrid: Boolean = false,
            requireChargingEvidence: Boolean = false,
        ): VehicleStatus {
            val energies = j.optJSONArray("energies")?.objects().orEmpty()
            val reportedElectric = energies.firstOrNull { it.optString("type") == "Electric" }
            val reportedCharging = reportedElectric?.obj("extension", "electric", "charging")
            // Stellantis can report a full or partial charge target even when the car is unplugged.
            val supportsExternalCharging = reportedCharging?.optBoolean("plugged") == true ||
                reportedCharging?.str("status") in setOf("InProgress", "Finished") ||
                reportedCharging?.str("type") in setOf("Full", "Partial")
            val fuelOnly = mildHybrid || (requireChargingEvidence && !supportsExternalCharging)
            val electric = reportedElectric.takeUnless { fuelOnly }
            val fuel = energies.firstOrNull { it.optString("type") == "Fuel" }
            val charging = electric?.obj("extension", "electric", "charging")
            val health = electric?.obj("extension", "electric", "battery", "health")
            val load = electric?.obj("extension", "electric", "battery", "load")
            fun kwh(k: String) = load?.num(k)?.takeIf { it >= 1 }?.let { it / 1000.0 }
            val cap = kwh("capacity")?.takeIf { it in 30.0..130.0 }
            val res = kwh("residual")?.takeIf { cap == null || it <= cap * 1.05 }
            val doors = j.optJSONObject("doorsState")
            val lockedStates = doors?.optJSONArray("lockedStates")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            val openings = doors?.optJSONArray("opening")?.objects().orEmpty()
                .filter { it.optString("state") == "Open" }.map { it.optString("identifier") }
            // EV Remote: the status's own lastPosition, else the answer of the separate lastPosition request.
            val pos = positionFeature(j.optJSONObject("lastPosition")) ?: positionFeature(j.optJSONObject(LAST_POSITION_KEY))
            val coords = pos?.obj("geometry")?.optJSONArray("coordinates")
            val ac = j.obj("preconditioning", "airConditioning")
            val programs = ac?.optJSONArray("programs")?.objects().orEmpty().mapNotNull { p ->
                val start = parsePt(p.optString("start")) ?: return@mapNotNull null
                val days = p.optJSONObject("occurence")?.optJSONArray("day")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                Program(p.optInt("slot"), days, start.first, start.second, p.optBoolean("enabled"))
            }
            val next = charging?.str("nextDelayedTime")?.let { parsePt(it) }
            val remaining = charging?.str("remainingTime")?.let { parsePt(it) }?.let { it.first * 60 + it.second }
            val m = maintenance ?: j.optJSONObject("maintenance")

            return VehicleStatus(
                raw = j,
                // Petrol/diesel cars: the fuel tank stands in for the battery. A plug-in hybrid never shows the
                // tank as its battery: some (older DS7 / 3008 Hybrid4) leave out the battery level when it is empty.
                batteryPct = if (electric != null) hybridLevel(electric, fuel, charging) else fuel?.num("level"),
                rangeKm = if (electric != null) electric.num("autonomy") ?: (if (fuel != null && electric.num("level") == null) 0.0 else null) else fuel?.num("autonomy"),
                // Non-plug-in hybrids use the existing fuel-only display capabilities.
                energyType = when {
                    fuelOnly || (electric == null && fuel != null) -> "Fuel"
                    electric != null && fuel != null -> "Hybrid"
                    else -> "Electric"
                },
                isMildHybrid = mildHybrid,
                fuelPct = fuel?.num("level"),
                fuelRangeKm = fuel?.num("autonomy"),
                plugged = charging?.optBoolean("plugged") ?: false,
                chargingStatus = charging?.str("status"),
                chargingMode = charging?.str("chargingMode"),
                chargeType = charging?.str("type"),
                chargingRateKmh = charging?.num("chargingRate"),
                remainingMinutes = remaining,
                nextDelayedHour = next?.first,
                nextDelayedMinute = next?.second,
                // EV Remote: SoH from health.capacity, else health.resistance (two places, see sohSourceOf).
                batteryHealthPct = if (fuelOnly) null else sohOf(j),
                odometerKm = j.optJSONObject("odometer")?.num("mileage"),
                locked = if (lockedStates.isEmpty()) null else lockedStates.any { it.contains("Locked") && !it.contains("Unlocked") },
                openDoors = openings,
                outsideTempC = j.obj("environment", "air")?.num("temp"),
                preconditioningOn = ac?.optString("status") == "Enabled",
                programs = programs,
                lat = coords?.optDouble(1)?.takeIf { !it.isNaN() },
                lon = coords?.optDouble(0)?.takeIf { !it.isNaN() },
                ignition = j.optJSONObject("ignition")?.str("type"),
                moving = j.optJSONObject("kinetic")?.optBoolean("moving") ?: false,
                updatedAtMillis = parseIso(j.optString("updatedAt")),
                kmToService = m?.num("mileageBeforeMaintenance"),
                daysToService = m?.num("daysBeforeMaintenance"),
                residualKwh = res,
                capacityKwh = cap,
                energyAtMillis = parseIso(electric?.optString("updatedAt")),
                heading = pos?.obj("properties")?.num("heading")?.takeIf { it in 0.0..360.0 },
                positionAtMillis = pos?.obj("properties")?.str("updatedAt")?.let { parseIso(it) },
                privacyState = j.optJSONObject("privacy")?.str("state"),
                fogLightsOn = j.optJSONObject("lightingSystem")?.optJSONArray("fog")?.objects().orEmpty()
                    .filter { it.optString("status") == "On" }
                    .map { listOfNotNull(it.str("direction"), it.str("position")).joinToString(" ") },
                alarmOn = j.obj("alarm", "status")?.str("activation")?.let { it == "Active" },
                fuelTotalRaw = fuel?.obj("extension", "fuel", "consumptions")?.num("total")?.takeIf { it > 0 },
            )
        }

        /** "PT7H30M" -> (7, 30) */
        fun parsePt(s: String?): Pair<Int, Int>? {
            if (s.isNullOrBlank() || !s.startsWith("PT")) return null
            val h = Regex("(\\d+)H").find(s)?.groupValues?.get(1)?.toInt() ?: 0
            val mi = Regex("(\\d+)M").find(s)?.groupValues?.get(1)?.toInt() ?: 0
            return h to mi
        }

        fun parseIso(s: String?): Long? {
            if (s.isNullOrBlank()) return null
            val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX")
            for (p in patterns) {
                try {
                    val f = SimpleDateFormat(p, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    return f.parse(s)?.time
                } catch (_: Exception) {}
            }
            return null
        }
    }
}

data class Trip(
    val id: String,
    val startMillis: Long?,
    val endMillis: Long?,
    val distanceKm: Double,
    val durationSec: Double?,
    val kwh: Double?,
    val avgKwhPer100: Double?,
    val avgSpeedKmh: Double?,
    val liters: Double? = null,
    val avgLPer100: Double? = null,
    /** Fuel gauge (%) when the trip started and ended, when the car reports it: fill-ups show up between two trips. */
    val fuelStartPct: Double? = null,
    val fuelEndPct: Double? = null,
    /** EV Remote: where the trip ended, when the server sends it (used as the car's position when the status has none). */
    val endLat: Double? = null,
    val endLon: Double? = null,
    /** EV Remote: the server's link to the trip's route points (_links.wayPoints.href), when it gives one. */
    val wayPointsHref: String? = null,
    /** Battery level (%) when the trip started and ended, when the car reports it. */
    val batteryStartPct: Double? = null,
    val batteryEndPct: Double? = null,
    /** True when [kwh] was worked out by LionFlow (from the battery level or the average), not reported by the car. */
    val energyEstimated: Boolean = false,
) {
    companion object {
        private fun batteryLevel(t: JSONObject, key: String): Double? =
            t.optJSONArray(key)?.objects()?.firstOrNull { it.optString("type") == "Electric" }?.num("level")?.takeIf { it in 0.0..100.0 }
        /** EV Remote: names a trip's end point might have; the server's own name isn't documented. */
        val END_KEYS = listOf("endPosition", "stopPosition", "arrivalPosition", "arrival", "endLocation", "stopLocation",
            "endPoint", "stopPoint", "destination", "end", "stop", "lastPosition")

        /** EV Remote: lat/lon from a GeoJSON Feature or Point ([lon, lat]), or {latitude, longitude} / {lat, lon|lng}. */
        fun latLonOf(o: JSONObject?, depth: Int = 0): Pair<Double, Double>? {
            if (o == null || depth > 3) return null
            fun ok(lat: Double?, lon: Double?) = if (lat != null && lon != null && !lat.isNaN() && !lon.isNaN() &&
                lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) lat to lon else null
            o.optJSONArray("coordinates")?.let { c -> if (c.length() >= 2) return ok(c.optDouble(1), c.optDouble(0)) }
            ok(o.num("latitude"), o.num("longitude"))?.let { return it }
            ok(o.num("lat"), o.num("lon") ?: o.num("lng"))?.let { return it }
            for (k in listOf("geometry", "position", "location", "point", "coordinates")) latLonOf(o.optJSONObject(k), depth + 1)?.let { return it }
            return null
        }

        private fun fuelLevel(t: JSONObject, key: String): Double? {
            val list = t.optJSONArray(key)?.objects().orEmpty()
            val tank = list.firstOrNull { it.optString("type") == "Fuel" } ?: list.singleOrNull()?.takeIf { it.optString("type") != "Electric" }
            return tank?.num("level")?.takeIf { it in 0.0..100.0 }
        }

        /** Peugeot doesn't document fuel units; pick the scale that gives a sane l/100 km (2–30). */
        private fun litersOf(raw: Double?, km: Double): Double? {
            if (raw == null || raw <= 0 || km < 0.5) return null
            return listOf(1.0, 0.01, 0.001).map { raw * it }.firstOrNull { it / km * 100 in 2.0..30.0 }
        }
        private fun per100Of(raw: Double?): Double? {
            if (raw == null || raw <= 0) return null
            return listOf(1.0, 0.1, 0.01, 0.001).map { raw * it }.firstOrNull { it in 2.0..30.0 }
        }

        fun parse(t: JSONObject, mildHybrid: Boolean = false): Trip {
            val electric = t.optJSONArray("energyConsumptions")?.objects()?.firstOrNull { !mildHybrid && it.optString("type") == "Electric" }
            val fuel = t.optJSONArray("energyConsumptions")?.objects()?.firstOrNull { it.optString("type") == "Fuel" }
            val km = t.num("distance") ?: 0.0
            val liters = litersOf(fuel?.num("consumption"), km)
            val f = ChargePower.tripFactor() ?: 1.0   // EV Remote: × set battery size instead of the server's capacity
            val end = END_KEYS.firstNotNullOfOrNull { k -> latLonOf(t.optJSONObject(k)) }
            return Trip(
                id = t.optString("id"),
                startMillis = VehicleStatus.parseIso(t.str("startedAt") ?: t.str("createdAt")),
                endMillis = VehicleStatus.parseIso(t.str("stoppedAt")),
                distanceKm = t.num("distance") ?: 0.0,
                durationSec = t.num("duration"),
                kwh = electric?.num("consumption")?.let { it / 1000.0 * f },
                avgKwhPer100 = electric?.num("avgConsumption")?.let { it / 1000.0 * f },
                // Work it out from distance and time: the car's own "avgSpeed" is in m/s on some models and km/h on others.
                avgSpeedKmh = t.num("duration")?.takeIf { it >= 60 && km > 0 }?.let { km / (it / 3600.0) }
                    ?: t.optJSONObject("kinetic")?.num("avgSpeed")?.let { v -> if (km > 0) v else null },
                liters = liters,
                // Work it out from fuel used and distance; the car's own average comes in different units (some trips were km/l).
                avgLPer100 = liters?.let { it / km * 100 } ?: per100Of(fuel?.num("avgConsumption")),
                fuelStartPct = fuelLevel(t, "startEnergies"),
                fuelEndPct = fuelLevel(t, "endEnergies"),
                endLat = end?.first,
                endLon = end?.second,
                wayPointsHref = t.obj("_links", "wayPoints")?.str("href")?.takeIf { it.isNotBlank() },
                batteryStartPct = if (mildHybrid) null else batteryLevel(t, "startEnergies"),
                batteryEndPct = if (mildHybrid) null else batteryLevel(t, "endEnergies"),
            )
        }
    }
}
