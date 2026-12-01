package com.scoutpicks.rutas

import com.scoutpicks.JsonConfig
import com.scoutpicks.fuentes.fechaComoInstant
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.MensajeWs
import com.scoutpicks.modelo.Partido
import com.scoutpicks.servicio.AlmacenPartidos
import com.scoutpicks.servicio.ConsultaPorFecha
import com.scoutpicks.servicio.Recolector
import com.scoutpicks.servicio.RegistroLigas
import io.ktor.http.Parameters
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Endpoints de la API SCOUT PICKS.
 *
 *  GET /api                                        lista de endpoints
 *  GET /api/deportes                               deportes disponibles
 *  GET /api/ligas?deporte=futbol&destacadas=true   ligas (filtros opcionales)
 *  GET /api/partidos?deporte=&liga=&estado=&destacadas=true&cercanos=true   partidos en caché
 *  GET /api/partidos/en-vivo?deporte=              solo los que se están jugando
 *  GET /api/partidos/{id}                          un partido
 *  GET /api/ligas/{id}/partidos?fecha=2026-12-05   partidos de otra fecha
 *  GET /api/estado                                 estado del recolector (+ peticiones por minuto)
 *  WS  /ws/en-vivo?deporte=futbol&liga=futbol-peru cambios en tiempo real (filtros opcionales)
 *  GET /                                           página web de demostración
 */
fun Application.configurarRutas(
    almacen: AlmacenPartidos,
    registro: RegistroLigas,
    recolector: Recolector,
    consultaPorFecha: ConsultaPorFecha,
) {
    /** Filtro común para REST y WebSocket. */
    fun filtro(q: Parameters): (Partido) -> Boolean {
        val estado = q["estado"]?.let { texto -> Estado.entries.find { it.name.equals(texto, ignoreCase = true) } }
        val soloDestacadas = q["destacadas"] == "true"
        // cercanos=true: en vivo, o entre hace 24 h y dentro de 7 días (oculta partidos viejos de ligas fuera de temporada)
        val desde = if (q["cercanos"] == "true") Instant.now().minus(Duration.ofHours(24)) else null
        val hasta = desde?.plus(Duration.ofDays(8))
        return { p ->
            (q["deporte"] == null || p.deporte == q["deporte"]) &&
                (q["liga"] == null || p.ligaId == q["liga"]) &&
                (estado == null || p.estado == estado) &&
                (!soloDestacadas || registro.liga(p.ligaId)?.destacada == true) &&
                (desde == null || p.estado == Estado.EN_VIVO ||
                    fechaComoInstant(p.inicio)?.let { it.isAfter(desde) && it.isBefore(hasta) } == true)
        }
    }

    routing {
        staticResources("/", "static")

        route("/api") {
            get {
                call.respond(
                    buildJsonObject {
                        put("nombre", "SCOUT PICKS API")
                        putJsonArray("endpoints") {
                            listOf(
                                "/api/deportes", "/api/ligas?deporte=futbol&destacadas=true",
                                "/api/partidos?deporte=&liga=&estado=&destacadas=true&cercanos=true",
                                "/api/partidos/en-vivo?deporte=", "/api/partidos/{id}",
                                "/api/ligas/{id}/partidos?fecha=AAAA-MM-DD", "/api/estado",
                                "ws://.../ws/en-vivo?deporte=&liga=",
                            ).forEach { add(it) }
                        }
                    },
                )
            }

            get("/deportes") { call.respond(registro.deportes()) }

            get("/ligas") {
                val q = call.request.queryParameters
                call.respond(
                    registro.todas().filter {
                        (q["deporte"] == null || it.deporte == q["deporte"]) && (q["destacadas"] != "true" || it.destacada)
                    },
                )
            }

            get("/ligas/{id}/partidos") {
                val liga = registro.liga(call.parameters["id"]!!)
                    ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Liga no encontrada"))
                val fecha = try {
                    call.request.queryParameters["fecha"]?.let(LocalDate::parse) ?: LocalDate.now()
                } catch (e: DateTimeParseException) {
                    return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "fecha debe ser AAAA-MM-DD"))
                }
                call.respond(consultaPorFecha.obtener(liga, fecha))
            }

            get("/partidos") { call.respond(almacen.todos().filter(filtro(call.request.queryParameters))) }

            get("/partidos/en-vivo") { call.respond(almacen.enVivo().filter(filtro(call.request.queryParameters))) }

            get("/partidos/{id}") {
                val partido = almacen.buscar(call.parameters["id"]!!)
                if (partido == null) call.respond(HttpStatusCode.NotFound, mapOf("error" to "Partido no encontrado"))
                else call.respond(partido)
            }

            get("/estado") { call.respond(recolector.estado()) }
        }

        // Al conectarse recibe los partidos en vivo; luego, cada cambio apenas ocurre.
        // Con ?deporte=futbol el celular solo recibe lo que le interesa (menos datos, menos batería).
        webSocket("/ws/en-vivo") {
            val cumple = filtro(call.request.queryParameters)
            send(Frame.Text(JsonConfig.encodeToString(MensajeWs("inicial", almacen.enVivo().filter(cumple)))))
            almacen.cambios.collect { cambiados ->
                val mios = cambiados.filter(cumple)
                if (mios.isNotEmpty()) send(Frame.Text(JsonConfig.encodeToString(MensajeWs("cambio", mios))))
            }
        }
    }
}
