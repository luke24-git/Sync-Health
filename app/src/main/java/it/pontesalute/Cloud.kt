package it.pontesalute

import android.net.Uri
import android.util.Base64
import androidx.health.connect.client.records.SleepSessionRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Errore di uno dei servizi collegati con OAuth (codice HTTP in [code]). */
class CloudException(msg: String, val code: Int = 0) : IOException(msg)

/**
 * Servizi collegati con un'app sviluppatore dell'utente (Client ID e Client Secret suoi) e login
 * OAuth. Il login torna alla pagina di passaggio su GitHub Pages, che riapre l'app.
 */
enum class Cloud(
    val label: String,
    val kind: Kind,
    val authorizeUrl: String,
    val scope: String,
    val devSite: String,
    val types: Set<DataType>,
) {
    OURA(
        "Oura", Kind.OURA, "https://cloud.ouraring.com/oauth/authorize",
        "personal daily heartrate workout spo2", "cloud.ouraring.com/oauth/applications",
        setOf(
            DataType.WORKOUTS, DataType.STEPS, DataType.HEART_RATE, DataType.RESTING_HEART_RATE, DataType.HRV,
            DataType.OXYGEN, DataType.VO2_MAX, DataType.SLEEP,
        ),
    ),
    POLAR(
        "Polar", Kind.POLAR, "https://flow.polar.com/oauth2/authorization",
        "accesslink.read_all", "admin.polaraccesslink.com",
        setOf(DataType.WORKOUTS),
    ),
    WITHINGS(
        "Withings", Kind.WITHINGS, "https://account.withings.com/oauth2_user/authorize2",
        "user.metrics", "developer.withings.com/dashboard",
        setOf(
            DataType.WEIGHT, DataType.BODY_FAT, DataType.LEAN_MASS, DataType.BONE_MASS, DataType.BODY_WATER,
            DataType.BLOOD_PRESSURE, DataType.HEART_RATE, DataType.OXYGEN, DataType.BODY_TEMPERATURE,
            DataType.HEIGHT, DataType.VO2_MAX,
        ),
    );

    companion object {
        /** Pagina di passaggio: va indicata così, identica, come redirect/callback nell'app sviluppatore. */
        const val REDIRECT_URI = "https://luke24-git.github.io/Sync-Health/oauth/"

        fun of(kind: Kind) = entries.first { it.kind == kind }
    }
}

/** Credenziali e token di un servizio, salvati nelle preferenze private dell'app. */
class CloudAuth(private val prefs: Prefs, val cloud: Cloud) {
    private val k = cloud.name.lowercase()

    /** Le chiavi incorporate nell'app, se ci sono, valgono più di quelle inserite a mano. */
    var clientId: String
        get() = if (BuiltInKeys.has(cloud.name)) BuiltInKeys.id(cloud.name) else prefs.str("${k}_client_id").orEmpty()
        set(v) = prefs.put("${k}_client_id", v.trim())
    var clientSecret: String
        get() = if (BuiltInKeys.has(cloud.name)) BuiltInKeys.secret(cloud.name) else prefs.str("${k}_client_secret").orEmpty()
        set(v) = prefs.put("${k}_client_secret", v.trim())
    private var access: String?
        get() = prefs.str("${k}_access")
        set(v) = prefs.put("${k}_access", v)
    private var refresh: String?
        get() = prefs.str("${k}_refresh")
        set(v) = prefs.put("${k}_refresh", v)
    private var expiresAt: Long
        get() = prefs.str("${k}_expires")?.toLongOrNull() ?: 0
        set(v) = prefs.put("${k}_expires", v.toString())
    private var pendingState: String?
        get() = prefs.str("${k}_state")
        set(v) = prefs.put("${k}_state", v)

    val connected get() = access != null

    fun disconnect() {
        access = null; refresh = null; expiresAt = 0; pendingState = null
    }

    /** Indirizzo da aprire nel browser per il login. Lo "state" dice al ritorno quale servizio era. */
    fun authorizeUri(): Uri {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val state = "${cloud.name.lowercase()}-" + bytes.joinToString("") { "%02x".format(it) }
        pendingState = state
        return Uri.parse(cloud.authorizeUrl).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", Cloud.REDIRECT_URI)
            .appendQueryParameter("scope", if (cloud == Cloud.WITHINGS) cloud.scope.replace(' ', ',') else cloud.scope)
            .appendQueryParameter("state", state)
            .build()
    }

