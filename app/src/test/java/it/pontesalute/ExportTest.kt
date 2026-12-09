package it.pontesalute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.ZoneOffset
import javax.xml.parsers.DocumentBuilderFactory

class ExportTest {
    private val workout = Workout(
        key = "prova-1",
        name = "Giro <del> lago & colline",
        sport = Sport.MTB,
        start = Instant.parse("2025-05-10T07:00:00Z"),
        offset = ZoneOffset.ofHours(2),
        elapsedSec = 3600,
        distanceM = 21_500.0,
        elevationGainM = 430.0,
        calories = 820.0,
        heartRate = (0..3590 step 10).map { it to 120 + (it / 100) % 40 },
        route = (0..3590 step 5).map { RoutePoint(it, 45.8 + it / 100_000.0, 9.1 - it / 200_000.0, 300.0 + it / 20.0) },
    )

    @Test
    fun fitSiRilegge() {
        val bytes = FitWriter.build(workout)
        val back = ActivityFiles.parse("prova.fit", ByteArrayInputStream(bytes), "k")
        assertEquals(Sport.MTB, back.sport)
        assertEquals(workout.start, back.start)
        assertEquals(3600L, back.elapsedSec)
        assertEquals(21_500.0, back.distanceM, 1.0)
        assertEquals(820.0, back.calories, 1.0)
        assertEquals(ZoneOffset.ofHours(2), back.offset)
        assertTrue(back.route.size > 500)
        assertEquals(45.8, back.route.first().lat, 1e-5)
        assertEquals(9.1, back.route.first().lng, 1e-5)
        assertTrue(back.heartRate.size > 300)
    }

    @Test
    fun fitHaCrcGiusto() {
        val b = FitWriter.build(workout)
        // Il CRC calcolato su tutto il file, CRC finale compreso, deve dare 0
        val table = intArrayOf(0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401, 0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400)
        var crc = 0
        for (x in b) {
            val v = x.toInt() and 0xFF
            var t = table[crc and 0xF]; crc = (crc shr 4) and 0xFFF; crc = crc xor t xor table[v and 0xF]
            t = table[crc and 0xF]; crc = (crc shr 4) and 0xFFF; crc = crc xor t xor table[(v shr 4) and 0xF]
        }
        assertEquals(0, crc)
    }

    @Test
    fun kmlValido() {
        val xml = Kml.build(workout)
        assertNotNull(xml)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(ByteArrayInputStream(xml!!.toByteArray()))
        val coords = doc.getElementsByTagNameNS("http://www.google.com/kml/ext/2.2", "coord")
        val whens = doc.getElementsByTagNameNS("http://www.opengis.net/kml/2.2", "when")
        assertEquals(workout.route.size, coords.length)
        assertEquals(coords.length, whens.length)
        assertTrue(coords.item(0).textContent.startsWith("9.1 45.8"))
        assertNull(Kml.build(workout.copy(route = emptyList())))
    }

    @Test
    fun sorgentePerTipo() {
        val samsung = AppRef(Kind.HEALTH_CONNECT, "com.sec.android.app.shealth")
        val oura = AppRef(Kind.HEALTH_CONNECT, "com.ouraring.oura")
        val job = SyncJob(
            id = "j", source = samsung, destinations = setOf(AppRef.FILES),
            types = setOf(DataType.WORKOUTS, DataType.HEART_RATE, DataType.SLEEP),
            typeSources = mapOf(DataType.SLEEP to oura),
        )
        val parts = job.parts()
        assertEquals(2, parts.size)
        assertEquals("j", parts[0].id)
        assertEquals(setOf(DataType.WORKOUTS, DataType.HEART_RATE), parts[0].types)
        assertEquals(oura, parts[1].source)
        assertEquals(setOf(DataType.SLEEP), parts[1].types)
        assertEquals("j|${oura.id}", parts[1].id)
        assertEquals(oura, job.sourceOf(DataType.SLEEP))
        assertEquals(samsung, job.sourceOf(DataType.HEART_RATE))
    }

    @Test
    fun gpxValido() {
        val xml = Gpx.build(workout)
        assertNotNull(xml)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(ByteArrayInputStream(xml!!.toByteArray()))
        assertEquals(workout.route.size, doc.getElementsByTagName("trkpt").length)
        assertTrue(doc.getElementsByTagNameNS("http://www.garmin.com/xmlschemas/TrackPointExtension/v1", "hr").length > 0)
    }

    @Test
    fun gpxSenzaGpsNonSiCrea() {
        assertNull(Gpx.build(workout.copy(route = emptyList())))
    }

    @Test
    fun filtri() {
        assertNull(WorkoutFilter(setOf(SportFamily.CYCLING), 30, 10.0).excludes(workout))
        assertNotNull(WorkoutFilter(setOf(SportFamily.RUNNING)).excludes(workout))
        assertNotNull(WorkoutFilter(minMinutes = 90).excludes(workout))
        assertNotNull(WorkoutFilter(minKm = 25.0).excludes(workout))
    }
}
