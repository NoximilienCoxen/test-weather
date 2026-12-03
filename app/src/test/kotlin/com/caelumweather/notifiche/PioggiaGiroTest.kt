package com.caelumweather.notifiche

import com.caelumweather.data.CurrentWeather
import com.caelumweather.data.Forecast
import com.caelumweather.data.HourForecast
import com.caelumweather.data.Place
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Il giro della pioggia in arrivo chiede il quarto d'ora alla rete solo se la
 * previsione oraria vede gocce nelle prossime ore.
 */
class PioggiaGiroTest {

    private val adesso = LocalDateTime.of(2026, 12, 2, 10, 20)

    private fun previsione(ora: (Int) -> HourForecast): Forecast {
        val ore = (0..23).map(ora)
        return Forecast(hours = ore, allHours = ore, current = CurrentWeather(), days = emptyList(), place = Place("P", latitude = 0.0, longitude = 0.0))
    }

    private fun ora(h: Int, prob: Int? = 0, mm: Double? = 0.0) =
        HourForecast(time = adesso.toLocalDate().atTime(h, 0), precipProbability = prob, precipitation = mm)

    @Test
    fun `asciutto per ore, niente rete`() {
        assertFalse(PioggiaInArrivoWorker.puoBagnare(previsione { ora(it) }, adesso))
    }

    @Test
    fun `una probabilita' entro tre ore basta`() {
        assertTrue(PioggiaInArrivoWorker.puoBagnare(previsione { if (it == 13) ora(it, prob = 20) else ora(it) }, adesso))
    }

    @Test
    fun `la pioggia di stasera non conta adesso`() {
        assertFalse(PioggiaInArrivoWorker.puoBagnare(previsione { if (it == 18) ora(it, prob = 80, mm = 2.0) else ora(it) }, adesso))
    }

    @Test
    fun `senza numeri si chiede`() {
        assertTrue(PioggiaInArrivoWorker.puoBagnare(previsione { ora(it, prob = null, mm = null) }, adesso))
    }
}