    /** Lo "state" ricevuto è quello del login avviato da qui? (protegge da ritorni non richiesti) */
    fun expects(state: String?) = state != null && state == pendingState

    suspend fun exchangeCode(code: String) {
        pendingState = null
        when (cloud) {
            Cloud.OURA -> saveTokens(
                Http.json("POST", "https://api.ouraring.com/oauth/token", form(
                    "grant_type" to "authorization_code", "code" to code, "redirect_uri" to Cloud.REDIRECT_URI,
                    "client_id" to clientId, "client_secret" to clientSecret,
                ), Http.FORM)
            )
            Cloud.POLAR -> {
                val t = Http.json(
                    "POST", "https://polarremote.com/v2/oauth2/token",
                    form("grant_type" to "authorization_code", "code" to code, "redirect_uri" to Cloud.REDIRECT_URI),
                    Http.FORM, basic = "$clientId:$clientSecret",
                )
                val token = t.getString("access_token")
                // Il token di Polar non scade; va però registrato l'utente presso l'app sviluppatore
                try {
                    Http.text(
                        "POST", "https://www.polaraccesslink.com/v3/users",
                        JSONObject().put("member-id", "sync-health-${t.optLong("x_user_id")}").toString().toByteArray(),
                        "application/json", bearer = token,
                    )
                } catch (e: CloudException) {
                    if (e.code != 409) throw e // 409 = già registrato
                }
                access = token
                expiresAt = Long.MAX_VALUE
            }
            Cloud.WITHINGS -> saveTokens(withings(
                "grant_type" to "authorization_code", "code" to code, "redirect_uri" to Cloud.REDIRECT_URI,
            ))
        }
    }

    /** Token valido, rinnovato se sta per scadere. */
    suspend fun token(): String {
        val a = access ?: throw CloudException("${cloud.label} non collegato: collegalo nell'app", 401)
        if (expiresAt - 300 > Instant.now().epochSecond) return a
        val r = refresh ?: return a
        when (cloud) {
            Cloud.OURA -> saveTokens(Http.json("POST", "https://api.ouraring.com/oauth/token", form(
                "grant_type" to "refresh_token", "refresh_token" to r,
                "client_id" to clientId, "client_secret" to clientSecret,
            ), Http.FORM))
            Cloud.WITHINGS -> saveTokens(withings("grant_type" to "refresh_token", "refresh_token" to r))
            Cloud.POLAR -> {}
        }
        return access!!
    }

    private suspend fun withings(vararg p: Pair<String, String>): JSONObject {
        val o = Http.json("POST", "https://wbsapi.withings.net/v2/oauth2", form(
            "action" to "requesttoken", "client_id" to clientId, "client_secret" to clientSecret, *p,
        ), Http.FORM)
        if (o.optInt("status", -1) != 0) throw CloudException("Withings ha rifiutato il collegamento (stato ${o.opt("status")})")
        return o.getJSONObject("body")
    }

    private fun saveTokens(t: JSONObject) {
        access = t.getString("access_token")
        t.str("refresh_token")?.let { refresh = it } // Oura e Withings lo cambiano a ogni rinnovo
        expiresAt = Instant.now().epochSecond + t.optLong("expires_in", 3600)
    }

    private fun form(vararg p: Pair<String, String>) =
        p.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }.toByteArray()
}

/** Richieste HTTP comuni ai servizi collegati con OAuth. */
object Http {
    const val FORM = "application/x-www-form-urlencoded"

    suspend fun json(method: String, url: String, body: ByteArray? = null, type: String? = null, bearer: String? = null, basic: String? = null) =
        JSONObject(text(method, url, body, type, bearer, basic))

    suspend fun text(method: String, url: String, body: ByteArray? = null, type: String? = null, bearer: String? = null, basic: String? = null) =
        String(bytes(method, url, body, type, bearer, basic), Charsets.UTF_8)

