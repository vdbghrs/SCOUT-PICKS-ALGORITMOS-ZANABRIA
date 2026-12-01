package com.scoutpicks.modelo

import kotlinx.serialization.Serializable

/**
 * Modelo ÚNICO de la API. Todas las fuentes (ESPN, OpenLigaDB, ...) se convierten a esto,
 * así la app y la web no tienen que saber de dónde vino el dato.
 *
 * Sirve para cualquier deporte:
 *  - Fútbol / NBA: 2 participantes, uno local y otro visitante.
 *  - Tenis / UFC:  2 participantes (jugadores / peleadores).
 *  - F1 / Golf:    muchos participantes ordenados por posición.
 */
@Serializable
data class Partido(
    val id: String,
    val deporte: String,
    val ligaId: String,
    val liga: String,
    val evento: String,            // p. ej. "Qatar Grand Prix" o "Liga 1"
    val nombre: String,            // p. ej. "Universitario vs Sport Huancayo"
    val inicio: String,            // fecha-hora ISO-8601 en UTC
    val estado: Estado,
    val detalle: String,           // texto corto: "45'", "Final", "Q3 5:21"...
    val participantes: List<Participante>,
    val fuente: String,
)

@Serializable
data class Participante(
    val nombre: String,
    val logo: String? = null,
    val puntaje: String? = null,   // texto porque puede ser "2", "278/8", "6 6", "-5"...
    val posicion: Int? = null,
    val local: Boolean? = null,    // true = local, false = visitante, null = no aplica
    val ganador: Boolean? = null,
)

@Serializable
enum class Estado { PROGRAMADO, EN_VIVO, FINALIZADO, SUSPENDIDO }

/** Una liga o torneo que el recolector consulta. */
@Serializable
data class Liga(
    val id: String,       // id nuestro, p. ej. "futbol-peru"
    val nombre: String,
    val deporte: String,  // id del deporte, p. ej. "futbol"
    val fuente: String,   // "espn" u "openligadb"
    val ruta: String,     // cómo la llama la fuente, p. ej. "soccer/per.1"
    val destacada: Boolean = false, // true = elegida a mano (nombre en español); false = descubierta sola
)

@Serializable
data class Deporte(val id: String, val nombre: String, val ligas: Int)

/** Estado del recolector para cada liga (para /api/estado). */
@Serializable
data class EstadoLiga(
    val ligaId: String,
    val ok: Boolean,
    val ultimaActualizacion: String?,
    val partidos: Int,
    val enVivo: Int,
    val error: String? = null,
    val intervaloSegundos: Long? = null, // cada cuánto se está consultando ahora esta liga
)

/** Respuesta de /api/estado: resumen general + detalle por liga. */
@Serializable
data class EstadoGeneral(
    val ligas: Int,
    val ligasConPartidos: Int,
    val partidos: Int,
    val enVivo: Int,
    val peticionesUltimoMinuto: Int,
    val peticionesTotales: Long,
    val detalle: List<EstadoLiga>,
)

/** Mensaje que se envía por WebSocket. tipo = "inicial" o "cambio". */
@Serializable
data class MensajeWs(val tipo: String, val partidos: List<Partido>)
