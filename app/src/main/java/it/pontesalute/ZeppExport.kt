package it.pontesalute

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Legge l'esportazione dei dati di Zepp (Profilo → Impostazioni → Account → Esporta dati): un .zip
 * protetto da password con file CSV. Gli allenamenti si riconoscono dalle colonne, non dal nome del
 * file: nel formato di Zepp/Mi Fit sono "type,startTime,sportTime(s),…,distance(m),…,calories(kcal)".
 */
object ZeppExport {

    class WrongPassword : Exception("password sbagliata")
    class NeedsPassword : Exception("serve la password")

    /** Risultato: allenamenti trovati e, per capire un formato nuovo, i CSV letti con la loro intestazione. */
    class Result(val workouts: List<AppleHealth.Found>, val files: List<String>)

    fun isEncrypted(zip: File): Boolean = ZipFile(zip).isEncrypted

    /** Vero se è l'esportazione di Salute di Apple (non di Zepp). */
    fun isAppleExport(zip: File): Boolean =
        ZipFile(zip).fileHeaders.any { !it.isDirectory && AppleHealth.isMainXml(it.fileName) }

    fun read(zip: File, password: String?): Result {
        val zf = ZipFile(zip, password?.takeIf { it.isNotEmpty() }?.toCharArray())
        if (zf.isEncrypted && password.isNullOrEmpty()) throw NeedsPassword()
        val found = mutableListOf<AppleHealth.Found>()
        val files = mutableListOf<String>()
        for (h in zf.fileHeaders) {
            if (h.isDirectory || !h.fileName.endsWith(".csv", ignoreCase = true)) continue
            val text = try {
                zf.getInputStream(h).use { it.readBytes() }.toString(Charsets.UTF_8)
            } catch (e: ZipException) {
                if (e.type == ZipException.Type.WRONG_PASSWORD || "password" in e.message.orEmpty().lowercase()) throw WrongPassword()
                throw e
            }
            val name = h.fileName.substringAfterLast('/')
            files += "$name: " + text.lineSequence().firstOrNull().orEmpty().removePrefix("﻿").take(200)
            found += workouts(text)
        }
        return Result(found.distinctBy { it.workout.key }.sortedBy { it.workout.start }, files)
    }

    /** Nome di colonna senza unità e simboli: "sportTime(s)" → "sporttime". */
    fun column(name: String): String =
        name.removePrefix("﻿").trim().trim('"').substringBefore('(').lowercase().filter { it.isLetterOrDigit() }

    /** Una riga CSV, con i campi tra virgolette. */
    fun split(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += sb.toString().trim(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString().trim()
        return out
    }

    private val WITH_OFFSET = listOf("yyyy-MM-dd HH:mm:ssZ", "yyyy-MM-dd HH:mm:ss Z", "yyyy-MM-dd HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ssZ")
        .map { DateTimeFormatter.ofPattern(it) }
    private val LOCAL = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss")
        .map { DateTimeFormatter.ofPattern(it) }

    /** Orario: secondi o millisecondi Unix, oppure data e ora (con fuso, o in quello del telefono). */
    fun time(s: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val t = s?.trim()?.trim('"') ?: return null
        if (t.isEmpty()) return null
        t.toLongOrNull()?.let { n -> return if (n < 100_000_000_000L) Instant.ofEpochSecond(n) else Instant.ofEpochMilli(n) }
        for (f in WITH_OFFSET) runCatching { return OffsetDateTime.parse(t, f).toInstant() }
        for (f in LOCAL) runCatching { return LocalDateTime.parse(t, f).atZone(zone).toInstant() }
        return runCatching { Instant.parse(t) }.getOrNull()
    }

    /** Codici sport di Zepp/Mi Fit noti con certezza; gli altri diventano "Allenamento". */
    fun sport(type: String?): Sport {
        val t = type?.trim().orEmpty()
        return when (t.toIntOrNull()) {
            1 -> Sport.RUN
            6 -> Sport.WALK
            8 -> Sport.TREADMILL
            9 -> Sport.RIDE
            10 -> Sport.INDOOR_RIDE
            12 -> Sport.ELLIPTICAL
            14 -> Sport.SWIM_POOL
            15 -> Sport.SWIM_OPEN
            null -> Sport.fromText(t)
            else -> Sport.OTHER
        }
    }

    /** Allenamenti di un CSV, se le sue colonne sono quelle degli allenamenti. */
    fun workouts(csv: String, zone: ZoneId = ZoneId.systemDefault()): List<AppleHealth.Found> {
        val lines = csv.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.toList()
        if (lines.size < 2) return emptyList()
        val head = split(lines[0]).map(::column)
        fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> head.indexOf(n).takeIf { it >= 0 } } ?: -1
        val type = col("type", "sporttype", "activitytype")
        val start = col("starttime", "start", "begintime")
        val dur = col("sporttime", "duration", "totaltime", "runtime")
        val end = col("endtime", "end", "stoptime")
        if (type < 0 || start < 0 || (dur < 0 && end < 0)) return emptyList()
        val dist = col("distance", "dis")
        val cal = col("calories", "calorie", "kcal")
        val out = mutableListOf<AppleHealth.Found>()
        for (line in lines.drop(1)) {
            val f = split(line)
            val begin = time(f.getOrNull(start), zone) ?: continue
            val seconds = f.getOrNull(dur)?.toDoubleOrNull()
                ?: time(f.getOrNull(end), zone)?.let { (it.epochSecond - begin.epochSecond).toDouble() }
                ?: continue
            if (seconds <= 0 || seconds > 7 * 86_400) continue
            val sport = sport(f.getOrNull(type))
            val w = Workout(
                key = "zepp-${begin.epochSecond}-${f.getOrNull(type)?.filter { it.isLetterOrDigit() } ?: "x"}",
                name = sport.label,
                sport = sport,
                start = begin,
                offset = zone.rules.getOffset(begin),
                elapsedSec = seconds.toLong(),
                distanceM = f.getOrNull(dist)?.toDoubleOrNull()?.takeIf { it > 0 && it < 1_000_000 } ?: 0.0,
                calories = f.getOrNull(cal)?.toDoubleOrNull()?.takeIf { it > 0 && it < 20_000 } ?: 0.0,
                deviceName = "Zepp",
            )
            out += AppleHealth.Found(w, "Zepp", null)
        }
        return out
    }
}
