package it.pontesalute

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class AppleHealthTest {

    @Test
    fun dateDiSalute() {
        val d = AppleHealth.date("2025-05-10 07:30:00 +0200")!!
        assertEquals(ZoneOffset.ofHours(2), d.offset)
        assertEquals(5, d.monthValue)
        assertEquals(7, d.hour)
        assertEquals(30, d.minute)
        assertNull(AppleHealth.date("non è una data"))
    }

    @Test
    fun unità() {
        assertEquals(1800.0, AppleHealth.seconds(30.0, "min"), 0.001)
        assertEquals(5000.0, AppleHealth.meters(5.0, "km"), 0.001)
        assertEquals(1609.344, AppleHealth.meters(1.0, "mi"), 0.001)
        assertEquals(100.0, AppleHealth.kcal(418.4, "kJ"), 0.001)
        assertEquals(300.0, AppleHealth.kcal(300.0, "Cal"), 0.001)
    }

    @Test
    fun sport() {
        assertEquals(Sport.RUN, AppleHealth.sport("HKWorkoutActivityTypeRunning", indoor = false, openWater = false))
        assertEquals(Sport.TREADMILL, AppleHealth.sport("HKWorkoutActivityTypeRunning", indoor = true, openWater = false))
        assertEquals(Sport.SWIM_OPEN, AppleHealth.sport("HKWorkoutActivityTypeSwimming", indoor = false, openWater = true))
        assertEquals(Sport.OTHER, AppleHealth.sport("HKWorkoutActivityTypeCurling", indoor = false, openWater = false))
    }

    @Test
    fun fileDellEsportazione() {
        assertTrue(AppleHealth.isMainXml("apple_health_export/export.xml"))
        assertTrue(AppleHealth.isMainXml("apple_health_export/esportazione.xml"))
        assertFalse(AppleHealth.isMainXml("apple_health_export/export_cda.xml"))
        assertFalse(AppleHealth.isMainXml("apple_health_export/electrocardiograms/ecg.xml"))
    }
}
