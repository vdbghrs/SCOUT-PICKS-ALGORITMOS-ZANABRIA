package com.scoutpicks.servicio

import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.Partido
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Caché en memoria: la última "foto" de los partidos de cada liga.
 * La app y la web leen de aquí; nunca llaman directamente a ESPN.
 *
 * Cuando un partido cambia (gol, cambio de estado...) lo publica en [cambios],
 * que es lo que escucha el WebSocket para avisar al instante.
 */
class AlmacenPartidos {

    private val porLiga = ConcurrentHashMap<String, List<Partido>>()
    private val ligaDePartido = ConcurrentHashMap<String, String>() // id partido -> id liga

    private val _cambios = MutableSharedFlow<List<Partido>>(extraBufferCapacity = 256)
    val cambios: SharedFlow<List<Partido>> = _cambios

    /** Reemplaza los partidos de una liga y devuelve los que cambiaron. */
    fun actualizarLiga(ligaId: String, nuevos: List<Partido>): List<Partido> {
        var cambiados = emptyList<Partido>()
        porLiga.compute(ligaId) { _, anteriores ->
            if (anteriores != null) { // en la primera carga no hay "cambios" que avisar
                val porId = anteriores.associateBy { it.id }
                cambiados = nuevos.filter { it != porId[it.id] } // data class: compara todos los campos
                anteriores.forEach { ligaDePartido.remove(it.id, ligaId) }
            }
            nuevos.forEach { ligaDePartido[it.id] = ligaId }
            nuevos
        }
        if (cambiados.isNotEmpty()) _cambios.tryEmit(cambiados)
        return cambiados
    }

    /**
     * Aplica datos frescos que vienen del BARRIDO (una petición con todo el fútbol).
     * Solo toca partidos que ya conocemos y solo copia lo que cambia en vivo:
     * estado, minuto, marcador y hora de inicio.
     */
    fun parchar(frescos: List<Partido>): List<Partido> {
        val cambiados = mutableListOf<Partido>()
        frescos.groupBy { ligaDePartido[it.id] }.forEach { (ligaId, grupo) ->
            if (ligaId == null) return@forEach // partido de una liga que aún no consultamos
            val frescoPorId = grupo.associateBy { it.id }
            porLiga.computeIfPresent(ligaId) { _, lista ->
                lista.map { viejo ->
                    val f = frescoPorId[viejo.id] ?: return@map viejo
                    val nuevo = viejo.copy(estado = f.estado, detalle = f.detalle, inicio = f.inicio,
                        participantes = combinarParticipantes(viejo, f))
                    if (nuevo != viejo) cambiados += nuevo
                    nuevo
                }
            }
        }
        if (cambiados.isNotEmpty()) _cambios.tryEmit(cambiados)
        return cambiados
    }

    /** Partidos de todas las ligas, sin repetidos (un mismo partido puede estar en 2 ligas de ESPN). */
    fun todos(): List<Partido> = porLiga.values.flatten().distinctBy { it.id }.sortedBy { it.inicio }

    fun enVivo(): List<Partido> = todos().filter { it.estado == Estado.EN_VIVO }

    fun buscar(id: String): Partido? = ligaDePartido[id]?.let { porLiga[it] }?.find { it.id == id }

    fun partidosDe(ligaId: String): List<Partido> = porLiga[ligaId].orEmpty()

    private fun combinarParticipantes(viejo: Partido, fresco: Partido) =
        if (viejo.participantes.size != fresco.participantes.size) fresco.participantes
        else viejo.participantes.zip(fresco.participantes) { v, f ->
            v.copy(puntaje = f.puntaje, ganador = f.ganador, posicion = f.posicion)
        }
}
