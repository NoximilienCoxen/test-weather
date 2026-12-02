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
 * Accesso a Open-Meteo con la sola HttpURLConnection della piattaforma.
 * Nessuna libreria di rete: la richiesta e' una sola e la risposta e' piccola.
 *
 * Le temperature arrivano sempre in gradi Celsius e la conversione avviene al
 * momento di scriverle. Chiedere i Fahrenheit all'API significherebbe rifare
 * l'intera richiesta per cambiare un'unita' di misura, cioe' restare fermi
 * davanti a una schermata vuota per una scelta che e' solo di scrittura.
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
     * La previsione insieme alla risposta grezza da cui e' stata letta.
     *
     * Per chi deve conservarla: i widget tengono l'ultima risposta buona su
     * disco e la rileggono con [parse] quando la rete non c'e' (vedi
     * `widget/WidgetForecast.kt`). Conservare il testo e non la [Forecast]
     * evita di dover serializzare il modello, e riletto passa dallo stesso
     * parser di una risposta fresca. Il testo si restituisce solo dopo averlo
     * letto: una risposta d'errore non diventa mai "l'ultima buona".
     */
    suspend fun loadWithBody(): Result<Pair<Forecast, String>> = withContext(Dispatchers.IO) {
        runCatching {
            // Una coordinata non finita non si concatena in un URL: `NaN` ci
            // finisce come testo, Open-Meteo lo rimanda indietro dentro il JSON
            // e il fallimento si presenta come un errore di lettura del
            // formato, dove non c'e' niente da capire. Meglio fermarsi qui, con
            // il nome di chi ha portato il numero. La sorgente vera si tura a
            // monte (vedi `DeviceLocation.describe`): questa e' la rete di
            // sicurezza per una localita' salvata quando la falla c'era ancora.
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
        if (dto.error == true) error(dto.reason ?: "Open-Meteo ha risposto con un errore")
        return dto.toForecast(place)
    }

    private fun buildUrl(): String = buildString {
        append(FORECAST_ENDPOINT)
        append("?latitude=").append(place.latitude)
        append("&longitude=").append(place.longitude)
        append("&timezone=auto")
        // Otto e non sette: la striscia della settimana in fondo alla schermata
        // principale mostra oggi piu' sette giorni. Open-Meteo arriva a sedici,
        // quindi l'ottavo non costa una richiesta in piu' ne' un endpoint
        // diverso - allunga soltanto la lista che gia' arriva.
        append("&forecast_days=8")
        // Ieri, per poter dire "3 gradi piu' di ieri": stessa richiesta, una
        // colonna in piu'. Chi legge la risposta lo stacca dalla settimana
        // (`toForecast`), che continua a cominciare da oggi.
        append("&past_days=1")
        append("&wind_speed_unit=ms")
        modelsQueryValue()?.let { append("&models=").append(it) }
        append("&current=").append(CURRENT_VARS)
        append("&daily=").append(DAILY_VARS)
        append("&hourly=").append(HOURLY_VARS)
    }

    /**
     * Quale modello passare all'API.
     *
     * Con AUTO si lascia `best_match` di Open-Meteo: sceglie lui il modello
     * piu' adatto per la posizione richiesta e garantisce sempre 7 giorni
     * completi nel blocco `daily`. ICON-2I (ARPAE/ItaliaMeteo) e' piu'
     * preciso per l'Italia nelle prime 72 ore, ma copre solo ~3 giorni nel
     * blocco `daily` — i giorni 4-7 tornano con tempMax/tempMin nulli e la
     * curva settimanale si interrompe a meta'. Per questo non viene piu'
     * forzato in automatico: chi lo vuole lo sceglie dalle impostazioni.
     */
    private fun modelsQueryValue(): String? =
        if (model != WeatherModel.AUTO) model.apiValue else null

    companion object {
        const val FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast"
        const val GEOCODING_ENDPOINT = "https://geocoding-api.open-meteo.com/v1/search"

        const val CURRENT_VARS =
            "temperature_2m,relative_humidity_2m,apparent_temperature,dew_point_2m," +
                "precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,is_day"

        /**
         * Le grandezze orarie.
         *
         * La seconda meta' dell'elenco e' quella che mancava, e non era una
         * dimenticanza innocua: senza vento orario il grafico del vento in
         * modalita' GIORNO usciva vuoto, e umidita', rugiada e UV venivano
         * presi dal blocco `current` - cioe' da adesso - e mostrati sotto
         * un'intestazione che dichiarava tutt'altra ora.
         *
         * Costano poco: la risposta e' colonnare, e sono numeri.
         */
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

        // **Qui stava `loadNorm`, la media storica degli ultimi dieci anni.**
        // Scriveva in `DayForecast.normTemp`, che non leggeva nessuno da quando
        // il grafico che la mostrava e' uscito dalla schermata. Costava dieci
        // richieste in fila all'archivio a ogni previsione, e la sua media
        // divideva per dieci anche quando dieci anni non avevano risposto.
        // Rimossa insieme a `ARCHIVE_ENDPOINT`, `NORM_YEARS`, `simpleHttpGet`,
        // `ArchiveResponse` e `ArchiveDailyDto`. Se torna, torna col grafico.

        /**
         * Ricerca di localita' per nome, sempre su Open-Meteo e sempre senza
         * chiave. Vive qui e non in una classe a parte perche' e' la stessa
         * fonte: separarle darebbe l'idea di due servizi diversi.
         */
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
                // Otto secondi e non dieci: qui si sta scrivendo in una
                // casella, e chi scrive aspetta meno volentieri di chi ha
                // appena aperto l'app.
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
                    )
                }
            }
        }
    }
}

