# Investigación: API propia de datos deportivos en tiempo real (gratis)

**Proyecto:** SCOUT PICKS · **Fecha:** 01/12/2026
**Objetivo:** tener una API propia que entregue datos deportivos (en vivo, calendario, resultados, tablas) de la mayor cantidad posible de deportes a la **app móvil** y a la **web**, sin pagar.

---

## 1. Respuesta corta

No existe un proveedor oficial que dé **todos los deportes, en tiempo real, gratis y sin límites**. Los planes gratuitos “oficiales” son de prueba: unas 100 peticiones al día, o sin marcadores en vivo.

Lo que **sí funciona gratis** es armar un **backend agregador propio**:

1. Tu servidor consulta varias fuentes gratuitas cada X segundos.
2. Junta todo en **un solo formato** (partido, equipo, marcador, estado).
3. Lo guarda en caché y se lo sirve a la app y a la web.

Así, aunque tengas 1 000 usuarios, la fuente externa solo recibe las consultas de **tu servidor**, no las de cada usuario.

```
 Fuentes gratis            Tu backend (API SCOUT PICKS)              Clientes
┌──────────────┐        ┌───────────────────────────────┐      ┌──────────────┐
│ ESPN (JSON)  │──┐     │ 1. Recolectores (cada 15-60s) │      │ App Android  │
│ MLB StatsAPI │──┤     │ 2. Normalizador → modelo único│ REST │ (Kotlin)     │
│ NHL API      │──┼────▶│ 3. Caché (memoria / Redis)    │─────▶│              │
│ OpenLigaDB   │──┤     │ 4. BD (PostgreSQL) históricos │ WS/  │ Web          │
│ TheSportsDB  │──┤     │ 5. Endpoints /live /partidos  │ SSE  │              │
│ Jolpica F1   │──┘     └───────────────────────────────┘      └──────────────┘
```

---

## 2. Fuentes gratuitas evaluadas

Fuentes probadas el 01/12/2026 con `curl`: **200** = respondió con datos, **403** = bloqueada, **307** = redirección que la prueba no siguió.

### 2.1 Sin clave (no requieren registro)

| Fuente | Deportes | ¿En vivo? | Límite | Prueba | Notas |
|---|---|---|---|---|---|
| **ESPN** `site.api.espn.com/apis/site/v2/sports/{deporte}/{liga}/scoreboard` | Fútbol (cientos de ligas, incluida **Liga 1 Perú** `per.1`), NBA, NFL, MLB, NHL, tenis ATP/WTA, UFC/MMA, F1, vóley, golf, rugby, cricket… | **Sí** | No publicado | 200 | **La más completa.** No es oficial ni está documentada y puede cambiar sin aviso. |
| **MLB StatsAPI** `statsapi.mlb.com/api/v1/schedule?sportId=1` | Béisbol (MLB y ligas menores) | Sí | No publicado | 200 | API pública de MLB, muy detallada (jugada por jugada). |
| **NHL** `api-web.nhle.com/v1/score/now` | Hockey | Sí | No publicado | 307 | Responde con una redirección; falta probar siguiéndola (`curl -L`). |
| **OpenLigaDB** `api.openligadb.de/getmatchdata/bl1` | Fútbol alemán y otras ligas que carga la comunidad | Sí | No publicado | 200 | Abierta y comunitaria. |
| **Jolpica (ex-Ergast)** `api.jolpi.ca/ergast/f1/...` | Fórmula 1 | No (resultados) | Sí (moderado) | 200 | Histórico completo de F1. |
| **NBA CDN** `cdn.nba.com/.../todaysScoreboard_00.json` | NBA | Sí | — | **403** | Bloquea llamadas desde scripts. Usar ESPN para la NBA. |

### 2.2 Con clave gratuita (registro)

