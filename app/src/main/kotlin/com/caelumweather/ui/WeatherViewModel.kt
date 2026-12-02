package com.caelumweather.ui

import com.caelumweather.lingua.tr
import com.caelumweather.notifiche.AllerteUfficialiWorker
import com.caelumweather.notifiche.PioggiaInArrivoWorker
import com.caelumweather.notifiche.RiepilogoMattinoWorker
import com.caelumweather.notifiche.SogliePersonaliWorker
import com.caelumweather.prefs.SogliePersonali
import com.caelumweather.prefs.TipoSoglia
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.caelumweather.data.LimiteRichieste
import com.caelumweather.data.PrevisioneCondivisa
import com.caelumweather.data.AirQuality
import com.caelumweather.data.AirQualityRepository
import com.caelumweather.data.Mare
import com.caelumweather.data.MareRepository
import com.caelumweather.data.StoricoRepository
import com.caelumweather.data.AlertKind
import com.caelumweather.data.AlertLevel
import com.caelumweather.data.DeviceLocation
import com.caelumweather.data.Forecast
import com.caelumweather.data.GiornoPolline
import com.caelumweather.data.HourForecast
import com.caelumweather.data.Place
import com.caelumweather.data.ScortaPrevisioni
import com.caelumweather.data.StatoAllerteUfficiali
import com.caelumweather.data.SunClock
import com.caelumweather.data.TipoPolline
import com.caelumweather.data.WeatherAlert
import com.caelumweather.data.WeatherAlertsRepository
import com.caelumweather.data.WeatherModel
import com.caelumweather.data.WeatherRepository
import com.caelumweather.data.Wmo
import com.caelumweather.data.derivedAlerts
import com.caelumweather.data.key
import com.caelumweather.data.mergeAlerts
import com.caelumweather.data.riportataAOggi
import com.caelumweather.prefs.AlertToggleKind
import com.caelumweather.prefs.AlertToggles
import com.caelumweather.data.SoglieAvvisi
import com.caelumweather.prefs.CaptionStyle
import com.caelumweather.prefs.CardTheme
import com.caelumweather.prefs.SalaWindUnit
import com.caelumweather.prefs.SettingsPrefs
import com.caelumweather.prefs.TempUnit
import com.caelumweather.ui.sala.SalaRoom
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

/**
 * Il guasto, detto a chi guarda lo schermo: `state.error` finisce
 * nell'interfaccia, quindi niente messaggi di eccezione (una volta erano righe
 * di JSON con le coordinate). Tre categorie: la rete, il servizio, il resto.
 * Il dettaglio vero va nel log.
 */
internal fun failureMessage(failure: Throwable): String = when (failure) {
    // Troppe richieste al servizio: la rete c'e', il servizio chiede di aspettare.
    is LimiteRichieste -> tr("Servizio meteo occupato, riprovo più tardi", "Weather service busy, will retry later", "Wetterdienst ausgelastet, später erneut", "Service météo saturé, nouvel essai plus tard", "Servicio meteorológico saturado, se reintentará más tarde")
    // Formato illeggibile: la risposta e' arrivata, ma non e' quello che
    // dichiara di essere. Non c'e' niente che chi guarda possa fare.
    is SerializationException -> tr("Il servizio meteo ha risposto male", "The weather service sent a bad answer", "Der Wetterdienst hat fehlerhaft geantwortet", "Le service météo a mal répondu", "El servicio meteorológico respondió mal")
    // Tutto cio' che non e' arrivato: host irrisolto, connessione rifiutata,
    // tempo scaduto, TLS. Sono tutte IOException, e per chi guarda sono la
    // stessa cosa.
    is IOException -> tr("Rete non raggiungibile", "Network unreachable", "Netz nicht erreichbar", "Réseau injoignable", "Red no disponible")
    else -> tr("Previsione non disponibile", "Forecast unavailable", "Vorhersage nicht verfügbar", "Prévision indisponible", "Previsión no disponible")
}

/**
 * Oltre quest'eta' la previsione in scena si dichiara vecchia (vedi
 * `UiState.previsioneVecchia`). Un'ora: la ricarica automatica ne aspetta
 * venti, quindi con la rete non si arriva mai qui; ci si arriva senza.
 */
internal val VECCHIA_DOPO: Duration = Duration.ofMinutes(60)

