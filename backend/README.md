# SCOUT PICKS API (backend)

API propia, en **Kotlin + Ktor**, que junta datos deportivos **gratis** de varias fuentes y se los entrega a la app móvil y a la web.
Sigue **32 ligas de 12 deportes**: fútbol (Liga 1 Perú, Libertadores, Europa…), NBA, NFL, MLB, NHL, tenis, UFC, F1, golf, vóley, rugby y lacrosse.

Por qué está hecha así: ver [`../docs/INVESTIGACION.md`](../docs/INVESTIGACION.md).

## Cómo funciona

```
ESPN / OpenLigaDB ──▶ Recolector (cada 20 s si hay partidos en vivo, cada 5 min si no)
                          │
                          ▼
                 Adaptador de cada fuente ──▶ modelo único "Partido"
                          │
                          ▼
                 AlmacenPartidos (caché en memoria) ──▶ REST  /api/...
                                                   └──▶ WebSocket /ws/en-vivo (solo cambios)
```

| Carpeta | Qué hay |
|---|---|
| `modelo/` | `Partido`, `Participante`, `Estado`, `Liga` y el `Catalogo` de ligas |
| `fuentes/` | `FuenteDeportiva` (interfaz) + `EspnFuente` y `OpenLigaDbFuente` (adaptadores) |
| `servicio/` | `Recolector` (bucle de consultas), `AlmacenPartidos` (caché), `ConsultaPorFecha` |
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
| GET | `/api/ligas?deporte=futbol` | Ligas (filtro opcional) |
| GET | `/api/partidos?deporte=&liga=&estado=` | Partidos actuales en caché. `estado`: `PROGRAMADO`, `EN_VIVO`, `FINALIZADO`, `SUSPENDIDO` |
| GET | `/api/partidos/en-vivo` | Solo los que se están jugando |
| GET | `/api/partidos/{id}` | Un partido |
| GET | `/api/ligas/{id}/partidos?fecha=2026-12-04` | Partidos de cualquier fecha (hora de Perú/EE. UU. Este). Se guardan 5 min en caché |
| GET | `/api/estado` | Estado del recolector por liga (última actualización y errores) |
| WS | `/ws/en-vivo` | Primero envía `{"tipo":"inicial","partidos":[...]}` y después `{"tipo":"cambio","partidos":[...]}` cada vez que algo cambia |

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
    @GET("api/partidos") suspend fun partidos(@Query("deporte") deporte: String? = null): List<Partido>
    @GET("api/ligas/{id}/partidos") suspend fun porFecha(@Path("id") liga: String, @Query("fecha") fecha: String): List<Partido>
}

// Tiempo real con WebSocket (OkHttp):
val request = Request.Builder().url("ws://10.0.2.2:8080/ws/en-vivo").build()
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

- **Otra liga de ESPN:** una línea en `modelo/Catalogo.kt`, por ejemplo `espn("futbol-ecuador", "LigaPro Ecuador", "futbol", "soccer/ecu.1")`.
- **Otra fuente** (p. ej. MLB StatsAPI): una clase que implemente `FuenteDeportiva`, registrada en `Application.kt`.

## Publicarla gratis en internet

Render, Railway o Fly.io con `./gradlew installDist` y el comando `build/install/scout-picks-api/bin/scout-picks-api`.
Ojo: en los planes gratis el servidor se "duerme" cuando nadie lo usa, y mientras duerme el recolector se detiene.

## Aviso

ESPN no es una API oficial: puede cambiar sin aviso y su uso comercial no está permitido. Este backend es para un **proyecto académico**.
