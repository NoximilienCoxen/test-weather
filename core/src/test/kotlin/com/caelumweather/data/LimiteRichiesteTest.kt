package com.caelumweather.data

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Un rifiuto per quota diventa [LimiteRichieste], e da li' in poi lo stesso
 * dominio non si chiama piu' finche' la pausa non scade: nessuna richiesta
 * parte, quindi questi test non toccano la rete.
 */
class LimiteRichiesteTest {

    @After fun pulisci() = dimenticaLimiti()

    @Test
    fun `il testo di Open-Meteo sulla quota si riconosce`() {
        assertTrue(parlaDiLimite("""{"error":true,"reason":"Daily API request limit exceeded. Please try again tomorrow."}"""))
        assertTrue(parlaDiLimite("Minutely API request limit exceeded"))
        assertTrue(parlaDiLimite("Too Many Requests"))
        assertFalse(parlaDiLimite("""{"error":true,"reason":"Cannot initialize WeatherVariable from invalid String value"}"""))
    }

    @Test
    fun `un errore di quota nel JSON ferma tutto il dominio`() {
        try {
            erroreOpenMeteo("Daily API request limit exceeded. Please try again tomorrow.", "Open-Meteo")
            fail("doveva lanciare")
        } catch (e: LimiteRichieste) {
            assertTrue(e.finoA > System.currentTimeMillis())
        }
        // Un altro host dello stesso servizio: si ferma prima di aprire la connessione.
        try {
            httpGet("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=0&longitude=0", "aria")
            fail("doveva lanciare senza chiamare la rete")
        } catch (e: LimiteRichieste) {
            assertTrue(e.fonte == "aria")
        }
    }

    @Test
    fun `gli altri errori restano errori`() {
        try {
            erroreOpenMeteo("Parameter 'hourly' is invalid", "Open-Meteo")
            fail("doveva lanciare")
        } catch (e: LimiteRichieste) {
            fail("non e' una quota")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("invalid"))
        }
    }

    @Test
    fun `Retry-After decide la pausa`() {
        val prima = System.currentTimeMillis()
        val e = segnaLimite("api.example.org", "prova", "120")
        assertTrue(e.finoA in (prima + 119_000)..(prima + 121_500))
    }
}
