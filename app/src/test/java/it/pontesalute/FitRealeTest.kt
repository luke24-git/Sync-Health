package it.pontesalute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream

/**
 * Un file FIT scritto come lo scrivono gli orologi veri, non dal nostro FitWriter: intestazione da
 * 14 byte con CRC, nome del dispositivo, campi sviluppatore, definizioni big-endian, tempi
 * compressi, solo giri (niente sessione), ora locale per il fuso.
 */
class FitRealeTest {

    private val start = Instant.parse("2024-10-05T06:30:00Z")
    private val seconds = 1800

    private class Enc {
        val out = ByteArrayOutputStream()
        var big = false
        fun u8(v: Int) = out.write(v and 0xFF)
        fun u16(v: Int) = if (big) { u8(v shr 8); u8(v) } else { u8(v); u8(v shr 8) }
        fun u32(v: Long) = if (big) (3 downTo 0).forEach { u8((v shr (8 * it)).toInt()) } else (0..3).forEach { u8((v shr (8 * it)).toInt()) }

        /** fields: (numero, dimensione, tipo base); dev: (numero, dimensione, indice sviluppatore). */
        fun def(local: Int, global: Int, bigEndian: Boolean, fields: List<Triple<Int, Int, Int>>, dev: List<Triple<Int, Int, Int>> = emptyList()) {
            u8(0x40 or local or (if (dev.isNotEmpty()) 0x20 else 0))
            u8(0); u8(if (bigEndian) 1 else 0)
            big = bigEndian; u16(global); big = false
            u8(fields.size); fields.forEach { u8(it.first); u8(it.second); u8(it.third) }
            if (dev.isNotEmpty()) { u8(dev.size); dev.forEach { u8(it.first); u8(it.second); u8(it.third) } }
        }
    }

    private fun crc(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
        val t = intArrayOf(0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401, 0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400)
        var c = 0
        for (k in from until to) {
            val v = bytes[k].toInt() and 0xFF
            var x = t[c and 0xF]; c = (c shr 4) and 0xFFF; c = c xor x xor t[v and 0xF]
            x = t[c and 0xF]; c = (c shr 4) and 0xFFF; c = c xor x xor t[(v shr 4) and 0xF]
        }
        return c
    }

    private fun build(start: Instant = this.start): ByteArray {
        val e = Enc()
        val fitStart = start.epochSecond - 631_065_600L
        fun semi(deg: Double) = (deg * 2147483648.0 / 180.0).toLong()

        // file_id con produttore e nome del prodotto
        e.def(0, 0, false, listOf(Triple(0, 1, 0x00), Triple(1, 2, 0x84), Triple(8, 16, 0x07)))
        e.u8(0); e.u8(4); e.u16(255)
        "Amazfit Balance".toByteArray().copyOf(16).forEach { e.u8(it.toInt()) }

        // developer_data_id e field_description: messaggi che il lettore deve saltare
        e.def(1, 207, false, listOf(Triple(3, 1, 0x02)))
        e.u8(1); e.u8(0)
        e.def(1, 206, false, listOf(Triple(0, 1, 0x02), Triple(1, 1, 0x02), Triple(2, 1, 0x02), Triple(3, 8, 0x07)))
        e.u8(1); e.u8(0); e.u8(0); e.u8(2); "Potenza".toByteArray().copyOf(8).forEach { e.u8(it.toInt()) }

        // record completo, big-endian, con un campo sviluppatore
        val recFields = listOf(Triple(0, 4, 0x85), Triple(1, 4, 0x85), Triple(3, 1, 0x02), Triple(5, 4, 0x86), Triple(78, 4, 0x86))
        e.def(1, 20, true, listOf(Triple(253, 4, 0x86)) + recFields, listOf(Triple(0, 1, 0)))
        // record senza tempo, per le intestazioni compresse
        e.def(2, 20, false, recFields, listOf(Triple(0, 1, 0)))

        for (i in 0 until seconds) {
            val ts = fitStart + i
            val full = i % 60 == 0
            if (full) { e.u8(1); e.big = true; e.u32(ts) } else { e.u8(0x80 or (2 shl 5) or (ts and 0x1F).toInt()); e.big = false }
            e.u32(semi(45.4642 + i * 0.00002)); e.u32(semi(9.19 + i * 0.00001))
            e.u8(120 + i % 50)
            e.u32((i * 278L)) // 2,78 m/s in centimetri
            e.u32(((150.0 + i % 30 + 500) * 5).toLong())
            e.u8(7) // campo sviluppatore
            e.big = false
        }

        // due giri, niente sessione
        e.def(3, 19, false, listOf(Triple(253, 4, 0x86), Triple(2, 4, 0x86), Triple(7, 4, 0x86), Triple(9, 4, 0x86), Triple(11, 2, 0x84), Triple(21, 2, 0x84), Triple(25, 1, 0x00), Triple(39, 1, 0x00)))
        for (lap in 0..1) {
            e.u8(3); e.u32(fitStart + (lap + 1) * 900L); e.u32(fitStart + lap * 900L)
            e.u32(900_000); e.u32(250_000); e.u16(150); e.u16(20); e.u8(1); e.u8(0)
        }

        // activity con l'ora locale (UTC+2)
        e.def(3, 34, false, listOf(Triple(253, 4, 0x86), Triple(5, 4, 0x86)))
        e.u8(3); e.u32(fitStart + seconds); e.u32(fitStart + seconds + 7200)

        val data = e.out.toByteArray()
        val h = ByteArrayOutputStream()
        h.write(14); h.write(0x20); h.write(2132 and 0xFF); h.write(2132 shr 8)
        (0..3).forEach { h.write((data.size shr (8 * it)) and 0xFF) }
        h.write(".FIT".toByteArray())
        val head = h.toByteArray()
        val hc = crc(head)
        val all = head + byteArrayOf(hc.toByte(), (hc shr 8).toByte()) + data
        val c = crc(all)
        return all + byteArrayOf(c.toByte(), (c shr 8).toByte())
    }

    private fun check(w: Workout) {
        assertEquals(Sport.RUN, w.sport)
        assertEquals(start, w.start)
        assertEquals(1800L, w.elapsedSec)
        assertEquals(5000.0, w.distanceM, 1.0)
        assertEquals(300.0, w.calories, 0.1)
        assertEquals(40.0, w.elevationGainM, 0.1)
        assertEquals(ZoneOffset.ofHours(2), w.offset)
        assertEquals("Amazfit Balance", w.deviceName)
        assertEquals(seconds, w.route.size)
        assertEquals(45.4642, w.route.first().lat, 1e-5)
        assertEquals(9.19, w.route.first().lng, 1e-5)
        assertEquals(seconds - 1, w.route.last().t)
        assertEquals(seconds, w.heartRate.size)
        assertTrue(w.heartRate.all { it.second in 120..169 })
    }

    @Test
    fun crcDelFileGiusto() {
        assertEquals(0, crc(build()))
    }

    @Test
    fun fitComeDaOrologio() {
        check(ActivityFiles.parse("Corsa.FIT", ByteArrayInputStream(build()), "k"))
    }

    @Test
    fun fitCompresso() {
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(build()) } }.toByteArray()
        check(ActivityFiles.parse("corsa.fit.gz", ByteArrayInputStream(gz), "k"))
    }

    /** Con FIT_ESEMPIO=percorso salva lì il file, da provare sul telefono. */
    @Test
    fun esempioPerIlTelefono() {
        val at = System.getenv("FIT_INIZIO")?.let { Instant.parse(it) } ?: start
        System.getenv("FIT_ESEMPIO")?.let { File(it).writeBytes(build(at)) }
    }
}
