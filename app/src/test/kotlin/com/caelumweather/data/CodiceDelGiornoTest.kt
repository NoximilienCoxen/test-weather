package com.caelumweather.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * Il codice del giorno racconta le sue ore di luce, non l'ora peggiore.
 *
 * I casi veri: Forli', 6 ottobre 2026, `weather_code` 80 (rovesci) con
 * `precipitation_sum` 0,0; Parma, 29 novembre 2026, `weather_code` 45
 * (nebbia) su una domenica che ora per ora era serena.
 */
class CodiceDelGiornoTest {

    private val giorno = LocalDate.of(2026, 11, 29)

    /** Ventiquattro ore: luce dalle 8 alle 16, come a fine novembre. */
    private fun ore(codice: (Int) -> Int?, nuvole: (Int) -> Int?): List<HourForecast> =
        (0..23).map { h ->
            HourForecast(
                time = giorno.atTime(h, 0),
                weatherCode = codice(h),
                cloudCover = nuvole(h),
                isDay = h in 8..16,
            )
        }

    @Test
    fun `parma, domenica serena con la nebbia nel codice del giorno`() {
        // Sereno tutto il giorno, nuvole solo la sera: il caso del video.
        val domenica = ore(codice = { if (it >= 19) 3 else 0 }, nuvole = { if (it >= 19) 80 else 5 })
        assertEquals(0, codiceDelGiorno(45, 0.0, domenica))
    }

    @Test
    fun `le nuvole della sera non fanno coperto un giorno di sole`() {
        val giornata = ore(codice = { if (it >= 18) 3 else 1 }, nuvole = { if (it >= 18) 95 else 10 })
        assertEquals(0, codiceDelGiorno(3, 0.0, giornata))
    }

    @Test
    fun `un'ora di nebbia e' rumore, tre sono nebbia`() {
        val un = ore(codice = { if (it == 8) 45 else 0 }, nuvole = { 5 })
        assertEquals(0, codiceDelGiorno(45, 0.0, un))
        val mattinata = ore(codice = { if (it in 8..10) 45 else 0 }, nuvole = { 5 })
        assertEquals(45, codiceDelGiorno(45, 0.0, mattinata))
    }

    @Test
    fun `la nebbia di notte non e' la nebbia del giorno`() {
        val notte = ore(codice = { if (it < 7 || it > 18) 45 else 1 }, nuvole = { 15 })
        assertEquals(0, codiceDelGiorno(45, 0.0, notte))
    }

    @Test
    fun `una giornata grigia resta coperta`() {
        val grigia = ore(codice = { 3 }, nuvole = { 95 })
        assertEquals(3, codiceDelGiorno(3, 0.0, grigia))
        val variabile = ore(codice = { 2 }, nuvole = { 60 })
        assertEquals(2, codiceDelGiorno(3, 0.0, variabile))
    }

    @Test
    fun `senza nuvolosita' decide il codice delle ore`() {
        val soloCodici = ore(codice = { 3 }, nuvole = { null })
        assertEquals(3, codiceDelGiorno(3, 0.0, soloCodici))
    }

    @Test
    fun `rovesci senza millimetri diventano il cielo delle ore`() {
        val giornata = ore(codice = { 2 }, nuvole = { 60 })
        assertEquals(2, codiceDelGiorno(80, 0.0, giornata))
    }

    @Test
    fun `senza ore resta coperto se diceva pioggia, il codice se no`() {
        assertEquals(3, codiceDelGiorno(61, 0.0, emptyList()))
        assertEquals(45, codiceDelGiorno(45, 0.0, emptyList()))
        assertEquals(3, codiceDelGiorno(3, null, emptyList()))
    }

    @Test
    fun `con millimetri veri il codice resta`() {
        val sereno = ore(codice = { 0 }, nuvole = { 5 })
        assertEquals(61, codiceDelGiorno(61, 1.7, sereno))
        // Un decimo di millimetro e' una pioviggine vera.
        assertEquals(51, codiceDelGiorno(51, 0.1, sereno))
    }

    @Test
    fun `senza totale la pioggia non si corregge`() {
        assertEquals(80, codiceDelGiorno(80, null, ore(codice = { 2 }, nuvole = { 60 })))
    }

    @Test
    fun `anche un temporale senza una goccia si corregge`() {
        assertEquals(3, codiceDelGiorno(95, 0.0, ore(codice = { 3 }, nuvole = { 90 })))
    }
}
