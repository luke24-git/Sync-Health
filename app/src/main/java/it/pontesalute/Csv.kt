package it.pontesalute

import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.SleepSessionRecord
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * File CSV per i dati diversi dagli allenamenti: uno per tipo, con l'intestazione in prima riga.
 * Gli orari sono ISO 8601 con fuso (2026-11-30T07:15:00+01:00); in lettura si accettano anche
 * "2026-11-30 07:15", "30/11/2026 07:15" e il separatore ";" con la virgola decimale.
 */
object Csv {
    private val COLUMNS = mapOf(
        DataType.STEPS to listOf("inizio", "fine", "passi"),
        DataType.DISTANCE to listOf("inizio", "fine", "metri"),
        DataType.ACTIVE_CALORIES to listOf("inizio", "fine", "kcal"),
        DataType.FLOORS to listOf("inizio", "fine", "piani"),
        DataType.HEART_RATE to listOf("ora", "bpm"),
        DataType.RESTING_HEART_RATE to listOf("ora", "bpm"),
        DataType.HRV to listOf("ora", "ms"),
        DataType.VO2_MAX to listOf("ora", "ml_kg_min"),
        DataType.RESPIRATORY_RATE to listOf("ora", "respiri_min"),
        DataType.BODY_TEMPERATURE to listOf("ora", "gradi_c"),
        DataType.BLOOD_PRESSURE to listOf("ora", "sistolica", "diastolica"),
        DataType.OXYGEN to listOf("ora", "percentuale"),
        DataType.GLUCOSE to listOf("ora", "mmol_l"),
        DataType.SLEEP to listOf("inizio", "fine", "fase"),
        DataType.WEIGHT to listOf("ora", "kg"),
        DataType.BODY_FAT to listOf("ora", "percentuale"),
        DataType.LEAN_MASS to listOf("ora", "kg"),
        DataType.BONE_MASS to listOf("ora", "kg"),
        DataType.BODY_WATER to listOf("ora", "kg"),
        DataType.BMR to listOf("ora", "kcal_giorno"),
        DataType.HEIGHT to listOf("ora", "cm"),
        DataType.NUTRITION to listOf("inizio", "fine", "kcal", "proteine_g", "grassi_g", "carboidrati_g", "pasto", "nome"),
        DataType.HYDRATION to listOf("inizio", "fine", "litri"),
    )

    private val STAGES = mapOf(
        Sample.SESSION to "sessione",
        SleepSessionRecord.STAGE_TYPE_UNKNOWN to "sconosciuta",
        SleepSessionRecord.STAGE_TYPE_AWAKE to "sveglio",
        SleepSessionRecord.STAGE_TYPE_SLEEPING to "sonno",
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED to "fuori_dal_letto",
        SleepSessionRecord.STAGE_TYPE_LIGHT to "leggero",
        SleepSessionRecord.STAGE_TYPE_DEEP to "profondo",
        SleepSessionRecord.STAGE_TYPE_REM to "rem",
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED to "sveglio_a_letto",
    )

    /** Parole accettate per le fasi del sonno, anche in inglese. */
    private val STAGE_WORDS = STAGES.entries.associate { it.value to it.key } + mapOf(
        "session" to Sample.SESSION, "awake" to SleepSessionRecord.STAGE_TYPE_AWAKE,
        "sleeping" to SleepSessionRecord.STAGE_TYPE_SLEEPING, "light" to SleepSessionRecord.STAGE_TYPE_LIGHT,
        "deep" to SleepSessionRecord.STAGE_TYPE_DEEP, "out_of_bed" to SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
        "" to Sample.SESSION,
    )

    private val MEALS = mapOf(
        MealType.MEAL_TYPE_UNKNOWN to "",
        MealType.MEAL_TYPE_BREAKFAST to "colazione",
        MealType.MEAL_TYPE_LUNCH to "pranzo",
        MealType.MEAL_TYPE_DINNER to "cena",
        MealType.MEAL_TYPE_SNACK to "spuntino",
    )

