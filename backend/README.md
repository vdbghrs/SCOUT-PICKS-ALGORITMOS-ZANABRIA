# SCOUT PICKS API (backend)

API propia, en **Kotlin + Ktor**, que junta datos deportivos **gratis** de varias fuentes y se los entrega a la app móvil y a la web.
Sigue **361 ligas de 16 deportes**, que se descubren solas al arrancar: 221 de fútbol, básquet, fútbol americano, béisbol, hockey, tenis, MMA, automovilismo, golf, vóley, rugby, rugby league, fútbol australiano, lacrosse, hockey sobr## Cómo funciona

```
                    ┌─ Descubrimiento (al arrancar y cada 24 h): ~360 ligas de ESPN
ESPN / OpenLigaDB ──┼─ 1 corrutina por liga, con frecuencia adaptativa (tabla de abajo)
                    └─ Barrido de fútbol: "soccer/all" (todo el fútbol) cada 5 s si hay partidos
                          │
                          ▼
                 Adaptador de cada fuente ──▶ modelo único "Partido"
                          │
                          ▼
                 AlmacenPartidos (caché en memoria) ──▶ REST  /api/...  (gzip)
                                                   └──▶ WebSocket /ws/en-vivo (solo cambios, filtrable)
```

### Optimización de tiempos

| Situación de la liga | Se consulta cada |
|---|---|
| Partido **en vivo** | **5 s** (la caché de ESPN dura 1–3 s, así que el dato llega fresco) |
| En vivo, liga de fútbol cubierta por el barrido | 60 s (el barrido ya refresca el marcador cada 5 s) |
| Partido que empieza en < 15 min (o ya debió empezar) | 30 s |
| Partido en < 6 h | 3 min |
| Partido en < 48 h, o uno terminó hace < 12 h | 15 min |
| Nada cerca (fuera de temporada) | 60 min |
| Error de red | 2 reintentos rápidos (1 s y 2 s); después 1, 2, 4... hasta 30 min, o **5, 10, 20... hasta 30 s si la liga tiene partidos en vivo** |

Además:
- **gzip con ESPN**: `soccer/all` baja de 936 KB a 57 KB (unas 16 veces menos, y 2,5 veces más rápido).
- **gzip en nuestra API**: `/api/partidos` baja de 697 KB a 79 KB para el celular.
- **Máximo 8 peticiones a la vez** a ESPN y arranque escalonado, para no saturarla.
- **WebSocket filtrable** (`?deporte=futbol`): el celular solo recibe lo que muestra.

Medido el 01/12/2026: con **361 ligas** el servidor hace **5 a 7 peticiones por minuto** cuando no hay partidos en vivo (unos 50 ms de red por petición con gzip).
Con partidos en vivo sube a unas 12 peticiones por minuto por cada liga en juego, más el barrido.

**Atraso real medido** (tenis WTA en vivo, 01/12/2026): unos 5–17 s respecto de lo que publica ESPN. Ojo: en torneos menores ESPN solo actualiza al terminar cada game, y a veces pasa varios minutos sin publicar nada; la API no puede ser más rápida que su fuente.
`GET /api/estado` muestra en todo momento las peticiones del último minuto y el intervalo de cada liga.

| Carpeta | Qué hay |
|---|---|
| `modelo/` | `Partido`, `Participante`, `Estado`, `Liga` y el `Catalogo` (deportes y ligas destacadas) |
| `fuentes/` | `FuenteDeportiva` (interfaz) + `EspnFuente` (scoreboard, barrido y descubrimiento) y `OpenLigaDbFuente` |
| `servicio/` | `Recolector` (frecuencia adaptativa), `RegistroLigas`, `AlmacenPartidos` (caché), `ConsultaPorFecha` |
| `rutas/` | Los endpoints |
| `resources/static/index.html` | Página web de demostración que consume la API |

`Recolector` (bucle de consultas), `AlmacenPartidos` (caché), `ConsultaPorFecha` |
| `rutas/` | Los endpoints |
| `resources/static/index.html` | Página web de demostración que consume la API |

## Ejecutar

Necesita Java 21 o superior. El que trae Android Studio sirve.

```bash
# Git Bash
export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"
./gradlew run
```
```powershell
# PowerShell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat run
```

Luego abre **http://localhost:8080** (página web) o **http://localhost:8080/api**.
Pruebas: `./gradlew test`. Puerto: variable de entorno `PORT` (por defecto 8080).

## Endpoints

