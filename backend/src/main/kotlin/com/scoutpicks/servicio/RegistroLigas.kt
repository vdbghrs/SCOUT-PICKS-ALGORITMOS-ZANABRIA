package com.scoutpicks.servicio

import com.scoutpicks.modelo.Catalogo
import com.scoutpicks.modelo.Deporte
import com.scoutpicks.modelo.Liga
import java.util.concurrent.ConcurrentHashMap

/**
 * Todas las ligas que sigue la API: las destacadas (fijas) + las descubiertas en ESPN.
 * Es seguro usarlo desde varias corrutinas a la vez.
 */
class RegistroLigas(destacadas: List<Liga> = Catalogo.destacadas) {

    private val ligas = ConcurrentHashMap<String, Liga>()
    private val orden = java.util.concurrent.CopyOnWriteArrayList<String>()

    init { destacadas.forEach { agregar(it) } }

    /** Agrega una liga si no existe otra con el mismo id o la misma ruta. Devuelve true si la agregó. */
    @Synchronized
    fun agregar(liga: Liga): Boolean {
        if (ligas.containsKey(liga.id)) return false
        if (ligas.values.any { it.fuente == liga.fuente && it.ruta == liga.ruta }) return false
        ligas[liga.id] = liga
        orden += liga.id
        return true
    }

    /** Las ligas descubiertas llegan con su "slug" como nombre; cuando ESPN nos dice el real, lo guardamos. */
    fun renombrar(id: String, nombre: String) {
        ligas.computeIfPresent(id) { _, liga -> if (liga.destacada || nombre.isBlank()) liga else liga.copy(nombre = nombre) }
    }

    fun liga(id: String): Liga? = ligas[id]

    /** En orden: primero las destacadas, luego las descubiertas. */
    fun todas(): List<Liga> = orden.mapNotNull { ligas[it] }

    fun deportes(): List<Deporte> =
        todas().groupBy { it.deporte }.map { (id, lista) -> Deporte(id, Catalogo.nombresDeporte[id] ?: id, lista.size) }
}