| Fuente | Deportes | ¿En vivo gratis? | Límite gratis | Uso recomendado |
|---|---|---|---|---|
| **TheSportsDB** (clave de prueba `123`) | ~60 deportes; logos, escudos y fotos | **No** (es premium, ~9 USD/mes) | 30 req/min | Catálogo: equipos, ligas, escudos, calendarios. |
| **API-Sports** (api-football, api-basketball, etc.) | Fútbol, básquet, béisbol, hockey, NFL, rugby, vóley, handball, F1, MMA… | Sí | **100 req/día por deporte** | Datos extra (alineaciones, estadísticas), pocas veces al día. |
| **football-data.org** | Fútbol, 12 competiciones top | No (con retraso) | 10 req/min | Tablas y calendarios de ligas europeas. |
| **BALLDONTLIE** | NBA, NFL, MLB, NHL, fútbol… | Limitado | ~5 req/min | Estadísticas de jugadores (útil para el *scouting*). |
| **Highlightly / AllSportsAPI** | Multideporte | Sí | 100 req/día | Respaldo. |

> ⚠️ Los límites de la tabla 2.2 salen en su mayoría de blogs de terceros. Hay que confirmarlos en la página de precios de cada proveedor antes de usarlos.

### 2.3 ¿Por qué no basta un plan de 100 peticiones al día?

Actualizar un marcador en vivo cada 60 s significa 60 × 24 = **1 440 peticiones al día** para un solo deporte. Con 100 diarias solo alcanza para refrescar ~4 veces por hora. Por eso:

- **En vivo:** ESPN, MLB y NHL (sin clave).
- **Datos complementarios** (escudos, plantillas, estadísticas): las APIs con clave, consultadas pocas veces y guardadas en la BD.

---

## 3. Arquitectura propuesta

### 3.1 Componentes

1. **Recolectores (*collectors*)**: una tarea por fuente que se repite en bucle.
   - Si hay partidos en vivo: cada **15–30 s**.
   - Si no hay partidos: cada **10–30 min**.
   - Una sola petición por liga, nunca una por usuario.
2. **Normalizador**: convierte el JSON de cada fuente a un modelo único:
   ```
   Partido { id, deporte, liga, local, visitante, marcadorLocal, marcadorVisitante,
             estado (PROGRAMADO | EN_VIVO | FINALIZADO), minuto/periodo, inicio, fuente }
   ```
   Cada fuente tiene su adaptador (`EspnAdapter`, `MlbAdapter`…). Agregar un deporte = agregar un adaptador.
3. **Caché**: la última foto de los partidos en vivo, en memoria (o Redis más adelante). La app lee de aquí, nunca de ESPN.
4. **Base de datos (PostgreSQL)**: resultados finales, equipos, ligas y estadísticas. Sirve para los algoritmos de *picks* y de *scouting*.
5. **API pública propia**:
   - `GET /api/deportes`
   - `GET /api/ligas?deporte=futbol`
   - `GET /api/partidos?fecha=2026-12-01&deporte=futbol`
   - `GET /api/partidos/en-vivo`
   - `GET /api/partidos/{id}`
   - `WS /ws/en-vivo` o `SSE /api/stream`: envía los cambios de marcador al instante a la app y a la web.
6. **Respaldo (*fallback*)**: si una fuente falla (por ejemplo, ESPN cambia su formato), se usa otra para el mismo deporte y el problema queda registrado en el log.

### 3.2 Tecnología sugerida

| Pieza | Opción | Por qué |
|---|---|---|
| Backend | **Kotlin + Ktor** | El mismo lenguaje de la app Android (y el que se enseña en el curso). Tiene corrutinas para los recolectores y WebSockets incluidos. |
| Alternativa | Node.js (Express/Fastify) o Python (FastAPI) | Más ejemplos en internet para *scraping*. |
| BD | PostgreSQL | Gratis; ya se usa en otros proyectos. |
| Hosting gratis | Render, Railway, Fly.io (planes free) o una PC propia + Cloudflare Tunnel | Ojo: algunos planes gratis “duermen” el servidor, y eso corta los recolectores. |
| App | Retrofit (REST) + OkHttp WebSocket | |
| Web | `fetch` + `EventSource`/WebSocket | |

---

## 4. Riesgos y cuestiones legales (importante)

