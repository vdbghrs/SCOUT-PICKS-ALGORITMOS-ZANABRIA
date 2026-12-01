package com.scoutpicks

import com.scoutpicks.fuentes.EspnFuente
import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Estado
import com.scoutpicks.modelo.Partido
import com.scoutpicks.modelo.Participante
import com.scoutpicks.servicio.AlmacenPartidos
import com.scoutpicks.servicio.Recolector
import com.scoutpicks.servicio.Recolector.Companion.calcularEspera
import com.scoutpicks.servicio.RegistroLigas
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Pruebas de las optimizaciones: frecuencia adaptativa, barrido y descubrimiento. */
class OptimizacionTest {

    private val ahora = Instant.parse("2026-12-01T20:00:00Z")

    private fun partido(id: String, estado: Estado, inicio: Instant = ahora, goles: String? = null) = Partido(
        id = id, deporte = "futbol", ligaId = "futbol-peru", liga = "Liga 1 Perú", evento = "", nombre = "A vs B",
        inicio = inicio.toString(), estado = estado, detalle = "",
        participantes = listOf(Participante("A", puntaje = goles, local = true), Participante("B", puntaje = goles, local = false)),
        fuente = "espn",
    )

    @Test
    fun `frecuencia adaptativa segun lo que pasa en la liga`() {
        assertEquals(Recolector.INTERVALO_INACTIVA, calcularEspera(emptyList(), ahora))
        assertEquals(Recolector.INTERVALO_VIVO, calcularEspera(listOf(partido("1", Estado.EN_VIVO)), ahora))
        assertEquals(Recolector.INTERVALO_VIVO_CUBIERTO, calcularEspera(listOf(partido("1", Estado.EN_VIVO)), ahora, cubiertaPorBarrido = true))
        assertEquals(Recolector.INTERVALO_INMINENTE, calcularEspera(listOf(partido("1", Estado.PROGRAMADO, ahora.plusSeconds(600))), ahora))
        assertEquals(Recolector.INTERVALO_PROXIMO, calcularEspera(listOf(partido("1", Estado.PROGRAMADO, ahora.plusSeconds(3 * 3600))), ahora))
        assertEquals(Recolector.INTERVALO_LEJANO, calcularEspera(listOf(partido("1", Estado.PROGRAMADO, ahora.plusSeconds(30 * 3600))), ahora))
        assertEquals(Recolector.INTERVALO_LEJANO, calcularEspera(listOf(partido("1", Estado.FINALIZADO, ahora.minusSeconds(3 * 3600))), ahora))
        // fuera de temporada: el próximo partido es en 3 días, el último fue hace un mes
        assertEquals(Recolector.INTERVALO_INACTIVA, calcularEspera(listOf(partido("1", Estado.PROGRAMADO, ahora.plusSeconds(3 * 86400))), ahora))
        assertEquals(Recolector.INTERVALO_INACTIVA, calcularEspera(listOf(partido("1", Estado.FINALIZADO, ahora.minusSeconds(30 * 86400))), ahora))
        // hora de inicio ya pasó pero ESPN todavía no lo marca en vivo -> seguir atentos
        assertEquals(Recolector.INTERVALO_INMINENTE, calcularEspera(listOf(partido("1", Estado.PROGRAMADO, ahora.minusSeconds(300))), ahora))
    }

    @Test
    fun `tras errores la espera crece hasta 30 minutos`() {
        assertEquals(1.minutes, Recolector.esperaTrasError(1))
        assertEquals(2.minutes, Recolector.esperaTrasError(2))
        assertEquals(16.minutes, Recolector.esperaTrasError(5))
        assertEquals(30.minutes, Recolector.esperaTrasError(20))
    }

    @Test
    fun `si hay partidos en vivo, tras un error se reintenta en segundos`() {
        assertEquals(5.seconds, Recolector.esperaTrasError(1, hayVivos = true))
        assertEquals(10.seconds, Recolector.esperaTrasError(2, hayVivos = true))
        assertEquals(30.seconds, Recolector.esperaTrasError(10, hayVivos = true))
    }

    @Test
    fun `el barrido actualiza el marcador sin tocar la liga ni los logos`() {
        val almacen = AlmacenPartidos()
        val original = partido("1", Estado.PROGRAMADO).let { p ->
            p.copy(participantes = p.participantes.map { it.copy(logo = "logo.png") })
        }
        almacen.actualizarLiga("futbol-peru", listOf(original))

        // El barrido llega con liga "genérica" y sin logos, pero con el gol.
        val delBarrido = partido("1", Estado.EN_VIVO, goles = "1").copy(ligaId = "barrido-soccer", liga = "")
        val cambiados = almacen.parchar(listOf(delBarrido, partido("desconocido", Estado.EN_VIVO)))

        assertEquals(1, cambiados.size, "solo el partido conocido cambia")
        val actual = almacen.buscar("1")!!
        assertEquals(Estado.EN_VIVO, actual.estado)
        assertEquals("Liga 1 Perú", actual.liga)
        assertEquals("1", actual.participantes[0].puntaje)
        assertEquals("logo.png", actual.participantes[0].logo)
        assertTrue(almacen.parchar(listOf(delBarrido)).isEmpty(), "aplicar lo mismo otra vez no es un cambio")
    }

    @Test
    fun `descubrimiento - lee los slugs de la API core y no duplica las destacadas`() {
        val json = """{"count":3,"items":[
            {"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/soccer/leagues/per.1?lang=en&region=us"},
            {"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/soccer/leagues/per.2?lang=en&region=us"},
            {"${'$'}ref":"http://sports.core.api.espn.com/v2/sports/soccer/leagues/eng.2?lang=en&region=us"}]}"""
        val slugs = EspnFuente.slugsDeLigas(json)
        assertEquals(listOf("per.1", "per.2", "eng.2"), slugs)

        val registro = RegistroLigas()
        val total = registro.todas().size
        val agregadas = slugs.count { slug ->
            registro.agregar(com.scoutpicks.modelo.Liga(Catalogo.idDescubierta("soccer", slug), slug, "futbol", "espn", "soccer/$slug"))
        }
        assertEquals(2, agregadas, "per.1 ya existe como destacada (Liga 1 Perú)")
        assertEquals(total + 2, registro.todas().size)

        registro.renombrar("futbol-per.2", "Liga 2 Perú")
        assertEquals("Liga 2 Perú", registro.liga("futbol-per.2")!!.nombre)
        registro.renombrar("futbol-peru", "Peruvian Liga 1")
        assertEquals("Liga 1 Perú", registro.liga("futbol-peru")!!.nombre, "las destacadas conservan su nombre en español")
        assertFalse(registro.liga("futbol-per.2")!!.destacada)
    }
}
