package com.scoutpicks.modelo

/**
 * Lista de ligas que la API sigue. Para agregar una liga, basta con agregar una línea.
 *
 * Rutas de ESPN: https://site.api.espn.com/apis/site/v2/sports/{ruta}/scoreboard
 * (todas fueron probadas el 01/12/2026).
 */
object Catalogo {

    val nombresDeporte = mapOf(
        "futbol" to "Fútbol",
        "basquet" to "Básquet",
        "futbol-americano" to "Fútbol americano",
        "beisbol" to "Béisbol",
        "hockey" to "Hockey",
        "tenis" to "Tenis",
        "mma" to "MMA",
        "automovilismo" to "Automovilismo",
        "golf" to "Golf",
        "voley" to "Vóley",
        "rugby" to "Rugby",
        "lacrosse" to "Lacrosse",
    )

    val ligas: List<Liga> = listOf(
        // ---------- Fútbol ----------
        espn("futbol-peru", "Liga 1 Perú", "futbol", "soccer/per.1"),
        espn("futbol-libertadores", "Copa Libertadores", "futbol", "soccer/conmebol.libertadores"),
        espn("futbol-sudamericana", "Copa Sudamericana", "futbol", "soccer/conmebol.sudamericana"),
        espn("futbol-argentina", "Liga Profesional Argentina", "futbol", "soccer/arg.1"),
        espn("futbol-brasil", "Brasileirão", "futbol", "soccer/bra.1"),
        espn("futbol-colombia", "Primera A Colombia", "futbol", "soccer/col.1"),
        espn("futbol-chile", "Primera División Chile", "futbol", "soccer/chi.1"),
        espn("futbol-mexico", "Liga MX", "futbol", "soccer/mex.1"),
        espn("futbol-mls", "MLS", "futbol", "soccer/usa.1"),
        espn("futbol-inglaterra", "Premier League", "futbol", "soccer/eng.1"),
        espn("futbol-espana", "LaLiga", "futbol", "soccer/esp.1"),
        espn("futbol-italia", "Serie A", "futbol", "soccer/ita.1"),
        espn("futbol-alemania", "Bundesliga", "futbol", "soccer/ger.1"),
        espn("futbol-francia", "Ligue 1", "futbol", "soccer/fra.1"),
        espn("futbol-champions", "UEFA Champions League", "futbol", "soccer/uefa.champions"),
        espn("futbol-mundial", "Copa del Mundo", "futbol", "soccer/fifa.world"),
        // ESPN no tiene la 3. Liga alemana: la tomamos de OpenLigaDB (segunda fuente).
        Liga("futbol-alemania-3", "3. Liga Alemania", "futbol", "openligadb", "bl3"),

        // ---------- Básquet ----------
        espn("basquet-nba", "NBA", "basquet", "basketball/nba"),
        espn("basquet-wnba", "WNBA", "basquet", "basketball/wnba"),
        espn("basquet-ncaa", "NCAA Básquet", "basquet", "basketball/mens-college-basketball"),

        // ---------- Otros deportes ----------
        espn("nfl", "NFL", "futbol-americano", "football/nfl"),
        espn("ncaa-futbol-americano", "NCAA Football", "futbol-americano", "football/college-football"),
        espn("beisbol-mlb", "MLB", "beisbol", "baseball/mlb"),
        espn("hockey-nhl", "NHL", "hockey", "hockey/nhl"),
        espn("tenis-atp", "ATP", "tenis", "tennis/atp"),
        espn("tenis-wta", "WTA", "tenis", "tennis/wta"),
        espn("mma-ufc", "UFC", "mma", "mma/ufc"),
        espn("f1", "Fórmula 1", "automovilismo", "racing/f1"),
        espn("golf-pga", "PGA Tour", "golf", "golf/pga"),
        espn("voley-ncaa", "NCAA Vóley", "voley", "volleyball/mens-college-volleyball"),
        espn("rugby-mundial", "Mundial de Rugby", "rugby", "rugby/164205"),
        espn("lacrosse-pll", "Premier Lacrosse League", "lacrosse", "lacrosse/pll"),
    )

    fun liga(id: String): Liga? = ligas.find { it.id == id }

    fun deportes(): List<Deporte> =
        ligas.groupBy { it.deporte }.map { (id, ligas) ->
            Deporte(id, nombresDeporte[id] ?: id, ligas.size)
        }

    private fun espn(id: String, nombre: String, deporte: String, ruta: String) =
        Liga(id, nombre, deporte, "espn", ruta)
}
