package it.pontesalute

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

class ZeppExportTest {

    private val rome = ZoneId.of("Europe/Rome")
    private val sportCsv = """
        type,startTime,sportTime(s),maxPace(/meter),minPace(/meter),distance(m),avgPace(/meter),calories(kcal)
        1,2025-05-10 05:30:00+0000,1800,0.25,0.4,5100,0.35,320
        6,1712070000,2730,0,0,3800,0,180
        9,"2025-06-01 19:00:00",3600,0,0,25000,0,600
    """.trimIndent()

    @Test
    fun allenamentiDalCsv() {
        val list = ZeppExport.workouts(sportCsv, rome)
        assertEquals(3, list.size)
        val run = list[0].workout
        assertEquals(Sport.RUN, run.sport)
        assertEquals(1800L, run.elapsedSec)
        assertEquals(5100.0, run.distanceM, 0.1)
        assertEquals(320.0, run.calories, 0.1)
        assertEquals(java.time.Instant.parse("2025-05-10T05:30:00Z"), run.start)
        assertEquals(Sport.WALK, list[1].workout.sport)
        assertEquals(java.time.Instant.ofEpochSecond(1712070000), list[1].workout.start)
        // Senza fuso: ora del telefono (qui Roma, +2 a giugno)
        assertEquals(java.time.Instant.parse("2025-06-01T17:00:00Z"), list[2].workout.start)
        assertEquals(Sport.RIDE, list[2].workout.sport)
    }

    @Test
    fun altriCsvIgnorati() {
        assertTrue(ZeppExport.workouts("date,steps,distance,calories\n2025-05-10,9000,6000,300").isEmpty())
        assertTrue(ZeppExport.workouts("date,time,heartRate\n2025-05-10,07:31,128").isEmpty())
    }

    @Test
    fun colonne() {
        assertEquals("sporttime", ZeppExport.column("sportTime(s)"))
        assertEquals("distance", ZeppExport.column("﻿\"distance(m)\""))
        assertEquals(listOf("a", "b,c", "d"), ZeppExport.split("a,\"b,c\",d"))
    }

    private fun zip(method: EncryptionMethod): File {
        val dir = Files.createTempDirectory("zepp").toFile()
        val csv = File(dir, "SPORT_1700000000.csv").apply { writeText(sportCsv) }
        val steps = File(dir, "ACTIVITY_1700000000.csv").apply { writeText("date,steps,distance,calories\n2025-05-10,9000,6000,300") }
        val out = File(dir, "export.zip")
        val p = ZipParameters().apply {
            isEncryptFiles = true
            encryptionMethod = method
            if (method == EncryptionMethod.AES) aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
        ZipFile(out, "Zepp-4821".toCharArray()).use { z ->
            z.addFile(csv, ZipParameters(p).apply { fileNameInZip = "SPORT/SPORT_1700000000.csv" })
            z.addFile(steps, ZipParameters(p).apply { fileNameInZip = "ACTIVITY/ACTIVITY_1700000000.csv" })
        }
        return out
    }

    /** Con ZEPP_ESEMPIO=percorso salva lì uno zip di prova (AES, password Zepp-4821) da provare sul telefono. */
    @Test
    fun esempioPerIlTelefono() {
        System.getenv("ZEPP_ESEMPIO")?.let { zip(EncryptionMethod.AES).copyTo(File(it), overwrite = true) }
    }

    @Test
    fun zipConPassword() {
        for (m in listOf(EncryptionMethod.ZIP_STANDARD, EncryptionMethod.AES)) {
            val z = zip(m)
            assertTrue(ZeppExport.isEncrypted(z))
            val r = ZeppExport.read(z, "Zepp-4821")
            assertEquals(3, r.workouts.size)
            assertEquals(2, r.files.size)
            try {
                ZeppExport.read(z, null)
                fail("serviva la password")
            } catch (e: ZeppExport.NeedsPassword) {
            }
            try {
                ZeppExport.read(z, "sbagliata")
                fail("password sbagliata accettata ($m)")
            } catch (e: ZeppExport.WrongPassword) {
            } catch (e: Exception) {
                // ZipCrypto può accorgersene solo dal contenuto: va bene anche un altro errore
                if (m == EncryptionMethod.AES) throw e
            }
        }
    }
}