    suspend fun bytes(
        method: String, url: String, body: ByteArray? = null, type: String? = null,
        bearer: String? = null, basic: String? = null, accept: String = "application/json",
    ): ByteArray = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", "Sync-Health/3.5 (Android)")
            c.setRequestProperty("Accept", accept)
            bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            basic?.let { c.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)) }
            if (body != null) {
                c.doOutput = true
                type?.let { c.setRequestProperty("Content-Type", it) }
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code in 200..299) return@withContext if (code == 204) ByteArray(0) else c.inputStream.use { it.readBytes() }
            val err = c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val host = URL(url).host.removePrefix("www.").removePrefix("api.")
            throw when (code) {
                401 -> CloudException("autorizzazione scaduta o revocata ($host): scollega e ricollega l'account", code)
                403 -> CloudException("accesso negato da $host: ${err.take(200)}", code)
                429 -> CloudException("troppe richieste a $host, si riprova più tardi", code)
                else -> CloudException("errore $code da $host: ${err.take(200)}", code)
            }
        } finally {
            c.disconnect()
        }
    }
}

/** Elementi mese per mese per i tipi diversi dagli allenamenti, come per le altre sorgenti. */
private fun monthItems(prefix: String, types: Collection<DataType>, from: Instant, after: Instant, before: Instant, zone: ZoneId): List<SourceItem> {
    val out = mutableListOf<SourceItem>()
    val now = Instant.now()
    val end = minOf(before, now)
    val monthName = DateTimeFormatter.ofPattern("MM/yyyy")
    for (type in types) {
        var month = YearMonth.from(maxOf(from, after).atZone(zone))
        val last = YearMonth.from(end.atZone(zone))
        while (!month.isAfter(last)) {
            val a = maxOf(month.atDay(1).atStartOfDay(zone).toInstant(), after)
            val b = minOf(month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant(), before)
            if (b.isAfter(a)) out += SourceItem(
                key = "$prefix-${type.file}-$month", type = type, name = "${type.label} ${month.format(monthName)}",
                start = a, payload = Period(a, b), final = b.isBefore(now.minus(Duration.ofDays(1))),
            )
            month = month.plusMonths(1)
        }
    }
    return out
}

/** "Tutto lo storico" per i valori giornalieri: gli ultimi tre anni, per non fare centinaia di richieste vuote. */
private fun historyStart(after: Instant): Instant =
    if (after == Instant.EPOCH) Instant.now().atZone(ZoneId.systemDefault()).minusYears(3).toInstant() else after

/** Oura: anello. Solo lettura (le API di Oura non accettano dati da altre app). */
class OuraSource(private val auth: CloudAuth) : Source {
    override val stravaCost = 0
    private val zone = ZoneId.systemDefault()
    private val base = "https://api.ouraring.com/v2/usercollection"
    private val day = DateTimeFormatter.ISO_LOCAL_DATE

    /** Tutte le pagine di un elenco ("data" + "next_token"). */
    private suspend fun all(path: String, params: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var next: String? = null
        do {
            val url = "$base/$path?$params" + (next?.let { "&next_token=${URLEncoder.encode(it, "UTF-8")}" } ?: "")
            val o = Http.json("GET", url, bearer = auth.token())
            val arr = o.optJSONArray("data") ?: JSONArray()
            for (i in 0 until arr.length()) out += arr.getJSONObject(i)
            next = o.str("next_token")
        } while (next != null)
        return out
    }

    private fun days(a: Instant, b: Instant) =
        "start_date=${day.format(a.atZone(zone).toLocalDate())}&end_date=${day.format(b.minusSeconds(1).atZone(zone).toLocalDate())}"

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem> {
        val out = mutableListOf<SourceItem>()
        if (DataType.WORKOUTS in types) {
            val from = maxOf(after, LocalDate.of(2015, 1, 1).atStartOfDay(zone).toInstant())
            val to = minOf(before, Instant.now().plus(Duration.ofDays(1)))
            if (to.isAfter(from)) for (w in all("workout", days(from, to))) {
                val start = OffsetDateTime.parse(w.getString("start_datetime")).toInstant()
                if (start.isBefore(after) || !start.isBefore(before)) continue
                val sport = Sport.fromText(w.str("activity"))
                out += SourceItem("oura-${w.getString("id")}", DataType.WORKOUTS, w.str("label") ?: sport.label, start, w)
            }
        }
        out += monthItems("oura", types - DataType.WORKOUTS, historyStart(after), after, before, zone)
        return out.sortedBy { it.start }
    }

