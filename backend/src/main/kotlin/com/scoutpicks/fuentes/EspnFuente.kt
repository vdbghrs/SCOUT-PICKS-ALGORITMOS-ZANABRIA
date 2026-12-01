package com.scoutpicks.fuentes

import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import com.scoutpicks.modelo.Participante
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Fuente principal: el JSON público (no oficial) que usa la web de ESPN.
 *   https://site.api.espn.com/apis/site/v2/sports/{ruta}/scoreboard
 *
 * No pide clave. Cubre fútbol, NBA, NFL, MLB, NHL, tenis, UFC, F1, golf, etc.
 * Como no es oficial, puede cambiar sin aviso: por eso toda la lectura del JSON
 * está aquí y en ningún otro lado.
 */
class EspnFuente(private val http: HttpClient) : FuenteDeportiva {

    override val nombre = "espn"

    override suspend fun obtenerPartidos(liga: Liga, fecha: LocalDate?): ResultadoFuente {
        val texto = descargar("$URL_BASE/${liga.ruta}/scoreboard", fecha)
        val raiz = Json.parseToJsonElement(texto).obj
        val nombreLiga = raiz?.get("leagues").arr.firstOrNull()?.obj?.texto("name")
        // Las ligas descubiertas no tienen nombre propio: usamos el que manda ESPN.
        val ligaConNombre = if (!liga.destacada && nombreLiga != null) liga.copy(nombre = nombreLiga) else liga
        return ResultadoFuente(convertir(raiz, ligaConNombre), nombreLiga)
    }

    /**
     * BARRIDO: ESPN tiene un "scoreboard" que junta TODAS las ligas de un deporte (p. ej. soccer/all,
     * ~90 partidos de ~20 ligas en una sola petición de 57 KB con gzip). Lo usamos para refrescar
     * los marcadores en vivo de todo el fútbol con 1 petición en vez de 1 por liga.
     * Los partidos vuelven con una liga "genérica": el almacén solo copia el marcador/estado.
     */
    suspend fun barrido(deporteEspn: String): List<Partido> {
        val generica = Liga("barrido-$deporteEspn", "", "", nombre, "$deporteEspn/all")
        return convertir(Json.parseToJsonElement(descargar("$URL_BASE/$deporteEspn/all/scoreboard", null)).obj, generica)
    }

