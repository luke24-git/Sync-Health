package it.pontesalute

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.GZIPInputStream
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Legge i file di attività esportati da quasi tutte le app e gli orologi (Garmin, Polar, Suunto,
 * COROS, Huawei, Strava…): GPX, TCX e FIT, anche compressi in .gz.
 */
object ActivityFiles {

    fun isActivity(name: String): Boolean {
        val n = name.lowercase().removeSuffix(".gz")
        return n.endsWith(".gpx") || n.endsWith(".tcx") || n.endsWith(".fit")
    }

    fun parse(name: String, input: InputStream, key: String): Workout {
        val lower = name.lowercase()
        val stream = if (lower.endsWith(".gz")) GZIPInputStream(input) else input
        val base = lower.removeSuffix(".gz")
        return when {
            base.endsWith(".fit") -> Fit.parse(stream.readBytes(), key)
            base.endsWith(".tcx") -> parseTcx(stream, key)
            base.endsWith(".gpx") -> parseGpx(stream, key)
            else -> throw IllegalArgumentException("formato non supportato")
        }
    }

    /** Un punto registrato: posizione, altitudine, battito e distanza percorsa, se ci sono. */
    internal class Point(
        val time: Instant,
        val lat: Double? = null,
        val lng: Double? = null,
        val alt: Double? = null,
        val hr: Int? = null,
        val dist: Double? = null,
    )

    /** Totali dichiarati dal file (vincono sui valori ricalcolati dai punti). */
    internal class Totals(
        var start: Instant? = null,
        var elapsed: Double? = null,
        var distance: Double? = null,
        var calories: Double? = null,
        var ascent: Double? = null,
    )

    internal fun build(
        key: String,
        name: String?,
        sport: Sport,
        points: List<Point>,
        totals: Totals,
        description: String? = null,
        device: String? = null,
        offset: ZoneOffset? = null,
    ): Workout {
        val sorted = points.sortedBy { it.time }
        val start = totals.start ?: sorted.firstOrNull()?.time ?: throw IllegalArgumentException("nessun orario nel file")
        val elapsed = totals.elapsed?.toLong()?.takeIf { it > 0 }
            ?: sorted.lastOrNull()?.let { it.time.epochSecond - start.epochSecond }?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("durata sconosciuta")
        val route = sorted.filter { it.lat != null && it.lng != null && !(it.lat == 0.0 && it.lng == 0.0) }
            .map { RoutePoint((it.time.epochSecond - start.epochSecond).toInt(), it.lat!!, it.lng!!, it.alt) }
        val hr = sorted.filter { it.hr != null && it.hr in 1..300 }
            .map { (it.time.epochSecond - start.epochSecond).toInt() to it.hr!! }
            .distinctBy { it.first }
        val distance = totals.distance?.takeIf { it > 0 }
            ?: sorted.mapNotNull { it.dist }.maxOrNull()?.takeIf { it > 0 }
            ?: route.zipWithNext { a, b -> meters(a.lat, a.lng, b.lat, b.lng) }.sum()
        val ascent = totals.ascent ?: ascent(sorted.mapNotNull { it.alt })
        return Workout(
            key = key,
            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: sport.label,
            sport = sport,
            start = start,
            offset = offset ?: ZoneId.systemDefault().rules.getOffset(start),
            elapsedSec = elapsed,
            distanceM = distance,
            elevationGainM = ascent,
            calories = totals.calories ?: 0.0,
            description = description?.trim()?.takeIf { it.isNotEmpty() },
            deviceName = device?.trim()?.takeIf { it.isNotEmpty() },
            heartRate = hr,
            route = route,
        )
    }

    /** Dislivello positivo, ignorando le oscillazioni sotto i 3 metri. */
    private fun ascent(alts: List<Double>): Double {
        var gain = 0.0
        var ref = alts.firstOrNull() ?: return 0.0
        for (a in alts) {
            if (a > ref + 3) {
                gain += a - ref
                ref = a
            } else if (a < ref) ref = a
        }
        return gain
    }

