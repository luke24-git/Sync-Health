package it.pontesalute

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Errore restituito da Strava (codice HTTP in [code]). */
class StravaException(msg: String, val code: Int = 0) : IOException(msg)

/** Limite di richieste Strava raggiunto: si può riprendere tra [waitSec] secondi. */
class RateLimitException(val waitSec: Long) : IOException("Limite richieste Strava raggiunto")

/** Riga dell'elenco attività (senza dettagli). */
data class ActivitySummary(val id: Long, val name: String, val start: Instant)

class StravaApi(private val prefs: Prefs) {

    companion object {
        const val REDIRECT_URI = "pontesalute://localhost"
        private const val BASE = "https://www.strava.com/api/v3"
        private const val PAGE_SIZE = 200

        /** Converte dettaglio + stream di Strava in un [Workout]. */
        fun parse(d: JSONObject, streams: JSONObject?): Workout {
            var hr = emptyList<Pair<Int, Int>>()
            var route = emptyList<RoutePoint>()
            val time = streams?.optJSONObject("time")?.optJSONArray("data")
            if (streams != null && time != null) {
                val hrData = streams.optJSONObject("heartrate")?.optJSONArray("data")
                val latlng = streams.optJSONObject("latlng")?.optJSONArray("data")
                val alt = streams.optJSONObject("altitude")?.optJSONArray("data")
                if (hrData != null) hr = (0 until minOf(time.length(), hrData.length()))
                    .map { time.getInt(it) to hrData.optInt(it, 0) }
                    .filter { it.second in 20..250 }
                if (latlng != null) route = (0 until minOf(time.length(), latlng.length())).mapNotNull { i ->
                    val p = latlng.optJSONArray(i)
                    if (p == null || p.length() < 2) return@mapNotNull null
                    RoutePoint(
                        time.getInt(i), p.getDouble(0), p.getDouble(1),
                        alt?.takeIf { i < it.length() && !it.isNull(i) }?.getDouble(i),
                    )
                }
            }
            return Workout(
                key = "strava-${d.getLong("id")}",
                name = d.str("name") ?: "Attività Strava",
                sport = Sport.fromStrava(d.str("sport_type") ?: d.str("type")),
                start = Instant.parse(d.getString("start_date")),
                offset = ZoneOffset.ofTotalSeconds(d.optDouble("utc_offset", 0.0).toInt().coerceIn(-64_800, 64_800)),
                elapsedSec = d.optLong("elapsed_time", 0),
                distanceM = d.optDouble("distance", 0.0),
                elevationGainM = d.optDouble("total_elevation_gain", 0.0),
                calories = d.optDouble("calories", 0.0),
                description = d.str("description"),
                deviceName = d.str("device_name"),
                manual = d.optBoolean("manual", false),
                heartRate = hr,
                route = route,
            )
        }
    }

    /** Finestra di limite Strava: limiti e uso nei 15 minuti e nel giorno. */
    private class Window(val lim15: Int, val limDay: Int, val use15: Int, val useDay: Int)

    private var overall: Window? = null
    private var read: Window? = null

    /** [inApp]: pagina web normale, per la finestra dell'app (quella "mobile" prova ad aprire l'app Strava). */
    fun authorizeUri(inApp: Boolean = false): Uri = Uri.parse(
        if (inApp) "https://www.strava.com/oauth/authorize" else "https://www.strava.com/oauth/mobile/authorize"
    ).buildUpon()
        .appendQueryParameter("client_id", prefs.clientId)
        .appendQueryParameter("redirect_uri", REDIRECT_URI)
        .appendQueryParameter("response_type", "code")
        .appendQueryParameter("approval_prompt", "auto")
        .appendQueryParameter("scope", "read,activity:read_all,activity:write")
        .build()

    suspend fun exchangeCode(code: String, scope: String) {
        val json = tokenRequest(mapOf("grant_type" to "authorization_code", "code" to code))
        prefs.stravaScope = scope
        json.optJSONObject("athlete")?.let {
            prefs.athleteName = "${it.str("firstname").orEmpty()} ${it.str("lastname").orEmpty()}".trim()
        }
    }

    private suspend fun tokenRequest(params: Map<String, String>): JSONObject {
        val body = form(params + mapOf("client_id" to prefs.clientId, "client_secret" to prefs.clientSecret))
        val json = JSONObject(http("POST", "https://www.strava.com/oauth/token", body, "application/x-www-form-urlencoded"))
        prefs.accessToken = json.getString("access_token")
        prefs.refreshToken = json.getString("refresh_token")
        prefs.expiresAt = json.getLong("expires_at")
        return json
    }

    private suspend fun token(): String {
        val refresh = prefs.refreshToken ?: throw StravaException("Strava non collegato")
        if (prefs.accessToken == null || prefs.expiresAt - 120 < Instant.now().epochSecond) {
            tokenRequest(mapOf("grant_type" to "refresh_token", "refresh_token" to refresh))
        }
        return prefs.accessToken!!
    }

    /**
     * Secondi da aspettare prima di poter fare altre [needed] richieste (0 = subito).
     * Strava azzera i limiti ogni quarto d'ora (:00, :15, :30, :45) e a mezzanotte UTC.
     */
    fun waitSeconds(needed: Int): Long {
        val now = Instant.now().epochSecond
        return listOfNotNull(overall, read).maxOfOrNull { w ->
            when {
                w.useDay + needed > w.limDay -> 86_400 - now % 86_400 + 60
                w.use15 + needed > w.lim15 -> 900 - now % 900 + 20
                else -> 0L
            }
        } ?: 0L
    }

    // --- Lettura ---

