package com.caelumweather.notifiche

import androidx.work.ListenableWorker
import com.caelumweather.data.LimiteRichieste

/**
 * Cosa risponde un lavoro quando la previsione non e' arrivata: si ritenta se
 * era la rete, non se il servizio ha chiesto di aspettare (il giro dopo basta).
 */
internal fun ritentaSeServe(errore: Throwable): ListenableWorker.Result =
    if (errore is LimiteRichieste) ListenableWorker.Result.success() else ListenableWorker.Result.retry()
