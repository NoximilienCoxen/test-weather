package com.caelumweather.data

import com.caelumweather.lingua.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * La previsione da Open-Meteo, con la HttpURLConnection della piattaforma.
 *
 * Le temperature arrivano sempre in Celsius e si convertono solo a schermo:
 * cambiare unita' non richiede una nuova richiesta.
 */
class WeatherRepository(
    private val place: Place = Place.FORLI,
    private val model: WeatherModel = WeatherModel.AUTO,
) {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
        coerceInputValues = true
    }

    suspend fun load(): Result<Forecast> = loadWithBody().map { it.first }

    /**
     * La previsione insieme al testo da cui e' stata letta, per chi la conserva
     * su disco ([ScortaPrevisioni]) e la rilegge con [parse]. Un errore non
     * diventa mai "l'ultima buona": il testo torna solo dopo una lettura riuscita.
     */
    suspend fun loadWithBody(): Result<Pair<Forecast, String>> = withContext(Dispatchers.IO) {
        runCatching {
            // Una coordinata non finita finirebbe nell'URL come "NaN" e
            // tornerebbe come errore di formato: meglio fermarsi qui.
            require(place.hasFiniteCoordinates) {
                "Coordinate non utilizzabili per ${place.name}: " +
                    "${place.latitude}, ${place.longitude}"
            }
            val body = httpGet(buildUrl(), fonte = "Open-Meteo")
            parse(body) to body
        }
    }

    /** Legge una risposta di Open-Meteo, fresca o conservata. */
    fun parse(body: String): Forecast {
        val dto = json.decodeFromString<OpenMeteoResponse>(body)
        if (dto.error == true) erroreOpenMeteo(dto.reason, "Open-Meteo")
        return dto.toForecast(place)
    }

    private fun buildUrl(): String = buildString {
        append(FORECAST_ENDPOINT)
        append("?latitude=").append(place.latitude)
        append("&longitude=").append(place.longitude)
        append("&timezone=auto")
        // Oggi piu' sette giorni: la striscia della settimana.
        append("&forecast_days=8")
        // Ieri, per "3 gradi piu' di ieri"; `toForecast` lo stacca dalla settimana.
        append("&past_days=1")
        append("&wind_speed_unit=ms")
        modelsQueryValue()?.let { append("&models=").append(it) }
        append("&current=").append(CURRENT_VARS)
        append("&daily=").append(DAILY_VARS)
        append("&hourly=").append(HOURLY_VARS)
    }

    /**
     * Il modello da chiedere. AUTO lascia `best_match`, che sceglie per la
     * posizione e da' sempre i giorni completi; ICON-2I e' piu' preciso in
     * Italia ma copre solo ~3 giorni, quindi lo si sceglie a mano.
     */
    private fun modelsQueryValue(): String? =
        if (model != WeatherModel.AUTO) model.apiValue else null

    companion object {
        const val FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast"
        const val GEOCODING_ENDPOINT = "https://geocoding-api.open-meteo.com/v1/search"

        const val CURRENT_VARS =
            "temperature_2m,relative_humidity_2m,apparent_temperature,dew_point_2m," +
                "precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,is_day"

        /** Le grandezze orarie: servono ai grafici di ogni ora, non solo di adesso. */
        const val HOURLY_VARS =
            "temperature_2m,apparent_temperature,weather_code,precipitation," +
                "precipitation_probability,is_day," +
                "relative_humidity_2m,dew_point_2m,wind_speed_10m,wind_gusts_10m," +
                "wind_direction_10m,uv_index,cloud_cover,cloud_cover_low,cloud_cover_mid,cloud_cover_high," +
                "pressure_msl,visibility," +
                "rain,snowfall,freezing_level_height,snow_depth"

        const val DAILY_VARS =
            "weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max," +
                "apparent_temperature_min,precipitation_sum,precipitation_probability_max," +
                "wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant,uv_index_max," +
                "relative_humidity_2m_mean,dew_point_2m_mean,precipitation_hours," +
                "rain_sum,snowfall_sum,sunshine_duration,sunrise,sunset"

        /** Ricerca di localita' per nome, sulla geocodifica di Open-Meteo (senza chiave). */
        suspend fun search(query: String): Result<List<Place>> = withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = query.trim()
                if (trimmed.length < 2) return@runCatching emptyList()
                val url = buildString {
                    append(GEOCODING_ENDPOINT)
                    append("?name=").append(URLEncoder.encode(trimmed, "UTF-8"))
                    // I nomi dei posti nella lingua dell'app: "Londra" o "London".
                    append("&count=8&language=").append(tr("it", "en", "de", "fr", "es")).append("&format=json")
                }
                // Otto secondi: chi scrive in una casella aspetta meno volentieri.
                val body = httpGet(url, fonte = "la ricerca località", timeoutMs = 8_000)
                val parsed = lenientJson
                    .decodeFromString<GeocodingResponse>(body)
                parsed.results.map { hit ->
                    Place(
                        name = hit.name,
                        admin = hit.admin1,
                        country = hit.country,
                        latitude = hit.latitude,
                        longitude = hit.longitude,
                        countryCode = hit.countryCode,
                    )
                }
            }
        }
    }
}