/**
 * La barra racconta la giornata, non la settimana: l'API ne restituisce
 * centosessantotto, ma centosessantotto tratti in una barra sola sono
 * illeggibili.
 *
 * **Il taglio riguarda la barra, non la risposta.** Prima le altre
 * centoquarantaquattro venivano buttate via qui, e con loro qualunque
 * possibilita' di disegnare l'andamento orario di un giorno che non fosse
 * oggi: il dettaglio di mercoledi' non aveva niente da mostrare perche' il
 * repository aveva gia' deciso che non serviva a nessuno.
 */
private const val HOURS_IN_DAY = 24

private fun <T> List<T>.at(index: Int): T? = getOrNull(index)

/**
 * Quanta parte del cielo si vede coperta, non quanta ne conta il modello.
 *
 * **La nuvolosita' totale mette sullo stesso piano un velo di cirri e un
 * banco di strati.** Una giornata con cirri all'ottanta per cento e' una
 * giornata di sole, e la sala la dipingeva grigia sotto "Nuvole di passaggio"
 * mentre fuori splendeva: e' successo davvero. Le nubi basse e medie
 * contano per intero; le alte per un quarto, perche' il sole le attraversa.
 * Le quote si sommano come coperture indipendenti, che e' come le combina
 * il modello stesso: la probabilita' che un punto del cielo sia libero e' il
 * prodotto di quelle delle tre quote.
 *
 * Senza le quote - un modello che non le da' - resta il totale.
 */
fun nuvolositaVisibile(totale: Int?, bassa: Int?, media: Int?, alta: Int?): Int? {
    if (bassa == null && media == null && alta == null) return totale
    fun libero(p: Int?, peso: Float) = 1f - (p ?: 0).coerceIn(0, 100) / 100f * peso
    val coperto = 1f - libero(bassa, 1f) * libero(media, 1f) * libero(alta, 0.25f)
    return (coperto * 100f).roundToInt()
}

