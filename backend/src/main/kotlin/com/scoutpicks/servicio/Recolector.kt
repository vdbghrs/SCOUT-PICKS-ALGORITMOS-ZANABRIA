package com.scoutpicks.servicio

import com.scoutpicks.fuentes.EspnFuente
import com.scoutpicks.fuentes.FuenteDeportiva
import com.scoutpicks.fuentes.fechaComoInstant
import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.EstadoGeneral
import com.scoutpicks.modelo.EstadoLiga
import com.scoutpicks.modelo.Liga
import com.scoutpicks.modelo.Partido
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * El "motor" de la API. Tres tareas:
 *
 * 1. DESCUBRIMIENTO: al arrancar (y cada 24 h) pide a ESPN la lista de todas sus ligas (~360).
 * 2. UNA CORRUTINA POR LIGA, que se adapta a lo que pasa en esa liga (ver [calcularEspera]):
 *      partido en vivo -> 5 s · empieza en <15 min -> 30 s · en <6 h -> 3 min
 *      en <48 h -> 15 min · nada cerca (fuera de temporada) -> 60 min
 *      error de red -> 2 reintentos rápidos; luego 1, 2, 4... min (o 5, 10, 20 s si hay partidos en vivo)
 * 3. BARRIDO DE FÚTBOL: 1 petición a "soccer/all" cada 5 s actualiza los marcadores de todas
 *    las ligas de fútbol que estén en ese listado. Las ligas cubiertas por el barrido bajan a 60 s.
 *
 * Además, como máximo [MAX_SIMULTANEAS] peticiones a la vez, para no saturar a ESPN.
 */
