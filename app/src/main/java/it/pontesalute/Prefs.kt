package it.pontesalute

import android.content.Context
import org.json.JSONArray
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Impostazioni e stato persistente dell'app. */
class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("sync", Context.MODE_PRIVATE)

    // --- Strava ---
    /** Le chiavi incorporate nell'app, se ci sono, valgono più di quelle inserite a mano. */
    var clientId: String
        get() = if (BuiltInKeys.has("STRAVA")) BuiltInKeys.id("STRAVA") else p.getString("client_id", "") ?: ""
        set(v) = p.edit().putString("client_id", v.trim()).apply()
    var clientSecret: String
        get() = if (BuiltInKeys.has("STRAVA")) BuiltInKeys.secret("STRAVA") else p.getString("client_secret", "") ?: ""
        set(v) = p.edit().putString("client_secret", v.trim()).apply()
    var accessToken: String?
        get() = p.getString("access_token", null)
        set(v) = p.edit().putString("access_token", v).apply()
    var refreshToken: String?
        get() = p.getString("refresh_token", null)
        set(v) = p.edit().putString("refresh_token", v).apply()
    var expiresAt: Long
        get() = p.getLong("expires_at", 0)
        set(v) = p.edit().putLong("expires_at", v).apply()
    var athleteName: String?
        get() = p.getString("athlete", null)
        set(v) = p.edit().putString("athlete", v).apply()
    /** Permessi concessi su Strava (es. "read,activity:read_all,activity:write"). */
    var stravaScope: String
        get() = p.getString("strava_scope", "") ?: ""
        set(v) = p.edit().putString("strava_scope", v).apply()

    val isConnected get() = refreshToken != null
    val canUploadToStrava get() = isConnected && "activity:write" in stravaScope

    fun disconnect() = p.edit()
        .remove("access_token").remove("refresh_token").remove("expires_at").remove("athlete").remove("strava_scope")
        .apply()

    // --- Intervals.icu ---
    var intervalsKey: String?
        get() = p.getString("intervals_key", null)
        set(v) = p.edit().putString("intervals_key", v?.trim()).apply()
    var intervalsName: String?
        get() = p.getString("intervals_name", null)
        set(v) = p.edit().putString("intervals_name", v).apply()

    // --- Valori generici (Oura, Polar, Withings: vedi CloudAuth) ---
    fun str(key: String): String? = p.getString(key, null)
    fun put(key: String, value: String?) = p.edit().putString(key, value).apply()

    // --- Sincronizzazioni ---
    val jobs: List<SyncJob>
        get() {
            val a = JSONArray(p.getString("jobs", "[]") ?: "[]")
            return (0 until a.length()).mapNotNull { runCatching { SyncJob.fromJson(a.getJSONObject(it)) }.getOrNull() }
        }

    fun saveJob(job: SyncJob) {
        val list = jobs.toMutableList()
        val i = list.indexOfFirst { it.id == job.id }
        if (i >= 0) list[i] = job else list += job
        p.edit().putString("jobs", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    fun deleteJob(id: String) {
        p.edit().putString("jobs", JSONArray(jobs.filter { it.id != id }.map { it.toJson() }).toString()).apply()
        clearJobState(id)
    }

    /** Elementi (allenamenti, mesi di dati, file) già scritti in una destinazione da questa sincronizzazione. */
    fun done(jobId: String, dest: AppRef): Set<String> =
        p.getStringSet("job_${jobId}_done_${dest.id}", null)?.toSet() ?: emptySet()
    fun setDone(jobId: String, dest: AppRef, keys: Set<String>) =
        p.edit().putStringSet("job_${jobId}_done_${dest.id}", keys).apply()

    /** Elementi senza niente da copiare (mesi vuoti, file fuori dal periodo): non si rileggono. */
    fun empty(jobId: String): Set<String> = p.getStringSet("job_${jobId}_empty", null)?.toSet() ?: emptySet()
    fun setEmpty(jobId: String, keys: Set<String>) = p.edit().putStringSet("job_${jobId}_empty", keys).apply()

    /** Elementi saltati perché non leggibili o non validi. */
    fun skipped(jobId: String): Set<String> = p.getStringSet("job_${jobId}_skipped", null)?.toSet() ?: emptySet()
    fun setSkipped(jobId: String, keys: Set<String>) = p.edit().putStringSet("job_${jobId}_skipped", keys).apply()

    /** Allenamenti ancora da esaminare all'ultimo giro (-1 = non ancora contati). */
    fun remaining(jobId: String) = p.getInt("job_${jobId}_remaining", -1)
    fun setRemaining(jobId: String, n: Int) = p.edit().putInt("job_${jobId}_remaining", n).apply()

    /** Quando riprenderà da sola una sincronizzazione in pausa (epoch ms, 0 = mai). */
    fun nextRunAt(jobId: String) = p.getLong("job_${jobId}_next", 0)
    fun setNextRunAt(jobId: String, ms: Long) = p.edit().putLong("job_${jobId}_next", ms).apply()

    /** Dati storici: il giorno (epoch day) fin dove si è già arrivati andando indietro (null = non iniziati). */
    fun historyCursor(jobId: String): Long? = p.getLong("job_${jobId}_history", Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
    fun setHistoryCursor(jobId: String, day: Long?) =
        p.edit().apply { if (day == null) remove("job_${jobId}_history") else putLong("job_${jobId}_history", day) }.apply()

    /** Ultima sincronizzazione finita senza errori (epoch ms, 0 = mai). */
    fun lastSync(jobId: String) = p.getLong("job_${jobId}_last", 0)
    fun setLastSync(jobId: String, ms: Long) = p.edit().putLong("job_${jobId}_last", ms).apply()

    /** La configurazione guidata del primo avvio è stata completata o saltata. */
    var onboarded: Boolean
        get() = p.getBoolean("onboarded", false)
        set(v) = p.edit().putBoolean("onboarded", v).apply()

    /** Giorno del primo avvio (epoch day): le sincronizzazioni partono dal giorno prima. */
    val installDay: Long
        get() {
            val saved = p.getLong("install_day", -1)
            if (saved >= 0) return saved
            val today = java.time.LocalDate.now().toEpochDay()
            p.edit().putLong("install_day", today).apply()
            return today
        }

    fun clearJobState(jobId: String) {
        val e = p.edit()
        // Anche lo stato delle parti con un'altra sorgente ("id|sorgente")
        p.all.keys.filter { it.startsWith("job_${jobId}_") || it.startsWith("job_${jobId}|") }.forEach { e.remove(it) }
        e.apply()
    }

    // --- Registro ---
    val log: List<String> get() = (p.getString("log", "") ?: "").lines().filter { it.isNotBlank() }

    @Synchronized
    fun appendLog(msg: String) {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM HH:mm"))
        val lines = (listOf("$ts  $msg") + log).take(200)
        p.edit().putString("log", lines.joinToString("\n")).apply()
    }
}