| Método | Ruta | Descripción |
|---|---|---|
| GET | `/api/deportes` | Deportes disponibles |
| GET | `/api/ligas?deporte=futbol&destacadas=true` | Ligas (filtros opcionales) |
| GET | `/api/partidos?deporte=&liga=&estado=&destacadas=true&cercanos=true` | Partidos en caché. `estado`: `PROGRAMADO`, `EN_VIVO`, `FINALIZADO`, `SUSPENDIDO`. `cercanos=true`: solo los en vivo o entre ayer y la próxima semana (**recomendado para la app**) |
| GET | `/api/partidos/en-vivo?deporte=` | Solo los que se están jugando |
| GET | `/api/partidos/{id}` | Un partido |
| GET | `/api/ligas/{id}/partidos?fecha=2026-12-04` | Partidos de cualquier fecha (hora de Perú/EE. UU. Este). Se guardan 5 min en caché |
| GET | `/api/estado` | Resumen (ligas, partidos, peticiones por minuto) y detalle por liga (intervalo actual y errores) |
| WS | `/ws/en-vivo?deporte=&liga=` | Primero envía `{"tipo":"inicial","partidos":[...]}` y después `{"tipo":"cambio","partidos":[...]}` cada vez que algo cambia |

Ejemplo de `Partido`:
```json
{
  "id": "espn-401936434-401936434",
  "deporte": "futbol", "ligaId": "futbol-peru", "liga": "Liga 1 Perú",
  "evento": "Sport Huancayo en Universitario",
  "nombre": "Universitario vs Sport Huancayo",
  "inicio": "2026-12-05T01:30:00Z",
  "estado": "EN_VIVO", "detalle": "45'",
  "participantes": [
    { "nombre": "Universitario", "logo": "https://...", "puntaje": "1", "local": true },
    { "nombre": "Sport Huancayo", "logo": "https://...", "puntaje": "0", "local": false }
  ],
  "fuente": "espn"
}
```

## Conectar la app Android (Retrofit + OkHttp)

```kotlin
// Desde el emulador, "localhost" de la PC es 10.0.2.2. En un celular real, usa la IP de la PC (ipconfig).
const val BASE_URL = "http://10.0.2.2:8080/"

@Serializable data class Participante(val nombre: String, val logo: String? = null, val puntaje: String? = null,
                                      val posicion: Int? = null, val local: Boolean? = null, val ganador: Boolean? = null)
@Serializable data class Partido(val id: String, val deporte: String, val liga: String, val nombre: String,
                                 val inicio: String, val estado: String, val detalle: String,
                                 val participantes: List<Participante>)

interface ScoutPicksApi {
    @GET("api/partidos/en-vivo") suspend fun enVivo(): List<Partido>
    @GET("api/partidos") suspend fun partidos(@Query("deporte") deporte: String? = null,
                                            @Query("cercanos") cercanos: Boolean = true): List<Partido>
    @GET("api/ligas/{id}/partidos") suspend fun porFecha(@Path("id") liga: String, @Query("fecha") fecha: String): List<Partido>
}

// Tiempo real con WebSocket (OkHttp):
val request = Request.Builder().url("ws://10.0.2.2:8080/ws/en-vivo?deporte=futbol").build()
OkHttpClient().newWebSocket(request, object : WebSocketListener() {
    override fun onMessage(webSocket: WebSocket, text: String) {
        // text = {"tipo":"cambio","partidos":[...]} -> actualizar el UiState del ViewModel
    }
})
```
> Para usar `http://` (sin s) en Android hay que permitirlo: `android:usesCleartextTraffic="true"` en el `AndroidManifest.xml` (solo en desarrollo).

## Conectar una web

La API tiene CORS abierto, así que cualquier web puede consumirla:
```js
const partidos = await (await fetch("http://localhost:8080/api/partidos/en-vivo")).json();
const ws = new WebSocket("ws://localhost:8080/ws/en-vivo");
ws.onmessage = e => console.log(JSON.parse(e.data));
```
Hay un ejemplo completo en `src/main/resources/static/index.html`.

## Agregar más

- **Ligas de ESPN:** se descubren solas. Para que una salga con nombre en español entre las destacadas, agrega una línea en `modelo/Catalogo.kt`, por ejemplo `espn("futbol-ecuador", "LigaPro Ecuador", "futbol", "soccer/ecu.1")`.
- **Otra fuente** (p. ej. MLB StatsAPI): una clase que implemente `FuenteDeportiva`, registrada en `Application.kt`.

## Publicarla gratis en internet

Render, Railway o Fly.io con `./gradlew installDist` y el comando `build/install/scout-picks-api/bin/scout-picks-api`.
Ojo: en los planes gratis el servidor se "duerme" cuando nadie lo usa, y mientras duerme el recolector se detiene.

## Aviso

ESPN no es una API oficial: puede cambiar sin aviso y su uso comercial no está permitido. Este backend es para un **proyecto académico**.
