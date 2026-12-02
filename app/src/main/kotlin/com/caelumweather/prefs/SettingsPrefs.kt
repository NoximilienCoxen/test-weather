package com.caelumweather.prefs

import com.caelumweather.lingua.tr
import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.caelumweather.data.Place
import com.caelumweather.data.WeatherModel
import com.caelumweather.data.hasFiniteCoordinates
import com.caelumweather.data.key
import com.caelumweather.notifiche.RiepilogoMattinoWorker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Unita' della temperatura.
 *
 * La conversione sta qui e non nella rete: cambiare unita' non deve costare una
 * richiesta e un'attesa davanti a una schermata vuota.
 */
enum class TempUnit(val symbol: String) {
    CELSIUS("°C"),
    FAHRENHEIT("°F"),
    ;

    fun from(celsius: Double): Double =
        if (this == CELSIUS) celsius else celsius * 9.0 / 5.0 + 32.0
}

/**
 * La carta di Sala: segue l'ora (AUTO), oppure l'interruttore manuale
 * (CHIARO/SCURO) che ha sempre la precedenza.
 */
enum class CardTheme { AUTO, CHIARO, SCURO }

/** L'unita' di velocita' del vento mostrata in Sala VI. */
enum class SalaWindUnit(private val ita: String, private val eng: String, private val ted: String, private val fra: String, private val spa: String) {
    KMH("km/h", "km/h", "km/h", "km/h", "km/h"),
    MS("m/s", "m/s", "m/s", "m/s", "m/s"),
    KN("nodi", "kn", "kn", "nœuds", "nudos"),
    ;

    val label: String get() = tr(ita, eng, ted, fra, spa)

    /** Da metri al secondo, che e' l'unita' in cui viaggia il dato. */
    fun from(metresPerSecond: Double): Double = when (this) {
        KMH -> metresPerSecond * 3.6
        MS -> metresPerSecond
        KN -> metresPerSecond * 1.9438444924
    }
}

/** Quanto raccontano le didascalie sotto il titolo di ogni sala. */
enum class CaptionStyle { BREVI, COMPLETE }

/** Quali avvisi calcolati sono richiesti, sala per sala. */
data class AlertToggles(
    val pioggiaIntensa: Boolean = true,
    val temporali: Boolean = true,
    val uvAlto: Boolean = true,
    val ventoForte: Boolean = false,
    /**
     * Caldo, freddo intenso e neve calcolati comparivano sempre, senza
     * interruttore. Adesso ce l'hanno, **accesi di norma**: chi aggiorna
     * l'app non perde niente di cio' che vedeva (CONTESTO §84).
     */
    val caldo: Boolean = true,
    val freddo: Boolean = true,
    val neve: Boolean = true,
)

enum class AlertToggleKind { PIOGGIA, TEMPORALE, UV, VENTO, CALDO, FREDDO, NEVE }

/**
 * Le cose su cui si puo' chiedere un avviso con una soglia propria.
 *
 * **L'ordine e' quello delle righe nelle impostazioni, e `ordinal` entra nel
 * numero della notifica**: le due nuove stanno in fondo, cosi' quelle di prima
 * non cambiano numero.
 */
enum class TipoSoglia { GELO, CALDO, VENTO, PIOGGIA, UV }

/**
 * Gli avvisi personali: cinque soglie che sceglie chi usa l'app, e una notifica
 * quando la previsione le passa (`notifiche/SogliePersonaliWorker`).
 *
 * **Spenti di norma, tutti.** Non sono allerte: sono la previsione
 * confrontata con un numero che ha scelto la persona, e la notifica lo dice.
 * Le temperature sono in gradi Celsius e il vento in km/h qualunque unita' si
 * mostri: una soglia e' un numero salvato, e cambiare unita' non deve spostarla.
 */
