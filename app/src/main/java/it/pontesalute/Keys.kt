package it.pontesalute

/** Riconoscimento delle chiavi copiate dal browser (Client ID, Client Secret, chiave API). */
object Keys {
    /** Una sola "parola" di 4-200 caratteri ASCII tra lettere, cifre, punto, trattino e trattino basso, con almeno una cifra. */
    fun looksLikeKey(s: String): Boolean =
        s.length in 4..200 && s.all { it.code < 128 && (it.isLetterOrDigit() || it in "._-") } && s.any { it.isDigit() }
}

/**
 * Chiavi sviluppatore incorporate nell'APK (da chiavi.properties al momento della compilazione).
 * Se ci sono, l'utente accede al servizio solo con il suo account, senza chiavi da copiare.
 */
object BuiltInKeys {
    fun id(service: String): String = when (service) {
        "STRAVA" -> BuildConfig.STRAVA_ID
        "OURA" -> BuildConfig.OURA_ID
        "POLAR" -> BuildConfig.POLAR_ID
        "WITHINGS" -> BuildConfig.WITHINGS_ID
        else -> ""
    }

    fun secret(service: String): String = when (service) {
        "STRAVA" -> BuildConfig.STRAVA_SECRET
        "OURA" -> BuildConfig.OURA_SECRET
        "POLAR" -> BuildConfig.POLAR_SECRET
        "WITHINGS" -> BuildConfig.WITHINGS_SECRET
        else -> ""
    }

    fun has(service: String) = id(service).isNotBlank() && secret(service).isNotBlank()
}