    override suspend fun load(item: SourceItem): Loaded {
        if (item.type == DataType.WORKOUTS) return Loaded.Ok(Payload.Training(workout(item.payload as JSONObject)))
        val p = item.payload as Period
        val samples = mutableListOf<Sample>()
        fun morning(d: String): Pair<Instant, ZoneOffset> {
            val t = LocalDate.parse(d).atTime(8, 0).atZone(zone)
            return t.toInstant() to t.offset
        }
        when (item.type) {
            DataType.STEPS -> for (o in all("daily_activity", days(p.start, p.end))) {
                val steps = o.optDouble("steps", 0.0).takeIf { it > 0 } ?: continue
                val d = LocalDate.parse(o.getString("day")).atStartOfDay(zone)
                samples += Sample(d.toInstant(), d.plusDays(1).toInstant(), d.offset, steps)
            }
            DataType.HEART_RATE -> {
                val q = "start_datetime=${enc(p.start)}&end_datetime=${enc(p.end)}"
                for (o in all("heartrate", q)) {
                    val t = OffsetDateTime.parse(o.getString("timestamp"))
                    samples += Sample(t.toInstant(), t.toInstant(), t.offset, o.optDouble("bpm"))
                }
            }
            DataType.OXYGEN -> for (o in all("daily_spo2", days(p.start, p.end))) {
                val v = o.optJSONObject("spo2_percentage")?.optDouble("average")?.takeIf { it.isFinite() && it > 0 } ?: continue
                val (t, off) = morning(o.getString("day"))
                samples += Sample(t, t, off, v)
            }
            DataType.VO2_MAX -> for (o in all("vO2_max", days(p.start, p.end))) {
                val v = o.optDouble("vo2_max").takeIf { it.isFinite() && it > 0 } ?: continue
                val (t, off) = morning(o.getString("day"))
                samples += Sample(t, t, off, v)
            }
            DataType.SLEEP, DataType.HRV, DataType.RESTING_HEART_RATE -> for (o in all("sleep", days(p.start, p.end))) {
                if (o.str("type") !in setOf("long_sleep", "sleep", "late_nap")) continue
                val a = OffsetDateTime.parse(o.getString("bedtime_start"))
                val b = OffsetDateTime.parse(o.getString("bedtime_end"))
                when (item.type) {
                    DataType.HRV -> o.optDouble("average_hrv").takeIf { it.isFinite() && it > 0 }
                        ?.let { samples += Sample(b.toInstant(), b.toInstant(), b.offset, it) }
                    // Il battito più basso della notte, solo per il sonno principale
                    DataType.RESTING_HEART_RATE -> if (o.str("type") == "long_sleep")
                        o.optDouble("lowest_heart_rate").takeIf { it.isFinite() && it > 0 }
                            ?.let { samples += Sample(b.toInstant(), b.toInstant(), b.offset, it) }
                    else -> {
                        samples += Sample(a.toInstant(), b.toInstant(), a.offset)
                        samples += sleepStages(a.toInstant(), o.str("sleep_phase_5_min").orEmpty(), a.offset)
                    }
                }
            }
            else -> return Loaded.Empty
        }
        val inRange = samples.filter { !it.start.isBefore(p.start) && it.start.isBefore(p.end) || item.type == DataType.SLEEP }
        return if (inRange.isEmpty()) Loaded.Empty
        else Loaded.Ok(Payload.Series(item.type, inRange, "oura_${YearMonth.from(p.start.atZone(zone))}"))
    }

    /** Fasi del sonno da "sleep_phase_5_min": un carattere ogni 5 minuti, 1 profondo, 2 leggero, 3 REM, 4 sveglio. */
    private fun sleepStages(start: Instant, phases: String, off: ZoneOffset): List<Sample> {
        val out = mutableListOf<Sample>()
        var i = 0
        while (i < phases.length) {
            var j = i
            while (j < phases.length && phases[j] == phases[i]) j++
            val stage = when (phases[i]) {
                '1' -> SleepSessionRecord.STAGE_TYPE_DEEP
                '2' -> SleepSessionRecord.STAGE_TYPE_LIGHT
                '3' -> SleepSessionRecord.STAGE_TYPE_REM
                '4' -> SleepSessionRecord.STAGE_TYPE_AWAKE
                else -> null
            }
            if (stage != null) out += Sample(start.plusSeconds(i * 300L), start.plusSeconds(j * 300L), off, stage = stage)
            i = j
        }
        return out
    }

