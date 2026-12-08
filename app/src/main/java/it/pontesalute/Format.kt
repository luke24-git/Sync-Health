package it.pontesalute

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM")
private val HOUR = DateTimeFormatter.ofPattern("HH:mm")

fun fmtDay(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DAY)

fun fmtDate(instant: Instant): String = instant.atZone(ZoneId.systemDefault()).format(DAY)

/** "alle 15:30" se è oggi, altrimenti "il 09/12 alle 01:01". */
fun fmtWhen(epochMillis: Long): String {
    val t = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    return if (t.toLocalDate() == LocalDate.now()) "alle ${t.format(HOUR)}"
    else "il ${t.format(DAY_MONTH)} alle ${t.format(HOUR)}"
}
