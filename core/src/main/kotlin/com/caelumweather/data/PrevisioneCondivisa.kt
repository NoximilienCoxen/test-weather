package com.caelumweather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * La previsione di un posto, presa dalla scorta su disco se e' recente e dalla
 * rete solo se non lo e'.
 *
 * App, widget e notifiche passano tutti di qui: un widget aggiornato cinque
 * minuti fa basta alla notifica delle soglie, e due widget sullo stesso posto
 * fanno una richiesta sola (il lucchetto per file li mette in fila, e il
 * secondo trova la scorta appena scritta).
 */
object PrevisioneCondivisa {

    /** Oltre quest'eta' la scorta non basta e si chiede alla rete. */
    const val FRESCA_MINUTI = 20L

    private val lucchetti = ConcurrentHashMap<String, Mutex>()

    /**
     * La previsione e il testo da cui e' stata letta. [maxMinuti] a zero
     * forza la rete (il tiro per aggiornare).
     *
     * [rete] e' il caricamento vero; si sostituisce solo nei test.
     */
    suspend fun carica(
        base: File,
        place: Place,
        model: WeatherModel = WeatherModel.AUTO,
        maxMinuti: Long = FRESCA_MINUTI,
        rete: suspend () -> Result<Pair<Forecast, String>> = { WeatherRepository(place, model).loadWithBody() },
    ): Result<Pair<Forecast, String>> {
        val file = ScortaPrevisioni.file(base, place, model)
        val lucchetto = lucchetti.getOrPut(file.path) { Mutex() }
        return lucchetto.withLock {
            if (maxMinuti > 0) {
                leggi(file, place, model, maxMinuti)?.let { return@withLock Result.success(it) }
            }
            rete().onSuccess { (_, testo) ->
                withContext(Dispatchers.IO) { runCatching { ScortaPrevisioni.conserva(file, testo) } }
            }
        }
    }

    /** Solo la scorta, se non piu' vecchia di [maxMinuti]; mai la rete. */
    suspend fun soloScorta(
        base: File,
        place: Place,
        model: WeatherModel = WeatherModel.AUTO,
        maxMinuti: Long,
    ): Forecast? = leggi(ScortaPrevisioni.file(base, place, model), place, model, maxMinuti)?.first

    private suspend fun leggi(file: File, place: Place, model: WeatherModel, maxMinuti: Long): Pair<Forecast, String>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val (testo, scritta) = ScortaPrevisioni.leggi(file, maxMinuti) ?: return@runCatching null
                WeatherRepository(place, model).parse(testo).copy(fetchedAt = scritta) to testo
            }.getOrNull()
        }
}