/**
 * La barra mostra una giornata: le prime ventiquattro ore. La risposta intera
 * resta in `Forecast.allHours` per i grafici degli altri giorni.
 */
private const val HOURS_IN_DAY = 24

private fun <T> List<T>.at(index: Int): T? = getOrNull(index)

/**
 * Quanta parte del cielo si vede coperta. Le nubi basse e medie contano per
 * intero, le alte per un quarto (il sole le attraversa: cirri all'80% sono una
 * giornata di sole). Le quote si combinano come coperture indipendenti.
 * Senza le quote resta il totale.
 */
fun nuvolositaVisibile(totale: Int?, bassa: Int?, media: Int?, alta: Int?): Int? {
    if (bassa == null && media == null && alta == null) return totale
    fun libero(p: Int?, peso: Float) = 1f - (p ?: 0).coerceIn(0, 100) / 100f * peso
    val coperto = 1f - libero(bassa, 1f) * libero(media, 1f) * libero(alta, 0.25f)
    return (coperto * 100f).roundToInt()
}

/**
 * Il codice meteo di un giorno, rifatto dalle sue ore quando quello del
 * modello inganna. Il `weather_code` giornaliero di Open-Meteo e' il peggiore
 * della giornata: un'ora di instabilita' sotto il decimo di millimetro da'
 * "rovesci" a un giorno asciutto, e un'ora di nebbia o le nuvole della sera
 * fanno "nebbia" o "coperto" di un giorno di sole.
 *
 * - Con precipitazione vera (anche 0,1 mm) o un totale che manca, resta il
 *   codice del modello.
 * - Altrimenti decidono le ore di luce: nebbia solo se c'e' in almeno
 *   [ORE_DI_NEBBIA] ore, se no la nuvolosita' visibile media con le stesse
 *   soglie di `cielo` in Racconto.kt, cosi' il giorno e le sue ore non dicono
 *   due cieli diversi.
 * - Senza ore resta il codice del modello, o "coperto" se diceva pioggia.
 */
