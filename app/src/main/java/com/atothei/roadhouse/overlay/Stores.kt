package com.atothei.roadhouse.overlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** A store the driver saved, with the coordinates they picked. */
data class SavedStore(val name: String, val lat: Double, val lon: Double)

/** A nearby store candidate from Overpass, not yet saved. */
data class NearbyStore(val name: String, val lat: Double, val lon: Double, val miles: Double)

/**
 * My stores (v14): the driver picks their local stores in Settings so
 * offer announcements can add real GPS-to-store road miles (deadhead)
 * to the screen's delivery miles. Nothing is seeded — a store only
 * exists here after the driver saves it.
 *
 * Privacy: location is one-shot at offer-detect time only, never
 * continuous. Coordinates go to the OSRM public router ONLY to compute
 * the driving route to the matched saved store, and to Overpass only
 * when the driver taps "Find stores near me" in Settings. Saved stores
 * stay in SharedPreferences on the phone.
 */
object Stores {

    private const val PREFS = "my_stores"
    private const val KEY = "stores_json"
    private const val OSRM_URL = "https://router.project-osrm.org/route/v1/driving/"
    private const val USER_AGENT = "RoadHouseOverlay/1.0 (driver assistant)"
    private const val METRES_PER_MILE = 1609.34
    private const val ROUTE_TIMEOUT_MS = 4000
    private const val CACHE_MS = 10L * 60L * 1000L

