package com.scoutpicks.fuentes

import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * Contrato que cumple cada fuente de datos (patrón Adaptador).
 * Para sumar una fuente nueva (p. ej. MLB StatsAPI) se crea una clase que implemente esto
 * y se registra en Application.kt.
 */
interface FuenteDeportiva {
    /** Debe coincidir con el campo `fuente` de [Liga]. */
    val nombre: String

    /** Partidos de [liga]. Si [fecha] es null, la fuente devuelve los "de hoy" o la jornada actual. */
    suspend fun obtenerPartidos(liga: Liga, fecha: LocalDate? = null): ResultadoFuente
}

/** Lo que devuelve una fuente: los partidos y, si lo sabe, el nombre oficial de la liga. */
data class ResultadoFuente(val partidos: List<Partido>, val nombreLiga: String? = null)

/**
 * Convierte fechas como "2026-12-05T01:30Z" o "2026-11-29T15:30:00Z" al formato estándar
 * "2026-12-05T01:30:00Z" para que todas las fuentes se vean iguales.
 */
fun normalizarFecha(texto: String?): String =
    try {
        if (texto.isNullOrBlank()) "" else OffsetDateTime.parse(texto).toInstant().toString()
    } catch (e: Exception) {
        texto ?: ""
    }

fun fechaComoInstant(texto: String): Instant? =
    try { Instant.parse(texto) } catch (e: Exception) { null }