data class SogliePersonali(
    val gelo: Boolean = false,
    val geloGradi: Int = GELO_PREDEFINITO,
    val caldo: Boolean = false,
    val caldoGradi: Int = CALDO_PREDEFINITO,
    val vento: Boolean = false,
    val ventoKmh: Int = VENTO_PREDEFINITO,
    val pioggia: Boolean = false,
    /** Pioggia da questa intensita' in su, in millimetri l'ora. */
    val pioggiaMm: Int = PIOGGIA_PREDEFINITA,
    val uv: Boolean = false,
    /** Indice UV da questo in su. */
    val uvIndice: Int = UV_PREDEFINITO,
    /**
     * Guardare anche le localita' salvate, non solo quella dell'app.
     *
     * Spento di norma: ogni localita' in piu' e' una richiesta in piu' a ogni
     * giro, e chi ha salvato dieci citta' non vuole dieci notifiche.
     */
    val altreLocalita: Boolean = false,
) {
    val qualcunaAccesa: Boolean get() = gelo || caldo || vento || pioggia || uv

    fun accesa(tipo: TipoSoglia): Boolean = when (tipo) {
        TipoSoglia.GELO -> gelo
        TipoSoglia.CALDO -> caldo
        TipoSoglia.VENTO -> vento
        TipoSoglia.PIOGGIA -> pioggia
        TipoSoglia.UV -> uv
    }

    fun valore(tipo: TipoSoglia): Int = when (tipo) {
        TipoSoglia.GELO -> geloGradi
        TipoSoglia.CALDO -> caldoGradi
        TipoSoglia.VENTO -> ventoKmh
        TipoSoglia.PIOGGIA -> pioggiaMm
        TipoSoglia.UV -> uvIndice
    }

    fun con(tipo: TipoSoglia, accesa: Boolean): SogliePersonali = when (tipo) {
        TipoSoglia.GELO -> copy(gelo = accesa)
        TipoSoglia.CALDO -> copy(caldo = accesa)
        TipoSoglia.VENTO -> copy(vento = accesa)
        TipoSoglia.PIOGGIA -> copy(pioggia = accesa)
        TipoSoglia.UV -> copy(uv = accesa)
    }

    fun conValore(tipo: TipoSoglia, valore: Int): SogliePersonali = when (tipo) {
        TipoSoglia.GELO -> copy(geloGradi = valore)
        TipoSoglia.CALDO -> copy(caldoGradi = valore)
        TipoSoglia.VENTO -> copy(ventoKmh = valore)
        TipoSoglia.PIOGGIA -> copy(pioggiaMm = valore)
        TipoSoglia.UV -> copy(uvIndice = valore)
    }

    companion object {
        /** Minima da questa in giu', in gradi Celsius. Tre e' la brina sui prati. */
        val GELO_POSSIBILI = listOf(-5, 0, 3)
        const val GELO_PREDEFINITO = 0

        /** Massima da questa in su, in gradi Celsius. */
        val CALDO_POSSIBILI = listOf(30, 33, 36)
        const val CALDO_PREDEFINITO = 33

        /** Raffiche da questa in su, in km/h. */
        val VENTO_POSSIBILI = listOf(40, 60, 80)
        const val VENTO_PREDEFINITO = 60

        /**
         * Millimetri in un'ora: 2 e' pioggia che si sente (la "moderata" dei
         * bollettini parte da 2,5), 5 e' forte, 10 e' un rovescio da nubifragio.
         */
        val PIOGGIA_POSSIBILI = listOf(2, 5, 10)
        const val PIOGGIA_PREDEFINITA = 5

        /** 6 e' l'inizio dell'"alto" dell'OMS, 8 il "molto alto", 11 l'"estremo". */
        val UV_POSSIBILI = listOf(6, 8, 11)
        const val UV_PREDEFINITO = 8

        fun possibili(tipo: TipoSoglia): List<Int> = when (tipo) {
            TipoSoglia.GELO -> GELO_POSSIBILI
            TipoSoglia.CALDO -> CALDO_POSSIBILI
            TipoSoglia.VENTO -> VENTO_POSSIBILI
            TipoSoglia.PIOGGIA -> PIOGGIA_POSSIBILI
            TipoSoglia.UV -> UV_POSSIBILI
        }

        /** Quante localita' salvate si guardano oltre a quella dell'app. */
        const val ALTRE_LOCALITA_MAX = 5
    }
}

