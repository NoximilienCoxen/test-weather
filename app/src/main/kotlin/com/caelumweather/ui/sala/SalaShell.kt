package com.caelumweather.ui.sala

import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import com.caelumweather.lingua.tr
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.caelumweather.data.SkyState
import com.caelumweather.data.serveLaNeve
import com.caelumweather.data.StatoAllerteUfficiali
import com.caelumweather.data.WeatherAlert
import com.caelumweather.data.WeatherAlertsRepository
import com.caelumweather.data.Wmo
import com.caelumweather.prefs.CardTheme
import com.caelumweather.prefs.SettingsPrefs
import com.caelumweather.ui.SystemBarIcons
import com.caelumweather.ui.UiState
import com.caelumweather.ui.WeatherViewModel
import com.caelumweather.data.MoonPhase
import com.caelumweather.ui.motion.VibrazioniDellaScena
import com.caelumweather.ui.motion.rememberVibrazioniMeteo
import com.caelumweather.ui.motion.sistemaSenzaAnimazioni
import com.caelumweather.ui.sala.rooms.SalaAriaScreen
import com.caelumweather.ui.sala.rooms.SalaLunaScreen
import com.caelumweather.ui.sala.rooms.SalaMareScreen
import com.caelumweather.ui.sala.rooms.SalaNeveScreen
import com.caelumweather.ui.sala.rooms.SalaOggiScreen
import com.caelumweather.ui.sala.rooms.SalaPioggiaScreen
import com.caelumweather.ui.sala.rooms.SalaUvScreen
import com.caelumweather.ui.sala.rooms.SalaVentoScreen
import com.caelumweather.ui.scene.Scena as ScenaDAvvio
import com.caelumweather.ui.scene.tingiCielo
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/**
 * Caelum: sette sale in un carosello verticale, davanti a un cielo solo.
 *
 * Il fondo (cielo, colline, precipitazioni) e la cornice (intestazione,
 * colonna delle scorciatoie, barra delle ore) stanno qui, una volta sola; le
 * sale sono pannelli che ci passano davanti. Anche le animazioni vivono qui:
 * le sale ricevono numeri gia' smorzati e non sanno che esista una molla.
 */
