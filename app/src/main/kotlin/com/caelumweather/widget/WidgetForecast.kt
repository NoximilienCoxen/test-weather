package com.caelumweather.widget

import android.content.Context
import com.caelumweather.data.Forecast
import com.caelumweather.data.Place
import com.caelumweather.data.PrevisioneCondivisa
import com.caelumweather.data.ScortaPrevisioni
import com.caelumweather.data.conOra
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * La previsione per un widget, con l'ultima buona di scorta.
 *
 * **Il widget restava su "--" dopo qualche giorno senza aprire l'app.** Non era
 * la rete del telefono: era quella concessa all'app. Un'app che non si apre da
 * tempo scivola nei gruppi di standby di Android in cui il lavoro in
 * background perde la rete, e un firewall come NetGuard puo' toglierla del
 * tutto a schermo spento. Il widget si svegliava, la richiesta falliva, e il
 * disegno "senza dati" sostituiva quello buono di un'ora prima.
 *
 * Adesso ogni risposta buona resta su disco, una per posto, e quando la rete
 * manca il widget ridisegna quella - portata avanti all'ora di adesso da
 * [agedTo], cosi' non mostra come "oggi" un giorno gia' passato. Solo se non
 * c'e' niente di utilizzabile resta il disegno senza dati.
 *
 * La scorta e' la stessa dell'app ([ScortaPrevisioni]): quando l'app e' stata
 * aperta da poco, il widget trova gia' la previsione fresca e non chiede niente.
 */
internal object WidgetForecast {

    /** Sotto questa eta' la scorta vale come una risposta appena arrivata. */
    private const val FRESCA_MINUTI = 25L

    suspend fun load(context: Context, place: Place): Forecast? {
        val base = context.noBackupFilesDir
        // Scorta fresca (la riempiono il lavoro in background e l'app) o rete.
        PrevisioneCondivisa.carica(base, place, maxMinuti = FRESCA_MINUTI).getOrNull()?.let { (forecast, _) ->
            return forecast.adessoLi()
        }
        // La rete non c'era: aggiornamento appena torna, e intanto la scorta
        // anche se non e' fresca.
        runCatching { AggiornaWidgetWorker.appenaPossibile(context) }
        return PrevisioneCondivisa.soloScorta(base, place, maxMinuti = ScortaPrevisioni.MAX_GIORNI * 24 * 60)?.adessoLi()
    }

    /** Porta in scorta una previsione recente, senza leggerla: lo usa il lavoro in background. */
    suspend fun scarica(context: Context, place: Place): Result<Unit> =
        PrevisioneCondivisa.carica(context.noBackupFilesDir, place).map { }

    private fun Forecast.adessoLi(): Forecast = agedTo(LocalDateTime.now(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)))
}

/**
 * Una previsione conservata, riportata all'ora [now] (nell'ora del posto).
 *
 * I giorni gia' passati escono, le ore passate pure, e "adesso" diventa l'ora
 * della previsione oraria che cade adesso invece del valore misurato quando la
 * risposta e' arrivata: una previsione per le 15 e' piu' vera, alle 15, di una
 * misura delle 9. Se l'ora di adesso non c'e', "adesso" resta com'era.
 *
 * L'app ha la sua versione, `riportataAOggi`: le sue ore partono da mezzanotte,
 * non da adesso.
 */
internal fun Forecast.agedTo(now: LocalDateTime): Forecast {
    val today = now.toLocalDate()
    val hour = now.truncatedTo(ChronoUnit.HOURS)
    val ahead = allHours.filter { !it.time.isBefore(hour) }
    val thisHour = ahead.firstOrNull()?.takeIf { it.time == hour }

    return copy(
        days = days.filter { !it.date.isBefore(today) },
        hours = ahead.take(24),
        allHours = ahead,
        current = thisHour?.let(current::conOra) ?: current,
    )
}
