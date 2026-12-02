package com.caelumweather

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.caelumweather.lingua.Lingua
import com.caelumweather.lingua.Lingue
import com.caelumweather.lingua.inizializza
import com.caelumweather.sync.SincronizzaOrologio
import com.caelumweather.notifiche.AllerteUfficialiWorker
import com.caelumweather.notifiche.PioggiaInArrivoWorker
import com.caelumweather.notifiche.RiepilogoMattinoWorker
import com.caelumweather.notifiche.SogliePersonaliWorker
import com.caelumweather.prefs.SettingsPrefs
import kotlinx.coroutines.flow.first
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.caelumweather.data.Place
import com.caelumweather.ui.MeteoApp
import com.caelumweather.ui.WeatherViewModel
import com.caelumweather.ui.sala.SalaRoom
import com.caelumweather.widget.AggiornaWidgetWorker
import com.caelumweather.widget.repaintWidgets
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: WeatherViewModel by viewModels()

    /** Il permesso delle notifiche (Android 13+): chiesto una volta sola. */
    private val chiediNotifiche = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // La lingua puo' essere stata cambiata dalle impostazioni di sistema
        // mentre l'app era viva: il sistema ricrea l'attivita', non il
        // processo, e la scelta in memoria sarebbe quella di prima.
        if (Lingue.inizializza(this)) {
            AggiornaWidgetWorker.appenaPossibile(this)
            SincronizzaOrologio.linguaCambiata()
        }
        // Il tocco sul widget si applica solo al primo avvio dell'intento: la
        // stessa attivita' ricreata (rotazione, ritorno dai recenti) lo
        // riceverebbe di nuovo e riaprirebbe una visita gia' finita.
        if (savedInstanceState == null) applyWidgetTap(intent)
        applyExtras(intent)
        setContent {
            MeteoApp(viewModel)
        }
        chiediNotificheAlMomentoGiusto()
    }

    /**
     * Il permesso delle notifiche si chiede dopo benvenuto e guida, non
     * all'apertura, e una volta sola; se lo si nega resta l'interruttore nelle
     * impostazioni. Mai durante la cattura.
     */
    private fun chiediNotificheAlMomentoGiusto() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.first { s ->
                    s.welcomed && s.guidaVista && !s.guidaAperta &&
                        (s.notifichePioggia || s.notificheAllerte) &&
                        !s.permessoNotificheChiesto && !s.animazioniIstantanee
                }
                if (!PioggiaInArrivoWorker.puoNotificare(this@MainActivity)) {
                    chiediNotifiche.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.permessoNotificheChiesto()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Arriva davvero solo da quando l'attivita' e' `singleTop` (vedi il
        // manifesto). `setIntent` perche' chi rilegge `intent` dopo trovi
        // l'ultimo, non quello dell'avvio.
        setIntent(intent)
        applyWidgetTap(intent)
        applyExtras(intent)
    }

    /**
     * Andando in sottofondo finisce la visita alla citta' di un widget:
     * riaprendo l'app dall'icona si ritrova la propria.
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.lasciaVisita()
    }

    /**
     * Il tocco su un widget: la sua sala e, se ne ha una, la sua citta', che
     * si mostra senza sostituire quella dell'app (vedi
     * `WeatherViewModel.visita`). Vale anche nella release, a differenza degli
     * agganci di [applyExtras]: da fuori si puo' al piu' far vedere una
     * citta', non salvarla ne' inventare un avviso.
     */
    private fun applyWidgetTap(intent: Intent?) {
        if (intent == null) return
        // Il tocco sulla notifica di un'allerta: il bollettino, dove si legge
        // per intero. Come il widget, vale anche nella release.
        if (intent.getBooleanExtra(EXTRA_BOLLETTINO, false)) {
            intent.removeExtra(EXTRA_BOLLETTINO)
            viewModel.apriBollettino()
        }
        // La scorciatoia "Le località" dall'icona. L'extra arriva come testo,
        // perche' cosi' lo scrive `xml/shortcuts.xml`: basta che ci sia.
        if (intent.hasExtra(EXTRA_LOCALITA)) {
            intent.removeExtra(EXTRA_LOCALITA)
            viewModel.openLocations()
        }
        val sala = intent.getStringExtra(EXTRA_SALA_WIDGET)
            ?.let { nome -> SalaRoom.entries.firstOrNull { it.name == nome } }
            ?: return
        val nome = intent.getStringExtra(EXTRA_WIDGET_NOME)
        val lat = intent.getDoubleExtra(EXTRA_WIDGET_LAT, Double.NaN)
        val lon = intent.getDoubleExtra(EXTRA_WIDGET_LON, Double.NaN)
        if (nome != null && lat.isFinite() && lon.isFinite()) {
            viewModel.visita(
                Place(
                    name = nome,
                    admin = intent.getStringExtra(EXTRA_WIDGET_REGIONE),
                    country = intent.getStringExtra(EXTRA_WIDGET_PAESE),
                    latitude = lat,
                    longitude = lon,
                ),
            )
        }
        viewModel.requestRoom(sala.ordinal)
    }

    /**
     * Ridisegna i widget al ritorno in primo piano: sono immagini, e dopo un
     * cambio di tema del telefono resterebbero del colore vecchio.
     */
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { repaintWidgets(applicationContext) }
        // Per chi aveva gia' i widget prima che esistesse l'aggiornamento in
        // background: `onEnabled` per loro non arrivera' piu'. `KEEP` rende
        // la chiamata innocua quando il turno c'e' gia'.
        AggiornaWidgetWorker.pianifica(applicationContext)
        // Il controllo della pioggia in arrivo: acceso di norma, e `KEEP` non
        // sposta il turno se c'e' gia'. Se le notifiche sono spente il lavoro
        // gira a vuoto e se ne va al primo giro: lo annulla l'interruttore.
        // Le allerte ufficiali, con la stessa regola: accese di norma.
        lifecycleScope.launch {
            val impostazioni = SettingsPrefs(applicationContext).settings.first()
            if (impostazioni.notifichePioggia) PioggiaInArrivoWorker.pianifica(applicationContext)
            if (impostazioni.notificheAllerte) AllerteUfficialiWorker.pianifica(applicationContext)
            // Il riepilogo si prenota da se' giro dopo giro; qui solo se la
            // catena si fosse interrotta (`KEEP` non sposta un turno che c'e').
            if (impostazioni.avvisoOmbrello) {
                com.caelumweather.notifiche.OmbrelloWorker.pianifica(applicationContext, impostazioni.oraOmbrello, sostituisci = false)
            }
            if (impostazioni.avvisoCambioPrevisione) {
                com.caelumweather.notifiche.CambioPrevisioneWorker.pianifica(applicationContext)
            }
            if (impostazioni.riepilogoMattino) {
                RiepilogoMattinoWorker.pianifica(applicationContext, impostazioni.oraRiepilogo, sostituisci = false)
            }
            // Gli avvisi personali: spenti di norma, e `KEEP` come gli altri.
            if (impostazioni.soglie.qualcunaAccesa) SogliePersonaliWorker.pianifica(applicationContext)
        }
    }

    /**
     * Agganci per la galleria e le prove automatiche, per esempio
     *   adb shell am start -n .../.MainActivity --ei ora 2 --ei meteo 63
     * Impongono stati che il meteo vero non da' a richiesta.
     *
     * Solo con `BuildConfig.AGGANCI_CATTURA` (`-Pcattura=true`): l'Activity e'
     * esportata, e senza guardia qualunque app potrebbe far mostrare a Caelum
     * un'allerta che nessuno ha diramato. Non `BuildConfig.DEBUG`: AGP lo
     * ricava da `isDebuggable`, che qui e' falso anche in debug.
     */
    private fun applyExtras(intent: Intent?) {
        if (intent == null) return
        if (!BuildConfig.AGGANCI_CATTURA) return
        // La riga di log dice alla cattura quali agganci sono arrivati.
        Log.i(
            TAG,
            "agganci: ora=${intent.getIntExtra(EXTRA_HOUR, -1)} " +
                "sezione=${intent.getIntExtra(EXTRA_SECTION, -1)} " +
                "meteo=${intent.getIntExtra(EXTRA_WEATHER, -1)} " +
                "nuvolosita=${intent.getIntExtra(EXTRA_CLOUDS, -1)} " +
                "polline=${intent.getIntExtra(EXTRA_POLLINE, -1)} " +
                "allerta=${intent.getIntExtra(EXTRA_ALERT, -1)} " +
                "impostazioni=${intent.getBooleanExtra(EXTRA_IMPOSTAZIONI, false)} " +
                "legali=${intent.getBooleanExtra(EXTRA_LEGALI, false)} " +
                // Dice dal logcat se l'avvio ha ricevuto `--ez cattura true`.
                "cattura=${intent.getBooleanExtra(EXTRA_CAPTURE, false)}",
        )
        // Le animazioni si fermano solo se la cattura lo chiede (`--ez cattura
        // true`): la previsione arriva dopo il primo fotogramma, e con le molle
        // vive lo scatto dipenderebbe dall'attesa. Un avvio dall'icona ha un
        // Intent senza extra e non deve fermare niente.
        if (intent.getBooleanExtra(EXTRA_CAPTURE, false)) viewModel.scattoFermo()
        // La lingua degli scatti: l'emulatore della CI e' in inglese, e gli
        // scatti di riferimento sono in italiano (CONTESTO §49). Prima di
        // `setContent`, quindi gia' nel primo fotogramma.
        Lingua.diCodice(intent.getStringExtra(EXTRA_LINGUA))?.let { Lingue.forzata = it }
        intent.getIntExtra(EXTRA_HOUR, -1).takeIf { it >= 0 }?.let(viewModel::requestHour)
        intent.getIntExtra(EXTRA_WEATHER, -1).takeIf { it >= 0 }?.let(viewModel::forceWeatherCode)
        intent.getIntExtra(EXTRA_CLOUDS, -1).takeIf { it >= 0 }?.let(viewModel::forceCloudCover)
        intent.getIntExtra(EXTRA_POLLINE, -1).takeIf { it >= 0 }?.let(viewModel::forcePolline)
        intent.getIntExtra(EXTRA_MARE, -1).takeIf { it >= 0 }?.let(viewModel::forceMare)
        intent.getIntExtra(EXTRA_DAY, -1).takeIf { it >= 0 }?.let(viewModel::requestDay)
        intent.getIntExtra(EXTRA_SECTION, -1).takeIf { it >= 0 }?.let(viewModel::requestRoom)
        if (intent.getBooleanExtra(EXTRA_WELCOME, false)) viewModel.showWelcome()
        // Va letto dopo EXTRA_WELCOME: chi chiede l'uno non chiede l'altro,
        // ma se arrivassero insieme vince chiudere, che e' la richiesta piu'
        // specifica.
        if (intent.getBooleanExtra(EXTRA_SKIP_WELCOME, false)) viewModel.dismissWelcome()
        intent.getIntExtra(EXTRA_ALERT, -1).takeIf { it >= 0 }?.let(viewModel::forceAlert)
        if (intent.getBooleanExtra(EXTRA_GUIDE, false)) viewModel.apriGuida()
        // Le note legali stanno sopra le impostazioni, come quando ci si arriva
        // col dito: chiuderle riporta alle impostazioni, non al cielo.
        val legali = intent.getBooleanExtra(EXTRA_LEGALI, false)
        if (legali || intent.getBooleanExtra(EXTRA_IMPOSTAZIONI, false)) viewModel.openSettings()
        if (legali) viewModel.openLegali()
    }

    companion object {
        /** La sala da aprire, dal tocco su un widget (`WidgetKind.sala`). */
        const val EXTRA_SALA_WIDGET = "sala_widget"

        /** Apre il bollettino: dal tocco sulla notifica di un'allerta. */
        const val EXTRA_BOLLETTINO = "bollettino"

        /** Apre le località: dalla scorciatoia dell'icona. */
        const val EXTRA_LOCALITA = "localita"

        /** La citta' del widget toccato, da mostrare senza salvarla. */
        const val EXTRA_WIDGET_NOME = "widget_nome"
        const val EXTRA_WIDGET_REGIONE = "widget_regione"
        const val EXTRA_WIDGET_PAESE = "widget_paese"
        const val EXTRA_WIDGET_LAT = "widget_lat"
        const val EXTRA_WIDGET_LON = "widget_lon"

        /** Lo stesso di `WeatherViewModel`: la cattura in CI filtra su questo. */
        const val TAG = "meteo"

        /**
         * Dichiara che a guidare l'app e' la cattura: spegne le animazioni
         * (`UiState.animazioniIstantanee`). Va passato a ogni avvio dello
         * script; in `capture.sh` ci pensa l'helper `avvia`.
         */
        const val EXTRA_CAPTURE = "cattura"

        /** La lingua imposta per la cattura: `--es lingua it`, `en`, `de`, `fr` o `es`. */
        const val EXTRA_LINGUA = "lingua"

        const val EXTRA_HOUR = "ora"
        const val EXTRA_WEATHER = "meteo"

        /** La nuvolosita' oraria in percentuale: e' lei a decidere il cielo. */
        const val EXTRA_CLOUDS = "nuvolosita"

        /** Il livello del polline, da 0 a 4, per tre giorni e tutte le famiglie. */
        const val EXTRA_POLLINE = "polline"

        /** Il mare, in centimetri d'onda: la sezione in fondo a Sala VI. */
        const val EXTRA_MARE = "mare"

        /** Apre il dettaglio di un giorno senza gesti: le trascinate fanno cadere l'emulatore della CI. */
        const val EXTRA_DAY = "giorno"

        /**
         * Apre Sala su una scheda, per indice di `SalaRoom`: 0 oggi, 1 pioggia,
         * 2 luna, 3 aria, 4 vento, 5 UV, 6 mare, 7 neve. Un avvio al posto delle
         * trascinate, che fanno cadere l'emulatore della CI.
         */
        const val EXTRA_SECTION = "sezione"
        const val EXTRA_WELCOME = "benvenuto"

        /**
         * Chiude l'Ingresso scrivendo la preferenza: un tocco a coordinate fisse
         * smetteva di funzionare a ogni ritocco del layout.
         */
        const val EXTRA_SKIP_WELCOME = "saltabenvenuto"

        /**
         * Mette in scena un'allerta finta per gradino (1 gialla, 2 arancione,
         * 3 rossa): la fascia altrimenti si vede solo col maltempo vero.
         */
        const val EXTRA_ALERT = "allerta"

        /** Apre la guida all'uso: la cattura la fotografa, perche' da sola non compare. */
        const val EXTRA_GUIDE = "guida"

        /** Apre le impostazioni, o le note legali sopra di esse (serie inglese della cattura, CONTESTO §49.6). */
        const val EXTRA_IMPOSTAZIONI = "impostazioni"
        const val EXTRA_LEGALI = "legali"

    }
}