// Il tirare per aggiornare di Material 3 e' ancora dichiarato sperimentale.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SalaShell(
    state: UiState,
    sky: SkyState,
    viewModel: WeatherViewModel,
    widthPx: Float,
    modifier: Modifier = Modifier,
    /** La scena del velo d'apertura: il cielo ne prende la tinta. Vedi [tingiCielo]. */
    scenaDAvvio: ScenaDAvvio? = null,
) {
    // Il mare c'e' solo dove c'e': la sua scheda, in fondo, compare quando
    // arrivano i dati del mare e sparisce cambiando localita'. La neve allo
    // stesso modo, ma subito dopo la pioggia: vedi `SalaRoom.NEVE`.
    val conMare = state.mareMostrato != null
    val conNeve = remember(state.forecast, state.nowIndex) { serveLaNeve(state.forecast, state.nowIndex) }
    val rooms = remember(conNeve, conMare) { SalaRoom.inOrdine(conNeve, conMare) }
    val scope = rememberCoroutineScope()

    // Se l'indizio "scorri in su" serve ancora: vedi `IndizioSfoglio`.
    val contesto = LocalContext.current
    val impostazioni = remember(contesto) { SettingsPrefs(contesto) }
    val sfogliate by remember(impostazioni) { impostazioni.settings.map { it.saleSfogliate } }
        .collectAsState(initial = true)

    val pagerState = rememberPagerState(
        initialPage = rooms.indexOf(state.room).coerceAtLeast(0),
        pageCount = { rooms.size },
    )

    // Si scrive nello stato solo sulla pagina posata, mai su quella sfiorata
    // durante un trascinamento.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            rooms.getOrNull(page)?.let(viewModel::showRoom)
            if (page > 0) impostazioni.setSaleSfogliate()
        }
    }

    // Quando la neve compare o sparisce, si resta sulla stessa scheda. La
    // neve sta in mezzo: senza questo, chi guarda la luna e cambia localita'
    // verso una senza neve si ritroverebbe sull'aria, perche' il carosello
    // tiene il numero della pagina e non la scheda. Se sparisce proprio la
    // neve che si stava guardando, si torna alla pioggia, che le sta accanto.
    LaunchedEffect(rooms) {
        val voluta = rooms.indexOf(state.room).takeIf { it >= 0 } ?: rooms.indexOf(SalaRoom.PIOGGIA)
        if (voluta >= 0 && voluta != pagerState.currentPage) pagerState.scrollToPage(voluta)
    }

    // L'aggancio di verifica automatica: `--ei sezione`, riletto per le sale.
    //
    // Legge la sala dalla richiesta e non da `state.room`, che il carosello
    // qui sopra riscrive da se' a ogni pagina posata: due scrittori sullo
    // stesso campo sono una gara, e la richiesta la perderebbe ogni volta che
    // la prima emissione - pagina zero - arriva prima che l'effetto la legga.
    LaunchedEffect(state.roomRequest) {
        val wanted = state.roomRequest ?: return@LaunchedEffect
        val page = rooms.indexOf(wanted)
        if (page >= 0 && page != pagerState.currentPage) pagerState.scrollToPage(page)
        viewModel.roomRequestHonoured()
    }

    val posizione = { pagerState.currentPage + pagerState.currentPageOffsetFraction }

    // Il carosello non resta mai a meta' fra due sale. Lo scorrimento annidato
    // dei pannelli lo sposta senza un gesto suo, e alzando il dito nel modo
    // sbagliato nessuno gli chiedeva di posarsi: la rete qui sotto lo posa
    // quando e' fermo, a dito alzato, fuori pagina. Il dito si segue a parte
    // (`ditoSulCarosello`): `isScrollInProgress` non vede lo scorrimento annidato.
    //
    // Dove porta un gesto lo decide il verso del dito, partendo dalla sala verso
    // cui il carosello stava gia' andando (`targetPage`): a colpetti rapidi la
    // sala visibile in cima rimandava sempre alla stessa. Serve una corsa oltre
    // [SOGLIA_COLPETTO] e un movimento vero in quel verso.
    var ditoSulCarosello by remember { mutableStateOf(false) }
    var paginaAlTocco by remember { mutableIntStateOf(0) }
    var posizioneAlTocco by remember { mutableFloatStateOf(0f) }
    var corsaDelDito by remember { mutableFloatStateOf(0f) }
    // Vero se il dito si e' alzato lanciando: vedi [VELOCITA_COLPETTO].
    var lancioDelDito by remember { mutableStateOf(false) }
    // La sala verso cui il carosello sta andando per un gesto: `targetPage` di
    // Compose, durante un aggancio, la dice solo dopo meta' strada - da 5,1 in
    // viaggio verso la 6 risponde ancora 5 - e il colpetto successivo si
    // perdeva. Si azzera quando il carosello si posa.
    var metaInCorso by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress }.collect { if (!it) metaInCorso = null }
    }
    // La sala che il dito ha chiesto, decisa all'alzata e tenuta finche' il
    // carosello non ci si posa. Vedi la garanzia qui sotto.
    var metaVoluta by remember { mutableStateOf<Int?>(null) }
    fun metaDelGesto(): Int {
        val pagina = pagerState.layoutInfo.pageSize.coerceAtLeast(1)
        val mosso = pagerState.currentPage + pagerState.currentPageOffsetFraction - posizioneAlTocco
        // Il dito in su porta alla sala dopo: la corsa e' negativa. Basta la
        // corsa lunga, o una corsa corta ma lanciata: vedi [VELOCITA_COLPETTO].
        val soglia = (if (lancioDelDito) SOGLIA_COLPETTO_LANCIATO else SOGLIA_COLPETTO) * pagina
        val verso = when {
            corsaDelDito < -soglia && mosso > 0.002f -> 1
            corsaDelDito > soglia && mosso < -0.002f -> -1
            else -> 0
        }
        return (paginaAlTocco + verso).coerceIn(0, (pagerState.pageCount - 1).coerceAtLeast(0))
            .also { metaInCorso = it }
    }
    val distanzaDelGesto = remember(pagerState) {
        object : PagerSnapDistance {
            override fun calculateTargetPage(
                startPage: Int,
                suggestedTargetPage: Int,
                velocity: Float,
                pageSize: Int,
                pageSpacing: Int,
            ): Int = metaDelGesto()
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow {
            !ditoSulCarosello && !pagerState.isScrollInProgress &&
                abs(pagerState.currentPageOffsetFraction) > 0.001f
        }.collectLatest { sospeso ->
            if (!sospeso) return@collectLatest
            delay(90)
            val meta = metaDelGesto()
            // Fuori da `collectLatest`: l'animazione stessa accende
            // `isScrollInProgress`, e quel cambio la cancellerebbe al primo passo.
            scope.launch { pagerState.animateScrollToPage(meta) }
        }
    }

    // ── La garanzia: dove il dito ha chiesto, ci si arriva ───────────────────
    //
    // Per un salto di una sala Compose non chiede a `PagerSnapDistance` dove
    // andare (`PagerSnapLayoutInfoProvider`), e a colpetti fitti il colpetto si
    // perdeva (CONTESTO §41.1). Quindi all'alzata si scrive la sala voluta, e a
    // carosello fermo, se non e' li', ce lo si porta. I 90 ms lasciano partire
    // il lancio.
    LaunchedEffect(pagerState) {
        snapshotFlow { Triple(pagerState.isScrollInProgress, ditoSulCarosello, metaVoluta) }
            .collectLatest { (scorre, dito, meta) ->
                if (scorre || dito || meta == null) return@collectLatest
                delay(90)
                if (pagerState.currentPage == meta && abs(pagerState.currentPageOffsetFraction) < 0.001f) {
                    metaVoluta = null
                    return@collectLatest
                }
                scope.launch { pagerState.animateScrollToPage(meta) }
            }
    }

    // Andare a una sala si scrive una volta sola (colonna, trattini, Sala I,
    // Sala II). Chi comanda una sala lo dice anche alla rete: se no un tocco su
    // un giorno della settimana, che cambia l'ora e accorcia il carosello di
    // qualche pixel, faceva tornare la rete alla sala del tocco.
    fun metaDaComando(pagina: Int) {
        metaVoluta = null
        paginaAlTocco = pagina
        posizioneAlTocco = pagina.toFloat()
        corsaDelDito = 0f
        lancioDelDito = false
    }

    fun vaiA(sala: SalaRoom) {
        val pagina = rooms.indexOf(sala)
        metaDaComando(pagina)
        scope.launch { pagerState.animateScrollToPage(pagina) }
    }

    // Il gemello senza molla, per il dito che trascina la colonna.
    //
    // Un tocco e' un salto e va raccontato: parte da dove sei, arriva dove hai
    // chiesto, e la molla e' il racconto. Un trascinamento no - il racconto e'
    // il dito, che sta gia' dicendo dove sta andando - e animare ogni sala
    // attraversata vorrebbe dire che il carosello insegue il dito con mezzo
    // secondo di ritardo e arriva dove era, non dov'e'.
    fun portaA(sala: SalaRoom) {
        val pagina = rooms.indexOf(sala)
        metaDaComando(pagina)
        scope.launch { pagerState.scrollToPage(pagina) }
    }

    // Il tasto indietro torna alla prima sala prima di chiudere l'app: da sei
    // stanze sotto, uscire non e' quasi mai la risposta cercata.
    BackHandler(enabled = pagerState.currentPage != 0) {
        metaDaComando(0)
        scope.launch { pagerState.animateScrollToPage(0) }
    }

    // E quando il carosello si posa senza un dito sopra, la partenza e' dove
    // si e' posato: un cambio di misura piu' tardi - una pastiglia che compare,
    // la barra che cambia altezza - non deve far rileggere un gesto vecchio.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { pagina ->
            if (!ditoSulCarosello && metaVoluta == null) {
                paginaAlTocco = pagina
                posizioneAlTocco = pagina.toFloat()
                corsaDelDito = 0f
            }
        }
    }

    // L'ora del giorno scelto, non l'ora di oggi. Toccando una colonna
    // della settimana tutto il resto la segue - cielo, scena, avvisi, pannello -
    // che e' la richiesta con cui Sala I e' stata rifatta. `detailHour` la
    // risolve gia': stessa ora, giorno giusto.
    val hour = state.detailHour ?: state.hour
    val codice = state.forcedWeatherCode ?: hour?.weatherCode
    val condition = salaConditionOf(codice)
    val fase = remember(sky) { faseContinua(sky) }

    // ── La scena, in numeri che scorrono ─────────────────────────────────────
    //
    // Sette scalari al posto di `condition`, `nevica` e `notte`: fra sereno e
    // coperto ci sono tutte le nuvolosita' del mondo, e con l'enum comparivano
    // tutte insieme, in un fotogramma, ogni volta che il cielo cambiava idea.
    val bersaglio = remember(sky, condition, hour, state.forcedCloudCover) {
        scenaBersaglio(
            sky = sky,
            condition = condition,
            nevicaWmo = Wmo.family(codice) == Wmo.Family.NEVE,
            // Imposta prima, vera poi: la stessa regola del codice una riga
            // sopra. Senza, con la copertura che viene dal dato vero gli scatti
            // a codice imposto ritraevano tutti lo stesso cielo.
            coperturaOraria = state.forcedCloudCover ?: hour?.cloudCover,
            pioggiaMm = hour?.precipitation,
        )
    }
    // Due interruttori, una richiesta sola. Quello delle impostazioni di
    // Caelum c'era gia'; quello del telefono - "rimuovi animazioni", che su una
    // pagina web si chiamerebbe `prefers-reduced-motion` - non lo leggeva
    // nessuno. Chi lo aveva spento nel sistema apriva quest'app e trovava un
    // cielo che si muoveva comunque, e doveva scoprire che c'era una seconda
    // levetta da abbassare. Si sommano, non si sostituiscono.
    val ridotte = state.animazioniRidotte || sistemaSenzaAnimazioni()
    val ferme = ridotte || state.animazioniIstantanee

    // Il colpetto sotto il dito: uno solo per tutta la cornice. Lo chiedono la
    // barra delle ore e la colonna delle scorciatoie, e due `remember` per lo
    // stesso vibratore sarebbero due tarature da tenere in fase.
    val vibrazioni = rememberVibrazioniMeteo()

    val m = mollaScena(state.animazioniIstantanee, ridotte)
    val scena = Scena(
        sole = animateFloatAsState(bersaglio.sole, m, label = "sole").value,
        copertura = animateFloatAsState(bersaglio.copertura, m, label = "copertura").value,
        tempesta = animateFloatAsState(bersaglio.tempesta, m, label = "tempesta").value,
        bagnato = animateFloatAsState(bersaglio.bagnato, m, label = "bagnato").value,
        ghiaccio = animateFloatAsState(bersaglio.ghiaccio, m, label = "ghiaccio").value,
        neve = animateFloatAsState(bersaglio.neve, m, label = "neve").value,
        notte = animateFloatAsState(bersaglio.notte, m, label = "notte").value,
    )

    // ── L'aria: nebbia, vento, caldo, gelo, dopo la pioggia ─────────────────
    //
    // Accanto alla scena e con le stesse molle (vedi [Atmosfera]). Viene
    // dall'ora mostrata come tutto il resto, quindi trascinando la barra delle
    // ore la nebbia si alza e il vento cala insieme al cielo.
    val atmosferaVoluta = remember(state.shownHours, state.selectedHour, codice, hour) {
        val ore = state.shownHours.ifEmpty { listOfNotNull(hour) }
        atmosferaBersaglio(ore, if (state.shownHours.isEmpty()) 0 else state.selectedHour, codice)
    }
    val atmosfera = Atmosfera(
        nebbia = animateFloatAsState(atmosferaVoluta.nebbia, m, label = "nebbia").value,
        vento = animateFloatAsState(atmosferaVoluta.vento, m, label = "vento").value,
        versoVento = animateFloatAsState(atmosferaVoluta.versoVento, m, label = "verso").value,
        caldo = animateFloatAsState(atmosferaVoluta.caldo, m, label = "caldo").value,
        gelo = animateFloatAsState(atmosferaVoluta.gelo, m, label = "gelo").value,
        dopoPioggia = animateFloatAsState(atmosferaVoluta.dopoPioggia, m, label = "dopo").value,
    )
    // Cio' che si posa sul vetro della scheda: la brina col gelo, le gocce con
    // la pioggia forte (non con neve o grandine, che non scivolano).
    val vetro = Vetro(
        gelo = atmosfera.gelo * (1f - scena.bagnato * 0.5f),
        pioggia = ((scena.bagnato - 0.7f) / 0.3f).coerceIn(0f, 1f) * (1f - scena.neve) * (1f - scena.ghiaccio),
    )

    // Quanto e' chiuso il cielo: un numero solo, da cui dipendono la sfumatura,
    // le colline e l'arco. Viene da valori gia' animati, quindi non ha bisogno
    // di una molla sua.
    val chiusura = livelloCielo(scena.copertura, scena.tempesta)
    // `remember` anche se la chiave e' animata: a cielo fermo una lista nuova a
    // ogni ricomposizione impedirebbe a `SalaCielo` di essere saltata.
    // La tinta della scena d'apertura sposta solo il colore, non la luce (vedi
    // `tingiCielo`), e sotto un fronte sparisce.
    val stops = remember(fase, chiusura, scena.neve, scena.notte, scena.tempesta, scenaDAvvio) {
        val base = cieloStops(fase, chiusura, scena.neve)
        if (scenaDAvvio == null) base
        else tingiCielo(base, scenaDAvvio, scena.notte, forza = FORZA_TINTA * (1f - scena.tempesta))
    }

    // ── Il tema, e il solo salto che resta ───────────────────────────────────
    //
    // Lo scalino di `temaScuro` non si tocca: e' la garanzia che nessun cielo
    // porti l'interfaccia nella fascia in cui nessun inchiostro regge. La cura
    // non e' appianarlo, e' attraversarlo nel tempo.
    // Il buio del cielo, a qualunque tema: decide cio' che sta sul cielo.
    val dkCieloBersaglio = if (temaScuroPerTempesta(condition)) 1f else temaScuro(sky)
    val dkBersaglio = when (state.cardTheme) {
        CardTheme.CHIARO -> 0f
        CardTheme.SCURO -> 1f
        CardTheme.AUTO -> dkCieloBersaglio
    }
    val dkCielo by animateFloatAsState(
        targetValue = dkCieloBersaglio,
        animationSpec = mollaCarta(state.animazioniIstantanee, ridotte),
        label = "temaCielo",
    )
    val dk by animateFloatAsState(
        targetValue = dkBersaglio,
        animationSpec = mollaCarta(state.animazioniIstantanee, ridotte),
        label = "tema",
    )
    val crepuscolo by animateFloatAsState(
        targetValue = crepuscolezza(fase),
        animationSpec = mollaCarta(state.animazioniIstantanee, ridotte),
        label = "crepuscolo",
    )
    // Due palette quando il tema e' scelto a mano. Le schede seguono la
    // scelta; cio' che sta sul cielo - intestazione, numero grande, colline,
    // barra delle ore, crediti - segue il cielo. In automatico sono la stessa.
    // I colori del telefono, se chiesti (Android 12+): il primario delle
    // due tinte che il telefono ricava dallo sfondo prende il posto
    // dell'arancione. Vedi `SalaPalette.conTelefono`.
    val contestoColori = LocalContext.current
    val accentiTelefono = remember(state.coloriTelefono) {
        if (state.coloriTelefono && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            fun tinta(c: androidx.compose.material3.ColorScheme) = TintaTelefono(
                primario = c.primary,
                suPrimario = c.onPrimary,
                carta = c.surfaceContainerLow,
                pagina = c.surface,
                chip = c.surfaceContainerHighest,
                filo = c.outlineVariant,
                inchiostro = c.onSurface,
                inchiostroSecondario = c.onSurfaceVariant,
            )
            tinta(dynamicLightColorScheme(contestoColori)) to tinta(dynamicDarkColorScheme(contestoColori))
        } else {
            null
        }
    }
    val paletteCielo = remember(dkCielo, crepuscolo, chiusura, accentiTelefono) {
        salaPalette(dkCielo, crepuscolo, chiusura).let { p ->
            accentiTelefono?.let { (chiaro, scuro) -> p.conTelefono(chiaro, scuro) } ?: p
        }
    }
    val palette = remember(dk, crepuscolo, chiusura, paletteCielo, accentiTelefono) {
        salaPalette(dk, crepuscolo, chiusura).let { p ->
            accentiTelefono?.let { (chiaro, scuro) -> p.conTelefono(chiaro, scuro) } ?: p
        }.conCieloDi(paletteCielo)
    }

    // ── Le icone delle barre di sistema ─────────────────────────────────
    //
    // Si decidono su cio' che c'e' davvero dietro: il fondo di una pagina a
    // schermo pieno, che segue il tema, oppure il cielo in alto e la collina in
    // fondo (CONTESTO §27.8).
    val paginaPiena = state.settingsOpen || state.locationsOpen || state.confrontoOpen ||
        state.legaliOpen || state.bollettinoAperto
    SystemBarIcons(
        behindStatusBar = if (paginaPiena) palette.schermoPieno else stops.first(),
        behindNavigationBar = if (paginaPiena) palette.schermoPieno else palette.collina3,
    )

    // ── L'orologio della scena ──────────────────────────────────────────
    //
    // Eccezione dichiarata alla regola dei zero fotogrammi a schermo fermo: il
    // cielo dietro le sale si muove sempre. `animazioniRidotte` lo spegne, e con
    // lui le vibrazioni.
    val tempo = rememberTempoScena(attivo = !ferme)

    // Il telefono sente cio' che cade, con lo stesso orologio che lo disegna.
    VibrazioniDellaScena(
        scena = scena,
        tempo = tempo,
        attiva = !ferme,
    )

    // La fase segue il giorno scelto, non l'oggi del telefono: scorrendo
    // alla notte di giovedi' la luna deve essere quella di giovedi'. Ed e' una
    // sola per tutta l'app - il cielo, Sala IV, la cella di Sala I e il
    // riquadro di Sala II - perche' quattro letture della stessa data
    // divergono al primo che ne aggiusta una.
    val giornoLuna = state.detailDay?.date ?: LocalDate.now()
    val faseLunare = remember(giornoLuna) { MoonPhase.at(giornoLuna) }

    val avvisi = remember(state.shownAlerts, hour?.time) { state.shownAlerts.attiveA(hour?.time) }
    // Quando all'ora mostrata non c'e' niente, la pastiglia annuncia la
    // prossima allerta ufficiale invece di dire "nessun avviso": vedi
    // [prossimaUfficiale].
    val prossima = remember(state.shownAlerts, hour?.time) {
        if (avvisi.isEmpty()) state.shownAlerts.prossimaUfficiale(hour?.time ?: LocalDateTime.now()) else null
    }
    val giorno = state.detailDay ?: state.forecast?.days?.firstOrNull()

    // Il giorno mostrato, scritto una volta e letto da tutte e sette. La
    // striscia di Sala I e la scheda di Sala II lo dicevano gia'; le altre
    // cinque no, e da "La pioggia" o da "Il vento" l'unico modo di sapere se
    // quei numeri erano di oggi o di giovedi' era risalire di due schermate.
    // Passa alla barra delle ore, che e' l'unico pezzo di cornice che sta
    // sotto ogni sala.
    val etichettaGiorno = remember(state.selectedDay, state.forecast) {
        val scelto = settimanaDi(state.forecast).getOrNull(state.selectedDay)
        // Corta, perche' divide una riga con l'ora e con la pillola del
        // ritorno al presente. "giovedì 18 set" accanto a "13:00" spingeva
        // l'ora contro la pillola sugli schermi stretti; "gio 18" no.
        when {
            scelto == null -> tr("oggi", "today", "heute", "aujourd'hui", "hoy")
            scelto.indice == 0 -> tr("oggi", "today", "heute", "aujourd'hui", "hoy")
            else -> "${scelto.breve} ${scelto.giornoDelMese}"
        }
    }

    // ── Larghezze ────────────────────────────────────────────────────────────
    //
    // Con la colonna, la scheda si ferma dove comincia il disco piu' grande
    // della colonna, con un filo d'aria: cinquantasei punti dal bordo destro,
    // quattordici dal sinistro. Erano sessantasei e ventisei, e le schede
    // erano strette. Con le schede larghe la colonna non c'e' e i margini
    // sono dodici per parte.
    val larghe = state.schedeLarghe
    // Tablet e pieghevoli aperti, in orizzontale: cielo a sinistra, schede
    // a destra. Da 840 punti di larghezza (la classe "espansa" di Material)
    // una colonna centrata copriva proprio il centro della scena, e sopra il
    // pannello restava una striscia di cielo bassa e larga. Affiancate, la
    // scena si vede intera e il pannello puo' salire quasi fino in cima: il
    // cielo non gli sta piu' sopra ma accanto. Sotto gli 840 punti non cambia
    // niente.
    val affiancato = with(LocalDensity.current) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp()
    } >= 840.dp
    val allineamentoSale = if (affiancato) Alignment.TopEnd else Alignment.TopCenter
    val margineAffiancato = if (affiancato) 24.dp else 0.dp
    val riservaColonna = if (larghe) 0.dp else 40.dp
    val margineSinistro = if (larghe) 12.dp else 14.dp
    val margineDestro = if (larghe) 12.dp else 16.dp

    // ── La guida all'uso ─────────────────────────────────────────────────────
    //
    // Si ricordano i riquadri dei pezzi che la guida illumina. Da sola parte
    // una volta, dopo il velo d'apertura e quando ci sono i dati; a mano,
    // dalle impostazioni. La cattura non la vede mai da sola: la chiede.
    var rIntestazione by remember { mutableStateOf<Rect?>(null) }
    var rScheda by remember { mutableStateOf<Rect?>(null) }
    var rColonna by remember { mutableStateOf<Rect?>(null) }
    var rBarra by remember { mutableStateOf<Rect?>(null) }
    // Il carosello nella radice, per il tetto dei pannelli e per sapere se un
    // dito appoggiato sta sul cielo o sulla scheda.
    var rCarosello by remember { mutableStateOf<Rect?>(null) }
    var altezzaRadice by remember { mutableFloatStateOf(0f) }
    var attesaFinita by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ATTESA_GUIDA_MS)
        attesaFinita = true
    }
    val guidaDaSola = !state.guidaVista && attesaFinita && state.welcomed &&
        !state.animazioniIstantanee && state.forecast != null &&
        !state.settingsOpen && !state.locationsOpen && !state.confrontoOpen &&
        !state.legaliOpen && !state.bollettinoAperto
    val guida = state.guidaAperta || guidaDaSola

    // ── Solo il cielo ────────────────────────────────────────────────────────
    //
    // Un dito tenuto premuto sul cielo libero fa scendere via schede, barra e
    // intestazione: resta la scena a tutto schermo, da guardare e da toccare.
    // Si torna con lo stesso gesto, con l'indietro o con la pastiglia in basso.
    // Il trascinamento in giu' non poteva essere il gesto: sulla prima sala
    // aggiorna, sulle altre torna alla sala prima.
    var soloCielo by rememberSaveable { mutableStateOf(false) }
    val viaDati by animateFloatAsState(
        targetValue = if (soloCielo) 1f else 0f,
        animationSpec = if (ferme) snap() else tween(durationMillis = 420),
        label = "soloCielo",
    )
    BackHandler(enabled = soloCielo) { soloCielo = false }
    // La luna di Sala IV sta nel cielo: mentre la si guarda, quella piccola
    // dell'arco si fa da parte, perche' due lune nello stesso cielo sono una
    // di troppo.
    val indiceLuna = rooms.indexOf(SalaRoom.LUNA)
    val lunaVelata = remember(pagerState) {
        {
            val pos = pagerState.currentPage + pagerState.currentPageOffsetFraction
            (1f - abs(pos - indiceLuna)).coerceIn(0f, 1f)
        }
    }

    CompositionLocalProvider(
        LocalDidascalie provides state.captionStyle,
        LocalVetro provides vetro,
        // Un interruttore solo per tutto cio' che si muove nelle schede e nei
        // pannelli: vedi `SalaMovimento.kt`.
        LocalMovimento provides !ferme,
        LocalPaletteCielo provides paletteCielo,
    ) {
        Box(modifier = modifier.fillMaxSize()) {
            SalaCielo(
                // Il cielo e' tutto sul cielo: nuvole e colline seguono l'ora, non il tema.
                palette = paletteCielo,
                stops = stops,
                scena = scena,
                sky = sky,
                faseLunare = faseLunare,
                tempo = tempo,
                modifier = Modifier.fillMaxSize(),
                // Il cielo si prende lo schermo intero, ma sole, luna e nuvole
                // scendono sotto la barra di stato: nel prototipo sono misurati
                // dentro la cornice dell'app, che li' comincia a zero.
                insetAlto = WindowInsets.systemBars.asPaddingValues().calculateTopPadding(),
                // Il cielo risponde al dito e all'inclinazione, tranne dove non
                // deve: chi ha chiesto meno movimento non si aspetta un sensore
                // acceso, e la cattura vuole scatti ripetibili.
                interattivo = !ferme,
                pollineOggi = state.pollineMostrato.firstOrNull()?.massimo ?: 0,
                atmosfera = atmosfera,
                lunaVelata = lunaVelata,
                onPressioneLunga = if (soloCielo) {
                    { soloCielo = false }
                } else {
                    null
                },
            )

            // Su uno schermo largo (tablet, pieghevoli, §38) schede,
            // intestazione, barra e colonna stanno in una colonna centrata; il
            // cielo resta da bordo a bordo. Uscita del tutto, la colonna non si
            // compone e il cielo sotto riceve ogni tocco.
            if (viaDati < 0.999f) Column(
                modifier = Modifier
                    .align(allineamentoSale)
                    .padding(end = margineAffiancato)
                    .widthIn(max = LARGHEZZA_SALE)
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 1f - viaDati
                        translationY = viaDati * 56.dp.toPx()
                    }
                    .systemBarsPadding(),
            ) {
                IntestazioneCaelum(
                    citta = state.place.name,
                    avvisi = avvisi,
                    prossima = prossima,
                    momento = hour?.time ?: LocalDateTime.now(),
                    ufficialiNonVerificate = state.statoUfficiali == StatoAllerteUfficiali.NON_ARRIVATE &&
                        state.forcedAlert == null,
                    palette = paletteCielo,
                    onImpostazioni = viewModel::openSettings,
                    onCitta = viewModel::openLocations,
                    onAvvisi = viewModel::apriBollettino,
                    modifier = Modifier
                        .padding(start = 22.dp, end = 26.dp, top = 12.dp)
                        .onGloballyPositioned { rIntestazione = it.boundsInRoot() },
                )

                // La citta' di un widget, in visita: si dice da dove viene e
                // come si torna a casa. Le pastiglie aprono il proprio spazio
                // comparendo; l'ultima casa resta ricordata per il nome mentre
                // la pastiglia se ne va.
                val casa = state.casa
                // Un ricordo e non uno stato: scriverlo non deve ricomporre.
                val ultimaCasa = remember { arrayOfNulls<com.caelumweather.data.Place>(1) }
                if (casa != null) ultimaCasa[0] = casa
                if (casa != null) BackHandler(onBack = viewModel::lasciaVisita)
                ComparsaMorbida(visibile = casa != null) {
                    val nome = (casa ?: ultimaCasa[0])?.name.orEmpty()
                    PastigliaAccento(
                        testo = tr("DAL WIDGET · TORNA A ${nome.uppercase()}", "FROM THE WIDGET · BACK TO ${nome.uppercase()}", "VOM WIDGET · ZURÜCK ZU ${nome.uppercase()}", "DEPUIS LE WIDGET · RETOUR À ${nome.uppercase()}", "DESDE EL WIDGET · VOLVER A ${nome.uppercase()}"),
                        palette = palette,
                        modifier = Modifier
                            .padding(start = 22.dp, top = 8.dp)
                            .clip(CircleShape)
                            .clickable(onClick = viewModel::lasciaVisita),
                    )
                }

                // Quando i numeri non sono di adesso, lo si dice qui. Aperta
                // senza rete l'app mostra l'ultima previsione rimasta su disco;
                // e' meglio dei trattini solo finche' non passa per quella di
                // adesso. Toccata, riprova.
                ComparsaMorbida(visibile = state.previsioneVecchia) {
                    PastigliaAccento(
                        testo = etichettaDatiVecchi(state.fetchedAt, senzaRete = state.error != null, occupato = state.servizioOccupato),
                        palette = palette,
                        modifier = Modifier
                            .padding(start = 22.dp, top = 8.dp)
                            .clip(CircleShape)
                            .clickable(onClickLabel = tr("riprova ad aggiornare", "try updating again", "erneut aktualisieren", "réessayer d'actualiser", "volver a intentar actualizar"), onClick = viewModel::aggiornaAMano),
                    )
                }

                // Il carosello lascia libero il fianco destro per la colonna.
                // Le sale si sfogliano in verticale, come dice la colonna; un
                // pannello lungo si scorre prima fino in fondo (scorrimento
                // annidato) e poi passa alla sala. Tirando in giu' dalla prima
                // sala si aggiorna; l'indicatore prende i colori della scheda.
                val tiro = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = state.aggiornandoAMano,
                    onRefresh = viewModel::aggiornaAMano,
                    state = tiro,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onGloballyPositioned {
                            rCarosello = it.boundsInRoot()
                            altezzaRadice = it.findRootCoordinates().size.height.toFloat()
                        },
                    indicator = {
                        // Non il cerchio di Material: un sole, una luna o
                        // un fiocco, secondo il cielo che c'e' (vedi
                        // `IndicatoreCielo`). Scende col dito, e a molla
                        // aperta resta a meta' della sua corsa finche' si
                        // carica.
                        val frazione = if (state.aggiornandoAMano) 1f else tiro.distanceFraction
                        val astro = when {
                            scena.neve > 0.5f && scena.bagnato > 0.05f -> AstroDiAttesa.FIOCCO
                            scena.notte > 0.5f -> AstroDiAttesa.LUNA
                            else -> AstroDiAttesa.SOLE
                        }
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(end = riservaColonna)
                                .graphicsLayer {
                                    val f = frazione.coerceIn(0f, 1.3f)
                                    translationY = (f * 64.dp.toPx()) - 44.dp.toPx()
                                    alpha = (f * 1.6f).coerceIn(0f, 1f)
                                    scaleX = 0.6f + 0.4f * f.coerceAtMost(1f)
                                    scaleY = scaleX
                                }
                                .size(46.dp)
                                // Il guscio cambia forma, alla maniera Expressive:
                                // vedi `formaDellIndicatore`.
                                .background(
                                    palette.panelSolido,
                                    formaDellIndicatore(state.aggiornandoAMano, frazione, movimento = !ferme),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            IndicatoreCielo(
                                astro = astro,
                                caricando = state.aggiornandoAMano,
                                tiro = frazione,
                                colore = palette.accent,
                                movimento = !ferme,
                            )
                        }
                    },
                ) {
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = riservaColonna)
                            // Solo guarda, nel primo passaggio e senza consumare
                            // niente: serve alla rete qui sopra per sapere se c'e'
                            // un dito appoggiato.
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val giu = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    ditoSulCarosello = true
                                    posizioneAlTocco = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                    // In viaggio, conta la sala d'arrivo: vedi `metaDelGesto`.
                                    paginaAlTocco = if (pagerState.isScrollInProgress) {
                                        metaInCorso ?: pagerState.targetPage
                                    } else {
                                        posizioneAlTocco.roundToInt()
                                    }
                                    corsaDelDito = 0f
                                    lancioDelDito = false
                                    val tracciatore = VelocityTracker()
                                    tracciatore.addPosition(giu.uptimeMillis, giu.position)
                                    try {
                                        do {
                                            val evento = awaitPointerEvent(PointerEventPass.Initial)
                                            evento.changes.firstOrNull { it.id == giu.id }?.let {
                                                corsaDelDito = it.position.y - giu.position.y
                                                tracciatore.addPosition(it.uptimeMillis, it.position)
                                            }
                                        } while (evento.changes.any { it.pressed })
                                        // Si decide qui, sull'alzata, prima che il
                                        // carosello (passaggio principale, dopo
                                        // questo) chieda dove posarsi.
                                        lancioDelDito = abs(tracciatore.calculateVelocity().y) >
                                            VELOCITA_COLPETTO.toPx()
                                        metaVoluta = metaDelGesto()
                                    } finally {
                                        ditoSulCarosello = false
                                    }
                                }
                            }
                        // Il dito tenuto sul cielo libero, sopra la scheda:
                        // vedi `soloCielo`. Solo guarda, come il blocco qui
                        // sopra, finche' il tempo non scade; un dito che si
                        // muove e' uno sfoglio e lascia stare.
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val giu = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val cima = rScheda?.top ?: return@awaitEachGesture
                                val origine = rCarosello?.top ?: return@awaitEachGesture
                                if (origine + giu.position.y >= cima) return@awaitEachGesture
                                val lasciato = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                    while (true) {
                                        val e = awaitPointerEvent(PointerEventPass.Initial)
                                        val c = e.changes.firstOrNull { it.id == giu.id } ?: break
                                        if (!c.pressed) break
                                        if ((c.position - giu.position).getDistance() > viewConfiguration.touchSlop) break
                                    }
                                    true
                                }
                                if (lasciato == null) {
                                    if (!ridotte) vibrazioni.scatto()
                                    soloCielo = true
                                }
                            }
                        },
                        // Tre centesimi di pagina, la stessa soglia della rete
                        // (`SOGLIA_COLPETTO`): un tremolio non cambia sala, un
                        // colpetto si'. Molla media e senza rimbalzo: si posa in
                        // un quarto di secondo, prima del colpetto dopo.
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pagerState,
                            pagerSnapDistance = distanzaDelGesto,
                            snapPositionalThreshold = SOGLIA_COLPETTO,
                            snapAnimationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                        ),
                    ) { page ->
                        // La scheda, ancorata in basso, scorre quando non ci sta
                        // (schermo corto, carattere di sistema grande) invece di
                        // farsi tagliare. Lo stato sta dentro `key(page)`: ogni
                        // sala ricorda il proprio.
                        val scorrimento = key(page) { rememberScrollState() }
                        //
                        // Lo scarto dal centro, per i pezzi della scheda: lo
                        // legge `ColonnaInRitardo` mentre posa i figli. Zero con
                        // le animazioni ferme, e il carosello resta nudo.
                        val scartoDellaScheda = remember(page, ferme) {
                            { if (ferme) 0f else pagerState.getOffsetDistanceInPages(page).coerceIn(-1f, 1f) }
                        }
                        // Almeno il 30 per cento dello schermo resta cielo:
                        // vedi `LocalAltezzaPannello`. Sotto i 260 punti non si
                        // scende, o su uno schermo basso il pannello sarebbe
                        // una feritoia.
                        val tetto = run {
                            val c = rCarosello
                            if (c == null || altezzaRadice <= 0f) {
                                Dp.Unspecified
                            } else {
                                with(LocalDensity.current) {
                                    // Affiancate, il cielo sta di lato: sopra
                                    // il pannello basta il minimo.
                                    val quota = if (affiancato) QUOTA_CIELO_AFFIANCATO else quotaCielo(this.fontScale)
                                    (c.bottom - 14.dp.toPx() - quota * altezzaRadice).toDp()
                                }.coerceAtLeast(260.dp)
                            }
                        }
                        CompositionLocalProvider(
                            LocalScartoSala provides scartoDellaScheda,
                            LocalAltezzaPannello provides tetto,
                        ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                // Il passaggio da una schermata all'altra. La
                                // scheda che se ne va si allontana - un poco piu'
                                // piccola, un poco piu' trasparente - e quella che
                                // arriva fa il contrario, cosi' lo scorrimento si
                                // legge come un cambio di pagina e non come un
                                // nastro che scorre. Si legge nel disegno, non
                                // nella composizione: niente ricomposizioni per
                                // fotogramma. Con le animazioni spente resta il
                                // carosello nudo.
                                .graphicsLayer {
                                    if (ferme) return@graphicsLayer
                                    val distanza = abs(pagerState.getOffsetDistanceInPages(page)).coerceIn(0f, 1f)
                                    val scala = 1f - RIENTRO_SCHEDA * distanza
                                    scaleX = scala
                                    scaleY = scala
                                    alpha = 1f - DISSOLVENZA_SCHEDA * distanza
                                }
                                .padding(start = margineSinistro, end = margineDestro, bottom = 14.dp),
                        ) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .verticalScroll(scorrimento)
                                    .onGloballyPositioned {
                                        if (page == pagerState.currentPage) rScheda = it.boundsInRoot()
                                    },
                            ) {
                                when (rooms.getOrNull(page)) {
                                    SalaRoom.OGGI -> SalaOggiScreen(
                                        state = state,
                                        sky = sky,
                                        palette = palette,
                                        viewModel = viewModel,
                                        faseLunare = faseLunare,
                                        onVai = ::vaiA,
                                    )
                                    SalaRoom.PIOGGIA -> SalaPioggiaScreen(
                                        state = state,
                                        palette = palette,
                                        onSelectHour = viewModel::selectHour,
                                        onSelectDay = viewModel::selectDay,
                                        onVaiAllaNeve = { vaiA(SalaRoom.NEVE) },
                                        movimento = !ferme,
                                    )
                                    SalaRoom.NEVE -> SalaNeveScreen(state = state, palette = palette)
                                    SalaRoom.LUNA -> SalaLunaScreen(palette = palette, giorno = giornoLuna, movimento = !ferme)
                                    SalaRoom.ARIA -> SalaAriaScreen(state = state, palette = palette)
                                    SalaRoom.VENTO -> SalaVentoScreen(state = state, palette = palette, movimento = !ferme)
                                    SalaRoom.UV -> SalaUvScreen(
                                        state = state,
                                        palette = palette,
                                        onSelectHour = viewModel::selectHour,
                                        movimento = !ferme,
                                    )
                                    SalaRoom.MARE -> SalaMareScreen(state = state, palette = palette, movimento = !ferme)
                                    null -> Unit
                                }
                            }
                        }
                        }
                    }
                }

                // L'indizio "scorri in su" finche' non si e' sfogliato; poi, senza
                // la colonna, i puntini delle sale nello stesso posto: nessuna
                // riga in piu' sotto le schede.
                val indizio = !sfogliate && pagerState.currentPage == 0
                IndizioSfoglio(
                    visibile = indizio,
                    prossima = rooms.getOrNull(1)?.heading ?: "",
                    palette = paletteCielo,
                    movimento = !ferme,
                    modifier = Modifier.fillMaxWidth().padding(end = riservaColonna, bottom = 6.dp),
                )
                if (larghe && !indizio) {
                    PuntiniSale(
                        sale = rooms,
                        corrente = pagerState.currentPage,
                        palette = palette,
                        onVai = ::vaiA,
                        posizione = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                        // Un filo d'aria fra i puntini e il bottone "torna all'ora
                        // attuale": mirando l'uno non si prende l'altro.
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }

                BarraDelleOre(
                    // Le ore del giorno mostrato, senza ripieghi. Qui c'era
                    // un `ifEmpty { state.hours }`: con un giorno senza ore la
                    // barra dipingeva oggi sotto l'intestazione di un altro
                    // giorno. Un binario spento dice la verita'; quello pieno
                    // di un giorno sbagliato no.
                    hours = state.shownHours,
                    selected = state.selectedHour,
                    oraAttuale = state.nowIndex,
                    giorno = etichettaGiorno,
                    palette = palette,
                    alba = giorno?.sunrise,
                    tramonto = giorno?.sunset,
                    onSelect = viewModel::selectHour,
                    onTick = { if (!ridotte) vibrazioni.scatto() },
                    onTornaOra = viewModel::backToNow,
                    modifier = Modifier
                        .padding(start = 26.dp, end = if (larghe) 26.dp else 62.dp)
                        .onGloballyPositioned { rBarra = it.boundsInRoot() },
                )

                // Il credito delle fonti sta qui, accanto ai dati. La
                // licenza di Open-Meteo chiede un collegamento "next to any
                // location Open-Meteo data are displayed": la barra delle ore
                // e' sotto ogni sala, e quindi lo e' anche questa riga.
                // CONTESTO §47, e le parole in `Fonti`.
                RigaCrediti(
                    palette = palette,
                    onLicenze = viewModel::openLegali,
                    modifier = Modifier.padding(start = 26.dp, end = if (larghe) 26.dp else 62.dp, top = 2.dp),
                )
            }

            // La via del ritorno, l'unica cosa sopra il cielo intero.
            if (viaDati > 0.001f) {
                PastigliaAccento(
                    testo = tr("TORNA AI DATI", "BACK TO THE DATA", "ZURÜCK ZU DEN DATEN", "RETOUR AUX DONNÉES", "VOLVER A LOS DATOS"),
                    palette = palette,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .systemBarsPadding()
                        .padding(bottom = 28.dp)
                        .graphicsLayer { alpha = viaDati }
                        .clip(CircleShape)
                        .clickable { soloCielo = false },
                )
            }

            // Niente trattini orizzontali: la colonna dice gia' dove sei e
            // segue il dito (`posizione`), e i sessanta punti vanno alle schede.
            if (!larghe && viaDati < 0.999f) Box(
                // Lo stesso tetto della colonna qui sopra: la colonna delle
                // sale sta accanto alle schede, non sul bordo di un tablet.
                modifier = Modifier
                    .align(allineamentoSale)
                    .padding(end = margineAffiancato)
                    .widthIn(max = LARGHEZZA_SALE)
                    .fillMaxSize(),
            ) { ColonnaScorciatoie(
                sale = rooms,
                corrente = rooms.getOrNull(pagerState.currentPage) ?: SalaRoom.OGGI,
                posizione = posizione,
                palette = palette,
                movimento = !ferme,
                onVai = ::vaiA,
                onPorta = ::portaA,
                onTick = { if (!ridotte) vibrazioni.scatto() },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    // Dieci punti prima, sei adesso, e i dischi non si sono
                    // spostati: il bersaglio e' cresciuto di cinque punti per
                    // lato attorno al disco, e questo margine li restituisce.
                    // Cio' che cambia e' l'area sensibile, che ora comincia a
                    // sei punti dal vetro invece che a dieci.
                    .padding(end = 6.dp)
                    .onGloballyPositioned { rColonna = it.boundsInRoot() },
            ) }

            // ── L'ordine di questi blocchi e' funzionale ──────────────────
            //
            // Le localita' si compongono dopo le impostazioni: si aprono da li',
            // quindi devono stare sopra, e `BackHandler` da' la precedenza
            // all'ultimo registrato (uno `zIndex` non basterebbe). Riordinarli
            // riapre il difetto.
            val scorrimentoImpostazioni by animateFloatAsState(
                targetValue = if (state.settingsOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                label = "impostazioni",
            )
            if (scorrimentoImpostazioni > 0.001f) {
                val scalaPannelloImpostazioni = indietroPredittivo(attivo = state.settingsOpen, alIndietro = viewModel::closeSettings)
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = scalaPannelloImpostazioni; scaleY = scalaPannelloImpostazioni }
                        .offset { IntOffset((-(1f - scorrimentoImpostazioni) * widthPx).roundToInt(), 0) },
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    SalaImpostazioniScreen(
                        state = state,
                        palette = palette,
                        onToggleAnimazioni = viewModel::setAnimazioniRidotte,
                        onToggleColoriTelefono = viewModel::setColoriTelefono,
                        onToggleWidgetColori = viewModel::setWidgetColoriTelefono,
                        onToggleSchedeLarghe = viewModel::setSchedeLarghe,
                        onApriGuida = viewModel::apriGuida,
                        onToggleNotifichePioggia = viewModel::setNotifichePioggia,
                        onToggleNotificheAllerte = viewModel::setNotificheAllerte,
                        onToggleRiepilogo = viewModel::setRiepilogoMattino,
                        onChooseOraRiepilogo = viewModel::setOraRiepilogo,
                        onToggleOmbrello = viewModel::setAvvisoOmbrello,
                        onChooseOraOmbrello = viewModel::setOraOmbrello,
                        onToggleCambioPrevisione = viewModel::setAvvisoCambioPrevisione,
                        onToggleSoglia = viewModel::setSoglia,
                        onChooseSoglia = viewModel::setValoreSoglia,
                        onToggleSoglieAltre = viewModel::setSoglieAltreLocalita,
                        onChooseTheme = viewModel::setCardTheme,
                        onChooseUnit = viewModel::setUnit,
                        onChooseWindUnit = viewModel::setWindUnit,
                        onChooseCaptionStyle = viewModel::setCaptionStyle,
                        onToggleAlert = viewModel::setAlertToggle,
                        onApriLocalita = viewModel::openLocations,
                        onAggiorna = { viewModel.refresh(forzata = true) },
                        onApriLegali = viewModel::openLegali,
                        onClose = viewModel::closeSettings,
                    )
                }
            }

            val scorrimentoLocalita by animateFloatAsState(
                targetValue = if (state.locationsOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                label = "localita",
            )
            if (scorrimentoLocalita > 0.001f) {
                val scalaPannelloLocalita = indietroPredittivo(attivo = state.locationsOpen, alIndietro = viewModel::closeLocations)
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = scalaPannelloLocalita; scaleY = scalaPannelloLocalita }
                        .offset { IntOffset(((1f - scorrimentoLocalita) * widthPx).roundToInt(), 0) },
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    SalaLocalitaScreen(
                        state = state,
                        palette = palette,
                        onPick = viewModel::choosePlace,
                        // Due funzioni distinte, e non due nomi per lo stesso
                        // interruttore: toccare nei risultati una citta' gia'
                        // salvata la cancellava, in silenzio, mentre chi
                        // guardava aveva appena chiesto di aggiungerla.
                        onAdd = viewModel::addFavorite,
                        onRemove = viewModel::removeFavorite,
                        onSearch = viewModel::search,
                        onUseLocation = viewModel::useDeviceLocation,
                        onClose = viewModel::closeLocations,
                        onConfronta = viewModel::openConfronto,
                    )
                }
            }

            // Il confronto si apre dalle localita', quindi entra davanti a
            // loro e registra l'indietro dopo: stessa regola dei blocchi sopra.
            val scorrimentoConfronto by animateFloatAsState(
                targetValue = if (state.confrontoOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                label = "confronto",
            )
            if (scorrimentoConfronto > 0.001f) {
                val scalaPannelloConfronto = indietroPredittivo(attivo = state.confrontoOpen, alIndietro = viewModel::closeConfronto)
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = scalaPannelloConfronto; scaleY = scalaPannelloConfronto }
                        .offset { IntOffset(((1f - scorrimentoConfronto) * widthPx).roundToInt(), 0) },
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    SalaConfrontoScreen(
                        state = state,
                        palette = palette,
                        onPick = viewModel::scegliDalConfronto,
                        onClose = viewModel::closeConfronto,
                    )
                }
            }

            // Le note legali per ultime, per la stessa ragione delle localita'
            // (si aprono dalle impostazioni). Fra loro e le localita' l'ordine
            // non conta: non si sovrappongono mai.
            val scorrimentoLegali by animateFloatAsState(
                targetValue = if (state.legaliOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                label = "legali",
            )
            if (scorrimentoLegali > 0.001f) {
                val scalaPannelloLegali = indietroPredittivo(attivo = state.legaliOpen, alIndietro = viewModel::closeLegali)
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = scalaPannelloLegali; scaleY = scalaPannelloLegali }
                        .offset { IntOffset(((1f - scorrimentoLegali) * widthPx).roundToInt(), 0) },
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    SalaLegaliScreen(palette = palette, onClose = viewModel::closeLegali)
                }
            }

            // Il bollettino si apre dalla pastiglia in cima alla sala, mai da
            // un altro pannello: con loro non si sovrappone, e basta che stia
            // dopo per avere l'indietro per primo.
            val scorrimentoBollettino by animateFloatAsState(
                targetValue = if (state.bollettinoAperto) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.9f, stiffness = 420f),
                label = "bollettino",
            )
            if (scorrimentoBollettino > 0.001f) {
                val scalaPannelloBollettino = indietroPredittivo(attivo = state.bollettinoAperto, alIndietro = viewModel::chiudiBollettino)
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = scalaPannelloBollettino; scaleY = scalaPannelloBollettino }
                        .offset { IntOffset(((1f - scorrimentoBollettino) * widthPx).roundToInt(), 0) },
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    SalaBollettinoScreen(
                        avvisi = state.shownAlerts,
                        luogo = state.place.name,
                        adesso = state.forecast?.nowThere() ?: LocalDateTime.now(),
                        senzaRete = state.error != null,
                        palette = palette,
                        onClose = viewModel::chiudiBollettino,
                        statoUfficiali = state.statoUfficiali,
                        fontePosto = WeatherAlertsRepository.fonteDi(state.place.country, state.place.countryCode),
                    )
                }
            }

            // Ultima, sopra tutto e ultima a registrare l'indietro.
            if (guida) {
                // Il cielo non e' un pezzo misurabile: e' lo spazio fra
                // l'intestazione e la scheda.
                val cieloGuida = rIntestazione?.let { alto ->
                    val basso = rScheda?.top ?: (alto.bottom + 260f)
                    val destra = rColonna?.left ?: (widthPx - alto.left)
                    Rect(alto.left, alto.bottom + 8f, destra - 8f, maxOf(alto.bottom + 60f, basso - 16f))
                }
                GuidaSala(
                    passi = passiGuida(
                        cielo = cieloGuida,
                        intestazione = rIntestazione,
                        scheda = rScheda,
                        colonna = if (larghe) null else rColonna,
                        barra = rBarra,
                    ),
                    palette = palette,
                    movimento = !ferme,
                    onFine = viewModel::chiudiGuida,
                )
            }
        }
    }
}