data class UiState(
    /**
     * Perche' non c'e' una previsione, detto a chi guarda: solo testo uscito da
     * [failureMessage], mostrato cosi' com'e'.
     */
    val error: String? = null,
    /** L'ultimo errore era un rifiuto per troppe richieste, non la rete. */
    val servizioOccupato: Boolean = false,
    val forecast: Forecast? = null,
    /**
     * La qualita' dell'aria adesso, o nulla se non e' (ancora) arrivata.
     *
     * Sta su un altro host e arriva per conto suo, dopo la previsione: e' un
     * arricchimento, non un dato senza il quale la schermata non ha senso.
     * `AirQualityRepository` esisteva gia' e finora lo interrogava soltanto un
     * widget - in app quei numeri non si vedevano da nessuna parte.
     */
    val air: AirQuality? = null,
    /** Vero quando l'ultima richiesta di qualita' dell'aria non e' riuscita. */
    val airUnavailable: Boolean = false,
    /**
     * Il mare davanti alla localita'; nullo dove non c'e' (o finche' non
     * arriva). Come l'aria, appartiene al posto da cui viene.
     */
    val mare: Mare? = null,
    /**
     * La pioggia a quarti d'ora per le prossime due ore e mezza (Open-Meteo
     * `minutely_15`), e l'ora di adesso nel fuso della localita': la legge
     * la riga "prossima ora" di Oggi. Vuota finche' non arriva, e per sempre
     * se non arriva: allora la riga non compare.
     */
    val quarti: List<com.caelumweather.data.QuartoDOra> = emptyList(),
    val quartiAdesso: java.time.LocalDateTime? = null,
    /**
     * Com'era questo giorno un anno fa, dall'archivio. Nullo finche' non
     * arriva, e per sempre se non arriva: la riga allora non compare.
     */
    val unAnnoFa: com.caelumweather.data.GiornoStorico? = null,
    /**
     * Le allerte in corso per la localita' mostrata, la piu' grave per prima.
     *
     * Come [air], sono un arricchimento che arriva dopo la previsione e per
     * conto suo. A differenza di [air] hanno due sorgenti: i bollettini
     * ufficiali di MeteoAlarm dove ci sono, e le soglie calcolate sui dati gia'
     * scaricati dove non ci sono. Quale delle due lo dice ogni allerta con il
     * proprio `official`, perche' il peso delle due affermazioni e' diverso.
     */
    val alerts: List<WeatherAlert> = emptyList(),
    /**
     * Se le allerte ufficiali sono state davvero controllate: senza, una
     * richiesta fallita e una giornata tranquilla si mostravano uguali.
     */
    val statoUfficiali: StatoAllerteUfficiali = StatoAllerteUfficiali.IN_ATTESA,
    /**
     * Allerta imposta dall'esterno, solo per la verifica automatica.
     *
     * Sta accanto a [forcedWeatherCode] e si applica in lettura, come lui:
     * scriverla dentro [alerts] non sarebbe bastato, perche' il primo
     * caricamento che arriva sovrascrive quella lista con le allerte vere e lo
     * scatto uscirebbe senza fascia. Al lettore serve che resti finche' l'app
     * e' viva.
     */
    val forcedAlert: WeatherAlert? = null,
    /** Indice del giorno selezionato nella striscia in fondo. 0 = oggi. */
    val selectedDay: Int = 0,
    /** Indice dell'ora mostrata dalla schermata principale. */
    val selectedHour: Int = 0,
    /**
     * Codice meteo imposto dall'esterno, solo per la verifica automatica.
     * Nullo in uso normale: la schermata usa quello dell'ora scelta.
     */
    val forcedWeatherCode: Int? = null,
    /**
     * Nuvolosita' oraria imposta, in percentuale, solo per la verifica
     * automatica (`EXTRA_CLOUDS`). Il codice decide le parole, la nuvolosita' il
     * cielo: per fotografare il cielo serve imporre questa. Nulla in uso normale.
     */
    val forcedCloudCover: Int? = null,
    /**
     * Il livello del polline imposto dalla cattura (`--ei polline`), da 0 a 4:
     * vale per oggi e per i due giorni dopo, e per tutte e tre le famiglie.
     * Serve a fotografare la sezione e le particelle nel cielo anche fuori
     * stagione, quando il dato vero e' tutto zero.
     */
    val forcedPolline: Int? = null,
    /** L'altezza dell'onda imposta dalla cattura, in centimetri: vedi [mareMostrato]. */
    val forcedMare: Int? = null,
    /**
     * Vero quando un aggancio di cattura e' stato applicato: le transizioni si
     * compiono all'istante invece di passare per le molle, cosi' gli scatti
     * non dipendono da un `sleep`. Solo sotto `BuildConfig.AGGANCI_CATTURA`.
     */
    val animazioniIstantanee: Boolean = false,
    /**
     * Lo chiede chi guarda, dalle impostazioni: Sala I smette di muoversi in
     * permanenza e le vibrazioni tacciono.
     *
     * Esiste perche' le stelle, gli uccelli e la pioggia sono un'eccezione
     * dichiarata alla regola dei zero fotogrammi a schermo fermo: finche' la
     * prima sala e' in vista, un orologio gira. Dichiararla senza lasciare una
     * via d'uscita sarebbe stato dichiararla a meta'.
     */
    val animazioniRidotte: Boolean = false,
    /** L'accento preso dai colori del telefono: vedi `SalaPalette.conTelefono`. */
    val coloriTelefono: Boolean = false,
    /** I widget col tema del telefono (Material You): vedi `Settings.widgetColoriTelefono`. */
    val widgetColoriTelefono: Boolean = true,
    /** Le schede a tutta larghezza, senza la colonna delle sale. */
    val schedeLarghe: Boolean = true,
    /**
     * Se la guida all'uso e' gia' stata vista. Vero finche' le impostazioni
     * non sono lette: meglio non mostrarla un fotogramma che mostrarla a chi
     * l'ha gia' chiusa.
     */
    val guidaVista: Boolean = true,
    /** La guida richiesta a mano, dalle impostazioni o dalla cattura. */
    val guidaAperta: Boolean = false,
    /** Le notifiche di pioggia e grandine in arrivo. */
    val notifichePioggia: Boolean = true,
    /** Le notifiche delle allerte ufficiali arancioni e rosse. */
    val notificheAllerte: Boolean = true,
    /** Il riepilogo del mattino, e a che ora (minuti dalla mezzanotte). */
    val riepilogoMattino: Boolean = false,
    val oraRiepilogo: Int = RiepilogoMattinoWorker.ORA_PREDEFINITA,
    val avvisoOmbrello: Boolean = false,
    val oraOmbrello: Int = com.caelumweather.notifiche.OmbrelloWorker.ORA_PREDEFINITA,
    val avvisoCambioPrevisione: Boolean = false,
    /** Se il permesso delle notifiche e' gia' stato chiesto una volta. */
    val permessoNotificheChiesto: Boolean = true,
    /** Gli avvisi personali a soglia: gelo, caldo, vento forte. */
    val soglie: SogliePersonali = SogliePersonali(),
    /**
     * La citta' salvata nell'app, quando se ne sta guardando un'altra da un
     * widget; nulla altrimenti. Vedi [WeatherViewModel.visita].
     */
    val casa: Place? = null,
    val place: Place = Place.FORLI,
    val unit: TempUnit = TempUnit.CELSIUS,
    /** Motore numerico scelto per la previsione. */
    val model: WeatherModel = WeatherModel.AUTO,
    /** Localita' salvate a parte dalla scelta corrente. */
    val favorites: List<Place> = emptyList(),
    /** Vero quando il posto lo decide il telefono invece di una scelta a mano. */
    val followsLocation: Boolean = false,
    /** Vero mentre si sta chiedendo dove siamo. */
    val locating: Boolean = false,
    /**
     * Vero quando l'ultimo tentativo non ha prodotto un posto: permesso
     * negato, o nessun rilevamento in tempo utile. Non e' un errore, e'
     * una risposta: si resta dove si era e lo si dice, senza riprovare da soli.
     */
    val locationUnavailable: Boolean = false,
    /**
     * Falso finche' il benvenuto non ha fatto il suo lavoro: e' la schermata
     * che chiede dove sei, e prima non c'era nessun momento in cui l'app lo
     * chiedesse. Chi non entrava nelle impostazioni restava per sempre
     * sull'ultima localita' impostata senza sapere che ce n'era un'altra.
     */
    val welcomed: Boolean = true,
    val settingsOpen: Boolean = false,
    val query: String = "",
    val searching: Boolean = false,
    val results: List<Place> = emptyList(),
    val searchError: String? = null,

    // ── Sala ─────────────────────────────────────────────────────────────
    /** In quale sala si e', per il carosello verticale di Sala. */
    val room: SalaRoom = SalaRoom.OGGI,
    /**
     * La sala chiesta da fuori (`--ei sezione`) finche' il carosello non ci e'
     * arrivato. In un campo suo e non in [room], che il carosello riscrive a
     * ogni pagina posata e cancellerebbe la richiesta.
     */
    val roomRequest: SalaRoom? = null,
    /** L'interruttore Carta di Sala: Auto segue l'ora, gli altri due forzano. */
    val cardTheme: CardTheme = CardTheme.AUTO,
    val windUnit: SalaWindUnit = SalaWindUnit.KMH,
    val captionStyle: CaptionStyle = CaptionStyle.COMPLETE,
    val alertToggles: AlertToggles = AlertToggles(),
    /** Vero mentre e' aperta la schermata "Le località". */
    val locationsOpen: Boolean = false,
    /**
     * Vero mentre sono aperte le note legali.
     *
     * Come [locationsOpen] si apre dalle impostazioni, e come lei vive in
     * un campo suo: due pannelli a schermo pieno che non si sovrappongono mai,
     * ma che l'indietro deve chiudere nell'ordine giusto.
     */
    val legaliOpen: Boolean = false,
    /**
     * Vero mentre e' aperto il bollettino degli avvisi: ogni avviso per
     * intero, con descrizione, istruzioni e fonte. Si apre toccando la
     * pastiglia degli avvisi in alto.
     */
    val bollettinoAperto: Boolean = false,
    /**
     * Vero mentre gira una ricarica chiesta col dito, trascinando in giu' la
     * prima sala. Tiene acceso l'indicatore finche' la risposta arriva o
     * l'ultimo tentativo fallisce; le ricariche partite da sole (apertura,
     * ritorno in primo piano) non lo accendono.
     */
    val aggiornandoAMano: Boolean = false,
    /**
     * Il meteo attuale delle localita' salvate, per la loro iconcina in "Le
     * località". Manca finche' non e' stato chiesto: quella riga resta
     * muta invece di mostrare un simbolo inventato.
     */
    val favoritesWeather: Map<String, com.caelumweather.data.CurrentWeather> = emptyMap(),
    /** Le previsioni intere delle salvate, per il confronto fianco a fianco. */
    val favoritesForecast: Map<String, Forecast> = emptyMap(),
    /**
     * Il mare delle salvate, per la riga del confronto. Chiave presente e
     * valore nullo = "qui non c'e' mare", chiave assente = non ancora chiesto:
     * sono due risposte diverse e la colonna le scrive diverse.
     */
    val favoritesMare: Map<String, Mare?> = emptyMap(),
    /** Il confronto fra le salvate, aperto da "Le località". */
    val confrontoOpen: Boolean = false,
) {
    // ── Lo stato derivato ──────────────────────────────────────────────
    //
    // Calcolato una volta per stato e non a ogni lettura: le schermate lo
    // leggono una dozzina di volte per fotogramma, e trascinando la barra delle
    // ore ogni fotogramma pagava le scansioni delle 168 ore. `UiState` e'
    // immutabile, quindi la memoria non invecchia; nel corpo della classe resta
    // fuori da `equals`/`copy`. `NONE` perche' legge solo la composizione.
    // `nowIndex` resta un `get()`: vedi la sua nota.

    /**
     * Le allerte da mettere in scena: quella imposta se c'e', se no le vere.
     *
     * Le schermate leggono questa e non [alerts], cosi' l'aggancio di
     * verifica non ha bisogno che nessuno se ne ricordi.
     */
    val shownAlerts: List<WeatherAlert>
        get() = forcedAlert?.let { listOf(it) } ?: alerts

    /** Il polline da mostrare: quello vero, o quello imposto da [forcedPolline]. */
    /**
     * Il mare da mostrare all'ora scelta: quello imposto dalla cattura, o
     * quello vero. Imposto in lettura, come il polline: la localita' della
     * cattura e' Forli', che il mare non lo vede.
     */
    val mareMostrato: com.caelumweather.data.OraMare?
        get() {
            val quando = (detailHour ?: hour)?.time
            forcedMare?.let { centimetri ->
                return com.caelumweather.data.OraMare(
                    time = quando ?: LocalDateTime.now(),
                    onda = centimetri / 100.0,
                    direzione = 135.0,
                    periodo = 6.0,
                    acqua = 19.0,
                )
            }
            return mare?.alle(quando)
        }

    val pollineMostrato: List<GiornoPolline>
        get() = forcedPolline?.let { livello ->
            val oggi = java.time.LocalDate.now()
            List(3) { d -> GiornoPolline(oggi.plusDays(d.toLong()), TipoPolline.entries.associateWith { livello }) }
        } ?: air?.polline.orEmpty()

    val hours: List<HourForecast> get() = forecast?.hours.orEmpty()

    val hour: HourForecast? get() = hours.getOrNull(selectedHour)

    /**
     * L'ora da mostrare nel dettaglio: quella scelta, ma sul giorno scelto.
     *
     * [hours] copre solo oggi e [selectedHour] conta su quella lista, quindi
     * con un giorno diverso da oggi il dettaglio mostrava i valori di oggi
     * sotto un'intestazione che annunciava un altro giorno. Qui si va a
     * prendere la stessa ora sul giorno giusto; nulla se quel giorno non ha
     * quell'ora, che e' meglio di un numero preso altrove.
     */
    val detailHour: HourForecast? by lazy(LazyThreadSafetyMode.NONE) {
        val current = forecast
        when {
            current == null -> null
            selectedDay == 0 -> hour
            else -> {
                val date = current.days.getOrNull(selectedDay)?.date
                val clock = hour?.time?.hour
                when {
                    date == null -> hour
                    clock == null -> null
                    else -> current.hourOn(date, clock)
                }
            }
        }
    }

    /** Il giorno aperto dal dettaglio, dentro i limiti di cio' che esiste. */
    val detailDay: com.caelumweather.data.DayForecast?
        by lazy(LazyThreadSafetyMode.NONE) { forecast?.days?.getOrNull(selectedDay) }

    /**
     * Le ore del giorno mostrato, non quelle di oggi. Puo' tornare vuota per un
     * giorno che esiste (i modelli a corto raggio si fermano a ~72 ore): chi la
     * legge lo dichiara invece di disegnare una giornata piatta.
     */
    val shownHours: List<com.caelumweather.data.HourForecast>
        by lazy(LazyThreadSafetyMode.NONE) {
            detailDay?.date?.let { forecast?.hoursOf(it) }.orEmpty()
        }

    /**
     * L'ora vera nella localita' mostrata, come indice nella barra. Resta un
     * `get()`: congelata per stato, l'ora corrente smetterebbe di avanzare e
     * "torna a ora" offrirebbe un'ora passata (trappola #7).
     */
    val nowIndex: Int
        get() {
            val current = forecast ?: return 0
            val hours = current.hours
            if (hours.isEmpty()) return 0
            // Le ore sono contigue e a passo di un'ora: l'indice e' una
            // sottrazione, non una ricerca. Scorrerle tutte costava una
            // `Duration` allocata per ognuna, e questa proprieta' viene letta
            // piu' volte a ogni ricomposizione della schermata - cioe' a ogni
            // ora scorsa sulla barra.
            val minutes = Duration.between(hours.first().time, current.nowThere()).toMinutes()
            return Math.floorDiv(minutes + 30L, 60L).toInt().coerceIn(0, hours.lastIndex)
        }

    /**
     * Da quando il dato in mano e' quello che e'.
     *
     * Nullo finche' non ne esiste uno. Serve a dire in alto quanto e' vecchio:
     * un'app meteo che mostra ieri sera con la stessa faccia di adesso e'
     * peggio di un'app che ammette di non sapere.
     */
    val fetchedAt: LocalDateTime? get() = forecast?.fetchedAt

    /**
     * Vero quando la previsione in scena non e' di adesso: l'ultima richiesta
     * non e' arrivata, o quella in mano viene dalla scorta su disco. La legge la
     * pastiglia sotto l'intestazione. Si guarda anche l'eta', non solo l'errore,
     * che arriva solo dopo l'ultimo tentativo.
     */
    val previsioneVecchia: Boolean
        get() {
            val quando = fetchedAt ?: return false
            return error != null || Duration.between(quando, LocalDateTime.now()) > VECCHIA_DOPO
        }

    /**
     * Quanto e' alto il sole all'ora scelta.
     *
     * E' il valore da cui discende tutto il cielo: colore del fondo, giallo o
     * rosso del sole, comparsa della luna. Uno solo, cosi' si puo' animare fra
     * un'ora e l'altra senza che le tre cose si contraddicano a meta' strada.
     */
    val skyAltitude: Float by lazy(LazyThreadSafetyMode.NONE) {
        val moment = hour?.time
        if (moment == null) {
            0.62f
        } else {
            val day = forecast?.dayOf(moment)
            SunClock.altitude(
                moment = moment,
                sunrise = day?.sunrise,
                sunset = day?.sunset,
                fallbackIsDay = hour?.isDay ?: true,
            )
        }
    }

    /**
     * A che punto del viaggio sta l'astro, da quando sorge a quando tramonta.
     *
     * Serve accanto all'altezza e non al posto suo: l'altezza dice quanto e'
     * alto, questa da che parte sta andando. Con la sola altezza il sole
     * salirebbe e ridiscenderebbe dallo stesso lato, perche' alle otto e alle
     * sedici vale lo stesso numero.
     */
    val skyJourney: Float by lazy(LazyThreadSafetyMode.NONE) {
        val moment = hour?.time
        if (moment == null) {
            0.5f
        } else {
            val day = forecast?.dayOf(moment)
            SunClock.journey(moment, day?.sunrise, day?.sunset)
        }
    }

    /**
     * Se l'ora scelta guarda verso il mattino o verso la sera.
     *
     * Alba e tramonto hanno la stessa altezza del sole e colori diversi: uno e'
     * rosa e freddo, l'altro arancio e caldo. Senza questo valore il cielo non
     * ha modo di sapere quale dei due sta dipingendo.
     */
    val skyEvening: Float by lazy(LazyThreadSafetyMode.NONE) {
        val moment = hour?.time
        if (moment == null) {
            0.5f
        } else {
            val day = forecast?.dayOf(moment)
            SunClock.eveningness(moment, day?.sunrise, day?.sunset)
        }
    }

    /**
     * Quanto e' coperto il cielo all'ora scelta, per il fondo. Legge
     * [forcedWeatherCode] per primo, come la scena, se no lo scatto del coperto
     * avrebbe la nuvola giusta sopra un cielo azzurro.
     */
    val skyCloudiness: Float
        get() = Wmo.cloudiness(forcedWeatherCode ?: hour?.weatherCode)
}

class WeatherViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = SettingsPrefs(app)

    private var loading: Job? = null
    private var searchJob: Job? = null
    private var locating: Job? = null

    /**
     * Ora richiesta prima che i dati arrivino. Serve alla verifica automatica:
     * l'intent puo' chiedere un'ora precisa mentre la lista e' ancora vuota, e
     * senza ricordarla la richiesta andrebbe persa.
     */
    private var pendingHour: Int? = null

    /**
     * Giorno da mostrare nel dettaglio, chiesto prima che i dati arrivino.
     *
     * Stessa ragione di [pendingHour]: l'intent arriva all'avvio, la previsione
     * qualche secondo dopo, e `selectDay` senza dati stringerebbe l'indice a
     * zero - mostrerebbe sempre oggi, qualunque giorno si sia chiesto.
     */
    private var pendingDay: Int? = null

    /** Vero da quando la posizione e' stata chiesta all'avvio: una volta basta. */
    private var started = false

    /**
     * Vero quando l'aggancio di verifica ha chiesto di rivedere il benvenuto.
     *
     * Una bandiera a parte e non un valore mescolato a quello delle preferenze:
     * queste emettono a ogni cambiamento, anche di tutt'altro, e una condizione
     * che le intreccia rimetterebbe il benvenuto davanti a chi lo ha appena
     * chiuso solo perche' nel frattempo ha cambiato unita' di misura.
     */
    private var welcomeForced = false

    /**
     * La citta' di un widget toccato, mostrata senza salvarla. Le preferenze
     * continuano a emettere la citta' dell'app, e finche' questa e' piena
     * vince lei: vedi [visita].
     */
    private var visitata: Place? = null

    /** L'ultima citta' letta dalle preferenze: dove si torna dopo una visita. */
    private var salvata: Place? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            prefs.settings.collect { settings ->
                val current = _state.value
                salvata = settings.place
                val mostrata = visitata ?: settings.place
                val moved = current.place != mostrata
                val modelChanged = current.model != settings.model
                val firstRead = !started
                started = true
                _state.update {
                    it.copy(
                        place = mostrata,
                        casa = if (visitata != null) settings.place else null,
                        unit = settings.unit,
                        model = settings.model,
                        favorites = settings.favorites,
                        followsLocation = settings.followsLocation,
                        welcomed = settings.welcomed && !welcomeForced,
                        cardTheme = settings.cardTheme,
                        windUnit = settings.windUnit,
                        captionStyle = settings.captionStyle,
                        alertToggles = settings.alertToggles,
                        animazioniRidotte = settings.animazioniRidotte,
                        coloriTelefono = settings.coloriTelefono,
                        widgetColoriTelefono = settings.widgetColoriTelefono,
                        schedeLarghe = settings.schedeLarghe,
                        guidaVista = settings.guidaVista,
                        notifichePioggia = settings.notifichePioggia,
                        notificheAllerte = settings.notificheAllerte,
                        riepilogoMattino = settings.riepilogoMattino,
                        oraRiepilogo = settings.oraRiepilogo,
                        avvisoOmbrello = settings.avvisoOmbrello,
                        oraOmbrello = settings.oraOmbrello,
                        avvisoCambioPrevisione = settings.avvisoCambioPrevisione,
                        permessoNotificheChiesto = settings.permessoNotificheChiesto,
                        soglie = settings.soglie,
                    )
                }
                // Cambiare unita' non deve costare una richiesta: la conversione
                // e' solo scrittura. Cambiare posto o modello invece cambia
                // tutto, perche' i numeri arrivano da un motore diverso.
                if (moved || modelChanged || current.forecast == null) refresh()

                // All'avvio, se il posto lo decide il telefono, lo si richiede
                // una volta. Il posto salvato resta valido nel frattempo: la
                // schermata ha subito qualcosa da mostrare invece di aspettare
                // un satellite davanti al vuoto.
                if (firstRead && settings.followsLocation) locate(explicit = false)
            }
        }
    }

    /**
     * Ricarica con ritentativi a intervallo crescente.
     *
     * Senza, bastava aprire l'app in un momento di rete assente per restare
     * bloccati sui trattini finche' non la si chiudeva: la richiesta partiva una
     * volta sola e nessuno la ritentava. Capita davvero, all'avvio del telefono
     * o uscendo da una galleria.
     */
    fun refresh(forzata: Boolean = false) {
        _state.update { it.copy(error = null, servizioOccupato = false) }
        loading?.cancel()
        val place = _state.value.place
        val model = _state.value.model
        val altroPosto = _state.value.forecast?.place?.key != place.key
        // L'aria misurata appartiene al posto da cui viene: tenerla mentre si
        // carica un'altra citta' vorrebbe dire attribuire a Bergen le polveri
        // di Forli' per il tempo di una richiesta.
        if (altroPosto) {
            // Le allerte seguono la stessa regola dell'aria, e per un motivo
            // piu' serio: un'allerta rossa lasciata in scena mentre si carica
            // un'altra citta' dice a chi guarda che il pericolo e' dove si
            // trova lui.
            _state.update {
                it.copy(
                    air = null,
                    airUnavailable = false,
                    mare = null,
                    quarti = emptyList(),
                    quartiAdesso = null,
                    unAnnoFa = null,
                    alerts = emptyList(),
                    statoUfficiali = StatoAllerteUfficiali.IN_ATTESA,
                    // Un fotogramma e' una fotografia di un posto, e
                    // vale ancora meno dell'aria fuori da quello: la
                )
            }
        }
        loading = viewModelScope.launch {
            // Prima la scorta, poi la rete: senza rete l'app apre sull'ultima
            // previsione buona invece che sui trattini. Le allerte ufficiali non
            // si conservano (un bollettino di ieri non e' in corso): si calcolano
            // solo le soglie.
            if (altroPosto) {
                leggiScorta(place, model)?.let { conservata ->
                    mettiInScena(conservata)
                    _state.update { it.copy(alerts = derivedAlerts(conservata, SoglieAvvisi.da(_state.value.soglie)).filter { a -> permessa(a) }) }
                }
            }
            var wait = FIRST_RETRY_MS
            val base = getApplication<Application>().noBackupFilesDir
            repeat(MAX_ATTEMPTS) { attempt ->
                // La scorta recente vale come una risposta (la scrive anche
                // il widget); il tiro per aggiornare chiede sempre alla rete.
                val outcome = PrevisioneCondivisa.carica(
                    base,
                    place,
                    model,
                    maxMinuti = if (forzata) 0 else PrevisioneCondivisa.FRESCA_MINUTI,
                )
                outcome
                    .onSuccess { (forecast, _) ->
                        // L'unico log dell'app, e non serve a chi sviluppa:
                        // serve alla cattura in CI, che finora aspettava a
                        // tempo che i dati arrivassero. Un'attesa a tempo e'
                        // una scommessa sulla rete del runner, e la scommessa
                        // si perde: otto secondi non bastavano, quattordici
                        // nemmeno, e a diciannove uno scatto su undici e'
                        // uscito lo stesso "IN ATTESA DEI DATI". Con una riga
                        // qui l'attesa smette di essere una durata e diventa
                        // una condizione.
                        Log.i(TAG, "previsione pronta: ${forecast.hours.size} ore")
                        mettiInScena(forecast)
                        _state.update { it.copy(aggiornandoAMano = false) }
                        // La qualita' dell'aria, a parte e senza far aspettare.
                        // `launch` figlio di questo job e non `viewModelScope`:
                        // cambiando citta' si annulla con lui, e la risposta della
                        // citta' precedente non finisce nello stato nuovo.

                        launch {
                            // Due tentativi, non uno. Nella galleria del 16
                            // novembre la richiesta dell'aria falliva in cinque
                            // avvii su dodici, a caso, mentre le altre richieste
                            // dello stesso avvio arrivavano: un host diverso, con
                            // i suoi singhiozzi. Un fallimento restava "Non
                            // disponibile" fino al giro dopo, mezz'ora. Ora si
                            // riprova una volta dopo due secondi, e la causa
                            // finisce nel log, dove prima non c'era.
                            var risultato = AirQualityRepository(place).load()
                            if (risultato.isFailure) {
                                Log.w(TAG, "aria non arrivata, riprovo: ${risultato.exceptionOrNull()}")
                                delay(2_000)
                                risultato = AirQualityRepository(place).load()
                            }
                            risultato
                                .onSuccess { air ->
                                    // Come "previsione pronta": la cattura in CI
                                    // aspetta questa riga prima di fotografare la
                                    // sala dell'aria, invece di indovinare quanto
                                    // ci mette l'altro host.
                                    Log.i(TAG, "aria pronta")
                                    _state.update { it.copy(air = air, airUnavailable = false) }
                                }
                                .onFailure { failure ->
                                    Log.w(TAG, "aria non arrivata: $failure")
                                    _state.update { it.copy(airUnavailable = true) }
                                }
                        }

                        // Il mare, con la stessa regola dell'aria: un altro
                        // host, figlio di questo lavoro, e nessuno lo aspetta.
                        // Se non arriva la sezione non compare, e quella di
                        // prima - dello stesso posto - resta.
                        launch {
                            MareRepository(place).loadConScorta(getApplication(), freschezzaMinuti = 15).onSuccess { mare ->
                                _state.update { it.copy(mare = mare) }
                            }
                        }

                        // La pioggia dei prossimi minuti, a quarti d'ora: la
                        // stessa richiesta della notifica "pioggia in arrivo"
                        // (`PrevisioneABreve`), qui per la riga di Oggi. Stessa
                        // regola del mare: se non arriva, la riga non c'e'.
                        launch {
                            com.caelumweather.data.PrevisioneABreve.carica(place).onSuccess { r ->
                                _state.update { it.copy(quarti = r.quarti, quartiAdesso = r.adesso) }
                            }
                        }

                        // Un anno fa, dall'archivio: una richiesta, e solo
                        // se questa localita' e questa data non ce l'hanno gia'
                        // in memoria. Stessa regola del mare: figlio di questo
                        // lavoro, nessuno lo aspetta, se non arriva la riga
                        // non compare.
                        launch {
                            val oggi = forecast.nowThere().toLocalDate()
                            val chiave = "${place.key}|$oggi"
                            val noto = storicoInMemoria[chiave]
                            if (noto != null) {
                                _state.update { it.copy(unAnnoFa = noto.orElse(null)) }
                            } else {
                                StoricoRepository(place).unAnnoFa(oggi).onSuccess { giorno ->
                                    storicoInMemoria[chiave] = java.util.Optional.ofNullable(giorno)
                                    _state.update { it.copy(unAnnoFa = giorno) }
                                }
                            }
                        }

                        // Le allerte: le soglie calcolate subito (i numeri sono
                        // gia' qui), poi le ufficiali che rimpiazzano quelle dello
                        // stesso fenomeno. Gli interruttori delle impostazioni
                        // filtrano solo le calcolate: un'allerta ufficiale non si
                        // nasconde.
                        val derived = derivedAlerts(forecast, SoglieAvvisi.da(_state.value.soglie)).filter { permessa(it) }
                        _state.update { it.copy(alerts = derived) }
                        // `launch` figlio, non `viewModelScope`: vedi la nota
                        // sulla qualita' dell'aria poco sopra. Qui il danno
                        // sarebbe anche peggiore - un'allerta della citta'
                        // sbagliata e' un avviso di maltempo dove non c'e'.
                        launch {
                            WeatherAlertsRepository(place, ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)).load()
                                .onSuccess { official ->
                                    // Come "previsione pronta": senza questa
                                    // riga un'allerta mancante non lasciava
                                    // traccia, e non si sapeva se il feed fosse
                                    // vuoto o la richiesta fallita (§8-ter).
                                    Log.i(TAG, "allerte ufficiali: ${official.size} per ${place.name}")
                                    _state.update {
                                        it.copy(
                                            alerts = mergeAlerts(official, derived),
                                            statoUfficiali = StatoAllerteUfficiali.ARRIVATE,
                                        )
                                    }
                                }
                                .onFailure { failure ->
                                    Log.w(TAG, "allerte ufficiali non arrivate per ${place.name}: $failure", failure)
                                    // Il feed ufficiale non ha risposto: si
                                    // resta sulle allerte derivate dai dati
                                    // gia' scaricati, e si dice perche':
                                    // fuori copertura non e' un guasto, e un
                                    // guasto non e' una giornata tranquilla.
                                    val stato = if (failure is WeatherAlertsRepository.OutOfCoverage) {
                                        StatoAllerteUfficiali.FUORI_COPERTURA
                                    } else {
                                        StatoAllerteUfficiali.NON_ARRIVATE
                                    }
                                    _state.update { it.copy(alerts = derived, statoUfficiali = stato) }
                                }
                        }

                        // Niente media storica ("Norma"): costava dieci richieste
                        // all'archivio a ogni previsione per un campo che nessuna
                        // schermata mostrava. Se torna, torna col grafico.
                    }
                    .onFailure { failure ->
                        // Un rifiuto per quota non si ritenta: si aspetta.
                        val lastAttempt = attempt == MAX_ATTEMPTS - 1 || failure is LimiteRichieste
                        // Il dettaglio tecnico va nel log. L'eccezione compare
                        // anche come testo: `Log.getStackTraceString` tace se
                        // nella catena c'e' una `UnknownHostException`.
                        Log.w(
                            TAG,
                            "previsione non arrivata " +
                                "(tentativo ${attempt + 1} di $MAX_ATTEMPTS): $failure",
                            failure,
                        )
                        _state.update {
                            // Una ricarica fallita non cancella quello che c'e'
                            // gia': si tiene il dato vecchio e si continua a
                            // dire quanto e' vecchio. E' l'unica risposta utile
                            // a chi e' senza rete.
                            it.copy(
                                error = if (lastAttempt) {
                                    failureMessage(failure)
                                } else {
                                    null
                                },
                                servizioOccupato = failure is LimiteRichieste,
                                aggiornandoAMano = it.aggiornandoAMano && !lastAttempt,
                                // L'aria si chiede solo dopo una previsione
                                // arrivata: se la previsione non arriva, non
                                // parte nemmeno lei, e la sala dell'aria restava
                                // su "In arrivo" per sempre - anche con la
                                // previsione salvata in vista, senza rete.
                                // All'ultimo tentativo si dice che non c'e'.
                                airUnavailable = it.airUnavailable || (lastAttempt && it.air == null),
                            )
                        }
                    }
                if (outcome.isSuccess || outcome.exceptionOrNull() is LimiteRichieste) return@launch
                delay(wait)
                wait *= 2
            }
        }
    }

    /**
     * Ricarica se quello che si ha in mano ha passato la sua eta'.
     *
     * La chiama il ritorno in primo piano. Senza, `refresh()` partiva solo
     * all'avvio e al cambio di localita' e nient'altro la richiamava mai:
     * un'app lasciata aperta ieri sera mostrava ieri sera, senza modo di
     * accorgersene ne' di ricaricare se non chiudendola.
     */
    fun refreshIfStale(maxAge: Duration = STALE_AFTER) {
        val fetched = _state.value.fetchedAt
        if (fetched == null || Duration.between(fetched, LocalDateTime.now()) >= maxAge) {
            refresh()
        }
    }

    /**
     * La ricarica chiesta col dito, trascinando in giu' la prima sala.
     *
     * E' [refresh] con l'indicatore acceso: senza, il dito lascerebbe la
     * schermata e non saprebbe se e' successo qualcosa finche' i numeri non
     * cambiano - e spesso non cambiano, perche' la previsione e' la stessa.
     */
    fun aggiornaAMano() {
        _state.update { it.copy(aggiornandoAMano = true) }
        refresh(forzata = true)
    }

    fun apriBollettino() = _state.update { it.copy(bollettinoAperto = true) }

    fun chiudiBollettino() = _state.update { it.copy(bollettinoAperto = false) }

    /**
     * Mette in scena una previsione, arrivata dalla rete o dalla scorta.
     *
     * Sceglie anche l'ora da mostrare, e la regola e' la stessa per le due
     * provenienze: la scorta arriva per prima, la rete dopo, e la seconda deve
     * trovare l'ora che la prima ha scelto invece di sceglierne un'altra.
     */
    private fun mettiInScena(forecast: Forecast) {
        _state.update { current ->
            val last = (forecast.hours.size - 1).coerceAtLeast(0)
            // Copiata in una locale prima del `when`: e' una proprieta' di
            // classe modificabile, quindi il compilatore non puo' restringerne
            // il tipo fra la condizione e il ramo, e serviva un `!!` - l'unico
            // di tutto il progetto.
            val forced = pendingHour
            val hour = when {
                // L'aggancio di verifica vince su tutto.
                forced != null -> forced.coerceIn(0, last)
                // Su una ricarica l'ora scelta resta quella: chi stava
                // guardando le sei di sera non deve ritrovarsi sbalzato ad
                // adesso solo perche' e' arrivata una risposta dalla rete.
                current.forecast != null -> current.selectedHour.coerceIn(0, last)
                // All'apertura invece si mostra l'ora corrente, non la prima
                // disponibile: e' cio' che ci si aspetta di vedere. Ed e' l'ora
                // della localita', non quella dell'orologio di chi guarda.
                else -> nearestHourIndex(forecast.hours, forecast.nowThere())
            }
            val lastDay = (forecast.days.size - 1).coerceAtLeast(0)
            val wantedDay = pendingDay?.coerceIn(0, lastDay)
            current.copy(
                forecast = forecast,
                error = null,
                selectedHour = hour,
                selectedDay = (wantedDay ?: current.selectedDay).coerceIn(0, lastDay),
            )
        }
    }

    private fun fileScorta(place: Place, model: WeatherModel) =
        ScortaPrevisioni.file(getApplication<Application>().noBackupFilesDir, place, model)

    /**
     * L'ultima previsione buona di questo posto e modello, riportata a oggi.
     *
     * Fino a sette giorni: e' l'eta' oltre la quale la scorta si butta, e
     * anche vecchia di giorni dice di piu' di una schermata vuota - purche' lo
     * dica (vedi `previsioneVecchia`). Nulla se non c'e', se non si legge, o se
     * di quei giorni non resta niente da oggi in poi.
     */
    private suspend fun leggiScorta(place: Place, model: WeatherModel): Forecast? =
        withContext(Dispatchers.IO) {
            runCatching {
                val (testo, scritta) = ScortaPrevisioni.leggi(
                    fileScorta(place, model),
                    maxMinuti = ScortaPrevisioni.MAX_GIORNI * 24 * 60,
                ) ?: return@runCatching null
                val conservata = WeatherRepository(place, model).parse(testo).copy(fetchedAt = scritta)
                conservata.riportataAOggi(conservata.nowThere())
            }.getOrNull()
        }

    /**
     * Riporta la schermata al presente: l'ora vera e il giorno di oggi.
     *
     * Il giorno ci e' entrato quando la prima scheda ha smesso di raccontare
     * sempre oggi. Da allora ci si puo' allontanare su due assi, e un tasto che
     * ne riportasse indietro uno solo lascerebbe l'altro dov'era: si tornerebbe
     * all'ora giusta di mercoledi', che non e' il presente di nessuno.
     */
    fun backToNow() {
        pendingHour = null
        _state.update { it.copy(selectedDay = 0, selectedHour = it.nowIndex) }
    }

    fun selectDay(index: Int) {
        _state.update { current ->
            val last = (current.forecast?.days?.size ?: 1) - 1
            current.copy(selectedDay = index.coerceIn(0, maxOf(last, 0)))
        }
    }

    fun selectHour(index: Int) {
        _state.update { current ->
            val last = (current.forecast?.hours?.size ?: 1) - 1
            current.copy(selectedHour = index.coerceIn(0, maxOf(last, 0)))
        }
    }

    /** Il carosello di Sala ha posato una stanza: da li' si riparte alla prossima apertura. */
    fun showRoom(room: SalaRoom) {
        _state.update { it.copy(room = room) }
    }

    /** Aggancio per la cattura automatica: porta Sala su una stanza precisa. */
    fun requestRoom(index: Int) {
        val picked = SalaRoom.entries.getOrNull(index) ?: return
        _state.update { it.copy(room = picked, roomRequest = picked) }
    }

    /**
     * Il carosello e' arrivato dove gli era stato chiesto: la richiesta si
     * spegne, cosi' la stessa sala chiesta due volte di fila riparte davvero.
     */
    fun roomRequestHonoured() = _state.update { it.copy(roomRequest = null) }

    /**
     * Colori del telefono nei widget. Le immagini gia' dipinte non si
     * ricolorano da sole: dopo la scrittura si ridisegnano tutti.
     */
    fun setWidgetColoriTelefono(accesi: Boolean) {
        _state.update { it.copy(widgetColoriTelefono = accesi) }
        val app = getApplication<Application>()
        viewModelScope.launch {
            prefs.setWidgetColoriTelefono(accesi)
            runCatching { com.caelumweather.widget.repaintWidgets(app) }
        }
    }

    fun setCardTheme(theme: CardTheme) {
        viewModelScope.launch { prefs.setCardTheme(theme) }
    }

    fun setWindUnit(unit: SalaWindUnit) {
        viewModelScope.launch { prefs.setWindUnit(unit) }
    }

    fun setCaptionStyle(style: CaptionStyle) {
        viewModelScope.launch { prefs.setCaptionStyle(style) }
    }

    fun setAlertToggle(kind: AlertToggleKind, value: Boolean) {
        viewModelScope.launch { prefs.setAlertToggle(kind, value) }
    }

    fun openLocations() {
        _state.update { it.copy(locationsOpen = true) }
        loadFavoritesWeather()
    }

    /** Apre le note legali, dalle impostazioni. */
    fun openLegali() = _state.update { it.copy(legaliOpen = true) }

    /** Le richiude, e lascia le impostazioni dov'erano. */
    fun closeLegali() = _state.update { it.copy(legaliOpen = false) }

    /** Il confronto fianco a fianco delle salvate. */
    fun openConfronto() {
        _state.update { it.copy(confrontoOpen = true) }
        loadFavoritesWeather()
    }

    fun closeConfronto() = _state.update { it.copy(confrontoOpen = false) }

    /** Dal confronto: quella citta' diventa quella dell'app, e si torna al cielo. */
    fun scegliDalConfronto(place: Place) {
        choosePlace(place)
        _state.update { it.copy(confrontoOpen = false) }
    }

    fun closeLocations() =
        _state.update { it.copy(locationsOpen = false, query = "", results = emptyList()) }

    /**
     * Il meteo attuale di ogni localita' salvata, per la sua iconcina in "Le
     * localita'": una richiesta per localita', in parallelo; una che non
     * risponde non svuota le altre.
     */
    private var favoritesJob: Job? = null

    /** L'archivio gia' chiesto, per localita' e data; `Optional` perche' "nessun dato" e' una risposta. */
    private val storicoInMemoria = mutableMapOf<String, java.util.Optional<com.caelumweather.data.GiornoStorico>>()

    /** Quando l'ultima richiesta per una salvata e' stata fatta. */
    private val favoritesFetchedAt = mutableMapOf<String, Long>()

    private fun loadFavoritesWeather() {
        favoritesJob?.cancel()
        val stato = _state.value
        val adesso = System.currentTimeMillis()

        // La localita' che si sta gia' guardando ce l'abbiamo gia': la sua
        // previsione e' in `forecast`. Richiederla era una chiamata di rete
        // ogni volta che si apriva un pannello, per un dato che stava un campo
        // piu' in la'.
        stato.forecast?.let { previsione ->
            _state.update {
                it.copy(
                    favoritesWeather = it.favoritesWeather + (stato.place.key to previsione.current),
                    favoritesForecast = it.favoritesForecast + (stato.place.key to previsione),
                )
            }
            favoritesFetchedAt[stato.place.key] = adesso
        }

        val daChiedere = stato.favorites.filter { place ->
            val quando = favoritesFetchedAt[place.key]
            quando == null || adesso - quando > FAVORITES_MAX_AGE_MS
        }
        if (daChiedere.isEmpty()) return

        favoritesJob = viewModelScope.launch {
            daChiedere.forEach { place ->
                launch {
                    WeatherRepository(place, stato.model).load()
                        .onSuccess { forecast ->
                            favoritesFetchedAt[place.key] = System.currentTimeMillis()
                            _state.update {
                                it.copy(
                                    favoritesWeather = it.favoritesWeather + (place.key to forecast.current),
                                    favoritesForecast = it.favoritesForecast + (place.key to forecast),
                                )
                            }
                        }
                    // Il mare della stessa salvata, per il confronto. Un
                    // errore non scrive niente: la colonna resta "in arrivo".
                    MareRepository(place).load().onSuccess { mare ->
                        _state.update { it.copy(favoritesMare = it.favoritesMare + (place.key to mare)) }
                    }
                }
            }
        }
    }

    /**
     * Un'allerta finta, solo per la verifica automatica: i difetti del riquadro
     * delle allerte si vedono solo col maltempo. Il ricarico successivo la
     * sostituisce con quelle vere.
     */
    fun forceAlert(level: Int) {
        // Lo zero e' l'avviso calcolato, e non e' un valore di ripiego: da
        // quando fascia, pallino e bollettino distinguono le due fonti - segno
        // diverso, colore diverso, parola diversa - la differenza e' qualcosa
        // che si guarda, e quindi qualcosa da fotografare. Aspettare di
        // trovarsi fuori dalla copertura di MeteoAlarm in un giorno di raffiche
        // non e' un piano di verifica piu' di quanto lo fosse aspettare
        // un'arancione vera.
        val derivata = level == 0
        val chosen = when (level) {
            2 -> AlertLevel.ARANCIONE
            3 -> AlertLevel.ROSSA
            else -> AlertLevel.GIALLA
        }
        _state.update {
            it.copy(
                forcedAlert = if (derivata) {
                    WeatherAlert(
                        id = "prova-derivata",
                        level = AlertLevel.GIALLA,
                        kind = AlertKind.VENTO,
                        headline = "Vento forte oggi",
                        description = "Raffiche fino a 76 km/h.",
                        areaDesc = it.place.name,
                        source = "Calcolata dai dati Open-Meteo",
                        official = false,
                    )
                } else {
                    WeatherAlert(
                        id = "prova-${chosen.name}",
                        level = chosen,
                        kind = AlertKind.TEMPORALI,
                        headline = "Temporali forti dal pomeriggio",
                        description = "Rovesci e temporali sparsi, localmente intensi, " +
                            "con possibili grandinate e forti raffiche di vento.",
                        instruction = "Evitare i sottopassi e i corsi d'acqua.",
                        areaDesc = it.place.name,
                        source = "Aggancio di verifica",
                        official = true,
                    )
                },
            )
        }
    }

    // `setFeelsLike` stava qui, e scriveva `UiState.feelsLike`. Erano due
    // meta' della stessa cosa morta: il campo lo scriveva solo questo setter,
    // e questo setter non lo chiamava nessuno. Sceglievano fra EFFETTIVA e
    // PERCEPITI nel dettaglio del giorno, che il feed non ha piu'.
    //
    // Da non confondere con `feelsIt`, che e' vivo e vuol dire un'altra cosa:
    // se la schermata e' davanti, e quindi se le vibrazioni si sentono.

    fun openSettings() {
        _state.update { it.copy(settingsOpen = true) }
        // Anche le impostazioni mostrano le localita' salvate col loro tempo, e
        // partiva solo da "Le localita'": era per questo che li' l'iconcina
        // restava vuota. Una riga, e le due schermate smettono di raccontare
        // due cose diverse sulla stessa lista.
        loadFavoritesWeather()
    }

    fun closeSettings() =
        _state.update { it.copy(settingsOpen = false, query = "", results = emptyList()) }

    fun setUnit(unit: TempUnit) {
        viewModelScope.launch { prefs.setUnit(unit) }
    }

    /** Aggiunge o toglie la localita' dai preferiti, a seconda che ci sia gia'. */
    fun toggleFavorite(place: Place) {
        viewModelScope.launch { prefs.toggleFavorite(place) }
    }

    /**
     * Salva una localita'. Aggiunge e basta: con [toggleFavorite] toccare una
     * citta' gia' salvata nei risultati la cancellava.
     */
    fun addFavorite(place: Place) {
        if (_state.value.favorites.any { it.key == place.key }) return
        viewModelScope.launch { prefs.toggleFavorite(place) }
        loadFavoritesWeather()
    }

    /** Toglie una localita' salvata. Toglie e basta. */
    fun removeFavorite(place: Place) {
        if (_state.value.favorites.none { it.key == place.key }) return
        viewModelScope.launch { prefs.toggleFavorite(place) }
    }

    // `isFavorite` stava qui e non la chiamava nessuna schermata: le due che
    // avrebbero potuto - impostazioni e configurazione del widget - fanno da
    // se' lo stesso confronto su `favorites`. Una terza copia della stessa
    // riga, in un posto in cui nessuno andava a cercarla.

    /**
     * Mostra la citta' di un widget senza cambiare quella dell'app.
     *
     * Toccando il widget di Fontevivo con Noceto nell'app ci si aspetta
     * Fontevivo; salvarla, pero', vorrebbe dire trovarsi Fontevivo anche
     * aprendo l'app dall'icona. La visita finisce quando l'app va in
     * sottofondo, con l'indietro, o scegliendo un'altra citta'.
     */
    fun visita(place: Place) {
        val casa = salvata
        if (casa != null && casa.key == place.key) {
            lasciaVisita()
            return
        }
        visitata = place
        pendingHour = null
        _state.update { it.copy(place = place, casa = casa ?: it.place) }
        refresh()
    }

    /** Torna alla citta' dell'app, se se ne stava visitando un'altra. */
    fun lasciaVisita() {
        if (visitata == null) return
        visitata = null
        val casa = salvata ?: _state.value.casa ?: return
        _state.update { it.copy(place = casa, casa = null) }
        refresh()
    }

    fun choosePlace(place: Place) {
        // Una scelta esplicita chiude la visita: la citta' scelta deve valere
        // anche quando coincide con quella gia' salvata, che non emetterebbe.
        if (visitata != null) {
            visitata = null
            _state.update { it.copy(place = place, casa = null) }
            refresh()
        }
        // L'ora ricordata apparteneva al posto di prima. Tenerla significherebbe
        // aprire Singapore fermi sull'ora di Forli'.
        pendingHour = null
        // Scegliere una citta' chiude la lista. Restarci era un comando che
        // sembrava non aver fatto niente: la riga scelta si segnava e basta, e
        // il cielo nuovo stava dietro un pannello che nessuno aveva chiesto di
        // tenere aperto. La ricerca se ne va con lei, per la ragione scritta in
        // [closeLocations].
        _state.update { it.copy(locationsOpen = false, query = "", results = emptyList()) }
        viewModelScope.launch { prefs.setPlace(place) }
    }

    /**
     * Ricerca con attesa: un carattere digitato non e' una domanda, e mandare
     * una richiesta per ognuno riempirebbe la lista di risposte a query gia'
     * superate, che arrivano in ordine sparso.
     */
    fun search(query: String) {
        _state.update { it.copy(query = query, searchError = null) }
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _state.update { it.copy(results = emptyList(), searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(searching = true) }
            WeatherRepository.search(query)
                .onSuccess { found ->
                    _state.update { it.copy(searching = false, results = found, searchError = null) }
                }
                .onFailure { failure ->
                    _state.update {
                        it.copy(
                            searching = false,
                            results = emptyList(),
                            searchError = when (failure) {
                                is LimiteRichieste, is IOException, is SerializationException -> failureMessage(failure)
                                else -> tr("Ricerca non riuscita", "Search failed", "Suche fehlgeschlagen", "La recherche a échoué", "La búsqueda ha fallado")
                            },
                        )
                    }
                }
        }
    }

    /** Aggancio per la cattura automatica: fissa l'ora anche prima dei dati. */
    fun requestHour(index: Int) {
        pendingHour = index
        if (_state.value.forecast != null) selectHour(index)
    }

    /**
     * Aggancio per la cattura automatica: sceglie il giorno che il foglio
     * racconta. Col dito servirebbe una trascinata che fa cadere l'emulatore
     * della CI. Non apre niente: chi scatta apre il foglio.
     */
    fun requestDay(index: Int) {
        pendingDay = index
        if (_state.value.forecast != null) selectDay(index)
    }

    /** Aggancio per la cattura automatica: impone la condizione mostrata. */
    fun forceWeatherCode(code: Int?) {
        _state.update { it.copy(forcedWeatherCode = code) }
    }

    /** Impone il livello del polline: vedi [UiState.forcedPolline]. */
    fun forcePolline(livello: Int) {
        _state.update { it.copy(forcedPolline = livello.coerceIn(0, 4)) }
    }

    /** Impone il mare, in centimetri d'onda: vedi [UiState.mareMostrato]. */
    fun forceMare(centimetri: Int) {
        _state.update { it.copy(forcedMare = centimetri.coerceIn(0, 1500)) }
    }

    /** Impone la nuvolosita' oraria: vedi [UiState.forcedCloudCover]. */
    fun forceCloudCover(percento: Int) {
        _state.update { it.copy(forcedCloudCover = percento.coerceIn(0, 100)) }
    }

    /** Il benvenuto ha finito: da qui in poi si apre sulla schermata vera. */
    fun dismissWelcome() {
        welcomeForced = false
        _state.update { it.copy(welcomed = true) }
        viewModelScope.launch { prefs.setWelcomed() }
    }

    /** Aggancio per la cattura automatica: rimostra il benvenuto. */
    fun showWelcome() {
        welcomeForced = true
        _state.update { it.copy(welcomed = false) }
    }

    /**
     * Chiede al telefono dove siamo e ci si trasferisce.
     *
     * La chiama il benvenuto, o la schermata delle impostazioni, dopo aver
     * ottenuto il permesso: un ViewModel non puo' chiederlo, e non deve
     * provarci.
     */
    fun useDeviceLocation() {
        lasciaVisita()
        locate(explicit = true)
    }

    private fun locate(explicit: Boolean) {
        locating?.cancel()
        _state.update { it.copy(locating = true, locationUnavailable = false) }
        locating = viewModelScope.launch {
            // Tutto qui dentro parla col sistema operativo o col disco - il
            // gestore di posizione, il geocoder, e infine la scrittura su
            // DataStore. Nessuno di questi e' garantito: un file delle
            // preferenze corrotto, per dire, fa fallire `prefs.setPlace` con
            // un'eccezione che altrimenti risalirebbe non presa fino a far
            // cadere l'app. E' la stessa filosofia di "permesso negato non è
            // un errore" applicata a tutta la catena, non solo al permesso.
            try {
                val found = DeviceLocation.current(getApplication<Application>())
                if (found == null) {
                    // Permesso negato, posizione spenta, o nessun rilevamento in
                    // tempo utile. Si resta dove si era: e' l'unica risposta utile,
                    // e riprovare da soli sarebbe insistere.
                    // Solo quando l'ha chiesto qualcuno lo si dice: un tentativo
                    // all'avvio che non riesce non deve mettere un avviso davanti a
                    // chi non ha chiesto niente.
                    _state.update { it.copy(locating = false, locationUnavailable = explicit) }
                    return@launch
                }
                _state.update { it.copy(locating = false, locationUnavailable = false) }
                // Da qui comanda il flusso delle preferenze, come per una
                // localita' scelta a mano. Qui non si azzera `pendingHour`: la
                // localizzazione dell'avvio finisce di solito prima della
                // previsione, e l'ora di `--ei ora` andrebbe persa. Se il geocoder
                // non da' un nome, si tiene quello del posto vicino (`conNomeTenuto`).
                val attuale = _state.value.place
                val nuovo = com.caelumweather.data.conNomeTenuto(found, attuale)
                prefs.setPlace(com.caelumweather.data.restaDove(nuovo, attuale), following = true)
            } catch (e: CancellationException) {
                // Un tentativo nuovo ha appena cancellato questo (vedi
                // `locating?.cancel()` sopra): non e' un fallimento, e va
                // rilanciata, non inghiottita - altrimenti la cancellazione
                // strutturata smette di funzionare.
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Localizzazione non riuscita", e)
                _state.update { it.copy(locating = false, locationUnavailable = explicit) }
            }
        }
    }

    /** Aggancio per la cattura automatica: blocca la scena a un angolo. */
    /** Se questo avviso calcolato lo si vuole vedere, secondo le impostazioni. */
    private fun permessa(alert: WeatherAlert): Boolean {
        val t = _state.value.alertToggles
        return when (alert.kind) {
            AlertKind.PIOGGIA -> t.pioggiaIntensa
            AlertKind.TEMPORALI -> t.temporali
            AlertKind.UV -> t.uvAlto
            AlertKind.VENTO -> t.ventoForte
            AlertKind.CALDO -> t.caldo
            AlertKind.FREDDO -> t.freddo
            AlertKind.NEVE_GHIACCIO -> t.neve
            // Ogni fenomeno calcolato ha ora il suo interruttore (§84); un tipo
            // nuovo senza voce nelle impostazioni passa, invece di sparire.
            else -> true
        }
    }

    /**
     * Dichiara che questa esecuzione e' una cattura automatica.
     *
     * La chiama `MainActivity` quando un qualsiasi aggancio `--ei` e' stato
     * applicato, quindi solo sotto `BuildConfig.AGGANCI_CATTURA`. Da qui in poi
     * i passaggi si compiono all'istante: vedi [UiState.animazioniIstantanee].
     */
    fun scattoFermo() {
        _state.update { it.copy(animazioniIstantanee = true) }
    }

    fun setNotifichePioggia(accese: Boolean) {
        val app = getApplication<Application>()
        if (accese) PioggiaInArrivoWorker.pianifica(app) else PioggiaInArrivoWorker.annulla(app)
        viewModelScope.launch { prefs.setNotifichePioggia(accese) }
    }

    fun setNotificheAllerte(accese: Boolean) {
        val app = getApplication<Application>()
        if (accese) AllerteUfficialiWorker.pianifica(app) else AllerteUfficialiWorker.annulla(app)
        viewModelScope.launch { prefs.setNotificheAllerte(accese) }
    }

    fun setRiepilogoMattino(acceso: Boolean) {
        val app = getApplication<Application>()
        if (acceso) {
            RiepilogoMattinoWorker.pianifica(app, _state.value.oraRiepilogo, sostituisci = true)
        } else {
            RiepilogoMattinoWorker.annulla(app)
        }
        viewModelScope.launch { prefs.setRiepilogoMattino(acceso) }
    }

    fun setAvvisoOmbrello(acceso: Boolean) {
        val app = getApplication<Application>()
        if (acceso) {
            com.caelumweather.notifiche.OmbrelloWorker.pianifica(app, _state.value.oraOmbrello, sostituisci = true)
        } else {
            com.caelumweather.notifiche.OmbrelloWorker.annulla(app)
        }
        viewModelScope.launch { prefs.setAvvisoOmbrello(acceso) }
    }

    fun setAvvisoCambioPrevisione(acceso: Boolean) {
        val app = getApplication<Application>()
        _state.update { it.copy(avvisoCambioPrevisione = acceso) }
        if (acceso) {
            com.caelumweather.notifiche.CambioPrevisioneWorker.pianifica(app)
        } else {
            com.caelumweather.notifiche.CambioPrevisioneWorker.annulla(app)
        }
        viewModelScope.launch { prefs.setAvvisoCambioPrevisione(acceso) }
    }

    fun setOraOmbrello(minuti: Int) {
        _state.update { it.copy(oraOmbrello = minuti) }
        if (_state.value.avvisoOmbrello) {
            com.caelumweather.notifiche.OmbrelloWorker.pianifica(getApplication(), minuti, sostituisci = true)
        }
        viewModelScope.launch { prefs.setOraOmbrello(minuti) }
    }

    fun setOraRiepilogo(minuti: Int) {
        // Lo stato subito, il disco dopo: la scelta segmentata si sposta al
        // tocco, non quando il DataStore ha finito di scrivere.
        _state.update { it.copy(oraRiepilogo = minuti) }
        if (_state.value.riepilogoMattino) {
            RiepilogoMattinoWorker.pianifica(getApplication(), minuti, sostituisci = true)
        }
        viewModelScope.launch { prefs.setOraRiepilogo(minuti) }
    }

    /**
     * Accende o spegne un avviso personale. Il lavoro in sottofondo gira finche'
     * ne resta acceso almeno uno. Lo stato subito, il disco dopo: come l'ora del
     * riepilogo, la levetta si sposta al tocco.
     */
    fun setSoglia(tipo: TipoSoglia, accesa: Boolean) {
        val app = getApplication<Application>()
        _state.update { it.copy(soglie = it.soglie.con(tipo, accesa)) }
        if (_state.value.soglie.qualcunaAccesa) SogliePersonaliWorker.pianifica(app) else SogliePersonaliWorker.annulla(app)
        viewModelScope.launch { prefs.setSoglia(tipo, accesa) }
    }

    fun setValoreSoglia(tipo: TipoSoglia, valore: Int) {
        _state.update { it.copy(soglie = it.soglie.conValore(tipo, valore)) }
        viewModelScope.launch { prefs.setValoreSoglia(tipo, valore) }
    }

    /** Guardare anche le localita' salvate negli avvisi a soglia. */
    fun setSoglieAltreLocalita(accese: Boolean) {
        _state.update { it.copy(soglie = it.soglie.copy(altreLocalita = accese)) }
        viewModelScope.launch { prefs.setSoglieAltreLocalita(accese) }
    }

    fun permessoNotificheChiesto() {
        _state.update { it.copy(permessoNotificheChiesto = true) }
        viewModelScope.launch { prefs.setPermessoNotificheChiesto() }
    }

    fun setSchedeLarghe(larghe: Boolean) {
        viewModelScope.launch { prefs.setSchedeLarghe(larghe) }
    }

    /** Riapre la guida all'uso, chiudendo cio' che le starebbe davanti. */
    fun apriGuida() {
        _state.update { it.copy(settingsOpen = false, locationsOpen = false, guidaAperta = true) }
    }

    /** Chiusa - finita o saltata - la guida non si ripresenta da sola. */
    fun chiudiGuida() {
        _state.update { it.copy(guidaAperta = false, guidaVista = true) }
        viewModelScope.launch { prefs.setGuidaVista() }
    }

    fun setColoriTelefono(acceso: Boolean) {
        viewModelScope.launch { prefs.setColoriTelefono(acceso) }
    }

    fun setAnimazioniRidotte(ridotte: Boolean) {
        viewModelScope.launch { prefs.setAnimazioniRidotte(ridotte) }
    }

    private companion object {
        /**
         * Oltre questa eta' il dato si ricarica da solo tornando in primo
         * piano. Venti minuti: la previsione di Open-Meteo si muove per ore,
         * ma la barra deve almeno riguardare il giorno giusto.
         */
        val STALE_AFTER: Duration = Duration.ofMinutes(20)

        /**
         * Quanto vale il tempo di una localita' salvata prima di richiederlo.
         *
         * Prima non c'era scadenza e non c'era memoria: ogni apertura del
         * pannello rifaceva N previsioni complete, anche riaprendolo un secondo
         * dopo averlo chiuso. Un quarto d'ora e' abbondante per un'iconcina e
         * un numero tondo di gradi.
         */
        const val FAVORITES_MAX_AGE_MS = 15L * 60L * 1000L

        /**
         * L'etichetta del log. Il filtro di `capture.sh` cerca gia' "meteo"
         * fra le righe che tiene, quindi questa riga finisce anche nel
         * logcat allegato agli scatti senza doverlo cambiare.
         */
        const val TAG = "meteo"

        const val MAX_ATTEMPTS = 4
        const val FIRST_RETRY_MS = 1_200L
        const val SEARCH_DEBOUNCE_MS = 320L
    }
}

/** L'ora della previsione piu' vicina a un istante dato. */

private fun nearestHourIndex(hours: List<HourForecast>, target: LocalDateTime): Int {
    if (hours.isEmpty()) return 0
    var best = 0
    var bestDistance = Long.MAX_VALUE
    hours.forEachIndexed { index, hour ->
        val distance = kotlin.math.abs(Duration.between(target, hour.time).toMinutes())
        if (distance < bestDistance) {
            bestDistance = distance
            best = index
        }
    }
    return best
}
