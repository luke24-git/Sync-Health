package it.pontesalute

/** Riconoscimento delle chiavi copiate dal browser (Client ID, Client Secret, chiave API). */
object Keys {
    /** Una sola "parola" di 4-200 caratteri ASCII tra lettere, cifre, punto, trattino e trattino basso, con almeno una cifra. */
    fun looksLikeKey(s: String): Boolean =
        s.length in 4..200 && s.all { it.code < 128 && (it.isLetterOrDigit() || it in "._-") } && s.any { it.isDigit() }
}