class Recolector(
    fuentes: List<FuenteDeportiva>,
    private val registro: RegistroLigas,
    private val almacen: AlmacenPartidos,
) {
    private val log = LoggerFactory.getLogger(Recolector::class.java)
    private val fuentesPorNombre = fuentes.associateBy { it.nombre }
    private val espn = fuentes.filterIsInstance<EspnFuente>().firstOrNull()
    private val estados = ConcurrentHashMap<String, EstadoLiga>()
    private val enMarcha = ConcurrentHashMap.newKeySet<String>()
    private val limitador = Semaphore(MAX_SIMULTANEAS)

    @Volatile private var idsUltimoBarrido: Set<String> = emptySet()

    // Contador de peticiones (para /api/estado y para medir la optimización).
    private val peticionesTotales = AtomicLong()
    private val ultimasPeticiones = ConcurrentLinkedDeque<Long>()

    fun iniciar(scope: CoroutineScope) {
        // Primero las destacadas: así lo importante está listo en pocos segundos.
        lanzarPendientes(scope)
        if (espn == null) return

        scope.launch { // descubrimiento cada 24 h
            while (currentCoroutineContext().isActive) {
                val nuevas = try {
                    repeat(Catalogo.deportesEspn.size) { contar() } // 1 petición por deporte
                    limitador.withPermit { espn.descubrirLigas() }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    log.warn("Descubrimiento falló: {}", e.message); emptyList()
                }
                val agregadas = nuevas.count { registro.agregar(it) }
                log.info("Descubrimiento: {} ligas en ESPN, {} nuevas. Total seguidas: {}", nuevas.size, agregadas, registro.todas().size)
                lanzarPendientes(scope)
                delay(24.hours)
            }
        }
        scope.launch { barridoFutbol() }
    }

    fun estado(): EstadoGeneral {
        val ahora = System.currentTimeMillis()
        while (ultimasPeticiones.peekFirst()?.let { ahora - it > 60_000 } == true) ultimasPeticiones.pollFirst()
        val detalle = registro.todas().map { estados[it.id] ?: EstadoLiga(it.id, false, null, 0, 0, "pendiente") }
        return EstadoGeneral(
            ligas = detalle.size,
            ligasConPartidos = detalle.count { it.partidos > 0 },
            partidos = detalle.sumOf { it.partidos },
            enVivo = detalle.sumOf { it.enVivo },
            peticionesUltimoMinuto = ultimasPeticiones.size,
            peticionesTotales = peticionesTotales.get(),
            detalle = detalle,
        )
    }

    /** Lanza una corrutina por cada liga del registro que todavía no tenga la suya. */
    private fun lanzarPendientes(scope: CoroutineScope) {
        registro.todas().filter { enMarcha.add(it.id) }.forEachIndexed { i, liga ->
            scope.launch {
                delay(i * ESCALONADO_MS) // escalonado: no lanzar 360 peticiones a la vez
                ciclo(liga.id)
            }
        }
    }

    private suspend fun ciclo(ligaId: String) {
        var fallosSeguidos = 0
        while (currentCoroutineContext().isActive) {
            val liga = registro.liga(ligaId) ?: return
            val fuente = fuentesPorNombre[liga.fuente] ?: return log.error("No hay fuente '{}' para {}", liga.fuente, liga.id)

            val espera = try {
                val resultado = conReintentos { fuente.obtenerPartidos(liga) }
                resultado.nombreLiga?.let { registro.renombrar(liga.id, it) }
                val partidos = resultado.partidos
                val cambiados = almacen.actualizarLiga(liga.id, partidos)
                if (cambiados.isNotEmpty()) log.info("{}: {} cambio(s)", liga.id, cambiados.size)
                fallosSeguidos = 0

                calcularEspera(partidos, Instant.now(), cubiertaPorBarrido(liga, partidos)).also {
                    estados[liga.id] = EstadoLiga(liga.id, true, Instant.now().toString(), partidos.size,
                        partidos.count { p -> p.estado == Estado.EN_VIVO }, intervaloSegundos = it.inWholeSeconds)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallosSeguidos++
                val anterior = estados[liga.id]
                // Si la liga tiene partidos en vivo, no podemos esperar 1 minuto: reintentamos en segundos.
                val hayVivos = almacen.partidosDe(liga.id).any { it.estado == Estado.EN_VIVO }
                val pausa = esperaTrasError(fallosSeguidos, hayVivos)
                if (fallosSeguidos == 1) log.warn("{}: error al consultar {}: {}", liga.id, liga.fuente, describir(e))
                estados[liga.id] = EstadoLiga(liga.id, false, anterior?.ultimaActualizacion, anterior?.partidos ?: 0,
                    anterior?.enVivo ?: 0, describir(e), pausa.inWholeSeconds)
                pausa
            }
            delay(espera)
        }
    }

    /** Una liga de fútbol está "cubierta" si TODOS sus partidos en vivo aparecieron en el último barrido. */
    private fun cubiertaPorBarrido(liga: Liga, partidos: List<Partido>): Boolean {
        if (liga.fuente != "espn" || liga.deporte != "futbol") return false
        val vivos = partidos.filter { it.estado == Estado.EN_VIVO }
        return vivos.isNotEmpty() && vivos.all { it.id in idsUltimoBarrido }
    }

    private suspend fun barridoFutbol() {
        val espn = espn ?: return
        var fallos = 0
        while (currentCoroutineContext().isActive) {
            val espera = try {
                val partidos = conReintentos { espn.barrido("soccer") }
                fallos = 0
                idsUltimoBarrido = partidos.map { it.id }.toSet()
                val cambiados = almacen.parchar(partidos)
                if (cambiados.isNotEmpty()) log.info("barrido fútbol: {} cambio(s)", cambiados.size)
                val hayAccion = partidos.any { it.estado == Estado.EN_VIVO || esInminente(it, Instant.now()) }
                if (hayAccion) INTERVALO_VIVO else 1.minutes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallos++
                log.warn("barrido fútbol falló: {}", describir(e))
                esperaTrasError(fallos, hayVivos = almacen.enVivo().any { it.deporte == "futbol" })
            }
            delay(espera)
        }
    }

    /**
     * Ejecuta una petición con hasta [REINTENTOS] reintentos rápidos (1 s, 2 s).
     * La red puede fallar un instante ("No route to host", DNS); no tiene sentido esperar 1 minuto por eso.
     * Los errores 4xx (la liga no existe, etc.) no se reintentan.
     */
    private suspend fun <T> conReintentos(peticion: suspend () -> T): T {
        var intento = 0
        while (true) {
            try {
                contar()
                return limitador.withPermit { peticion() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ClientRequestException) {
                throw e
            } catch (e: Exception) {
                if (++intento > REINTENTOS) throw e
                delay(intento.seconds)
            }
        }
    }

    private fun describir(e: Exception) = e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "error"

    private fun contar() {
        peticionesTotales.incrementAndGet()
        ultimasPeticiones.addLast(System.currentTimeMillis())
    }

    companion object {
        const val MAX_SIMULTANEAS = 8
        const val ESCALONADO_MS = 150L

        const val REINTENTOS = 2

        val INTERVALO_VIVO = 5.seconds           // la caché de ESPN dura 1-3 s: cada 5 s llega fresco
        val INTERVALO_VIVO_CUBIERTO = 1.minutes  // el barrido ya refresca el marcador cada 5 s
        val INTERVALO_INMINENTE = 30.seconds     // empieza en < 15 min
        val INTERVALO_PROXIMO = 3.minutes        // empieza en < 6 h
        val INTERVALO_LEJANO = 15.minutes        // partido en < 48 h, o uno terminó hace < 12 h
        val INTERVALO_INACTIVA = 60.minutes      // nada cerca: fuera de temporada o sin partidos

        /** Decide cada cuánto volver a consultar una liga. Función pura: fácil de probar. */
        fun calcularEspera(partidos: List<Partido>, ahora: Instant, cubiertaPorBarrido: Boolean = false): Duration {
            if (partidos.isEmpty()) return INTERVALO_INACTIVA
            if (partidos.any { it.estado == Estado.EN_VIVO }) {
                return if (cubiertaPorBarrido) INTERVALO_VIVO_CUBIERTO else INTERVALO_VIVO
            }
            if (partidos.any { esInminente(it, ahora) }) return INTERVALO_INMINENTE
            fun programadoAntesDe(limite: Duration) = partidos.any { p ->
                p.estado == Estado.PROGRAMADO && fechaComoInstant(p.inicio)?.let { it in ahora..ahora.plus(limite.toJavaDuration()) } == true
            }
            if (programadoAntesDe(6.hours)) return INTERVALO_PROXIMO
            // ESPN siempre devuelve "el partido más cercano", aunque la liga esté fuera de temporada.
            // Si no hay nada en las próximas 48 h ni terminó algo en las últimas 12 h, la liga está "dormida".
            val terminoHacePoco = partidos.any { p ->
                p.estado == Estado.FINALIZADO && fechaComoInstant(p.inicio)?.isAfter(ahora.minus(12.hours.toJavaDuration())) == true
            }
            return if (programadoAntesDe(48.hours) || terminoHacePoco) INTERVALO_LEJANO else INTERVALO_INACTIVA
        }

        /** Programado para dentro de <15 min, o con hora ya pasada (hasta 3 h) pero aún sin empezar. */
        fun esInminente(p: Partido, ahora: Instant): Boolean {
            if (p.estado != Estado.PROGRAMADO) return false
            val inicio = fechaComoInstant(p.inicio) ?: return false
            return inicio.isBefore(ahora.plus(15.minutes.toJavaDuration())) &&
                inicio.isAfter(ahora.minus(3.hours.toJavaDuration()))
        }

        /** Tras un error: 1, 2, 4... hasta 30 min. Si hay partidos en vivo: 5, 10, 20... hasta 30 s. */
        fun esperaTrasError(fallos: Int, hayVivos: Boolean = false): Duration {
            val factor = 1 shl (fallos - 1).coerceIn(0, 5)
            return if (hayVivos) (INTERVALO_VIVO * factor).coerceAtMost(30.seconds)
            else (1.minutes * factor).coerceAtMost(30.minutes)
        }
    }
}