/**
 * La pastiglia dei dati vecchi: "SENZA RETE · DATI DELLE 14:10", "DATI DI IERI
 * 18:40". Il prefisso solo quando l'ultima richiesta e' davvero fallita; se il
 * servizio ha rifiutato per troppe richieste la rete c'e', e si dice quello.
 */
private fun etichettaDatiVecchi(quando: LocalDateTime?, senzaRete: Boolean, occupato: Boolean = false): String {
    val prima = when {
        occupato -> tr("SERVIZIO OCCUPATO · ", "SERVICE BUSY · ", "DIENST AUSGELASTET · ", "SERVICE SATURÉ · ", "SERVICIO SATURADO · ")
        senzaRete -> tr("SENZA RETE · ", "OFFLINE · ", "OFFLINE · ", "HORS LIGNE · ", "SIN RED · ")
        else -> ""
    }
    if (quando == null) return prima + tr("DATI NON AGGIORNATI", "DATA NOT UPDATED", "DATEN NICHT AKTUALISIERT", "DONNÉES NON ACTUALISÉES", "DATOS SIN ACTUALIZAR")
    val ora = oraMinuto(quando)
    val oggi = LocalDate.now()
    val dati = when (quando.toLocalDate()) {
        oggi -> tr("DATI DELLE $ora", "DATA FROM $ora", "DATEN VON $ora", "DONNÉES DE $ora", "DATOS DE LAS $ora")
        oggi.minusDays(1) -> tr("DATI DI IERI $ora", "DATA FROM YESTERDAY $ora", "DATEN VON GESTERN $ora", "DONNÉES D'HIER $ora", "DATOS DE AYER $ora")
        else -> tr("DATI DEL ${quando.dayOfMonth}/${quando.monthValue} $ora", "DATA FROM ${quando.dayOfMonth}/${quando.monthValue} $ora", "DATEN VOM ${quando.dayOfMonth}.${quando.monthValue}. $ora", "DONNÉES DU ${quando.dayOfMonth}/${quando.monthValue} $ora", "DATOS DEL ${quando.dayOfMonth}/${quando.monthValue} $ora")
    }
    return prima + dati
}