- **ESPN, NBA y similares no son APIs oficiales.** Sus términos de uso suelen prohibir el uso comercial. Para un proyecto académico o personal se tolera; si SCOUT PICKS **se monetiza** (apuestas, suscripciones), hay que pasar a una API con licencia.
- Los endpoints no documentados **pueden cambiar o bloquearse** sin aviso. Por eso conviene un adaptador por fuente y un respaldo.
- No hacer *scraping* agresivo: respetar intervalos y usar caché. Si una fuente devuelve 403 o 429, bajar la frecuencia.
- **Apuestas:** en Perú las apuestas deportivas a distancia están reguladas desde 2024 (ley de juegos y apuestas deportivas a distancia). Si la app recomienda *picks* para apostar dinero real, hay que revisar ese marco y mostrar avisos de juego responsable.
- Las **cuotas (odds)** casi nunca son gratis en tiempo real. The Odds API tiene un plan gratis pequeño; esto queda para una investigación aparte.

---

## 5. Conclusión

| Necesidad | Solución gratis |
|---|---|
| Marcadores en vivo, muchos deportes | **ESPN** (principal) + MLB StatsAPI + NHL API |
| Fútbol peruano (Liga 1) | ESPN `soccer/per.1` ✅ |
| Escudos, logos, catálogo de equipos | TheSportsDB (clave `123`), guardado en la BD |
| Estadísticas de jugadores (*scouting*) | BALLDONTLIE / API-Sports (pocas consultas al día, guardadas) |
| Entregar a la app y la web | **Backend propio** con caché + REST + WebSocket/SSE |

**Implementación:** esta arquitectura ya está construida en [`backend/`](../backend/README.md). Es Kotlin + Ktor con ESPN y OpenLigaDB como fuentes, caché en memoria, REST y WebSocket.

**Mejoras de cobertura y tiempos (01/12/2026):**
- La API "core" de ESPN (`sports.core.api.espn.com/v2/sports/{deporte}/leagues`) lista **~360 ligas en 16 deportes**. El backend las descubre solo.
- El CDN de ESPN guarda las respuestas solo **2 s** (`Cache-Control: max-age=2`), así que consultar cada 10 s da datos frescos.
- ESPN acepta **gzip**: `soccer/all` baja de 936 KB a 57 KB.
- `soccer/all` trae el fútbol de muchas ligas en **una sola petición**: se usa como "barrido" para los marcadores en vivo.
- Con frecuencia adaptativa (10 s en vivo … 60 min fuera de temporada), 361 ligas cuestan **5 a 7 peticiones por minuto** sin partidos en vivo.

---

## Fuentes

- [Best Sports API in 2026 (api.market)](https://api.market/blog/recodex/allsportsapi/best-sports-api)
- [Sports APIs Directory 2026](https://sportsapis.dev/)
- [17 Best Free Sports APIs in 2026 (SportsJobs Online)](https://www.sportsjobs.online/blogposts/43)
- [Highlightly – All Sports API](https://highlightly.net/sport-api/)
- [BALLDONTLIE](https://www.balldontlie.io/)
- [TheSportsDB – Documentación API](https://www.thesportsdb.com/documentation)
- [ESPN hidden API – gist de endpoints (akeaswaran)](https://gist.github.com/akeaswaran/b48b02f1c94f873c6655e7129910fc3b)
- [ESPN hidden API – gist (nntrn)](https://gist.github.com/nntrn/ee26cb2a0716de0947a0a4e9a157bc1c)
- [Guía ESPN hidden API (Zuplo)](https://zuplo.com/blog/2024/10/01/espn-hidden-api-guide)
- [API-Football – guía de inicio](https://www.api-football.com/news/post/how-to-get-started-with-api-football-the-complete-beginners-guide)
- [API-Sports NBA – planes](https://api-sports.io/sports/nba)
- [football-data.org – políticas de la API](https://docs.football-data.org/general/v4/policies.html)
- [football-data.org free tier limits 2026 (TheStatsAPI)](https://www.thestatsapi.com/blog/football-data-org-free-tier-limits-2026)
- [The Hidden Cost of Free Sports APIs (Sportmonks)](https://www.sportmonks.com/blogs/hidden-cost-free-sports-apis/)