    private fun meters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun time(s: String): Instant? = runCatching { OffsetDateTime.parse(s.trim()).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(s.trim()) }.getOrNull()

    private fun parser(input: InputStream): XmlPullParser =
        Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(input, null)
        }

    private fun XmlPullParser.local() = name.substringAfter(':')

    private fun parseGpx(input: InputStream, key: String): Workout {
        val p = parser(input)
        val points = mutableListOf<Point>()
        var name: String? = null
        var type: String? = null
        var desc: String? = null
        var creator: String? = null
        var lat: Double? = null
        var lng: Double? = null
        var ele: Double? = null
        var t: Instant? = null
        var hr: Int? = null
        var inPoint = false
        val path = ArrayList<String>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = p.local()
                    path += tag
                    when (tag) {
                        "gpx" -> creator = p.getAttributeValue(null, "creator")
                        "trkpt", "rtept" -> {
                            inPoint = true
                            lat = p.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            lng = p.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            ele = null; t = null; hr = null
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = p.text?.trim().orEmpty()
                    if (text.isEmpty() || path.isEmpty()) continue
                    val tag = path.last()
                    val parent = path.getOrNull(path.size - 2)
                    when {
                        inPoint && tag == "ele" -> ele = text.toDoubleOrNull()
                        inPoint && tag == "time" -> t = time(text)
                        inPoint && (tag == "hr" || tag == "heartrate") -> hr = text.toDoubleOrNull()?.toInt()
                        parent == "trk" && tag == "name" -> name = text
                        parent == "trk" && tag == "type" -> type = text
                        parent == "trk" && tag == "desc" -> desc = text
                        parent == "metadata" && tag == "name" && name == null -> name = text
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = p.local()
                    if (tag == "trkpt" || tag == "rtept") {
                        inPoint = false
                        t?.let { points += Point(it, lat, lng, ele, hr) }
                    }
                    if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                }
            }
        }
        require(points.isNotEmpty()) { "nessun punto con orario nel file GPX" }
        return build(key, name, Sport.fromText(type), points, Totals(), desc, creator)
    }

    private fun parseTcx(input: InputStream, key: String): Workout {
        val p = parser(input)
        val points = mutableListOf<Point>()
        val totals = Totals()
        var sport = Sport.OTHER
        var notes: String? = null
        var device: String? = null
        var lapTime = 0.0
        var lapDist = 0.0
        var lapCal = 0.0
        var t: Instant? = null
        var lat: Double? = null
        var lng: Double? = null
        var alt: Double? = null
        var hr: Int? = null
        var dist: Double? = null
        val path = ArrayList<String>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = p.local()
                    path += tag
                    when (tag) {
                        "Activity" -> sport = Sport.fromText(p.getAttributeValue(null, "Sport"))
                        "Lap" -> if (totals.start == null) p.getAttributeValue(null, "StartTime")?.let { totals.start = time(it) }
                        "Trackpoint" -> { t = null; lat = null; lng = null; alt = null; hr = null; dist = null }
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = p.text?.trim().orEmpty()
                    if (text.isEmpty() || path.isEmpty()) continue
                    val tag = path.last()
                    val parent = path.getOrNull(path.size - 2)
                    val inPoint = "Trackpoint" in path
                    when {
                        inPoint && tag == "Time" -> t = time(text)
                        inPoint && tag == "LatitudeDegrees" -> lat = text.toDoubleOrNull()
                        inPoint && tag == "LongitudeDegrees" -> lng = text.toDoubleOrNull()
                        inPoint && tag == "AltitudeMeters" -> alt = text.toDoubleOrNull()
                        inPoint && tag == "DistanceMeters" -> dist = text.toDoubleOrNull()
                        inPoint && tag == "Value" && parent == "HeartRateBpm" -> hr = text.toDoubleOrNull()?.toInt()
                        parent == "Lap" && tag == "TotalTimeSeconds" -> lapTime += text.toDoubleOrNull() ?: 0.0
                        parent == "Lap" && tag == "DistanceMeters" -> lapDist += text.toDoubleOrNull() ?: 0.0
                        parent == "Lap" && tag == "Calories" -> lapCal += text.toDoubleOrNull() ?: 0.0
                        parent == "Activity" && tag == "Id" && totals.start == null -> totals.start = time(text)
                        parent == "Activity" && tag == "Notes" -> notes = text
                        parent == "Creator" && tag == "Name" -> device = text
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (p.local() == "Trackpoint") t?.let { points += Point(it, lat, lng, alt, hr, dist) }
                    if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                }
            }
        }
        if (lapDist > 0) totals.distance = lapDist
        if (lapCal > 0) totals.calories = lapCal
        // Il tempo dei giri è quello in movimento: la durata totale si prende dai punti, se ci sono
        if (points.size < 2 && lapTime > 0) totals.elapsed = lapTime
        // Prima riga delle note = titolo (così le scrive anche questa app), il resto = descrizione
        val lines = notes?.lines().orEmpty()
        val title = lines.firstOrNull()?.trim()?.takeIf { it.length in 1..80 }
        val desc = (if (title != null) lines.drop(1) else lines).joinToString("\n").ifBlank { null }
        return build(key, title, sport, points, totals, desc, device)
    }

    /** Lettore dei file FIT (formato binario di Garmin, usato da quasi tutti gli orologi). */
    private object Fit {
        /** I tempi FIT partono dal 31/12/1989. */
        private const val EPOCH = 631_065_600L
        private const val SEMICIRCLE = 180.0 / 2147483648.0

        private class Def(val global: Int, val little: Boolean, val fields: List<IntArray>, val devSize: Int)

        fun parse(b: ByteArray, key: String): Workout {
            require(b.size >= 14 && String(b, 8, 4, Charsets.US_ASCII) == ".FIT") { "non è un file FIT" }
            val headerSize = b[0].toInt() and 0xFF
            val dataSize = u32(b, 4, true)
            // Dimensione 0: file scritto a metà, si legge fino al CRC finale
            val end = if (dataSize == 0L) b.size - 2 else minOf(b.size.toLong(), headerSize + dataSize).toInt()
            var pos = headerSize
            val defs = arrayOfNulls<Def>(16)
            var lastTs = 0L
            val points = mutableListOf<Point>()
            val totals = Totals()
            var elapsedSum = 0.0
            var distSum = 0.0
            var calSum = 0.0
            var ascentSum = 0.0
            var sessions = 0
            var sport = -1
            var subSport = -1
            var manufacturer = -1
            var productName: String? = null
            var localOffset: Long? = null
            var laps = 0
            var lapStart: Instant? = null
            var lapElapsed = 0.0
            var lapDist = 0.0
            var lapCal = 0.0
            var lapAscent = 0.0
            var lapSport = -1
            var lapSubSport = -1

            while (pos < end) {
                val h = b[pos++].toInt() and 0xFF
                val compressedTs: Long?
                val def: Def
                if (h and 0x80 != 0) {
                    // Intestazione compressa: tempo relativo all'ultimo tempo completo
                    def = defs[(h shr 5) and 0x03] ?: throw IllegalArgumentException("file FIT non valido")
                    val off = (h and 0x1F).toLong()
                    var ts = (lastTs and 0x1F.toLong().inv()) + off
                    if (off < (lastTs and 0x1F)) ts += 0x20
                    lastTs = ts
                    compressedTs = ts
                } else if (h and 0x40 != 0) {
                    // Definizione di un tipo di messaggio
                    val local = h and 0x0F
                    val hasDev = h and 0x20 != 0
                    pos++ // riservato
                    val little = b[pos++].toInt() == 0
                    val global = u16(b, pos, little); pos += 2
                    val n = b[pos++].toInt() and 0xFF
                    val fields = (0 until n).map {
                        intArrayOf(b[pos].toInt() and 0xFF, b[pos + 1].toInt() and 0xFF, b[pos + 2].toInt() and 0xFF).also { pos += 3 }
                    }
                    var devSize = 0
                    if (hasDev) {
                        val nd = b[pos++].toInt() and 0xFF
                        repeat(nd) { devSize += b[pos + 1].toInt() and 0xFF; pos += 3 }
                    }
                    defs[local] = Def(global, little, fields, devSize)
                    continue
                } else {
                    def = defs[h and 0x0F] ?: throw IllegalArgumentException("file FIT non valido")
                    compressedTs = null
                }

                // Messaggio di dati: si leggono solo i campi che servono
                val values = HashMap<Int, Long>()
                var text: String? = null
                for (f in def.fields) {
                    val num = f[0]
                    val size = f[1]
                    val base = f[2]
                    if (pos + size > b.size) throw IllegalArgumentException("file FIT troncato")
                    if (base and 0x1F == 0x07) {
                        if (def.global == 0 && num == 8) text = String(b, pos, size, Charsets.UTF_8).substringBefore('\u0000')
                    } else read(b, pos, size, base, def.little)?.let { values[num] = it }
                    pos += size
                }
                pos += def.devSize
                val ts = values[253]?.also { lastTs = it } ?: compressedTs

                when (def.global) {
                    0 -> { // file_id
                        manufacturer = values[1]?.toInt() ?: manufacturer
                        productName = text ?: productName
                    }
                    18 -> { // session
                        sessions++
                        values[2]?.let { s ->
                            val i = Instant.ofEpochSecond(s + EPOCH)
                            val first = totals.start
                            if (first == null || i.isBefore(first)) totals.start = i
                        }
                        if (sport < 0) { sport = values[5]?.toInt() ?: -1; subSport = values[6]?.toInt() ?: -1 }
                        values[7]?.let { elapsedSum += it / 1000.0 }
                        values[9]?.let { distSum += it / 100.0 }
                        values[11]?.let { calSum += it.toDouble() }
                        values[22]?.let { ascentSum += it.toDouble() }
                    }
                    19 -> { // lap: serve se il file non ha la sessione
                        laps++
                        values[2]?.let { s ->
                            val i = Instant.ofEpochSecond(s + EPOCH)
                            if (lapStart?.let { i.isBefore(it) } != false) lapStart = i
                        }
                        if (lapSport < 0) { lapSport = values[25]?.toInt() ?: -1; lapSubSport = values[39]?.toInt() ?: -1 }
                        values[7]?.let { lapElapsed += it / 1000.0 }
                        values[9]?.let { lapDist += it / 100.0 }
                        values[11]?.let { lapCal += it.toDouble() }
                        values[21]?.let { lapAscent += it.toDouble() }
                    }
                    12 -> if (sport < 0) { // sport
                        sport = values[0]?.toInt() ?: -1; subSport = values[1]?.toInt() ?: -1
                    }
                    20 -> if (ts != null) { // record
                        val lat = values[0]?.let { it * SEMICIRCLE }
                        val lng = values[1]?.let { it * SEMICIRCLE }
                        val alt = (values[78] ?: values[2])?.let { it / 5.0 - 500 }
                        points += Point(Instant.ofEpochSecond(ts + EPOCH), lat, lng, alt, values[3]?.toInt(), values[5]?.let { it / 100.0 })
                    }
                    34 -> { // activity: ora locale, da cui il fuso orario
                        val local = values[5]
                        if (local != null && ts != null) localOffset = local - ts
                    }
                }
            }

            if (sessions > 0) {
                totals.elapsed = elapsedSum.takeIf { it > 0 }
                totals.distance = distSum.takeIf { it > 0 }
                totals.calories = calSum.takeIf { it > 0 }
                totals.ascent = ascentSum.takeIf { it > 0 }
            } else if (laps > 0) {
                totals.start = lapStart
                totals.elapsed = lapElapsed.takeIf { it > 0 }
                totals.distance = lapDist.takeIf { it > 0 }
                totals.calories = lapCal.takeIf { it > 0 }
                totals.ascent = lapAscent.takeIf { it > 0 }
            }
            if (sport < 0) { sport = lapSport; subSport = lapSubSport }
            val offset = localOffset?.takeIf { abs(it) <= 18 * 3600 && it % 900 == 0L }?.let { ZoneOffset.ofTotalSeconds(it.toInt()) }
            val brand = when (manufacturer) {
                1 -> "Garmin"; 23 -> "Suunto"; 32 -> "Wahoo"; 123 -> "Polar"; 260 -> "Zwift"; 265 -> "Strava"; 294 -> "COROS"
                else -> null
            }
            val device = listOfNotNull(brand, productName).joinToString(" ").ifBlank { null }
            val s = sport(sport, subSport)
            return build(key, null, s, points, totals, device = device, offset = offset)
        }

        private fun abs(v: Long) = if (v < 0) -v else v

        /** Sport FIT → sport dell'app. */
        private fun sport(sport: Int, sub: Int): Sport = when (sport) {
            1 -> when (sub) { 1 -> Sport.TREADMILL; 3 -> Sport.TRAIL_RUN; else -> Sport.RUN }
            2 -> when (sub) { 5, 6 -> Sport.INDOOR_RIDE; 8 -> Sport.MTB; 46 -> Sport.GRAVEL; else -> Sport.RIDE }
            4 -> when (sub) { 1 -> Sport.TREADMILL; 6 -> Sport.INDOOR_RIDE; 14 -> Sport.ROWING_MACHINE; 15 -> Sport.ELLIPTICAL; 16 -> Sport.STAIRS; 20 -> Sport.STRENGTH; else -> Sport.OTHER }
            5 -> if (sub == 18) Sport.SWIM_OPEN else Sport.SWIM_POOL
            7 -> Sport.SOCCER
            8 -> Sport.TENNIS
            10 -> if (sub == 20) Sport.STRENGTH else Sport.OTHER
            11 -> Sport.WALK
            12 -> Sport.NORDIC_SKI
            13 -> Sport.SKI
            14 -> Sport.SNOWBOARD
            15 -> Sport.ROWING
            16, 17 -> Sport.HIKE
            19, 41 -> Sport.KAYAK
            21 -> Sport.EBIKE
            25 -> Sport.GOLF
            30 -> Sport.INLINE_SKATE
            31 -> Sport.CLIMB
            32 -> Sport.SAIL
            33 -> Sport.ICE_SKATE
            35 -> Sport.SNOWSHOE
            37 -> Sport.SUP
            38 -> Sport.SURF
            62 -> Sport.HIIT
            65, 66 -> Sport.WHEELCHAIR
            else -> Sport.OTHER
        }

        private fun u16(b: ByteArray, i: Int, little: Boolean): Int {
            val x = b[i].toInt() and 0xFF
            val y = b[i + 1].toInt() and 0xFF
            return if (little) x or (y shl 8) else (x shl 8) or y
        }

        private fun u32(b: ByteArray, i: Int, little: Boolean): Long {
            var v = 0L
            for (k in 0 until 4) {
                val byte = (b[i + if (little) k else 3 - k].toLong() and 0xFF)
                v = v or (byte shl (8 * k))
            }
            return v
        }

        /** Primo valore di un campo numerico; null se vale "non disponibile". */
        private fun read(b: ByteArray, i: Int, size: Int, base: Int, little: Boolean): Long? {
            val t = base and 0x1F
            val width = when (t) { 0, 1, 2, 10, 13 -> 1; 3, 4, 11 -> 2; 5, 6, 8, 12 -> 4; else -> return null }
            if (size < width) return null
            val raw = when (width) {
                1 -> (b[i].toLong() and 0xFF)
                2 -> u16(b, i, little).toLong()
                else -> u32(b, i, little)
            }
            val invalid = when (t) {
                1 -> raw == 0x7FL; 3 -> raw == 0x7FFFL; 5 -> raw == 0x7FFFFFFFL
                10, 11, 12 -> raw == 0L
                8 -> raw == 0xFFFFFFFFL
                else -> raw == (if (width == 1) 0xFFL else if (width == 2) 0xFFFFL else 0xFFFFFFFFL)
            }
            if (invalid || t == 8) return null // i float non servono
            return when (t) { // con segno
                1 -> raw.toByte().toLong()
                3 -> raw.toShort().toLong()
                5 -> raw.toInt().toLong()
                else -> raw
            }
        }
    }
}
