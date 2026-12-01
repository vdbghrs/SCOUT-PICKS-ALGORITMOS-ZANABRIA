package com.scoutpicks.servicio

import com.scoutpicks.fuentes.FuenteDeportiva
import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * Partidos de una liga en una fecha cualquiera (ayer, mañana, la próxima semana...).
 * No lo hace el recolector: se pide a la fuente solo cuando alguien lo consulta,
 * y la respuesta se guarda 5 minutos para que 100 usuarios no generen 100 peticiones.
 */
class ConsultaPorFecha(fuentes: List<FuenteDeportiva>) {

    private val fuentesPorNombre = fuentes.associateBy { it.nombre }
    private val cache = ConcurrentHashMap<String, Pair<Instant, List<Partido>>>()

    suspend fun obtener(liga: Liga, fecha: LocalDate): List<Partido> {
        val clave = "${liga.id}|$fecha"
        cache[clave]?.let { (guardado, partidos) ->
            if (guardado.plusSeconds(DURACION_SEGUNDOS).isAfter(Instant.now())) return partidos
        }
        val fuente = fuentesPorNombre.getValue(liga.fuente)
        val partidos = fuente.obtenerPartidos(liga, fecha).partidos
        cache[clave] = Instant.now() to partidos
        if (cache.size > 500) cache.clear() // límite simple para no llenar la memoria
        return partidos
    }

    private companion object {
        const val DURACION_SEGUNDOS = 300L
    }
}
