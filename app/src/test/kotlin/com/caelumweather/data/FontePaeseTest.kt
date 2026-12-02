package com.caelumweather.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Il canale delle allerte si sceglie dal paese, e il nome del paese arriva
 * nella lingua dell'app o del telefono: "Deutschland" e "Allemagne" sono la
 * Germania quanto "Germania".
 */
class FontePaeseTest {

    private val repo = WeatherAlertsRepository

    @Test
    fun `la Germania in cinque lingue e' MeteoAlarm`() {
        for (nome in listOf("Germania", "Germany", "Deutschland", "Allemagne", "Alemania")) {
            assertEquals(nome, FonteAllerte.METEOALARM, repo.fonteDi(nome))
            assertEquals(nome, "germany", repo.countrySlug(nome))
        }
    }

    @Test
    fun `il codice della fonte vince sul nome`() {
        assertEquals(FonteAllerte.METEOALARM, repo.fonteDi("Duitsland", "DE"))
        assertEquals("austria", repo.countrySlug("Oostenrijk", "at"))
        assertEquals(FonteAllerte.NWS, repo.fonteDi(null, "US"))
        assertEquals(FonteAllerte.JMA, repo.fonteDi("Japon"))
        assertEquals(FonteAllerte.ECCC, repo.fonteDi("Kanada"))
    }

    @Test
    fun `le forme delle fonti che Java non conosce`() {
        assertEquals("netherlands", repo.countrySlug("Paesi Bassi"))
        assertEquals("czechia", repo.countrySlug("Repubblica Ceca"))
        assertEquals("united-kingdom", repo.countrySlug("Regno Unito"))
        assertEquals(FonteAllerte.NWS, repo.fonteDi("Stati Uniti"))
    }

    @Test
    fun `fuori da tutto, o senza paese, l'IFRC`() {
        assertEquals(FonteAllerte.IFRC, repo.fonteDi("Brasile"))
        assertEquals(FonteAllerte.IFRC, repo.fonteDi(null))
        assertEquals(null, repo.countrySlug("Brasile"))
    }
}
