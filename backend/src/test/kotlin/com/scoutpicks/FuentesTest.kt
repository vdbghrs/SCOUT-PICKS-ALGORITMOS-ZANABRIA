package com.scoutpicks

import com.scoutpicks.fuentes.EspnFuente
import com.scoutpicks.fuentes.OpenLigaDbFuente
import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Estado
import com.scoutpicks.servicio.AlmacenPartidos
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pruebas con JSON reales guardados el 01/12/2026 (src/test/resources/fixtures). */
class FuentesTest {

    private fun leer(nombre: String) =
        javaClass.getResource("/fixtures/$nombre")!!.readText(Charsets.UTF_8)

    @Test
    fun `ESPN futbol - Liga 1 Peru con local y visitante`() {
        val partidos = EspnFuente.convertir(leer("espn_futbol_peru.json"), Catalogo.destacada("futbol-peru")!!)

        assertEquals(1, partidos.size)
        val p = partidos.first()
        assertEquals("Universitario vs Sport Huancayo", p.nombre)
        assertEquals(Estado.PROGRAMADO, p.estado)
        assertEquals("Programado", p.detalle)
        assertTrue(p.participantes.all { it.puntaje == null }, "un partido sin empezar no lleva marcador")
        assertEquals("2026-12-05T01:30:00Z", p.inicio)
        assertEquals(true, p.participantes[0].local)
        assertEquals(false, p.participantes[1].local)
        assertTrue(p.participantes[0].logo!!.startsWith("https://"))
    }

    @Test
    fun `ESPN futbol - partido en vivo muestra minuto y marcador`() {
        // Simulamos el mismo JSON pero con el partido en juego (state "in"), minuto 45 y gol del local.
        val enVivo = leer("espn_futbol_peru.json")
            .replace("\"state\":\"pre\"", "\"state\":\"in\"")
            .replace("\"shortDetail\":\"Scheduled\"", "\"shortDetail\":\"45'\"")
            .replaceFirst("\"score\":\"0\"", "\"score\":\"1\"")

        val p = EspnFuente.convertir(enVivo, Catalogo.destacada("futbol-peru")!!).single()

        assertEquals(Estado.EN_VIVO, p.estado)
        assertEquals("45'", p.detalle)
        assertEquals("1", p.participantes[0].puntaje)
        assertEquals("0", p.participantes[1].puntaje)
    }

    @Test
    fun `ESPN tenis - lee los partidos dentro de groupings y arma el marcador por sets`() {
        val partidos = EspnFuente.convertir(leer("espn_tenis_wta.json"), Catalogo.destacada("tenis-wta")!!)

        assertTrue(partidos.size >= 30, "se esperaban los partidos de singles y dobles")
        val terminado = partidos.first { it.estado == Estado.FINALIZADO }
        assertEquals(2, terminado.participantes.size)
        assertTrue(terminado.participantes.all { it.puntaje != null }, "cada jugadora debe tener sets")
        assertTrue(terminado.participantes.any { it.ganador == true })
    }

    @Test
    fun `ESPN F1 - una sesion por competencia, pilotos ordenados por posicion`() {
        val partidos = EspnFuente.convertir(leer("espn_f1.json"), Catalogo.destacada("f1")!!)

        assertEquals(5, partidos.size) // FP1, FP2/Sprint..., Qualifying, Race
        val sesion = partidos.first()
        assertTrue(sesion.nombre.contains("·"), "el nombre debe indicar la sesión: ${sesion.nombre}")
        assertEquals(1, sesion.participantes.first().posicion)
        assertTrue(sesion.participantes.size > 2)
    }

    @Test
    fun `OpenLigaDB - 3 Liga alemana con marcador final`() {
        val ahora = Instant.parse("2026-12-01T12:00:00Z")
        val partidos = OpenLigaDbFuente.convertir(leer("openligadb_bl3.json"), Catalogo.destacada("futbol-alemania-3")!!, ahora)

        assertEquals(10, partidos.size)
        val p = partidos.first { it.nombre == "SV Wehen Wiesbaden vs SV Meppen" }
        assertEquals(Estado.FINALIZADO, p.estado)
        assertEquals("1", p.participantes[0].puntaje)
        assertEquals("1", p.participantes[1].puntaje)
    }

    @Test
    fun `Almacen - solo avisa los partidos que cambiaron`() {
        val liga = Catalogo.destacada("futbol-peru")!!
        val partidos = EspnFuente.convertir(leer("espn_futbol_peru.json"), liga)
        val almacen = AlmacenPartidos()

        assertTrue(almacen.actualizarLiga(liga.id, partidos).isEmpty(), "la primera carga no es un cambio")
        assertTrue(almacen.actualizarLiga(liga.id, partidos).isEmpty(), "sin cambios no se avisa nada")

        val conGol = partidos.map { p ->
            p.copy(estado = Estado.EN_VIVO, participantes = p.participantes.mapIndexed { i, x -> if (i == 0) x.copy(puntaje = "1") else x })
        }
        assertEquals(1, almacen.actualizarLiga(liga.id, conGol).size)
        assertEquals(1, almacen.enVivo().size)
    }
}