/** Tutto cio' che l'utente ha scelto e che deve sopravvivere alla chiusura. */
data class Settings(
    val place: Place = Place.FORLI,
    val unit: TempUnit = TempUnit.CELSIUS,
    /**
     * Vero quando il posto lo decide il telefono.
     *
     * Il posto resta comunque salvato per intero: cosi' all'avvio successivo
     * la schermata ha subito qualcosa da mostrare mentre la posizione viene
     * richiesta, invece di ripartire da una citta' che non c'entra.
     */
    val followsLocation: Boolean = false,
    /**
     * Vero da quando il benvenuto ha finito il suo lavoro.
     *
     * Serve una chiave sua e non basta guardare se una localita' e' salvata:
     * senza scelta il posto e' Forli' per impostazione predefinita, e "non ho
     * mai scelto" e "ho scelto Forli'" sono la stessa cosa vista da fuori.
     */
    val welcomed: Boolean = false,
    /** Motore numerico scelto per la previsione. */
    val model: WeatherModel = WeatherModel.AUTO,
    /** Localita' salvate a parte dalla scelta corrente. */
    val favorites: List<Place> = emptyList(),
    // Le due preferenze della fascia ridotta a pallino - cosa era stato
    // chiuso e quanto era grave - se ne sono andate con la fascia. Le chiavi
    // restano scritte nel DataStore di chi ce le aveva: nessuno le legge piu',
    // e cancellarle vorrebbe dire scrivere sul disco di qualcuno per togliere
    // due valori che non danno fastidio a nessuno.
    /** La carta: automatica seguendo l'ora, o forzata chiara/scura. */
    val cardTheme: CardTheme = CardTheme.AUTO,
    val windUnit: SalaWindUnit = SalaWindUnit.KMH,
    val captionStyle: CaptionStyle = CaptionStyle.COMPLETE,
    val alertToggles: AlertToggles = AlertToggles(),
    /**
     * Ferma cio' che in Sala si muove da solo: le stelle, gli uccelli, cio' che
     * cade, e le vibrazioni che ne seguono.
     *
     * Spenta di norma. Esiste perche' quel movimento e' **un'eccezione
     * dichiarata** alla regola per cui a schermo fermo l'app disegna zero
     * fotogrammi: finche' la prima sala e' in vista, un orologio gira. Una
     * regola con un'eccezione e nessuna via d'uscita e' una regola dichiarata a
     * meta'.
     */
    val animazioniRidotte: Boolean = false,
    /** L'accento dell'app preso dai colori del telefono (Material You), invece dell'arancione. */
    val coloriTelefono: Boolean = false,
    /**
     * I widget prendono i colori dal telefono (Material You, Android 12+)
     * invece del bianco e nero di sempre. Acceso di norma: dove il telefono
     * non ha colori dinamici non cambia niente.
     */
    val widgetColoriTelefono: Boolean = true,
    /**
     * Vero da quando si e' sfogliata una sala almeno una volta. Fino ad allora
     * sotto la prima compare l'indizio "scorri in su": il gesto non si vede, e
     * chi apre l'app per la prima volta non ha modo di indovinarlo.
     */
    val saleSfogliate: Boolean = false,
    /**
     * Schede larghe: la colonna delle sale sparisce e le schede prendono
     * tutta la larghezza. Le sale si sfogliano comunque col dito.
     */
    /** Senza la colonna delle icone: di serie dal 16 novembre (CONTESTO §77). */
    val schedeLarghe: Boolean = true,
    /** Vero da quando la guida all'uso e' stata vista fino in fondo o saltata. */
    val guidaVista: Boolean = false,
    /** Le notifiche di pioggia e grandine in arrivo. Accese di norma. */
    val notifichePioggia: Boolean = true,
    /** Le notifiche delle allerte ufficiali arancioni e rosse. Accese di norma. */
    val notificheAllerte: Boolean = true,
    /** Il riepilogo del mattino. Spento di norma: vedi `RiepilogoMattinoWorker`. */
    val riepilogoMattino: Boolean = false,
    /** A che ora arriva, in minuti dalla mezzanotte del telefono. */
    val oraRiepilogo: Int = RiepilogoMattinoWorker.ORA_PREDEFINITA,
    /** "Porta l'ombrello": al mattino, solo nei giorni di pioggia. Spento di norma: vedi `OmbrelloWorker`. */
    val avvisoOmbrello: Boolean = false,
    val oraOmbrello: Int = com.caelumweather.notifiche.OmbrelloWorker.ORA_PREDEFINITA,
    /** "La previsione e' cambiata" per domani e dopodomani. Spento di norma: vedi `CambioPrevisioneWorker`. */
    val avvisoCambioPrevisione: Boolean = false,
    /** Vero da quando il permesso delle notifiche e' stato chiesto una volta. */
    val permessoNotificheChiesto: Boolean = false,
    /** Gli avvisi personali a soglia: gelo, caldo, vento forte, pioggia, UV. */
    val soglie: SogliePersonali = SogliePersonali(),
)

private val Context.settingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "impostazioni")

