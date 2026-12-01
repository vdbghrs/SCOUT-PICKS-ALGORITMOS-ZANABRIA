package com.scoutpicks.servicio

import com.scoutpicks.fuentes.FuenteDeportiva
import com.scoutpicks.fuentes.fechaComoInstant
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.EstadoLiga
import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * El "motor" de la API: una corrutina por liga que consulta su fuente en bucle.
 *
 *  - Hay partidos en vivo (o uno empieza en <15 min)  -> consulta cada 20 s
 *  - No hay nada en juego                              -> consulta cada 5 min
 *  - La fuente falló                                   -> reintenta en 1 min
 *
 * Así gastamos pocas peticiones y, aun así, el marcador en vivo llega rápido.
 */
class Recolector(
    fuentes: List<FuenteDeportiva>,
    private val ligas: List<Liga>,
    private val almacen: AlmacenPartidos,
) {
    private val log = LoggerFactory.getLogger(Recolector::class.java)
    private val fuentesPorNombre = fuentes.associateBy { it.nombre }
    private val estados = ConcurrentHashMap<String, EstadoLiga>()

    fun estado(): List<EstadoLiga> = ligas.map { estados[it.id] ?: EstadoLiga(it.id, false, null, 0, 0, "pendiente") }

    fun iniciar(scope: CoroutineScope) {
        ligas.forEachIndexed { i, liga ->
            scope.launch {
                delay(i * 250L) // escalonamos el arranque para no lanzar 30 peticiones a la vez
                ciclo(liga)
            }
        }
        log.info("Recolector iniciado: {} ligas", ligas.size)
    }

    private suspend fun ciclo(liga: Liga) {
        val fuente = fuentesPorNombre[liga.fuente]
            ?: return log.error("No hay fuente '{}' para la liga {}", liga.fuente, liga.id)

        while (currentCoroutineContext().isActive) {
            val espera = try {
                val partidos = fuente.obtenerPartidos(liga)
                val cambiados = almacen.actualizarLiga(liga.id, partidos)
                val enVivo = partidos.count { it.estado == Estado.EN_VIVO }
                estados[liga.id] = EstadoLiga(liga.id, true, Instant.now().toString(), partidos.size, enVivo)
                if (cambiados.isNotEmpty()) log.info("{}: {} cambio(s)", liga.id, cambiados.size)

                if (enVivo > 0 || empiezaPronto(partidos)) INTERVALO_VIVO else INTERVALO_REPOSO
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("{}: error al consultar {}: {}", liga.id, liga.fuente, e.message)
                val anterior = estados[liga.id]
                estados[liga.id] = EstadoLiga(
                    liga.id, false, anterior?.ultimaActualizacion, anterior?.partidos ?: 0, anterior?.enVivo ?: 0,
                    e.message ?: e::class.simpleName,
                )
                INTERVALO_ERROR
            }
            delay(espera)
        }
    }

    private fun empiezaPronto(partidos: List<Partido>): Boolean {
        val limite = Instant.now().plus(Duration.ofMinutes(15))
        return partidos.any { p ->
            p.estado == Estado.PROGRAMADO && fechaComoInstant(p.inicio)?.isBefore(limite) == true
        }
    }

    companion object {
        val INTERVALO_VIVO = 20.seconds
        val INTERVALO_REPOSO = 5.minutes
        val INTERVALO_ERROR = 1.minutes
    }
}
