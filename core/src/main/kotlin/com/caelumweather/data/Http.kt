package com.caelumweather.data

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/*
 * Le sole chiamate di rete dell'app: una GET e una POST JSON.
 *
 * Limite noto: HttpURLConnection non risponde all'annullamento della
 * coroutine, quindi una richiesta annullata tiene il thread fino al timeout.
 */

/**
 * Il servizio ha rifiutato per troppe richieste: HTTP 429, o un corpo che dice
 * "limit exceeded" (Open-Meteo, quota giornaliera o al minuto).
 *
 * Non e' un errore di rete e non va ritentato subito: chi lo riceve aspetta.
 */
class LimiteRichieste(val fonte: String, val finoA: Long) :
    RuntimeException("$fonte: troppe richieste, riprovare dopo ${(finoA - System.currentTimeMillis()) / 1000} s")

/** Pausa quando il servizio non dice quanto aspettare. */
private const val PAUSA_PREDEFINITA_MS = 10 * 60 * 1000L

/**
 * Domini fermi dopo un rifiuto per quota, fino all'istante indicato. Per
 * dominio e non per host: Open-Meteo conta insieme previsione, aria, mare e
 * archivio.
 */
private val fermi = ConcurrentHashMap<String, Long>()

private fun dominio(host: String): String = host.split('.').takeLast(2).joinToString(".")

/** Dimentica le pause in corso. Solo per i test. */
fun dimenticaLimiti() = fermi.clear()

private fun controllaFermo(host: String, fonte: String) {
    val chiave = dominio(host)
    val fino = fermi[chiave] ?: return
    if (System.currentTimeMillis() < fino) throw LimiteRichieste(fonte, fino)
    fermi.remove(chiave, fino)
}

/** Vero se il corpo di un errore parla di quota esaurita. */
internal fun parlaDiLimite(corpo: String): Boolean =
    corpo.contains("limit exceeded", ignoreCase = true) ||
        corpo.contains("too many requests", ignoreCase = true)

/**
 * Registra il rifiuto e restituisce l'eccezione da lanciare.
 * [riprovaDopo] e' il valore di `Retry-After` in secondi, se c'e'.
 */
internal fun segnaLimite(host: String, fonte: String, riprovaDopo: String?): LimiteRichieste {
    val attesa = riprovaDopo?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.times(1000) ?: PAUSA_PREDEFINITA_MS
    val fino = System.currentTimeMillis() + attesa
    fermi[dominio(host)] = fino
    return LimiteRichieste(fonte, fino)
}

/**
 * Un JSON di Open-Meteo con `"error": true`: la quota diventa
 * [LimiteRichieste], il resto un errore col motivo.
 */
fun erroreOpenMeteo(motivo: String?, fonte: String): Nothing {
    if (motivo != null && parlaDiLimite(motivo)) throw segnaLimite("open-meteo.com", fonte, null)
    error(motivo ?: "$fonte ha risposto con un errore")
}

private var versioneAgente = "1.0.0"

/** La versione dell'app nel User-Agent; la imposta l'Application all'avvio. */
fun impostaVersioneAgente(versione: String) {
    versioneAgente = versione.substringBefore('-')
}

/** Nome e scheda dell'app, cosi' una fonte sa chi la chiama e a chi scrivere. */
private val agente: String
    get() = "CaelumWeather/$versioneAgente (+https://play.google.com/store/apps/details?id=com.caelumweather)"

fun httpGet(
    url: String,
    fonte: String,
    accept: String = "application/json",
    timeoutMs: Int = 10_000,
): String = httpGetGrezzo(url, fonte, accept, timeoutMs).testo

/** Il corpo di una risposta, coi byte intatti e il tipo che il server dichiara. */
class RispostaGrezza(val byte: ByteArray, val tipo: String) {
    /** Lo stesso corpo come testo UTF-8 (JSON lo e' per specifica, gli Atom lo dichiarano). */
    val testo: String get() = String(byte, Charsets.UTF_8)
}

private fun httpGetGrezzo(
    url: String,
    fonte: String,
    accept: String,
    timeoutMs: Int,
): RispostaGrezza {
    val indirizzo = URL(url)
    controllaFermo(indirizzo.host, fonte)
    val connection = (indirizzo.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        instanceFollowRedirects = true
        setRequestProperty("Accept", accept)
        setRequestProperty("User-Agent", agente)
    }
    try {
        val code = connection.responseCode
        val ok = code in 200..299
        // Sugli errori il motivo sta in errorStream: si legge per il log.
        val stream = if (ok) connection.inputStream else connection.errorStream
        val byte = stream?.use { it.readBytes() } ?: ByteArray(0)
        if (!ok) rifiuto(indirizzo.host, fonte, code, String(byte, Charsets.UTF_8), connection.getHeaderField("Retry-After"))
        return RispostaGrezza(byte, connection.contentType.orEmpty())
    } finally {
        connection.disconnect()
    }
}

/** Una POST con un corpo JSON, per le API GraphQL (l'IFRC Alert Hub). */
fun httpPostJson(
    url: String,
    corpo: String,
    fonte: String,
    timeoutMs: Int = 15_000,
): String {
    val indirizzo = URL(url)
    controllaFermo(indirizzo.host, fonte)
    val connection = (indirizzo.openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = timeoutMs
        readTimeout = timeoutMs
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Accept", "application/json, */*;q=0.8")
        setRequestProperty("User-Agent", agente)
    }
    try {
        connection.outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val ok = code in 200..299
        val stream = if (ok) connection.inputStream else connection.errorStream
        val testo = stream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty()
        if (!ok) rifiuto(indirizzo.host, fonte, code, testo, connection.getHeaderField("Retry-After"))
        return testo
    } finally {
        connection.disconnect()
    }
}

private fun rifiuto(host: String, fonte: String, code: Int, corpo: String, riprovaDopo: String?): Nothing {
    if (code == 429 || parlaDiLimite(corpo)) throw segnaLimite(host, fonte, riprovaDopo)
    error("HTTP $code da $fonte: ${corpo.take(200)}")
}