/**
 * Le impostazioni che **restano sul telefono**: fuori dal backup di Android.
 *
 * `backup_rules.xml` e `data_extraction_rules.xml` includono solo
 * `impostazioni.preferences_pb`, e con un `<include>` esplicito tutto il resto
 * e' escluso da se': questo file non viaggia senza bisogno di dirlo.
 *
 * **Ci sta il tema, e perche'.** Stava con le altre, e il backup lo riportava
 * indietro: reinstallando l'app da zero Android rimetteva il file prima del
 * primo avvio, e chi una volta aveva scelto "Scuro" ritrovava "Scuro" su
 * un'installazione nuova, invece di "Segui il cielo". Citta', unita' e
 * preferiti su un telefono nuovo si vogliono ritrovare; il tema e' una scelta
 * di quel telefono.
 */
private val Context.localDataStore: DataStore<Preferences> by
    preferencesDataStore(
        name = "impostazioni_locali",
        produceMigrations = { context -> listOf(TemaDalleImpostazioni(context)) },
    )

/**
 * Porta il tema dal file delle impostazioni a quello locale, **una volta**.
 *
 * Solo su un aggiornamento: li' il tema scritto nel vecchio file e' la scelta
 * di chi usa l'app, e perderla senza motivo sarebbe un difetto nuovo. Su
 * un'installazione nuova invece quel valore puo' venire solo dal backup - ed e'
 * esattamente il valore da non riportare. Le due si distinguono dalle date del
 * pacchetto: su un'installazione nuova, ripristino compreso, la prima
 * installazione e l'ultimo aggiornamento coincidono.
 *
 * In tutti e due i casi la chiave vecchia si toglie, cosi' dal prossimo backup
 * il tema non viaggia piu'.
 */
private class TemaDalleImpostazioni(private val context: Context) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[KEY_TEMA_MIGRATO] != true

    override suspend fun migrate(currentData: Preferences): Preferences {
        val vecchio = runCatching { context.settingsDataStore.data.first()[KEY_CARD_THEME_VECCHIO] }.getOrNull()
        return currentData.toMutablePreferences().apply {
            if (vecchio != null && aggiornamento(context)) this[KEY_CARD_THEME] = vecchio
            this[KEY_TEMA_MIGRATO] = true
        }
    }

    override suspend fun cleanUp() {
        runCatching { context.settingsDataStore.edit { it.remove(KEY_CARD_THEME_VECCHIO) } }
    }
}

/** Vero se questa installazione e' l'aggiornamento di una precedente. */
private fun aggiornamento(context: Context): Boolean = runCatching {
    @Suppress("DEPRECATION")
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    info.lastUpdateTime != info.firstInstallTime
}.getOrDefault(false)

/** Nel file delle impostazioni, dove stava prima: ormai si legge solo per portarlo via. */
private val KEY_CARD_THEME_VECCHIO = stringPreferencesKey("sala_carta")

/** Nel file locale: lo stesso nome, in un altro file. */
private val KEY_CARD_THEME = stringPreferencesKey("sala_carta")
private val KEY_TEMA_MIGRATO = booleanPreferencesKey("tema_migrato")

private val favoritesJson = Json { ignoreUnknownKeys = true }

class SettingsPrefs(private val context: Context) {