fun codiceDelGiorno(codice: Int?, precipitazione: Double?, ore: List<HourForecast>): Int? {
    val bagnato = Wmo.family(codice).isWet()
    if (bagnato && (precipitazione == null || precipitazione > 0.0)) return codice

    val diLuce = ore.filter { it.isDay }.ifEmpty { ore }
    if (diLuce.isEmpty()) return if (bagnato) 3 else codice

    val nebbia = diLuce.mapNotNull { h -> h.weatherCode?.takeIf { Wmo.family(it) == Wmo.Family.NEBBIA } }
    if (nebbia.size >= ORE_DI_NEBBIA) {
        return nebbia.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
    }

    val nuvole = diLuce.map { h ->
        h.cloudCover ?: when (Wmo.family(h.weatherCode)) {
            Wmo.Family.ASCIUTTO -> if (h.weatherCode == 1) 30 else 10
            Wmo.Family.NUVOLOSO -> if (h.weatherCode == 2) 60 else 90
            else -> 90
        }
    }.average()
    return when {
        nuvole < 20 -> 0
        nuvole < 50 -> 1
        nuvole < 85 -> 2
        else -> 3
    }
}

/** Ore di luce con la nebbia perche' un giorno si chiami "nebbia". */
const val ORE_DI_NEBBIA = 3

/**
 * Il codice di un'ora, corretto quando dice precipitazione e i millimetri di
 * quell'ora sono zero esatto: al suo posto il cielo delle nuvole (coperto,
 * molto o poco nuvoloso; coperto senza nuvolosita'), mai sereno.
 * Decide titolo, scena, barra delle ore e widget.
 */
fun codiceDellOra(codice: Int?, precipitazione: Double?, nuvolosita: Int?): Int? {
    val bagnato = Wmo.family(codice) in setOf(Wmo.Family.PIOGGIA, Wmo.Family.NEVE, Wmo.Family.TEMPORALE)
    if (!bagnato || precipitazione == null || precipitazione > 0.0) return codice
    return when {
        nuvolosita == null || nuvolosita >= 85 -> 3
        nuvolosita >= 40 -> 2
        else -> 1
    }
}

private fun String?.asDateTime(): LocalDateTime? =
    this?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

