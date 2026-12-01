package com.scoutpicks.rutas

import com.scoutpicks.JsonConfig
import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.MensajeWs
import com.scoutpicks.servicio.AlmacenPartidos
import com.scoutpicks.servicio.ConsultaPorFecha
import com.scoutpicks.servicio.Recolector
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
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Endpoints de la API SCOUT PICKS.
 *
 *  GET /api                               lista de endpoints
 *  GET /api/deportes                      deportes disponibles
 *  GET /api/ligas?deporte=futbol          ligas (filtro opcional)
 *  GET /api/partidos?deporte=&liga=&estado=   partidos de hoy en caché
 *  GET /api/partidos/en-vivo              solo los que se están jugando
 *  GET /api/partidos/{id}                 un partido
 *  GET /api/ligas/{id}/partidos?fecha=2026-12-05   partidos de otra fecha
 *  GET /api/estado                        estado del recolector por liga
 *  WS  /ws/en-vivo                        cambios en tiempo real
 *  GET /                                  página web de demostración
 */
fun Application.configurarRutas(
    almacen: AlmacenPartidos,
    recolector: Recolector,
    consultaPorFecha: ConsultaPorFecha,
) {
    routing {
        staticResources("/", "static")

        route("/api") {
            get {
                call.respond(
                    buildJsonObject {
                        put("nombre", "SCOUT PICKS API")
                        putJsonArray("endpoints") {
                            listOf(
                                "/api/deportes", "/api/ligas?deporte=futbol", "/api/partidos?deporte=&liga=&estado=",
                                "/api/partidos/en-vivo", "/api/partidos/{id}", "/api/ligas/{id}/partidos?fecha=AAAA-MM-DD",
                                "/api/estado", "ws://.../ws/en-vivo",
                            ).forEach { add(it) }
                        }
                    },
                )
            }

            get("/deportes") { call.respond(Catalogo.deportes()) }

            get("/ligas") {
                val deporte = call.request.queryParameters["deporte"]
                call.respond(Catalogo.ligas.filter { deporte == null || it.deporte == deporte })
            }

            get("/ligas/{id}/partidos") {
                val liga = Catalogo.liga(call.parameters["id"]!!)
                    ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Liga no encontrada"))
                val fecha = try {
                    call.request.queryParameters["fecha"]?.let(LocalDate::parse) ?: LocalDate.now()
                } catch (e: DateTimeParseException) {
                    return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "fecha debe ser AAAA-MM-DD"))
                }
                call.respond(consultaPorFecha.obtener(liga, fecha))
            }

            get("/partidos") {
                val q = call.request.queryParameters
                val estado = q["estado"]?.let { texto -> Estado.entries.find { it.name.equals(texto, ignoreCase = true) } }
                call.respond(
                    almacen.todos().filter { p ->
                        (q["deporte"] == null || p.deporte == q["deporte"]) &&
                            (q["liga"] == null || p.ligaId == q["liga"]) &&
                            (estado == null || p.estado == estado)
                    },
                )
            }

            get("/partidos/en-vivo") { call.respond(almacen.enVivo()) }

            get("/partidos/{id}") {
                val partido = almacen.buscar(call.parameters["id"]!!)
                if (partido == null) call.respond(HttpStatusCode.NotFound, mapOf("error" to "Partido no encontrado"))
                else call.respond(partido)
            }

            get("/estado") { call.respond(recolector.estado()) }
        }

        // Al conectarse recibe los partidos en vivo; luego, cada cambio apenas ocurre.
        webSocket("/ws/en-vivo") {
            send(Frame.Text(JsonConfig.encodeToString(MensajeWs("inicial", almacen.enVivo()))))
            almacen.cambios.collect { cambiados ->
                send(Frame.Text(JsonConfig.encodeToString(MensajeWs("cambio", cambiados))))
            }
        }
    }
}