private fun oraMinuto(t: LocalDateTime): String =
    String.format(java.util.Locale.ITALY, "%02d:%02d", t.hour, t.minute)

/**
 * Di quanto il carosello deve spostarsi perche' il gesto cambi sala: tre
 * centesimi di pagina, una settantina di pixel su un telefono. Sotto e' un
 * dito che trema; sopra e' un colpetto, e porta alla sala dopo.
 */
private const val SOGLIA_COLPETTO = 0.03f

/**
 * La corsa che basta se il dito e' stato lanciato: un centesimo e mezzo di
 * pagina. A colpetti fitti la corsa si accorcia sotto [SOGLIA_COLPETTO]; la
 * velocita' distingue il lancio corto dal tremolio (CONTESTO §41.1).
 */
private const val SOGLIA_COLPETTO_LANCIATO = 0.015f

/** Oltre questa velocita' all'alzata il dito ha lanciato, non tremato. */
private val VELOCITA_COLPETTO = 300.dp

/**
 * Quanto si rimpicciolisce una scheda a una pagina di distanza: un decimo,
 * come il ritorno predittivo dei pannelli. Abbastanza da vedere che la scheda
 * si allontana, non tanto da sembrare un'altra app.
 */
private const val RIENTRO_SCHEDA = 0.10f