    /**
     * DESCUBRIMIENTO: lista todas las ligas que ESPN tiene para cada deporte de [Catalogo.deportesEspn]
     * (~360 en total) usando su API "core":  sports.core.api.espn.com/v2/sports/{deporte}/leagues
     * Cada elemento es un enlace ".../leagues/{slug}?..." de donde sacamos el slug.
     */
    suspend fun descubrirLigas(): List<Liga> =
        Catalogo.deportesEspn.flatMap { (deporteEspn, deporte) ->
            try {
                val texto = http.get("$URL_CORE/$deporteEspn/leagues") { parameter("limit", 1000) }.bodyAsText()
                slugsDeLigas(texto).map { slug ->
                    Liga(Catalogo.idDescubierta(deporteEspn, slug), slug, deporte.first, nombre, "$deporteEspn/$slug")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList() // si un deporte falla, seguimos con los demás
            }
        }

    private suspend fun descargar(url: String, fecha: LocalDate?): String =
        http.get(url) {
            parameter("lang", "es")   // nombres de eventos en español ("X en Y")
            if (fecha != null) parameter("dates", fecha.format(DateTimeFormatter.BASIC_ISO_DATE))
        }.bodyAsText()

    companion object {
        private const val URL_BASE = "https://site.api.espn.com/apis/site/v2/sports"
        private const val URL_CORE = "https://sports.core.api.espn.com/v2/sports"

        /** En golf vienen ~150 jugadores; mandamos solo los primeros para no inflar la respuesta. */
        private const val MAX_PARTICIPANTES = 30

        /** Saca los slugs ("eng.1", "nba"...) de la lista de ligas de la API core. */
        fun slugsDeLigas(json: String): List<String> =
            Json.parseToJsonElement(json).obj?.get("items").arr.mapNotNull { item ->
                item.obj?.texto("\$ref")?.substringAfter("/leagues/", "")?.substringBefore("?")?.takeIf { it.isNotBlank() }
            }

        /** Convierte el JSON de ESPN a nuestra lista de [Partido]. Es pública para poder probarla. */
        fun convertir(json: String, liga: Liga): List<Partido> = convertir(Json.parseToJsonElement(json).obj, liga)

        private fun convertir(raiz: JsonObject?, liga: Liga): List<Partido> {
            if (raiz == null) return emptyList()
            val eventos = raiz["events"].arr

            return eventos.flatMap { evento ->
                val e = evento.obj ?: return@flatMap emptyList()
                // Fútbol, NBA, F1...: "competitions". Tenis: "groupings" -> "competitions".
                val competencias = e["competitions"].arr +
                    e["groupings"].arr.flatMap { it.obj?.get("competitions").arr }

                competencias.mapIndexedNotNull { i, c ->
                    c.obj?.let { convertirCompetencia(e, it, i, competencias.size, liga) }
                }
            }
        }

        private fun convertirCompetencia(
            evento: JsonObject, comp: JsonObject, indice: Int, total: Int, liga: Liga,
        ): Partido {
            val tipoEstado = (comp["status"].obj ?: evento["status"].obj)?.get("type").obj
            val estado = convertirEstado(tipoEstado)

            val participantes = comp["competitors"].arr
                .mapNotNull { it.obj?.let(::convertirParticipante) }
                // ESPN manda "0" de marcador antes de empezar: lo quitamos para no confundir.
                .map { if (estado == Estado.PROGRAMADO) it.copy(puntaje = null, ganador = null) else it }
                .let { lista ->
                    if (lista.all { it.local != null }) lista.sortedByDescending { it.local } // local primero
                    else lista.sortedBy { it.posicion ?: Int.MAX_VALUE }
                }
                .take(MAX_PARTICIPANTES)

            val nombreEvento = evento.texto("name") ?: liga.nombre
            val sesion = comp["type"].obj?.let { it.texto("abbreviation") ?: it.texto("text") }

            val nombre = when {
                participantes.size == 2 -> "${participantes[0].nombre} vs ${participantes[1].nombre}"
                total > 1 && sesion != null -> "$nombreEvento · $sesion"   // p. ej. F1: FP1, Qualifying, Race
                else -> nombreEvento
            }

            return Partido(
                id = "espn-${evento.texto("id")}-${comp.texto("id") ?: indice}",
                deporte = liga.deporte,
                ligaId = liga.id,
                liga = liga.nombre,
                evento = nombreEvento,
                nombre = nombre,
                inicio = normalizarFecha(comp.texto("date") ?: comp.texto("startDate") ?: evento.texto("date")),
                estado = estado,
                detalle = when (estado) {
                    // Tenis: ESPN manda "1º"; mostramos "Set 1" (el marcador son los games de cada set).
                    Estado.EN_VIVO -> if (liga.deporte == "tenis") {
                        (comp["status"].obj ?: evento["status"].obj)?.get("period")
                            ?.let { (it as? JsonPrimitive)?.intOrNull }?.let { "Set $it" } ?: "En vivo"
                    } else {
                        tipoEstado?.texto("shortDetail") ?: "En vivo" // "45'", "Q3 5:21"...
                    }
                    Estado.FINALIZADO -> "Final"
                    Estado.PROGRAMADO -> "Programado"
                    Estado.SUSPENDIDO -> tipoEstado?.texto("description") ?: "Suspendido"
                },
                participantes = participantes,
                fuente = "espn",
            )
        }

        private fun convertirParticipante(p: JsonObject): Participante {
            val equipo = p["team"].obj
            val atleta = p["athlete"].obj
            // "score" a veces es texto ("2") y a veces objeto ({"displayValue": "2"}).
            val puntaje = p["score"].let { s -> (s as? JsonPrimitive)?.contentOrNull ?: s.obj?.texto("displayValue") }
                ?: sets(p) // tenis: no hay "score", se arma con los sets: "6 4"

            return Participante(
                nombre = equipo?.texto("displayName") ?: atleta?.texto("displayName") ?: "?",
                logo = equipo?.texto("logo") ?: atleta?.get("flag").obj?.texto("href"),
                puntaje = puntaje,
                posicion = (p["order"] as? JsonPrimitive)?.intOrNull,
                local = when (p.texto("homeAway")) { "home" -> true; "away" -> false; else -> null },
                ganador = (p["winner"] as? JsonPrimitive)?.booleanOrNull,
            )
        }

        private fun sets(p: JsonObject): String? =
            p["linescores"].arr
                .mapNotNull { (it.obj?.get("value") as? JsonPrimitive)?.contentOrNull?.removeSuffix(".0") }
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" ")

        private fun convertirEstado(tipo: JsonObject?): Estado {
            val nombre = tipo?.texto("name").orEmpty()
            return when {
                listOf("POSTPONED", "CANCELED", "SUSPENDED", "DELAYED", "ABANDONED").any { it in nombre } -> Estado.SUSPENDIDO
                tipo?.texto("state") == "in" -> Estado.EN_VIVO
                tipo?.texto("state") == "post" -> Estado.FINALIZADO
                else -> Estado.PROGRAMADO
            }
        }

        // Pequeñas ayudas para leer el JSON sin que falle si falta un campo.
        private val JsonElement?.obj: JsonObject? get() = this as? JsonObject
        private val JsonElement?.arr: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
        private fun JsonObject.texto(clave: String): String? = (this[clave] as? JsonPrimitive)?.contentOrNull
    }
}
