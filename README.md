# Streamio Cast

Cliente Android propio, estilo Stremio, para ver contenido de los addons de Stremio
(Cinemeta, Torrentio…) y **enviarlo a un Chromecast**. Nace porque la app oficial de
Android quitó el botón de transmitir. Una sola app, adaptable a celular y tablet.

Código desde cero: Kotlin, Jetpack Compose (Material 3), OkHttp y Coil.

## Estado

| Etapa | Qué incluye | Estado |
|---|---|---|
| 1 | Base de la app: inicio con catálogos, búsqueda, detalle (temporadas y episodios), login con cuenta Stremio, addons por URL | ✅ escrita |
| 2 | Streams de Torrentio con filtro 1080p H.264 + audio compatible con Chromecast 2ª gen | ✅ escrita |
| 3 | Motor de torrents (descarga secuencial + servidor HTTP local) y reproductor Media3 | ✅ escrita |
| 3.5 | Audio y subtítulos: pistas del archivo, subtítulos de addons (OpenSubtitles v3) con hash, idiomas preferidos, retraso y tamaño | ✅ escrita |
| 4 | Google Cast SDK: botón de transmitir, traspaso celular ↔ TV, subtítulos WebVTT, control remoto, servicio en primer plano | ✅ escrita |
| 5 | Seguimiento, siguiente episodio, notificación con controles, APK liviano | ✅ escrita |
| 6 | Televisores DLNA (Samsung), revisión del formato real antes de transmitir, sincronización con la cuenta de Stremio | ✅ escrita |
| 7 | Arranque con buffer (automático, esperar N s o manual) y re-buffer; etiquetas Chromecast/TV por stream con filtro | ✅ escrita |
| 8 | Transmitir desde cualquier pantalla (lista filtrada para tu aparato), perfiles por marca y año, revisión del audio real y botón "No tiene sonido" | ✅ escrita |
| 9 | Conversión en el celular (FFmpeg): audio a AC3/AAC y vídeo a H.264 cuando el aparato no los reproduce, con aviso de qué se hará | ✅ escrita |

## Compilar

El APK se compila en GitHub Actions (no hace falta Android Studio):

1. Entra a la pestaña **Actions** del repo → última corrida de **Build APK**.
2. Descarga el artefacto `streamio-cast-debug-apk` (contiene `app-debug.apk`).
3. Instálalo en el celular (hay que permitir "instalar apps desconocidas").

Para compilar en local: JDK 17, Android SDK 35 y `gradle :app:assembleDebug` (Gradle 8.9).

## Uso

- **Ajustes → Cuenta de Stremio**: inicia sesión para importar tus addons. Si tu cuenta
  es de Facebook o Apple, usa la opción de abajo.
- **Ajustes → Añadir addon**: pega la URL del `manifest.json` (o un enlace `stremio://`).
  Para Torrentio, configúralo en torrentio.strem.fun y copia la URL final.
- Sin cuenta ni addons, la app instala Cinemeta para tener catálogos desde el primer arranque.

## Versión para Windows (`desktop/`)

App de escritorio para ver en el PC, con el mismo catálogo, cuenta de Stremio, "Continuar viendo"
y filtros de streams que la de Android (la lógica común vive en `core/`).

- **Reproductor:** mpv (compilación de shinchiro) con decodificación por hardware D3D11, salida
  `gpu-next` (HDR real cuando Windows está en HDR) y controles uosc.
- **NVIDIA:** RTX Video Super Resolution y RTX Video HDR con el filtro `d3d11vpp` de mpv, que la app
  activa sola según el vídeo y la pantalla (script `desktop/resources/windows/mpv/portable_config/scripts/streamio.lua`).
- **Fluidez:** suave (interpolación de mpv) o IA con RIFE gratis (VapourSynth portátil + filtro RIFE
  ncnn/Vulkan), que la app baja aparte la primera vez.
- **Subtítulos de internet:** se buscan y se bajan mientras carga el torrent; al abrir mpv ya están en su menú.

El workflow `windows.yml` publica cada versión como `windows-v1.0.N` (instalador `.msi` y `.zip`
portátil). Esos releases nunca quedan como "latest", que es del APK de Android.