    /** Parole accettate per il tipo di pasto, anche in inglese. */
    private val MEAL_WORDS = MEALS.entries.associate { it.value to it.key } + mapOf(
        "breakfast" to MealType.MEAL_TYPE_BREAKFAST, "lunch" to MealType.MEAL_TYPE_LUNCH,
        "dinner" to MealType.MEAL_TYPE_DINNER, "snack" to MealType.MEAL_TYPE_SNACK, "merenda" to MealType.MEAL_TYPE_SNACK,
    )

    fun header(type: DataType) = COLUMNS.getValue(type).joinToString(",")

    fun write(type: DataType, samples: List<Sample>): String {
        val sb = StringBuilder(header(type)).append('\n')
        fun t(i: Instant, o: ZoneOffset?) = OffsetDateTime.ofInstant(i, o ?: ZoneId.systemDefault().rules.getOffset(i))
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        fun n(v: Double) = when {
            v.isNaN() -> ""
            v == Math.floor(v) && kotlin.math.abs(v) < 1e12 -> v.toLong().toString()
            else -> String.format(Locale.US, "%.2f", v)
        }
        for (s in samples) {
            val row = when (type.shape) {
                Shape.INTERVAL -> listOf(t(s.start, s.offset), t(s.end, s.offset), n(s.value))
                Shape.SLEEP -> listOf(t(s.start, s.offset), t(s.end, s.offset), STAGES[s.stage] ?: "sconosciuta")
                Shape.NUTRITION -> listOf(
                    t(s.start, s.offset), t(s.end, s.offset), n(s.value), n(s.value2), n(s.value3), n(s.value4),
                    MEALS[s.stage].orEmpty(), quote(s.text.orEmpty()),
                )
                else -> if (type == DataType.BLOOD_PRESSURE) listOf(t(s.start, s.offset), n(s.value), n(s.value2))
                else listOf(t(s.start, s.offset), n(s.value))
            }
            sb.append(row.joinToString(",")).append('\n')
        }
        return sb.toString()
    }

