package it.pontesalute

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
        DataType.HEART_RATE to listOf("ora", "bpm"),
        DataType.SLEEP to listOf("inizio", "fine", "fase"),
        DataType.WEIGHT to listOf("ora", "kg"),
        DataType.BODY_FAT to listOf("ora", "percentuale"),
        DataType.BLOOD_PRESSURE to listOf("ora", "sistolica", "diastolica"),
        DataType.OXYGEN to listOf("ora", "percentuale"),
        DataType.GLUCOSE to listOf("ora", "mmol_l"),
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

    fun header(type: DataType) = COLUMNS.getValue(type).joinToString(",")

    fun write(type: DataType, samples: List<Sample>): String {
        val sb = StringBuilder(header(type)).append('\n')
        fun t(i: Instant, o: ZoneOffset?) = OffsetDateTime.ofInstant(i, o ?: ZoneId.systemDefault().rules.getOffset(i))
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        fun n(v: Double) = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e12) v.toLong().toString() else String.format(Locale.US, "%.2f", v)
        for (s in samples) {
            val row = when (type) {
                DataType.STEPS -> listOf(t(s.start, s.offset), t(s.end, s.offset), n(s.value))
                DataType.SLEEP -> listOf(t(s.start, s.offset), t(s.end, s.offset), STAGES[s.stage] ?: "sconosciuta")
                DataType.BLOOD_PRESSURE -> listOf(t(s.start, s.offset), n(s.value), n(s.value2))
                else -> listOf(t(s.start, s.offset), n(s.value))
            }
            sb.append(row.joinToString(",")).append('\n')
        }
        return sb.toString()
    }

    /** Legge un CSV di [type]; le righe illeggibili si scartano. Solo le misure tra [after] e [before]. */
    fun read(type: DataType, text: String, after: Instant, before: Instant): List<Sample> {
        val lines = text.removePrefix("﻿").lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val sep = if (lines.first().count { it == ';' } > lines.first().count { it == ',' }) ';' else ','
        fun split(l: String) = l.split(sep).map { it.trim().removeSurrounding("\"") }
        val first = split(lines.first()).map { it.lowercase() }
        // Nelle righe di dati la prima colonna è un orario, quindi contiene cifre
        val hasHeader = first.firstOrNull()?.none { it.isDigit() } == true
        val wanted = COLUMNS.getValue(type)
        // Colonne per nome se l'intestazione le contiene, altrimenti in ordine
        val index = wanted.mapIndexed { i, name ->
            val found = if (hasHeader) first.indexOfFirst { it == name || it.startsWith(name) } else -1
            if (found >= 0) found else i
        }
        val out = mutableListOf<Sample>()
        for (line in if (hasHeader) lines.drop(1) else lines) {
            val c = split(line)
            fun col(i: Int) = c.getOrNull(index[i]).orEmpty()
            fun num(i: Int) = col(i).let { if (sep == ';') it.replace(',', '.') else it }.toDoubleOrNull()
            val (start, offset) = time(col(0)) ?: continue
            val sample = when (type) {
                DataType.STEPS -> {
                    val end = time(col(1))?.first ?: continue
                    Sample(start, end, offset, num(2) ?: continue)
                }
                DataType.SLEEP -> {
                    val end = time(col(1))?.first ?: continue
                    Sample(start, end, offset, stage = STAGE_WORDS[col(2).lowercase()] ?: SleepSessionRecord.STAGE_TYPE_UNKNOWN)
                }
                DataType.BLOOD_PRESSURE -> Sample(start, start, offset, num(1) ?: continue, num(2) ?: continue)
                else -> Sample(start, start, offset, num(1) ?: continue)
            }
            if (!sample.end.isBefore(after) && sample.start.isBefore(before)) out += sample
        }
        return out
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