    // Same Overpass mirrors as PlaceSearch/GasStations (CGNAT rate limits).
    private val OVERPASS_URLS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter"
    )

    // ---- persistence ----

    fun list(context: Context): List<SavedStore> {
        return try {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<SavedStore>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                val lat = o.optDouble("lat", Double.NaN)
                val lon = o.optDouble("lon", Double.NaN)
                if (name.isNotBlank() && !lat.isNaN() && !lon.isNaN()) {
                    out.add(SavedStore(name, lat, lon))
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Save (or update same-name) a store. Returns the new list. */
    fun save(context: Context, store: SavedStore): List<SavedStore> {
        val current = list(context).filterNot {
            normalize(it.name) == normalize(store.name)
        } + store
        write(context, current)
        return current
    }

    fun delete(context: Context, name: String): List<SavedStore> {
        val current = list(context).filterNot { normalize(it.name) == normalize(name) }
        write(context, current)
        return current
    }

    private fun write(context: Context, stores: List<SavedStore>) {
        try {
            val arr = JSONArray()
            for (s in stores) {
                arr.put(JSONObject().put("name", s.name).put("lat", s.lat).put("lon", s.lon))
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, arr.toString()).apply()
        } catch (e: Exception) {
            // Best effort: a failed save must not break Settings.
        }
    }

    // ---- matching (pure, unit-tested) ----

    /** Lowercase, punctuation-free, single-spaced. */
    fun normalize(s: String): String =
        s.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * Match offer screen text against saved stores. A store-number
     * match ("#3210" on screen, "3210" in the saved name) wins first —
     * that's how Spark names stores. Otherwise the saved name's words
     * must all appear in the screen text (so "Meijer" matches, and
     * "Walmart Springfield" needs both words). Longest name wins ties.
     * Null when nothing matches — caller falls back to screen legs.
     */
    fun match(screenText: String, stores: List<SavedStore>): SavedStore? {
        if (stores.isEmpty()) return null
        val screen = normalize(screenText)
        val screenWords = screen.split(" ").toSet()
        val screenNumbers = Regex("\\d{3,}").findAll(screen).map { it.value }.toSet()

        val byNumber = stores.filter { store ->
            val nums = Regex("\\d{3,}").findAll(normalize(store.name)).map { it.value }
            nums.any { it in screenNumbers } &&
                normalize(store.name).split(" ").firstOrNull() in screenWords
        }
        if (byNumber.isNotEmpty()) return byNumber.maxByOrNull { it.name.length }

        val byName = stores.filter { store ->
            val words = normalize(store.name).split(" ").filter { it.length >= 3 }
            words.isNotEmpty() && words.all { it in screenWords }
        }
        return byName.maxByOrNull { it.name.length }
    }

    // ---- verdict math on total miles (pure, unit-tested) ----

    data class LegVerdict(
        val toStore: Double,
        val delivery: Double,
        val total: Double,
        val perMile: Double,
        val verdict: Verdict
    )

    /**
     * Grand total over TOTAL miles (deadhead + delivery). Null when any
     * input is missing/implausible, so the caller keeps v13 behavior.
     */
    fun legVerdict(pay: Double?, toStore: Double?, delivery: Double?, floor: Double): LegVerdict? {
        if (pay == null || toStore == null || delivery == null) return null
        if (pay <= 0.0 || toStore < 0.0 || delivery <= 0.0) return null
        if (toStore > 200.0 || delivery > 500.0) return null
        val total = toStore + delivery
        if (total <= 0.0) return null
        val perMile = pay / total
        if (perMile > OfferParser.MAX_SANE_PER_MILE) return null
        return LegVerdict(
            toStore = toStore,
            delivery = delivery,
            total = total,
            perMile = perMile,
            verdict = if (perMile >= floor) Verdict.TAKE else Verdict.SKIP
        )
    }

    // ---- routing: GPS -> saved store road miles (OSRM, cached) ----

    private data class CacheEntry(val miles: Double, val atMs: Long)
    private val routeCache = HashMap<String, CacheEntry>()

    /**
     * Async road miles from (lat, lon) to the store, or null on any
     * failure/timeout (~4s). Cached 10 min per store + GPS rounded to
     * ~1km so repeat offers at the same spot don't re-route. Callback
     * runs on a background thread. Coords go to OSRM only for routing.
     */
    fun routeMilesToStore(
        lat: Double,
        lon: Double,
        store: SavedStore,
        callback: (Double?) -> Unit
    ) {
        val key = "${normalize(store.name)}|${"%.2f".format(Locale.US, lat)}|${"%.2f".format(Locale.US, lon)}"
        synchronized(routeCache) {
            val hit = routeCache[key]
            if (hit != null && System.currentTimeMillis() - hit.atMs < CACHE_MS) {
                callback(hit.miles)
                return
            }
        }
        Thread {
            val miles = routeSync(lat, lon, store)
            if (miles != null) {
                synchronized(routeCache) {
                    if (routeCache.size > 100) routeCache.clear()
                    routeCache[key] = CacheEntry(miles, System.currentTimeMillis())
                }
            }
            callback(miles)
        }.start()
    }

    private fun routeSync(lat: Double, lon: Double, store: SavedStore): Double? {
        return try {
            // OSRM wants lon,lat per waypoint.
            val url = URL(OSRM_URL + "$lon,$lat;${store.lon},${store.lat}?overview=false")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                connectTimeout = ROUTE_TIMEOUT_MS
                readTimeout = ROUTE_TIMEOUT_MS
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8"))
                .use { it.readText() }
            conn.disconnect()
            val routes = JSONObject(body).optJSONArray("routes") ?: return null
            val metres = routes.optJSONObject(0)?.optDouble("distance", Double.NaN)
                ?: return null
            if (metres.isNaN() || metres <= 0.0) return null
            metres / METRES_PER_MILE
        } catch (e: Exception) {
            null
        }
    }

    // ---- nearby store search (Overpass, Settings picker) ----

    /**
     * Grocery/department stores AND DoorDash-style merchants
     * (restaurants, fast food, cafes, pharmacies, liquor, etc.)
     * within ~15 miles of the current one-shot GPS fix. Callback
     * (background thread) gets candidates nearest-first, empty when
     * none, null on failure/no GPS.
     */
    fun searchNearby(context: Context, callback: (List<NearbyStore>?) -> Unit) {
        if (!LocationHelper.hasLocationPermission(context)) {
            callback(null)
            return
        }
        LocationHelper.oneShot(context) { fix ->
            if (fix == null) {
                callback(null)
                return@oneShot
            }
            Thread { callback(queryOverpass(fix.first, fix.second)) }.start()
        }
    }

    private fun queryOverpass(lat: Double, lon: Double): List<NearbyStore>? {
        val radius = 24000 // ~15 miles
        val filter =
            "nwr[\"shop\"~\"^(supermarket|department_store|wholesale|convenience|general|chemist|alcohol|bakery|deli|pet|florist|doityourself|electronics|mobile_phone)$\"][\"name\"](around:$radius,$lat,$lon);" +
            "nwr[\"amenity\"~\"^(restaurant|fast_food|cafe|bar|pub|pharmacy|fuel)$\"][\"name\"](around:$radius,$lat,$lon);"
        val query = "[out:json][timeout:25];($filter);out center 150;"
        for (url in OVERPASS_URLS) {
            val result = tryMirror(url, query, lat, lon)
            if (result != null) return result
        }
        return null
    }

    private fun tryMirror(url: String, query: String, lat: Double, lon: Double): List<NearbyStore>? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", USER_AGENT)
                connectTimeout = 10000
                readTimeout = 30000
                doOutput = true
            }
            conn.outputStream.use {
                it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, "UTF-8"))
                .use { it.readText() }
            conn.disconnect()
            val elements = JSONObject(body).optJSONArray("elements") ?: return null
            val found = mutableListOf<NearbyStore>()
            val seen = HashSet<String>()
            for (i in 0 until elements.length()) {
                val el = elements.optJSONObject(i) ?: continue
                // Nodes carry lat/lon; ways/relations carry a center.
                var elLat = el.optDouble("lat", Double.NaN)
                var elLon = el.optDouble("lon", Double.NaN)
                if (elLat.isNaN() || elLon.isNaN()) {
                    val center = el.optJSONObject("center") ?: continue
                    elLat = center.optDouble("lat", Double.NaN)
                    elLon = center.optDouble("lon", Double.NaN)
                }
                if (elLat.isNaN() || elLon.isNaN()) continue
                val tags = el.optJSONObject("tags") ?: continue
                val name = tags.optString("name").ifBlank { tags.optString("brand") }
                if (name.isBlank()) continue
                val ref = tags.optString("ref")
                val label = if (ref.isNotBlank() && !name.contains(ref)) "$name #$ref" else name
                val miles = GasStations.haversineMiles(lat, lon, elLat, elLon)
                val dedupe = normalize(label) + "|" + "%.2f".format(Locale.US, elLat)
                if (!seen.add(dedupe)) continue
                found.add(NearbyStore(label, elLat, elLon, miles))
            }
            found.sortedBy { it.miles }.take(25)
        } catch (e: Exception) {
            null
        }
    }
}
