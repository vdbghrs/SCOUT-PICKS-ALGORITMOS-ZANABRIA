package com.scoutpicks

import com.scoutpicks.fuentes.EspnFuente
import com.scoutpicks.fuentes.OpenLigaDbFuente
import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.rutas.configurarRutas
import com.scoutpicks.servicio.AlmacenPartidos
import com.scoutpicks.servicio.ConsultaPorFecha
import com.scoutpicks.servicio.Recolector
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

/** Configuración JSON compartida: ignora campos desconocidos y no manda nulls. */
val JsonConfig = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

fun main() {
    val puerto = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = puerto, host = "0.0.0.0", module = Application::modulo).start(wait = true)
}

fun Application.modulo() {
    // 1. Cliente HTTP para hablar con las fuentes externas.
    val http = HttpClient(CIO) {
        expectSuccess = true // si la fuente responde 4xx/5xx, lanza excepción (el recolector la captura)
        install(HttpTimeout) { requestTimeoutMillis = 15_000 }
        defaultRequest { header(HttpHeaders.UserAgent, "ScoutPicks/1.0 (proyecto universitario)") }
    }
    monitor.subscribe(ApplicationStopped) { http.close() }

    // 2. Fuentes, caché y recolector.
    val fuentes = listOf(EspnFuente(http), OpenLigaDbFuente(http))
    val almacen = AlmacenPartidos()
    val recolector = Recolector(fuentes, Catalogo.ligas, almacen)
    val consultaPorFecha = ConsultaPorFecha(fuentes)

    // 3. Plugins del servidor.
    install(ContentNegotiation) { json(JsonConfig) }
    install(CORS) { // permite que la web (otro dominio) llame a la API
        anyHost()
        allowMethod(HttpMethod.Get)
        allowHeader(HttpHeaders.ContentType)
    }
    install(WebSockets) { pingPeriod = 15.seconds }
    install(CallLogging)
    install(StatusPages) {
        exception<Throwable> { call, causa ->
            call.respond(HttpStatusCode.BadGateway, mapOf("error" to (causa.message ?: "Error interno")))
        }
    }

    // 4. Rutas y arranque del recolector (corre mientras el servidor esté encendido).
    configurarRutas(almacen, recolector, consultaPorFecha)
    recolector.iniciar(this)
}