    /** Tutte le attività iniziate tra [after] e [before] (epoch secondi), dalla più vecchia. */
    suspend fun listActivities(after: Long, before: Long): List<ActivitySummary> {
        val out = mutableListOf<ActivitySummary>()
        var page = 1
        while (true) {
            waitSeconds(1).let { if (it > 0) throw RateLimitException(it) }
            val arr = JSONArray(get("/athlete/activities?after=$after&before=$before&page=$page&per_page=$PAGE_SIZE"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += ActivitySummary(o.getLong("id"), o.str("name") ?: "Attività", Instant.parse(o.getString("start_date")))
            }
            if (arr.length() < PAGE_SIZE) break
            page++
        }
        return out.sortedBy { it.start }
    }

    suspend fun detail(id: Long) = JSONObject(get("/activities/$id?include_all_efforts=false"))

    /** Stream di tempo, battito, GPS e altitudine; null se l'attività non ne ha. */
    suspend fun streams(id: Long): JSONObject? = try {
        JSONObject(get("/activities/$id/streams?keys=time,heartrate,latlng,altitude&key_by_type=true"))
    } catch (e: StravaException) {
        if (e.code == 404) null else throw e
    }

    // --- Scrittura ---

    /** Carica un allenamento su Strava. Restituisce una breve descrizione dell'esito. */
    suspend fun upload(w: Workout): String {
        // Evita doppioni: per esempio se l'allenamento è già arrivato su Strava da un'altra app
        listActivities(w.start.epochSecond - 120, w.start.epochSecond + 120).firstOrNull()?.let {
            return "Strava: già presente (\"${it.name}\")"
        }
        val description =listOfNotNull(w.description, "Sincronizzato da ${w.deviceName ?: "un'altra app"}").joinToString("\n\n")
        if (w.route.isEmpty() && w.heartRate.isEmpty()) {
            // Senza GPS né battito basta un'attività manuale
            val local = w.start.atOffset(w.offset).toLocalDateTime()
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
            http(
                "POST", "$BASE/activities",
                form(
                    mapOf(
                        "name" to w.name, "sport_type" to w.sport.strava, "start_date_local" to local,
                        "elapsed_time" to w.elapsedSec.coerceAtLeast(1).toString(),
                        "distance" to w.distanceM.toString(), "description" to description,
                    )
                ),
                "application/x-www-form-urlencoded", auth = token(),
            )
            return "Strava: creata"
        }

        val fileName = "${w.key}.tcx"
        val boundary = "----sync${System.nanoTime()}"
        val body = ByteArrayOutputStream().apply {
            fun text(s: String) = write(s.toByteArray(Charsets.UTF_8))
            for ((k, v) in mapOf("data_type" to "tcx", "name" to w.name, "description" to description, "external_id" to fileName)) {
                text("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
            }
            text("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$fileName\"\r\n")
            text("Content-Type: application/octet-stream\r\n\r\n")
            write(Tcx.build(w).toByteArray(Charsets.UTF_8))
            text("\r\n--$boundary--\r\n")
        }.toByteArray()
        val upload = JSONObject(http("POST", "$BASE/uploads", body, "multipart/form-data; boundary=$boundary", auth = token()))
        val uploadId = upload.getLong("id")

        // Strava elabora il file in qualche secondo: aspetta l'ID dell'attività
        repeat(10) {
            delay(3_000)
            val u = JSONObject(get("/uploads/$uploadId"))
            u.str("error")?.let { err ->
                if ("duplicate" in err.lowercase()) return "Strava: già presente"
                throw StravaException("Strava ha rifiutato il file: $err", 422)
            }
            if (!u.isNull("activity_id")) {
                // Il TCX conosce solo corsa/bici/altro: imposta lo sport giusto
                val update = JSONObject().put("sport_type", w.sport.strava).put("name", w.name).toString()
                http("PUT", "$BASE/activities/${u.getLong("activity_id")}", update.toByteArray(), "application/json", auth = token())
                return "Strava: caricata"
            }
        }
        return "Strava: caricata (ancora in elaborazione)"
    }

    // --- HTTP ---

    private fun form(params: Map<String, String>) = params.entries
        .joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        .toByteArray()

    private suspend fun get(path: String) = http("GET", BASE + path, auth = token())

    private suspend fun http(
        method: String,
        url: String,
        body: ByteArray? = null,
        contentType: String? = null,
        auth: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            auth?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.doOutput = true
                contentType?.let { c.setRequestProperty("Content-Type", it) }
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            readLimits(c)
            if (code in 200..299) return@withContext c.inputStream.bufferedReader().use { it.readText() }
            val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            throw when (code) {
                429 -> RateLimitException(waitSeconds(1).takeIf { it > 0 } ?: (900 - Instant.now().epochSecond % 900 + 20))
                401 -> StravaException("Autorizzazione Strava scaduta o revocata: scollega e ricollega l'account", code)
                else -> StravaException("Errore Strava $code: ${err.take(200)}", code)
            }
        } finally {
            c.disconnect()
        }
    }

    private fun readLimits(c: HttpURLConnection) {
        fun window(limitHeader: String, usageHeader: String): Window? {
            val l = c.getHeaderField(limitHeader)?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return null
            val u = c.getHeaderField(usageHeader)?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return null
            return if (l.size >= 2 && u.size >= 2) Window(l[0], l[1], u[0], u[1]) else null
        }
        window("X-RateLimit-Limit", "X-RateLimit-Usage")?.let { overall = it }
        window("X-ReadRateLimit-Limit", "X-ReadRateLimit-Usage")?.let { read = it }
    }
}