/**
 * Il codice di un giorno, corretto quando dice precipitazione e i millimetri
 * no.
 *
 * **Open-Meteo puo' dare "rovesci" a un giorno con zero millimetri.** Il 5
 * ottobre 2026 a Noceto la striscia mostrava le gocce su "oggi" mentre la sala
 * della pioggia diceva 0,0 mm e nessuna precipitazione attesa; nella cattura
 * della CI su Forli' il 6 ottobre aveva `weather_code` 80 con
 * `precipitation_sum` 0,0 e zero ore di precipitazione. Il codice giornaliero
 * e' il peggiore della giornata secondo il modello, e basta un'ora di
 * instabilita' sotto la soglia del decimo di millimetro per accenderlo.
 *
 * Solo con un totale **di zero esatto**: un decimo di millimetro e' una
 * pioviggine vera, e un totale che manca non autorizza a correggere niente.
 * Vale anche per i temporali: un temporale senza una goccia e' il caso piu'
 * raro, e l'avviso calcolato "Temporali" non deve accendersi su quello.
 *
 * **Lo stesso "peggiore della giornata" rovina anche i giorni asciutti.**
 * Parma, domenica 29 novembre 2026: le ore dicevano "Sereno" dalla
 * mezzanotte alle sei di sera, la striscia della settimana metteva su
 * domenica la nuvola con la nebbia e il riquadro scriveva "nebbia". Il
 * codice del giorno era 45, e nessuna ora visibile lo confermava; lo stesso
 * succede quando bastano le nuvole delle ultime ore della sera per fare
 * "coperto" di un giorno di sole.
 *
 * Quindi, quando il giorno e' asciutto (o lo e' diventato per la regola
 * sopra), il codice si rifa' dalle **ore di luce** di quel giorno, che sono
 * quelle a cui si pensa guardando l'icona di un giorno:
 * - nebbia solo se c'e' in almeno [ORE_DI_NEBBIA] di quelle ore: un'ora sola
 *   e' rumore del modello, tre sono una mattinata nel grigio;
 * - altrimenti il cielo della nuvolosita' visibile media, con le stesse
 *   soglie dei titoli delle ore (`cielo` in Racconto.kt), cosi' il giorno e le
 *   sue ore non possono dire due cieli diversi.
 *
 * Senza ore resta il codice del modello; se il modello diceva precipitazione
 * con zero millimetri, "coperto".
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
 * Il codice di un'ora (o di adesso), corretto quando dice precipitazione e i
 * millimetri di quell'ora sono zero esatto. E' [codiceDelGiorno] un gradino
 * piu' giu', e serviva per la stessa ragione.
 *
 * **Il caso vero**: Forli', 15 novembre 2026, ore 13. Sala I scriveva
 * "Rovescio di meta' pomeriggio - Pioggia in corso" e faceva piovere il cielo;
 * la sala della pioggia, alla stessa ora, "0,0 mm, probabilita' 18 %, nessuna
 * precipitazione nelle prossime dodici ore". Le due leggevano due grandezze
 * diverse della stessa risposta: il `weather_code` dell'ora (rovesci) e la sua
 * `precipitation` (zero). Il codice giornaliero era gia' corretto dal 6
 * ottobre; quello orario no, ed e' lui che decidono titolo, scena, barra delle
 * ore e widget.
 *
 * Solo con zero esatto, come per il giorno: un decimo di millimetro e' una
 * pioggerella vera, e un valore che manca non autorizza a correggere. Al posto
 * del codice va il cielo che le nuvole dicono: coperto, molto nuvoloso o
 * poco nuvoloso; senza nuvolosita', coperto. Mai sereno: un modello che
 * vedeva instabilita' non vedeva un cielo limpido.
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

    // **La settimana comincia da oggi, anche quando la risposta comincia da
    // ieri.** Tutto cio' che conta indici - l'ora scelta, il giorno toccato, i
    // widget - da' per scontato che il primo giorno sia oggi e la prima ora la
    // sua mezzanotte. "Oggi" e' quello della localita', letto dal blocco
    // `current`, non quello del telefono: a Tokyo e' gia' domani. Una scorta
    // vecchia, salvata prima di `past_days`, non ha niente da staccare e passa
    // com'e'.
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

// Il nome e' rimasto `italianShort` per non spostare i chiamanti: adesso dice
// la sigla nella lingua dell'app (CONTESTO §49).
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
 * Il lettore JSON delle due chiamate accessorie, costruito una volta sola.
 *
 * Costruire un `Json` non e' gratis - il compilatore stesso lo segnala - e
 * questo veniva rifatto a ogni ricerca di localita' e a ogni richiesta della
 * norma storica, cioe' proprio dove si digita una lettera per volta.
 *
 * E' separato da quello dell'istanza (`json`, piu' permissivo) apposta: quello
 * legge la previsione, che ha campi nulli e valori da correggere; questi due
 * leggono risposte semplici e non hanno bisogno delle stesse concessioni.
 */
private val lenientJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}