/** Quanto sbiadisce, alla stessa distanza: a meta' strada e' ancora leggibile. */
private const val DISSOLVENZA_SCHEDA = 0.65f

/**
 * Il tetto di larghezza delle sale: oltre, su tablet e pieghevoli aperti, le
 * schede restano larghe quanto su un telefono grande e si centrano. I telefoni
 * stanno sotto (il Pixel 9 Pro e' largo 427 punti), quindi per loro non cambia
 * niente.
 */
private val LARGHEZZA_SALE = 520.dp

/** Con cielo e schede affiancati (`affiancato`), quanto cielo resta sopra il pannello. */
private const val QUOTA_CIELO_AFFIANCATO = 0.08f

/** Il velo d'apertura dura al massimo poco piu' di tre secondi: dopo, la guida. */
private const val ATTESA_GUIDA_MS = 3800L

/**
 * Gli avvisi in corso all'ora mostrata, il piu' grave per primo.
 *
 * Si filtrano sull'ora scelta e non sull'adesso: la barra delle ore sposta
 * tutta la schermata avanti e indietro nella giornata, e una pastiglia che
 * dicesse "allerta temporali" mentre si guarda una mattina serena starebbe
 * parlando di un altro momento.
 */
private fun List<WeatherAlert>.attiveA(momento: LocalDateTime?): List<WeatherAlert> {
    if (momento == null) return this
    return filter { avviso ->
        val dopoInizio = avviso.onset?.let { !momento.isBefore(it) } ?: true
        val primaDellaFine = avviso.expires?.let { !momento.isAfter(it) } ?: true
        dopoInizio && primaDellaFine
    }.sortedByDescending { it.level.weight }
}