fun OpenMeteoResponse.toForecast(place: Place): Forecast {
    val d = daily
    val today = LocalDate.now()

    val allHours = hourly?.time?.mapIndexedNotNull { i, iso ->
        val at = iso.asDateTime() ?: return@mapIndexedNotNull null
        val nuvole = nuvolositaVisibile(
            totale = hourly.cloudCover.at(i),
            bassa = hourly.cloudCoverLow.at(i),
            media = hourly.cloudCoverMid.at(i),
            alta = hourly.cloudCoverHigh.at(i),
        )
        HourForecast(
            time = at,
            temperature = hourly.temperature.at(i),
            apparent = hourly.apparent.at(i),
            weatherCode = codiceDellOra(hourly.weatherCode.at(i), hourly.precipitation.at(i), nuvole),
            precipitation = hourly.precipitation.at(i),
            precipProbability = hourly.precipProbability.at(i),
            isDay = (hourly.isDay.at(i) ?: 1) == 1,
            humidity = hourly.humidity.at(i),
            dewPoint = hourly.dewPoint.at(i),
            windSpeed = hourly.windSpeed.at(i),
            windGusts = hourly.windGusts.at(i),
            windDirection = hourly.windDirection.at(i),
            uvIndex = hourly.uvIndex.at(i),
            cloudCover = nuvole,
            pressure = hourly.pressure.at(i),
            visibility = hourly.visibility.at(i),
            rain = hourly.rain.at(i),
            snowfall = hourly.snowfall.at(i),
            freezingLevel = hourly.freezingLevel.at(i),
            // Open-Meteo la da' in metri; qui si tiene in centimetri, come la neve che cade.
            snowDepth = hourly.snowDepth.at(i)?.let { it * 100.0 },
        )
    }.orEmpty()

    val days = d?.time?.mapIndexed { i, iso ->
        val date = runCatching { LocalDate.parse(iso) }.getOrDefault(today.plusDays(i.toLong()))
        DayForecast(
            date = date,
            label = if (date == today) tr("OGGI", "TODAY", "HEUTE", "AUJ.", "HOY") else date.dayOfWeek.italianShort(),
            weatherCode = codiceDelGiorno(
                codice = d.weatherCode.at(i),
                precipitazione = d.precipitationSum.at(i),
                ore = allHours.filter { it.time.toLocalDate() == date },
            ),
            tempMax = d.tempMax.at(i),
            tempMin = d.tempMin.at(i),
            apparentMax = d.apparentMax.at(i),
            apparentMin = d.apparentMin.at(i),
            humidityMean = d.humidityMean.at(i),
            dewPointMean = d.dewPointMean.at(i),
            precipitationSum = d.precipitationSum.at(i),
            precipProbability = d.precipProbability.at(i),
            precipHours = d.precipitationHours.at(i),
            windMax = d.windMax.at(i),
            gustMax = d.gustMax.at(i),
            windDirection = d.windDirection.at(i),
            uvMax = d.uvMax.at(i),
            rainSum = d.rainSum.at(i),
            snowfallSum = d.snowfallSum.at(i),
            sunshineSeconds = d.sunshineSeconds.at(i),
            sunrise = d.sunrise.at(i).asDateTime(),
            sunset = d.sunset.at(i).asDateTime(),
        )
    }.orEmpty()

    // La settimana comincia da oggi anche quando la risposta comincia da ieri:
    // tutto cio' che conta indici lo da' per scontato. "Oggi" e' quello del
    // posto (blocco `current`), non del telefono.
    val oggiLi = current?.time?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val staccato = oggiLi?.takeIf { oggi -> days.any { it.date == oggi } && days.first().date < oggi }
    val ieri = staccato?.let { oggi -> days.lastOrNull { it.date == oggi.minusDays(1) } }
    val giorni = staccato?.let { oggi -> days.filter { it.date >= oggi } } ?: days
    val ore = staccato?.let { oggi -> allHours.filter { it.time.toLocalDate() >= oggi } } ?: allHours

    return Forecast(
        hours = ore.take(HOURS_IN_DAY),
        allHours = ore,
        ieri = ieri,
        elevation = elevation,
        current = CurrentWeather(
            temperature = current?.temperature,
            apparent = current?.apparent,
            humidity = current?.humidity,
            dewPoint = current?.dewPoint,
            precipitation = current?.precipitation,
            // Adesso come le ore: le nuvole sono quelle dell'ora in corso.
            weatherCode = codiceDellOra(
                current?.weatherCode,
                current?.precipitation,
                current?.time?.take(13)?.let { h -> allHours.firstOrNull { it.time.toString().startsWith(h) }?.cloudCover },
            ),
            windSpeed = current?.windSpeed,
            windDirection = current?.windDirection,
            windGusts = current?.windGusts,
            isDay = (current?.isDay ?: 1) == 1,
        ),
        days = giorni,
        place = place,
        utcOffsetSeconds = utcOffsetSeconds ?: 0,
    )
}

// La sigla del giorno nella lingua dell'app (il nome e' rimasto per i chiamanti).
private fun DayOfWeek.italianShort(): String = when (this) {
    DayOfWeek.MONDAY -> tr("LUN", "MON", "MO", "LUN", "LUN")
    DayOfWeek.TUESDAY -> tr("MAR", "TUE", "DI", "MAR", "MAR")
    DayOfWeek.WEDNESDAY -> tr("MER", "WED", "MI", "MER", "MIÉ")
    DayOfWeek.THURSDAY -> tr("GIO", "THU", "DO", "JEU", "JUE")
    DayOfWeek.FRIDAY -> tr("VEN", "FRI", "FR", "VEN", "VIE")
    DayOfWeek.SATURDAY -> tr("SAB", "SAT", "SA", "SAM", "SÁB")
    DayOfWeek.SUNDAY -> tr("DOM", "SUN", "SO", "DIM", "DOM")
}

/**
 * Il lettore JSON della ricerca, costruito una volta sola: si chiama a ogni
 * lettera digitata. Piu' severo di quello della previsione.
 */
private val lenientJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}