    private suspend fun workout(w: JSONObject): Workout {
        val a = OffsetDateTime.parse(w.getString("start_datetime"))
        val b = OffsetDateTime.parse(w.getString("end_datetime"))
        val elapsed = Duration.between(a, b).seconds.coerceAtLeast(1)
        // Il battito registrato dall'anello durante l'allenamento
        val hr = runCatching {
            all("heartrate", "start_datetime=${enc(a.toInstant())}&end_datetime=${enc(b.toInstant())}").map { o ->
                Duration.between(a.toInstant(), OffsetDateTime.parse(o.getString("timestamp")).toInstant()).seconds.toInt() to o.optInt("bpm")
            }.filter { it.first in 0..elapsed && it.second in 20..250 }.distinctBy { it.first }.sortedBy { it.first }
        }.getOrDefault(emptyList())
        val sport = Sport.fromText(w.str("activity"))
        return Workout(
            key = "oura-${w.getString("id")}",
            name = w.str("label") ?: sport.label,
            sport = sport,
            start = a.toInstant(),
            offset = a.offset,
            elapsedSec = elapsed,
            distanceM = w.optDouble("distance").takeIf { it.isFinite() } ?: 0.0,
            calories = w.optDouble("calories").takeIf { it.isFinite() } ?: 0.0,
            deviceName = "Oura",
            heartRate = hr,
        )
    }

    private fun enc(t: Instant) = URLEncoder.encode(t.atZone(zone).toOffsetDateTime().toString(), "UTF-8")
}

/** Polar Flow: allenamenti degli ultimi 30 giorni (limite delle API di Polar), con il loro file FIT. */
class PolarSource(private val auth: CloudAuth) : Source {
    override val stravaCost = 0
    private val base = "https://www.polaraccesslink.com/v3"

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant): List<SourceItem> {
        if (DataType.WORKOUTS !in types) return emptyList()
        val arr = JSONArray(Http.text("GET", "$base/exercises", bearer = auth.token()))
        return (0 until arr.length()).mapNotNull { i ->
            val e = arr.getJSONObject(i)
            val start = startOf(e) ?: return@mapNotNull null
            if (start.isBefore(after) || !start.isBefore(before)) return@mapNotNull null
            val name = Sport.fromText(e.str("detailed_sport_info") ?: e.str("sport")).label
            SourceItem("polar-${e.getString("id")}", DataType.WORKOUTS, name, start, e)
        }.sortedBy { it.start }
    }

    override suspend fun load(item: SourceItem): Loaded {
        val e = item.payload as JSONObject
        val id = e.getString("id")
        val fit = try {
            Http.bytes("GET", "$base/exercises/${URLEncoder.encode(id, "UTF-8")}/fit", bearer = auth.token(), accept = "*/*")
        } catch (ex: CloudException) {
            if (ex.code == 404) null else throw ex
        }
        val w = if (fit != null && fit.size > 14) {
            ActivityFiles.parse("$id.fit", ByteArrayInputStream(fit), "polar-$id")
        } else {
            // Senza file: i totali dell'elenco
            val start = startOf(e) ?: return Loaded.Skip("allenamento senza ora di inizio")
            Workout(
                key = "polar-$id", name = item.name, sport = Sport.fromText(e.str("detailed_sport_info") ?: e.str("sport")),
                start = start, offset = ZoneOffset.ofTotalSeconds(e.optInt("start_time_utc_offset", 0).coerceIn(-1080, 1080) * 60),
                elapsedSec = e.str("duration")?.let { runCatching { Duration.parse(it).seconds }.getOrNull() } ?: 1,
                distanceM = e.optDouble("distance", 0.0), calories = e.optDouble("calories", 0.0),
            )
        }
        return Loaded.Ok(Payload.Training(w.copy(key = "polar-$id", deviceName = w.deviceName ?: e.str("device") ?: "Polar")))
    }

    /** "start_time" è l'ora locale; "start_time_utc_offset" lo scarto in minuti. */
    private fun startOf(e: JSONObject): Instant? {
        val local = e.str("start_time") ?: return null
        val off = ZoneOffset.ofTotalSeconds(e.optInt("start_time_utc_offset", 0).coerceIn(-1080, 1080) * 60)
        return runCatching { java.time.LocalDateTime.parse(local).toInstant(off) }.getOrNull()
    }
}

