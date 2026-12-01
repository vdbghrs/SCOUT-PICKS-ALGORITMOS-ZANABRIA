package com.scoutpicks.fuentes

import com.scoutpicks.JsonConfig
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import com.scoutpicks.modelo.Participante
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * Segunda fuente: OpenLigaDB (https://api.openligadb.de), abierta y sin clave.
 * La usamos para ligas alemanas que ESPN no trae (p. ej. la 3. Liga, ruta "bl3").
 *
 * A diferencia de ESPN, aquí el JSON es simple y estable, así que lo leemos con
 * clases @Serializable (DTOs) en vez de navegar el JSON a mano.
 */
class OpenLigaDbFuente(
    private val http: HttpClient,
    private val ahora: () -> Instant = Instant::now,
) : FuenteDeportiva {

    override val nombre = "openligadb"

    /** OpenLigaDB devuelve la jornada actual; ignora [fecha]. */
    override suspend fun obtenerPartidos(liga: Liga, fecha: LocalDate?): ResultadoFuente {
        val texto = http.get("https://api.openligadb.de/getmatchdata/${liga.ruta}").bodyAsText()
        return ResultadoFuente(convertir(texto, liga, ahora()))
    }

    companion object {
        /** Si un partido no figura como terminado después de este tiempo, lo damos por finalizado. */
        private val DURACION_MAXIMA = Duration.ofHours(3)

        fun convertir(json: String, liga: Liga, ahora: Instant): List<Partido> =
            JsonConfig.decodeFromString<List<PartidoOpenLiga>>(json).map { p ->
                val inicio = normalizarFecha(p.matchDateTimeUTC)
                val empezo = fechaComoInstant(inicio)?.let { !ahora.isBefore(it) } ?: false
                val muyViejo = fechaComoInstant(inicio)?.let { ahora.isAfter(it.plus(DURACION_MAXIMA)) } ?: false

                val estado = when {
                    p.matchIsFinished || muyViejo -> Estado.FINALIZADO
                    empezo -> Estado.EN_VIVO
                    else -> Estado.PROGRAMADO
                }

                // Marcador: el resultado más reciente; si no hay, el último gol; si empezó, 0-0.
                val (g1, g2) = p.matchResults.maxByOrNull { it.resultOrderID }?.let { it.pointsTeam1 to it.pointsTeam2 }
                    ?: p.goals.lastOrNull()?.let { it.scoreTeam1 to it.scoreTeam2 }
                    ?: if (estado != Estado.PROGRAMADO) 0 to 0 else null to null

                Partido(
                    id = "openligadb-${p.matchID}",
                    deporte = liga.deporte,
                    ligaId = liga.id,
                    liga = liga.nombre,
                    evento = p.group?.groupName ?: liga.nombre,
                    nombre = "${p.team1.teamName} vs ${p.team2.teamName}",
                    inicio = inicio,
                    estado = estado,
                    detalle = when (estado) {
                        Estado.FINALIZADO -> "Final"
                        Estado.EN_VIVO -> "En vivo"
                        else -> "Programado"
                    },
                    participantes = listOf(
                        Participante(p.team1.teamName, p.team1.teamIconUrl, g1?.toString(), local = true,
                            ganador = if (estado == Estado.FINALIZADO && g1 != null && g2 != null) g1 > g2 else null),
                        Participante(p.team2.teamName, p.team2.teamIconUrl, g2?.toString(), local = false,
                            ganador = if (estado == Estado.FINALIZADO && g1 != null && g2 != null) g2 > g1 else null),
                    ),
                    fuente = "openligadb",
                )
            }
    }

    // ---- DTOs: solo los campos que usamos del JSON de OpenLigaDB ----
    @Serializable
    private data class PartidoOpenLiga(
        val matchID: Long,
        val matchDateTimeUTC: String? = null,
        val matchIsFinished: Boolean = false,
        val group: Grupo? = null,
        val team1: Equipo,
        val team2: Equipo,
        val matchResults: List<Resultado> = emptyList(),
        val goals: List<Gol> = emptyList(),
    )

    @Serializable private data class Grupo(val groupName: String? = null)
    @Serializable private data class Equipo(val teamName: String, val teamIconUrl: String? = null)
    @Serializable private data class Resultado(val resultOrderID: Int = 0, val pointsTeam1: Int? = null, val pointsTeam2: Int? = null)
    @Serializable private data class Gol(val scoreTeam1: Int? = null, val scoreTeam2: Int? = null)
}