    /** Testo tra virgolette se contiene separatori o virgolette. */
    private fun quote(s: String) =
        if (s.any { it == ',' || it == ';' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Divide una riga nelle sue colonne, rispettando le virgolette. */
    private fun split(line: String, sep: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cur.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == sep && !quoted -> { out += cur.toString().trim(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString().trim()
        return out
    }

    /** Legge un CSV di [type]; le righe illeggibili si scartano. Solo le misure tra [after] e [before]. */
    fun read(type: DataType, text: String, after: Instant, before: Instant): List<Sample> {
        val lines = text.removePrefix("﻿").lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val sep = if (lines.first().count { it == ';' } > lines.first().count { it == ',' }) ';' else ','
        val first = split(lines.first(), sep).map { it.lowercase() }
        // Nelle righe di dati la prima colonna è un orario, quindi contiene cifre
        val hasHeader = first.firstOrNull()?.none { it.isDigit() } == true
        val wanted = COLUMNS.getValue(type)
        // Un giorno per riga ("data;passi", come i totali giornalieri esportati da Zepp e da altre
        // app): senza colonne inizio e fine, ogni riga vale da mezzanotte a mezzanotte
        val daily = type.shape == Shape.INTERVAL && hasHeader &&
            first.none { it.startsWith("inizio") || it.startsWith("start") } &&
            first.any { it in DAY_COLUMNS }
        // Colonne per nome se l'intestazione le contiene, altrimenti in ordine
        val index = if (daily) listOf(
            first.indexOfFirst { it in DAY_COLUMNS },
            -1,
            first.indexOfFirst { it.startsWith(wanted[2]) || it.startsWith(type.file) || it.startsWith(type.alias) }
                .takeIf { it >= 0 } ?: 1,
        ) else wanted.mapIndexed { i, name ->
            val found = if (hasHeader) first.indexOfFirst { it == name || it.startsWith(name) } else -1
            if (found >= 0) found else i
        }
        val zone = ZoneId.systemDefault()
        val out = mutableListOf<Sample>()
        for (line in if (hasHeader) lines.drop(1) else lines) {
            val c = split(line, sep)
            fun col(i: Int) = c.getOrNull(index[i]).orEmpty()
            fun num(i: Int) = col(i).let { if (sep == ';') it.replace(',', '.') else it }.toDoubleOrNull()
            if (daily) {
                val d = day(col(0)) ?: continue
                val s = Sample(d.atStartOfDay(zone).toInstant(), d.plusDays(1).atStartOfDay(zone).toInstant(), null, num(2) ?: continue)
                if (!s.end.isBefore(after) && s.start.isBefore(before)) out += s
                continue
            }
            val (start, offset) = time(col(0)) ?: continue
            val sample = when (type.shape) {
                Shape.INTERVAL -> {
                    val end = time(col(1))?.first ?: continue
                    Sample(start, end, offset, num(2) ?: continue)
                }
                Shape.SLEEP -> {
                    val end = time(col(1))?.first ?: continue
                    Sample(start, end, offset, stage = STAGE_WORDS[col(2).lowercase()] ?: SleepSessionRecord.STAGE_TYPE_UNKNOWN)
                }
                Shape.NUTRITION -> {
                    val end = time(col(1))?.first ?: start
                    val values = (2..5).map { num(it) }
                    if (values.all { it == null }) continue
                    Sample(
                        start, end, offset,
                        value = values[0] ?: Double.NaN, value2 = values[1] ?: Double.NaN,
                        value3 = values[2] ?: Double.NaN, value4 = values[3] ?: Double.NaN,
                        stage = MEAL_WORDS[col(6).lowercase()] ?: MealType.MEAL_TYPE_UNKNOWN,
                        text = col(7).ifBlank { null },
                    )
                }
                Shape.INSTANT -> if (type == DataType.BLOOD_PRESSURE) Sample(start, start, offset, num(1) ?: continue, num(2) ?: continue)
                else Sample(start, start, offset, num(1) ?: continue)
                Shape.WORKOUT -> continue
            }
            if (!sample.end.isBefore(after) && sample.start.isBefore(before)) out += sample
        }
        return out
    }

    /** Nomi della colonna con il giorno, nei CSV con una riga per giorno. */
    private val DAY_COLUMNS = setOf("data", "date", "giorno", "day")

    private val DAY_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy"),
        DateTimeFormatter.ofPattern("d/M/yyyy"),
    )

    /** Giorno di una riga ("2026-11-30" o "30/11/2026"); un eventuale orario dopo la data si ignora. */
    private fun day(s: String): LocalDate? {
        val d = s.trim().substringBefore(' ').substringBefore('T')
        for (f in DAY_FORMATS) runCatching { LocalDate.parse(d, f) }.getOrNull()?.let { return it }
        return null
    }

    private val LOCAL_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE_TIME,
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]"),
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm[:ss]"),
        DateTimeFormatter.ofPattern("d/M/yyyy H:mm[:ss]"),
    )

    /** Orario e fuso (null se il testo non ne indica uno). */
    private fun time(s: String): Pair<Instant, ZoneOffset?>? {
        if (s.isBlank()) return null
        runCatching { OffsetDateTime.parse(s) }.getOrNull()?.let { return it.toInstant() to it.offset }
        runCatching { Instant.parse(s) }.getOrNull()?.let { return it to null }
        for (f in LOCAL_FORMATS) {
            runCatching { LocalDateTime.parse(s, f) }.getOrNull()?.let { return it.atZone(ZoneId.systemDefault()).toInstant() to null }
        }
        runCatching { LocalDate.parse(s) }.getOrNull()?.let { return it.atStartOfDay(ZoneId.systemDefault()).toInstant() to null }
        // Numeri: secondi o millisecondi dal 1970
        s.toLongOrNull()?.let { return (if (it > 100_000_000_000L) Instant.ofEpochMilli(it) else Instant.ofEpochSecond(it)) to null }
        return null
    }
}