/**
 * La prossima allerta ufficiale che comincia dopo [momento], o nulla: le
 * allerte escono con uno o due giorni d'anticipo, e la pastiglia non deve dire
 * "nessun avviso" se una e' gia' emessa. Solo le ufficiali; a parita' di
 * inizio vince la piu' grave.
 */
internal fun List<WeatherAlert>.prossimaUfficiale(momento: LocalDateTime): WeatherAlert? =
    filter { it.official && it.onset?.isAfter(momento) == true }
        .minWithOrNull(compareBy<WeatherAlert> { it.onset }.thenByDescending { it.level.weight })

/**
 * Quanto del colore della scena d'apertura entra nel cielo: meta', su una
 * fermata neutra. Su una gia' colorata - l'azzurro del sereno, l'arancione del
 * tramonto - `tingiCielo` ne mette di meno da se'.
 */
private const val FORZA_TINTA = 0.5f


/**
 * La palette di cio' che sta sul cielo, per chi disegna sia sul cielo sia su
 * un pannello (il numero grande di Sala I sta sopra la sua scheda). Uguale a
 * quella dei pannelli col tema automatico; diversa col tema scelto a mano.
 * Nulla fuori dalla Shell: chi la legge ripiega sulla sua.
 */
val LocalPaletteCielo = androidx.compose.runtime.compositionLocalOf<SalaPalette?> { null }

/**
 * La parte dello schermo che resta sempre al cielo, in ogni sala.
 *
 * Era il 40 per cento, e le schede piene scorrevano dentro di se': col
 * carosello verticale voleva dire due gesti per cambiare sala. Al 30 per
 * cento il cielo resta una fascia ampia sopra la scheda, e le schede - rese
 * piu' dense - ci stanno intere senza nascondere niente.
 */
private const val QUOTA_CIELO = 0.30f

/**
 * Col testo grande il cielo cede il posto. Chi ingrandisce i caratteri
 * dalle impostazioni del telefono ha bisogno di leggere prima che di guardare
 * il cielo: a 1,3 le schede piene superavano il tetto di un centinaio di
 * punti e tornavano a scorrere dentro di se'. La quota del cielo scende col
 * crescere dei caratteri - un sesto dello schermo a 1,3, un dodicesimo da
 * 1,5 in su - e le schede salgono quanto serve. Oltre, a ingrandimenti
 * estremi, una scheda puo' ancora scorrere: meglio che tagliare il testo.
 */
internal fun quotaCielo(fontScale: Float): Float =
    (QUOTA_CIELO - (fontScale - 1f).coerceAtLeast(0f) * 0.45f).coerceIn(0.08f, QUOTA_CIELO)