    /**
     * Le impostazioni, e cosa succede se il file non si legge.
     *
     * **Il `catch` non e' cintura e bretelle: senza, un file illeggibile e' un
     * crash all'avvio.** Questo Flow lo raccoglie `WeatherViewModel` dentro un
     * `launch` che non ha try/catch, quindi un `IOException` qui - disco pieno
     * a meta' scrittura, permessi cambiati, file troncato da uno spegnimento
     * brusco - non ha nessuno che lo prenda e porta giu' il processo. La prima
     * apertura dopo il guasto e' anche l'ultima.
     *
     * Con il ripiego su `emptyPreferences()` l'app riparte invece dai valori
     * predefiniti: si perdono le scelte, il che si vede e si rimedia
     * riscegliendole, invece di un'app che non si apre piu' e non dice perche'.
     *
     * **Solo `IOException`.** Il resto - un tipo sbagliato, un errore di
     * programmazione - viene rilanciato: quello non e' un file rovinato, e'
     * un difetto, e coprirlo con i valori predefiniti lo renderebbe invisibile.
     */
    val settings: Flow<Settings> = combine(
        context.settingsDataStore.data.catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        },
        // Lo stesso ripiego, per lo stesso motivo: vedi sopra.
        context.localDataStore.data.catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        },
    ) { prefs, locali ->
        val latitude = prefs[KEY_LAT]
        val longitude = prefs[KEY_LON]
        val name = prefs[KEY_NAME]
        // Nome e coordinate si salvano insieme e si rileggono insieme: una meta'
        // sola descriverebbe un posto che non e' ne' quello scelto ne' il
        // predefinito.
        //
        // E si rilegge solo se le coordinate sono numeri veri: una localita'
        // con `NaN` dentro e' stata scritta qui davvero, da un rilevamento
        // dell'emulatore, e da sola non se ne sarebbe mai andata - a ogni
        // avvio l'app la rileggeva, la mandava alla rete e falliva. Un
        // predefinito e' meglio di un posto che non esiste.
        val place = if (latitude != null && longitude != null && name != null) {
            Place(
                name = name,
                admin = prefs[KEY_ADMIN],
                country = prefs[KEY_COUNTRY],
                latitude = latitude,
                longitude = longitude,
                countryCode = prefs[KEY_COUNTRY_CODE],
            ).takeIf { it.hasFiniteCoordinates } ?: Place.FORLI
        } else {
            Place.FORLI
        }
        Settings(
            place = place,
            unit = prefs[KEY_UNIT]
                ?.let { saved -> TempUnit.entries.firstOrNull { it.name == saved } }
                ?: TempUnit.CELSIUS,
            followsLocation = prefs[KEY_FOLLOWS] ?: false,
            welcomed = prefs[KEY_WELCOMED] ?: false,
            model = prefs[KEY_MODEL]
                ?.let { saved -> WeatherModel.entries.firstOrNull { it.name == saved } }
                ?: WeatherModel.AUTO,
            favorites = decodeFavorites(prefs[KEY_FAVORITES]),
            cardTheme = locali[KEY_CARD_THEME]
                ?.let { saved -> CardTheme.entries.firstOrNull { it.name == saved } }
                ?: CardTheme.AUTO,
            windUnit = prefs[KEY_WIND_UNIT]
                ?.let { saved -> SalaWindUnit.entries.firstOrNull { it.name == saved } }
                ?: SalaWindUnit.KMH,
            captionStyle = prefs[KEY_CAPTION_STYLE]
                ?.let { saved -> CaptionStyle.entries.firstOrNull { it.name == saved } }
                ?: CaptionStyle.COMPLETE,
            animazioniRidotte = prefs[KEY_ANIMAZIONI_RIDOTTE] ?: false,
            coloriTelefono = prefs[KEY_COLORI_TELEFONO] ?: false,
            widgetColoriTelefono = prefs[KEY_WIDGET_COLORI_TELEFONO] ?: true,
            saleSfogliate = prefs[KEY_SALE_SFOGLIATE] ?: false,
            schedeLarghe = prefs[KEY_SCHEDE_LARGHE] ?: true,
            guidaVista = prefs[KEY_GUIDA_VISTA] ?: false,
            notifichePioggia = prefs[KEY_NOTIFICHE_PIOGGIA] ?: true,
            notificheAllerte = prefs[KEY_NOTIFICHE_ALLERTE] ?: true,
            riepilogoMattino = prefs[KEY_RIEPILOGO] ?: false,
            oraRiepilogo = prefs[KEY_ORA_RIEPILOGO] ?: RiepilogoMattinoWorker.ORA_PREDEFINITA,
            avvisoOmbrello = prefs[KEY_OMBRELLO] ?: false,
            avvisoCambioPrevisione = prefs[KEY_CAMBIO_PREVISIONE] ?: false,
            oraOmbrello = prefs[KEY_ORA_OMBRELLO]?.takeIf { it in com.caelumweather.notifiche.OmbrelloWorker.ORE_POSSIBILI } ?: com.caelumweather.notifiche.OmbrelloWorker.ORA_PREDEFINITA,
            permessoNotificheChiesto = prefs[KEY_PERMESSO_NOTIFICHE] ?: false,
            // Un valore salvato che non e' piu' fra quelli offerti torna al
            // predefinito: la scelta segmentata non saprebbe quale accendere.
            soglie = SogliePersonali(
                gelo = prefs[KEY_SOGLIA_GELO] ?: false,
                geloGradi = prefs[KEY_SOGLIA_GELO_GRADI]?.takeIf { it in SogliePersonali.GELO_POSSIBILI }
                    ?: SogliePersonali.GELO_PREDEFINITO,
                caldo = prefs[KEY_SOGLIA_CALDO] ?: false,
                caldoGradi = prefs[KEY_SOGLIA_CALDO_GRADI]?.takeIf { it in SogliePersonali.CALDO_POSSIBILI }
                    ?: SogliePersonali.CALDO_PREDEFINITO,
                vento = prefs[KEY_SOGLIA_VENTO] ?: false,
                ventoKmh = prefs[KEY_SOGLIA_VENTO_KMH]?.takeIf { it in SogliePersonali.VENTO_POSSIBILI }
                    ?: SogliePersonali.VENTO_PREDEFINITO,
                pioggia = prefs[KEY_SOGLIA_PIOGGIA] ?: false,
                pioggiaMm = prefs[KEY_SOGLIA_PIOGGIA_MM]?.takeIf { it in SogliePersonali.PIOGGIA_POSSIBILI }
                    ?: SogliePersonali.PIOGGIA_PREDEFINITA,
                uv = prefs[KEY_SOGLIA_UV] ?: false,
                uvIndice = prefs[KEY_SOGLIA_UV_INDICE]?.takeIf { it in SogliePersonali.UV_POSSIBILI }
                    ?: SogliePersonali.UV_PREDEFINITO,
                altreLocalita = prefs[KEY_SOGLIE_ALTRE_LOCALITA] ?: false,
            ),
            alertToggles = AlertToggles(
                pioggiaIntensa = prefs[KEY_ALERT_PIOGGIA] ?: true,
                temporali = prefs[KEY_ALERT_TEMPORALE] ?: true,
                uvAlto = prefs[KEY_ALERT_UV] ?: true,
                ventoForte = prefs[KEY_ALERT_VENTO] ?: false,
                caldo = prefs[KEY_ALERT_CALDO] ?: true,
                freddo = prefs[KEY_ALERT_FREDDO] ?: true,
                neve = prefs[KEY_ALERT_NEVE] ?: true,
            ),
        )
    }

    /**
     * @param following vero solo quando il posto arriva dal telefono. Sceglierlo
     *   a mano spegne il seguire, e non e' un dettaglio: una scelta esplicita
     *   deve vincere su un rilevamento, altrimenti al riavvio successivo si
     *   verrebbe riportati dove si e' invece che dove si e' chiesto.
     */
    suspend fun setPlace(place: Place, following: Boolean = false) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_FOLLOWS] = following
            prefs[KEY_NAME] = place.name
            prefs[KEY_LAT] = place.latitude
            prefs[KEY_LON] = place.longitude
            place.admin?.let { prefs[KEY_ADMIN] = it } ?: prefs.remove(KEY_ADMIN)
            place.country?.let { prefs[KEY_COUNTRY] = it } ?: prefs.remove(KEY_COUNTRY)
            place.countryCode?.let { prefs[KEY_COUNTRY_CODE] = it } ?: prefs.remove(KEY_COUNTRY_CODE)
        }
    }

    suspend fun setWelcomed() {
        context.settingsDataStore.edit { it[KEY_WELCOMED] = true }
    }

    suspend fun setUnit(unit: TempUnit) {
        context.settingsDataStore.edit { it[KEY_UNIT] = unit.name }
    }

    // **`setModel` non c'e' piu', e `KEY_MODEL` si', apposta.** Sceglieva il
    // modello numerico - il migliore disponibile, oppure ICON-2I - e il posto
    // da cui si sceglieva e' uscito col redisegno delle impostazioni: da mesi
    // il valore si poteva solo **leggere**. La lettura resta perche' chi aveva
    // scelto ICON-2I prima che il comando sparisse lo ha ancora scritto nelle
    // preferenze, e togliergliela di mano vorrebbe dire cambiargli la
    // previsione senza dirglielo.

    suspend fun setCardTheme(theme: CardTheme) {
        context.localDataStore.edit { it[KEY_CARD_THEME] = theme.name }
    }

    suspend fun setWindUnit(unit: SalaWindUnit) {
        context.settingsDataStore.edit { it[KEY_WIND_UNIT] = unit.name }
    }

    suspend fun setCaptionStyle(style: CaptionStyle) {
        context.settingsDataStore.edit { it[KEY_CAPTION_STYLE] = style.name }
    }

    suspend fun setSaleSfogliate() {
        context.settingsDataStore.edit { it[KEY_SALE_SFOGLIATE] = true }
    }

    suspend fun setSchedeLarghe(larghe: Boolean) {
        context.settingsDataStore.edit { it[KEY_SCHEDE_LARGHE] = larghe }
    }

    suspend fun setNotifichePioggia(accese: Boolean) {
        context.settingsDataStore.edit { it[KEY_NOTIFICHE_PIOGGIA] = accese }
    }

    suspend fun setNotificheAllerte(accese: Boolean) {
        context.settingsDataStore.edit { it[KEY_NOTIFICHE_ALLERTE] = accese }
    }

    suspend fun setRiepilogoMattino(acceso: Boolean) {
        context.settingsDataStore.edit { it[KEY_RIEPILOGO] = acceso }
    }

    suspend fun setOraRiepilogo(minuti: Int) {
        context.settingsDataStore.edit { it[KEY_ORA_RIEPILOGO] = minuti }
    }

    suspend fun setAvvisoOmbrello(acceso: Boolean) {
        context.settingsDataStore.edit { it[KEY_OMBRELLO] = acceso }
    }

    suspend fun setAvvisoCambioPrevisione(acceso: Boolean) {
        context.settingsDataStore.edit { it[KEY_CAMBIO_PREVISIONE] = acceso }
    }

    suspend fun setOraOmbrello(minuti: Int) {
        context.settingsDataStore.edit { it[KEY_ORA_OMBRELLO] = minuti }
    }

    suspend fun setPermessoNotificheChiesto() {
        context.settingsDataStore.edit { it[KEY_PERMESSO_NOTIFICHE] = true }
    }

    suspend fun setSoglia(tipo: TipoSoglia, accesa: Boolean) {
        val chiave = when (tipo) {
            TipoSoglia.GELO -> KEY_SOGLIA_GELO
            TipoSoglia.CALDO -> KEY_SOGLIA_CALDO
            TipoSoglia.VENTO -> KEY_SOGLIA_VENTO
            TipoSoglia.PIOGGIA -> KEY_SOGLIA_PIOGGIA
            TipoSoglia.UV -> KEY_SOGLIA_UV
        }
        context.settingsDataStore.edit { it[chiave] = accesa }
    }

    suspend fun setValoreSoglia(tipo: TipoSoglia, valore: Int) {
        val chiave = when (tipo) {
            TipoSoglia.GELO -> KEY_SOGLIA_GELO_GRADI
            TipoSoglia.CALDO -> KEY_SOGLIA_CALDO_GRADI
            TipoSoglia.VENTO -> KEY_SOGLIA_VENTO_KMH
            TipoSoglia.PIOGGIA -> KEY_SOGLIA_PIOGGIA_MM
            TipoSoglia.UV -> KEY_SOGLIA_UV_INDICE
        }
        context.settingsDataStore.edit { it[chiave] = valore }
    }

    suspend fun setSoglieAltreLocalita(accese: Boolean) {
        context.settingsDataStore.edit { it[KEY_SOGLIE_ALTRE_LOCALITA] = accese }
    }

    suspend fun setGuidaVista() {
        context.settingsDataStore.edit { it[KEY_GUIDA_VISTA] = true }
    }

    suspend fun setWidgetColoriTelefono(accesi: Boolean) {
        context.settingsDataStore.edit { it[KEY_WIDGET_COLORI_TELEFONO] = accesi }
    }

    suspend fun setAnimazioniRidotte(ridotte: Boolean) {
        context.settingsDataStore.edit { it[KEY_ANIMAZIONI_RIDOTTE] = ridotte }
    }

    suspend fun setColoriTelefono(acceso: Boolean) {
        context.settingsDataStore.edit { it[KEY_COLORI_TELEFONO] = acceso }
    }

    suspend fun setAlertToggle(kind: AlertToggleKind, value: Boolean) {
        val key = when (kind) {
            AlertToggleKind.PIOGGIA -> KEY_ALERT_PIOGGIA
            AlertToggleKind.TEMPORALE -> KEY_ALERT_TEMPORALE
            AlertToggleKind.UV -> KEY_ALERT_UV
            AlertToggleKind.VENTO -> KEY_ALERT_VENTO
            AlertToggleKind.CALDO -> KEY_ALERT_CALDO
            AlertToggleKind.FREDDO -> KEY_ALERT_FREDDO
            AlertToggleKind.NEVE -> KEY_ALERT_NEVE
        }
        context.settingsDataStore.edit { it[key] = value }
    }

    /** Aggiunge o toglie una localita' dai preferiti, a seconda che ci sia gia'. */
    suspend fun toggleFavorite(place: Place) {
        context.settingsDataStore.edit { prefs ->
            val current = decodeFavorites(prefs[KEY_FAVORITES])
            val updated = if (current.any { it.key == place.key }) {
                current.filterNot { it.key == place.key }
            } else {
                current + place
            }
            prefs[KEY_FAVORITES] = favoritesJson.encodeToString(updated)
        }
    }


    private fun decodeFavorites(raw: String?): List<Place> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { favoritesJson.decodeFromString<List<Place>>(raw) }.getOrDefault(emptyList())
    }

    private companion object {
        val KEY_NAME = stringPreferencesKey("localita_nome")
        val KEY_ADMIN = stringPreferencesKey("localita_regione")
        val KEY_COUNTRY = stringPreferencesKey("localita_paese")
        val KEY_COUNTRY_CODE = stringPreferencesKey("localita_paese_codice")
        val KEY_LAT = doublePreferencesKey("localita_lat")
        val KEY_LON = doublePreferencesKey("localita_lon")
        val KEY_UNIT = stringPreferencesKey("unita")
        val KEY_FOLLOWS = booleanPreferencesKey("segue_posizione")
        val KEY_WELCOMED = booleanPreferencesKey("benvenuto_fatto")
        val KEY_MODEL = stringPreferencesKey("modello")
        val KEY_FAVORITES = stringPreferencesKey("preferiti")
        val KEY_WIND_UNIT = stringPreferencesKey("sala_unita_vento")
        val KEY_CAPTION_STYLE = stringPreferencesKey("sala_didascalie")
        val KEY_ANIMAZIONI_RIDOTTE = booleanPreferencesKey("sala_animazioni_ridotte")
        val KEY_COLORI_TELEFONO = booleanPreferencesKey("sala_colori_telefono")
        val KEY_WIDGET_COLORI_TELEFONO = booleanPreferencesKey("widget_colori_telefono")
        val KEY_SALE_SFOGLIATE = booleanPreferencesKey("sala_sfogliata")
        val KEY_SCHEDE_LARGHE = booleanPreferencesKey("sala_schede_larghe")
        val KEY_GUIDA_VISTA = booleanPreferencesKey("sala_guida_vista")
        val KEY_NOTIFICHE_PIOGGIA = booleanPreferencesKey("notifiche_pioggia")
        val KEY_NOTIFICHE_ALLERTE = booleanPreferencesKey("notifiche_allerte")
        val KEY_RIEPILOGO = booleanPreferencesKey("riepilogo_mattino")
        val KEY_ORA_RIEPILOGO = intPreferencesKey("riepilogo_ora")
        val KEY_OMBRELLO = booleanPreferencesKey("avviso_ombrello")
        val KEY_ORA_OMBRELLO = intPreferencesKey("ombrello_ora")
        val KEY_CAMBIO_PREVISIONE = booleanPreferencesKey("avviso_cambio_previsione")
        val KEY_PERMESSO_NOTIFICHE =booleanPreferencesKey("permesso_notifiche_chiesto")
        val KEY_SOGLIA_GELO = booleanPreferencesKey("soglia_gelo")
        val KEY_SOGLIA_GELO_GRADI = intPreferencesKey("soglia_gelo_gradi")
        val KEY_SOGLIA_CALDO = booleanPreferencesKey("soglia_caldo")
        val KEY_SOGLIA_CALDO_GRADI = intPreferencesKey("soglia_caldo_gradi")
        val KEY_SOGLIA_VENTO = booleanPreferencesKey("soglia_vento")
        val KEY_SOGLIA_VENTO_KMH = intPreferencesKey("soglia_vento_kmh")
        val KEY_SOGLIA_PIOGGIA = booleanPreferencesKey("soglia_pioggia")
        val KEY_SOGLIA_PIOGGIA_MM = intPreferencesKey("soglia_pioggia_mm")
        val KEY_SOGLIA_UV = booleanPreferencesKey("soglia_uv")
        val KEY_SOGLIA_UV_INDICE = intPreferencesKey("soglia_uv_indice")
        val KEY_SOGLIE_ALTRE_LOCALITA = booleanPreferencesKey("soglie_altre_localita")
        val KEY_ALERT_PIOGGIA = booleanPreferencesKey("sala_avviso_pioggia")
        val KEY_ALERT_TEMPORALE = booleanPreferencesKey("sala_avviso_temporale")
        val KEY_ALERT_UV = booleanPreferencesKey("sala_avviso_uv")
        val KEY_ALERT_VENTO = booleanPreferencesKey("sala_avviso_vento")
        // Nuove (§84): le tre che prima non avevano interruttore. Le chiavi
        // vecchie restano tutte com'erano.
        val KEY_ALERT_CALDO = booleanPreferencesKey("sala_avviso_caldo")
        val KEY_ALERT_FREDDO = booleanPreferencesKey("sala_avviso_freddo")
        val KEY_ALERT_NEVE = booleanPreferencesKey("sala_avviso_neve")
    }
}
