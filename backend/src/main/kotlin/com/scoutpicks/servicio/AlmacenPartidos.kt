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

    private val _cambios = MutableSharedFlow<List<Partido>>(extraBufferCapacity = 64)
    val cambios: SharedFlow<List<Partido>> = _cambios

    /** Reemplaza los partidos de una liga y devuelve los que cambiaron. */
    fun actualizarLiga(ligaId: String, nuevos: List<Partido>): List<Partido> {
        val anteriores = porLiga.put(ligaId, nuevos) ?: return emptyList() // primera carga: no es "cambio"
        val porId = anteriores.associateBy { it.id }
        val cambiados = nuevos.filter { it != porId[it.id] }   // data class: compara todos los campos
        if (cambiados.isNotEmpty()) _cambios.tryEmit(cambiados)
        return cambiados
    }

    fun todos(): List<Partido> = porLiga.values.flatten().sortedBy { it.inicio }

    fun enVivo(): List<Partido> = todos().filter { it.estado == Estado.EN_VIVO }

    fun buscar(id: String): Partido? = porLiga.values.asSequence().flatten().find { it.id == id }
}
