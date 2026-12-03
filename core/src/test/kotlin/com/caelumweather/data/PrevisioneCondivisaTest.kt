package com.caelumweather.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger

/** Widget, notifiche e app chiedono la stessa previsione: la rete una volta sola. */
class PrevisioneCondivisaTest {

    @get:Rule val cartella = TemporaryFolder()

    private val posto = Place("Prova", latitude = 44.2226, longitude = 12.0407)

    private val corpo = """
        {"utc_offset_seconds":3600,
         "current":{"time":"2026-11-10T10:15","temperature_2m":12.0},
         "daily":{"time":["2026-11-10"],"temperature_2m_max":[13.0]},
         "hourly":{"time":["2026-11-10T10:00","2026-11-10T11:00"],"temperature_2m":[11.0,12.0]}}
    """.trimIndent()

    private fun rete(chiamate: AtomicInteger): suspend () -> Result<Pair<Forecast, String>> = {
        chiamate.incrementAndGet()
        delay(50)
        Result.success(WeatherRepository(posto).parse(corpo) to corpo)
    }

    @Test
    fun `due richieste insieme sullo stesso posto fanno una chiamata`() = runBlocking {
        val chiamate = AtomicInteger()
        val esiti = (1..2).map {
            async { PrevisioneCondivisa.carica(cartella.root, posto, rete = rete(chiamate)) }
        }.awaitAll()
        assertEquals(1, chiamate.get())
        assertTrue(esiti.all { it.isSuccess })
    }

    @Test
    fun `la scorta recente basta, il tiro per aggiornare no`() = runBlocking {
        val chiamate = AtomicInteger()
        PrevisioneCondivisa.carica(cartella.root, posto, rete = rete(chiamate))
        PrevisioneCondivisa.carica(cartella.root, posto, rete = rete(chiamate))
        assertEquals(1, chiamate.get())
        PrevisioneCondivisa.carica(cartella.root, posto, maxMinuti = 0, rete = rete(chiamate))
        assertEquals(2, chiamate.get())
    }

    @Test
    fun `un errore non scrive la scorta`() = runBlocking {
        val esito = PrevisioneCondivisa.carica(cartella.root, posto) {
            Result.failure(LimiteRichieste("prova", System.currentTimeMillis() + 1000))
        }
        assertTrue(esito.exceptionOrNull() is LimiteRichieste)
        assertEquals(null, PrevisioneCondivisa.soloScorta(cartella.root, posto, maxMinuti = 60))
    }
}
