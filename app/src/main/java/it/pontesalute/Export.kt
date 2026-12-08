package it.pontesalute

import java.io.ByteArrayOutputStream
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Formati in cui salvare gli allenamenti nella cartella. */
enum class WorkoutFormat(val label: String, val ext: String, val mime: String, val note: String) {
    TCX("TCX", "tcx", "application/vnd.garmin.tcx+xml", "Garmin Connect, Strava, Runalyze"),
    GPX("GPX", "gpx", "application/gpx+xml", "percorso GPS con battito, per mappe e Komoot (solo con GPS)"),
    FIT("FIT", "fit", "application/vnd.ant.fit", "il formato degli orologi: Garmin, Intervals.icu, TrainingPeaks"),
    KML("KML", "kml", "application/vnd.google-earth.kml+xml", "percorso per Google Earth e Google My Maps (solo con GPS)");

    fun build(w: Workout): ByteArray? = when (this) {
        TCX -> Tcx.build(w).toByteArray(Charsets.UTF_8)
        GPX -> Gpx.build(w)?.toByteArray(Charsets.UTF_8)
        FIT -> FitWriter.build(w)
        KML -> Kml.build(w)?.toByteArray(Charsets.UTF_8)
    }
}

/** File KML: il percorso come traccia con i tempi (gx:Track), leggibile da Google Earth e My Maps. */
object Kml {
    /** null senza percorso GPS. */
    fun build(w: Workout): String? {
        val route = w.route.filter { it.t in 0..w.elapsedSec && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
            .distinctBy { it.t }.sortedBy { it.t }
        if (route.size < 2) return null
        val iso = DateTimeFormatter.ISO_INSTANT
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<kml xmlns=\"http://www.opengis.net/kml/2.2\" xmlns:gx=\"http://www.google.com/kml/ext/2.2\">\n<Document>\n")
        sb.append("<name>${escape(w.name)}</name>\n")
        sb.append("<Style id=\"traccia\"><LineStyle><color>ffd96f1e</color><width>4</width></LineStyle></Style>\n")
        sb.append("<Placemark><name>${escape(w.name)}</name>")
        sb.append("<description>${escape(w.sport.label)} · ${String.format(Locale.US, "%.2f", w.distanceM / 1000)} km</description>")
        sb.append("<styleUrl>#traccia</styleUrl>\n<gx:Track><altitudeMode>clampToGround</altitudeMode>\n")
        for (p in route) sb.append("<when>${iso.format(w.start.plusSeconds(p.t.toLong()))}</when>\n")
        for (p in route) {
            val alt = p.alt?.takeIf { !it.isNaN() } ?: 0.0
            sb.append("<gx:coord>${p.lng} ${p.lat} ${String.format(Locale.US, "%.1f", alt)}</gx:coord>\n")
        }
        sb.append("</gx:Track></Placemark>\n</Document>\n</kml>\n")
        return sb.toString()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

/** File GPX: il percorso GPS, con altitudine e battito (estensione Garmin). */
object Gpx {
    /** null se l'allenamento non ha un percorso: un GPX senza punti non serve a nessuno. */
    fun build(w: Workout): String? {
        val route = w.route.filter { it.t in 0..w.elapsedSec && it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
            .distinctBy { it.t }.sortedBy { it.t }
        if (route.size < 2) return null
        val hr = w.heartRate.sortedBy { it.first }
        val hrTimes = hr.map { it.first }.toIntArray()
        val iso = DateTimeFormatter.ISO_INSTANT
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Sync-Health\" xmlns=\"http://www.topografix.com/GPX/1/1\" ")
        sb.append("xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\">\n")
        sb.append("<metadata><time>${iso.format(w.start)}</time></metadata>\n")
        sb.append("<trk><name>${escape(w.name)}</name>")
        w.description?.takeIf { it.isNotBlank() }?.let { sb.append("<desc>${escape(it)}</desc>") }
        sb.append("<type>${w.sport.tcx.lowercase()}</type>\n<trkseg>\n")
        for (p in route) {
            sb.append("<trkpt lat=\"${p.lat}\" lon=\"${p.lng}\">")
            p.alt?.takeIf { !it.isNaN() }?.let { sb.append("<ele>${String.format(Locale.US, "%.1f", it)}</ele>") }
            sb.append("<time>${iso.format(w.start.plusSeconds(p.t.toLong()))}</time>")
            nearest(hrTimes, p.t)?.let { i ->
                sb.append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>${hr[i].second}</gpxtpx:hr>")
                sb.append("</gpxtpx:TrackPointExtension></extensions>")
            }
            sb.append("</trkpt>\n")
        }
        sb.append("</trkseg></trk>\n</gpx>\n")
        return sb.toString()
    }

    /** Indice del battito più vicino a [t], se è entro 10 secondi. */
    private fun nearest(times: IntArray, t: Int): Int? {
        if (times.isEmpty()) return null
        val i = times.binarySearch(t).let { if (it >= 0) return it else -it - 1 }
        val best = listOfNotNull(i.takeIf { it < times.size }, (i - 1).takeIf { it >= 0 })
            .minByOrNull { kotlin.math.abs(times[it] - t) } ?: return null
        return best.takeIf { kotlin.math.abs(times[it] - t) <= 10 }
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}

/**
 * File FIT di attività: file_id, un record per secondo con dati (posizione, altitudine, battito),
 * un giro, la sessione con i totali e l'attività. Tutto little endian.
 */
object FitWriter {
    private const val EPOCH = 631_065_600L
    private const val SEMICIRCLES = 2147483648.0 / 180.0

    // Tipi base FIT
    private const val ENUM = 0x00
    private const val UINT8 = 0x02
    private const val UINT16 = 0x84
    private const val SINT32 = 0x85
    private const val UINT32 = 0x86

    private class Field(val num: Int, val type: Int) {
        val size = when (type) { ENUM, UINT8 -> 1; UINT16 -> 2; else -> 4 }
    }

    private class Msg(val local: Int, val global: Int, vararg val fields: Field)

    private val FILE_ID = Msg(0, 0, Field(0, ENUM), Field(1, UINT16), Field(2, UINT16), Field(4, UINT32))
    private val RECORD = Msg(1, 20, Field(253, UINT32), Field(0, SINT32), Field(1, SINT32), Field(2, UINT16), Field(3, UINT8))
    private val LAP = Msg(
        2, 19, Field(253, UINT32), Field(0, ENUM), Field(1, ENUM), Field(2, UINT32), Field(7, UINT32), Field(8, UINT32),
        Field(9, UINT32), Field(11, UINT16), Field(21, UINT16), Field(25, ENUM),
    )
    private val SESSION = Msg(
        3, 18, Field(253, UINT32), Field(0, ENUM), Field(1, ENUM), Field(2, UINT32), Field(5, ENUM), Field(6, ENUM),
        Field(7, UINT32), Field(8, UINT32), Field(9, UINT32), Field(11, UINT16), Field(22, UINT16),
        Field(25, UINT16), Field(26, UINT16),
    )
    private val ACTIVITY = Msg(
        4, 34, Field(253, UINT32), Field(0, UINT32), Field(1, UINT16), Field(2, ENUM), Field(3, ENUM), Field(4, ENUM),
        Field(5, UINT32),
    )

    fun build(w: Workout): ByteArray {
        val data = ByteArrayOutputStream()
        val start = w.start.epochSecond - EPOCH
        val elapsed = w.elapsedSec.coerceAtLeast(1)
        val end = start + elapsed
        val ms = u32(elapsed * 1000)
        val cm = u32((w.distanceM * 100).roundToLong())
        val kcal = w.calories.roundToLong().coerceIn(0, 65534)
        val ascent = w.elevationGainM.roundToLong().takeIf { it > 0 }?.coerceAtMost(65534) ?: 0xFFFF
        val (sport, sub) = sport(w.sport)

        fun define(m: Msg) {
            data.write(0x40 or m.local)
            data.write(0); data.write(0) // riservato, little endian
            le(data, m.global.toLong(), 2)
            data.write(m.fields.size)
            for (f in m.fields) { data.write(f.num); data.write(f.size); data.write(f.type) }
        }

        fun put(m: Msg, vararg values: Long) {
            data.write(m.local)
            m.fields.forEachIndexed { i, f -> le(data, values[i], f.size) }
        }

        define(FILE_ID)
        put(FILE_ID, 4, 255, 0, start) // attività, produttore "sviluppo"

        define(RECORD)
        val hr = w.heartRate.toMap()
        val pos = w.route.associateBy { it.t }
        for (t in (hr.keys + pos.keys).filter { it in 0..elapsed }.toSortedSet()) {
            val p = pos[t]?.takeIf { it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
            val alt = p?.alt?.takeIf { !it.isNaN() }?.let { ((it + 500) * 5).roundToLong() }?.takeIf { it in 0..65534 } ?: 0xFFFF
            put(
                RECORD, start + t,
                p?.let { (it.lat * SEMICIRCLES).roundToLong() } ?: 0x7FFFFFFF,
                p?.let { (it.lng * SEMICIRCLES).roundToLong() } ?: 0x7FFFFFFF,
                alt,
                hr[t]?.takeIf { it in 1..254 }?.toLong() ?: 0xFF,
            )
        }

        define(LAP)
        put(LAP, end, 9, 1, start, ms, ms, cm, kcal, ascent, sport)
        define(SESSION)
        put(SESSION, end, 8, 1, start, sport, sub, ms, ms, cm, kcal, ascent, 0, 1)
        define(ACTIVITY)
        put(ACTIVITY, end, ms, 1, 0, 26, 1, end + w.offset.totalSeconds)

        val body = data.toByteArray()
        val header = ByteArrayOutputStream()
        header.write(14)
        header.write(0x20) // protocollo 2.0
        le(header, 2132, 2) // profilo 21.32
        le(header, body.size.toLong(), 4)
        header.write(".FIT".toByteArray(Charsets.US_ASCII))
        val h = header.toByteArray()
        le(header, crc(h, 0, 12).toLong(), 2)
        val out = ByteArrayOutputStream()
        out.write(header.toByteArray())
        out.write(body)
        val all = out.toByteArray()
        le(out, crc(all, 0, all.size).toLong(), 2)
        return out.toByteArray()
    }

    /** Sport dell'app → (sport, sotto-sport) FIT. */
    private fun sport(s: Sport): Pair<Long, Long> = when (s) {
        Sport.RUN -> 1L to 0L
        Sport.TRAIL_RUN -> 1L to 3L
        Sport.TREADMILL -> 1L to 1L
        Sport.RIDE -> 2L to 0L
        Sport.MTB -> 2L to 8L
        Sport.GRAVEL -> 2L to 46L
        Sport.INDOOR_RIDE -> 2L to 6L
        Sport.EBIKE -> 21L to 0L
        Sport.WALK -> 11L to 0L
        Sport.HIKE -> 17L to 0L
        Sport.SWIM_OPEN -> 5L to 18L
        Sport.SWIM_POOL -> 5L to 17L
        Sport.STRENGTH, Sport.CROSSFIT -> 10L to 20L
        Sport.YOGA -> 10L to 43L
        Sport.PILATES -> 10L to 44L
        Sport.HIIT -> 62L to 0L
        Sport.ROWING -> 15L to 0L
        Sport.ROWING_MACHINE -> 4L to 14L
        Sport.ELLIPTICAL -> 4L to 15L
        Sport.STAIRS -> 4L to 16L
        Sport.SKI -> 13L to 0L
        Sport.NORDIC_SKI -> 12L to 0L
        Sport.SNOWBOARD -> 14L to 0L
        Sport.SNOWSHOE -> 35L to 0L
        Sport.KAYAK -> 41L to 0L
        Sport.CANOE -> 19L to 0L
        Sport.SUP -> 37L to 0L
        Sport.SAIL -> 32L to 0L
        Sport.SURF -> 38L to 0L
        Sport.ICE_SKATE -> 33L to 0L
        Sport.INLINE_SKATE -> 30L to 0L
        Sport.CLIMB -> 31L to 0L
        Sport.TENNIS -> 8L to 0L
        Sport.SOCCER -> 7L to 0L
        Sport.GOLF -> 25L to 0L
        Sport.WHEELCHAIR -> 65L to 0L
        else -> 0L to 0L
    }

    private fun u32(v: Long) = v.coerceIn(0, 0xFFFFFFFEL)

    private fun le(out: ByteArrayOutputStream, v: Long, size: Int) {
        for (i in 0 until size) out.write(((v shr (8 * i)) and 0xFF).toInt())
    }

    private val CRC_TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    private fun crc(b: ByteArray, from: Int, until: Int): Int {
        var crc = 0
        for (i in from until until) {
            val byte = b[i].toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[byte and 0xF]
            tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(byte shr 4) and 0xF]
        }
        return crc
    }
}