/** Withings: bilance, misuratori di pressione, termometri. Solo lettura delle misure. */
class WithingsSource(private val auth: CloudAuth) : Source {
    override val stravaCost = 0
    private val zone = ZoneId.systemDefault()
    private val months = HashMap<YearMonth, JSONArray>()

    companion object {
        /** Codici "meastype" di Withings per ogni tipo di dati. */
        private val CODES = mapOf(
            DataType.WEIGHT to listOf(1), DataType.HEIGHT to listOf(4), DataType.LEAN_MASS to listOf(5),
            DataType.BODY_FAT to listOf(6), DataType.BLOOD_PRESSURE to listOf(10, 9), DataType.HEART_RATE to listOf(11),
            DataType.OXYGEN to listOf(54), DataType.BODY_TEMPERATURE to listOf(71), DataType.BODY_WATER to listOf(77),
            DataType.BONE_MASS to listOf(88), DataType.VO2_MAX to listOf(123),
        )
    }

    override suspend fun list(types: Set<DataType>, after: Instant, before: Instant) =
        monthItems("withings", types.filter { it in CODES }, historyStart(after), after, before, zone)

    /** Tutte le misure del mese (una sola serie di richieste per tutti i tipi). */
    private suspend fun groups(month: YearMonth): JSONArray = months.getOrPut(month) {
        val out = JSONArray()
        val a = month.atDay(1).atStartOfDay(zone).toEpochSecond()
        val b = month.plusMonths(1).atDay(1).atStartOfDay(zone).toEpochSecond()
        var offset = 0
        while (true) {
            val body = "action=getmeas&category=1&meastypes=${CODES.values.flatten().joinToString(",")}" +
                "&startdate=$a&enddate=$b" + (if (offset > 0) "&offset=$offset" else "")
            val o = Http.json("POST", "https://wbsapi.withings.net/measure", body.toByteArray(), Http.FORM, bearer = auth.token())
            val status = o.optInt("status", -1)
            if (status == 401) throw CloudException("autorizzazione Withings scaduta: scollega e ricollega l'account", 401)
            if (status != 0) throw CloudException("Withings ha risposto con lo stato $status")
            val res = o.getJSONObject("body")
            res.optJSONArray("measuregrps")?.let { g -> for (i in 0 until g.length()) out.put(g.getJSONObject(i)) }
            if (res.optInt("more", 0) != 1) break
            offset = res.optInt("offset", 0).takeIf { it > offset } ?: break
        }
        out
    }

    override suspend fun load(item: SourceItem): Loaded {
        val p = item.payload as Period
        val month = YearMonth.from(p.start.atZone(zone))
        val codes = CODES.getValue(item.type)
        val samples = mutableListOf<Sample>()
        val g = groups(month)
        for (i in 0 until g.length()) {
            val grp = g.getJSONObject(i)
            val t = Instant.ofEpochSecond(grp.optLong("date"))
            if (t.isBefore(p.start) || !t.isBefore(p.end)) continue
            val ms = grp.optJSONArray("measures") ?: continue
            val values = HashMap<Int, Double>()
            for (j in 0 until ms.length()) {
                val m = ms.getJSONObject(j)
                values[m.optInt("type")] = m.optLong("value") * Math.pow(10.0, m.optInt("unit").toDouble())
            }
            val off = zone.rules.getOffset(t)
            when (item.type) {
                DataType.BLOOD_PRESSURE -> {
                    val sys = values[10]; val dia = values[9]
                    if (sys != null && dia != null) samples += Sample(t, t, off, sys, dia)
                }
                // Withings dà l'altezza in metri, i file dell'app in centimetri
                DataType.HEIGHT -> values[4]?.let { samples += Sample(t, t, off, it * 100) }
                else -> values[codes.first()]?.let { samples += Sample(t, t, off, it) }
            }
        }
        return if (samples.isEmpty()) Loaded.Empty
        else Loaded.Ok(Payload.Series(item.type, samples.sortedBy { it.start }, "withings_$month"))
    }
}
