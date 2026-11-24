# CloudStream Desktop (Windows x64)

Cliente **100% nativo para Windows** de CloudStream en **Kotlin + Compose Multiplatform + `libmpv` (D3D11/NVDEC)** — sin emulador Android y sin Electron/Node.js, con compatibilidad para extensiones `.cs3` reales de CloudStream 3.

---

## Descarga rápida (usuarios Windows — sin compilar)

1. Ir a la sección **[Releases](https://github.com/santiago96ml/cloudstream-desktop/releases/latest)** y descargar **`CloudStreamDesktop-1.0.0-win-x64.zip`**.
2. Descomprimir el `.zip` en cualquier carpeta y ejecutar **`CloudStreamDesktop.exe`**. *(Ya incluye Java runtime embebido y `libmpv-2.dll` — no requiere instalar nada más).*
3. Opcional — instalar en `%LOCALAPPDATA%\Programs\CloudStreamDesktop` con accesos directos en Escritorio y Menú Inicio ejecutando desde el repositorio:
   ```powershell
   .\install-windows-app.ps1
   ```
4. **Modo portable:** creá un archivo vacío llamado `portable.txt` junto a `CloudStreamDesktop.exe` para guardar la base SQLite, extensiones, caché y preferencias dentro de `./data` en vez de `%LOCALAPPDATA%\CloudStreamDesktop`.

---

## Cómo agregar extensiones (`.cs3`)

CloudStream Desktop **no incluye fuentes ni contenido preinstalado**. Para cargar proveedores:

1. Abrí **Extensiones** en el menú izquierdo.
2. Hacé clic en **Agregar repo** y pegá una URL de repositorio JSON, un enlace `cloudstreamrepo://...` o un código corto (por ejemplo `strr`). También podés cargar archivos locales con **Importar .cs3**.
3. Activá los proveedores que quieras usar; el buscador, Inicio, Biblioteca y descargas operan directamente con ellos.

---

## Características principales

- **Motor de reproducción nativo `libmpv` GPU (`d3d11` + `hwdec=auto-safe`):** reproducción fluida en HD/4K de HLS (`.m3u8`), MP4 y streams en vivo con audio/subtítulos múltiples y soporte para subtítulos externos (`.srt`, `.ass`, `.vtt`).
- **Proxy HTTP/HLS local integrado:** inyección de `Referer`, `Origin`, `User-Agent` y headers personalizados por extractor, tokens Base64Url seguros, descompresión automática de playlists `.m3u8` comprimidas con gzip/deflate y fallback TLS permisivo + DNS DoH (Cloudflare/Google).
- **Reescalado uniforme a pantalla completa:** modo **Llenar (`keepaspect=no`)** por defecto para usar el 100% de la resolución disponible, más modos **Zoom (`panscan=1.0`)** y **Ajustar (`keepaspect=yes`)** conmutables con la tecla **`V`**, el botón del reproductor o desde **Configuración**.
- **Interfaz limpia estilo YouTube:** barras superior e inferior + metadatos y cursor se ocultan automáticamente tras **3 segundos** sin movimiento mientras reproduce (tanto en ventana como en pantalla completa **`F11`**), y **Continuar viendo** guarda progreso por serie/episodio con rebobinado automático de `-10s` al reanudar.
- **Selector streaming de fuentes y respaldo automático:** carga progresiva con cuenta regresiva y botón *"Saltar y reproducir ahora"* mientras llegan el resto de servidores al panel de Fuentes, además de cambio automático de mirror si la primera fuente falla al abrir.
- **Compatibilidad con plugins Android `.cs3`:** conversión de bytecode DEX en runtime (`dex2jar` + `asm`), `android-stubs` dedicados (HTTP/WebView-headless, Crypto, SharedPreferences, Preferences, Log) y `MainAPI`/`ExtractorApi` compilados directo contra `library-jvm` de CloudStream 3.

---

## Atajos de teclado en el reproductor

| Tecla | Acción |
| --- | --- |
| `Espacio` / Clic en video | Pausar / Reanudar |
| `←` / `→` | Retroceder / Adelantar (`10s` configurable) |
| `↑` / `↓` | Subir / Bajar volumen |
| `M` | Silenciar |
| `V` | Cambiar modo de reescalado (`Llenar` / `Zoom` / `Ajustar`) |
| `F` / `F11` / Doble clic | Pantalla completa sin bordes |
| `N` / `P` | Episodio siguiente / anterior |
| `F12` | Abrir consola de diagnóstico en vivo |
| `Esc` | Salir de pantalla completa o volver |

---

## Compilar desde el código fuente (desarrolladores)

### Requisitos
- **Windows 10/11 (x64)**
- **JDK 21** (o superior compatible con Gradle 9.4)
- **Git**

### Pasos
```powershell
git clone --recurse-submodules https://github.com/santiago96ml/cloudstream-desktop.git
cd cloudstream-desktop

# Ejecutar toda la suite de tests (descarga runtime/libmpv-2.dll automaticamente si falta)
.\gradlew.bat :storage:test :android-stubs:test :player:test :plugin-runtime:test :desktop-app:test

# Ejecutar la app en desarrollo
.\gradlew.bat :desktop-app:run

# Compilar distribuible e instalar acceso directo nativo (.exe)
.\install-windows-app.ps1 -Rebuild -ForceClose
```

> Si clonaste sin `--recurse-submodules`, inicializá el código base de `recloudstream/cloudstream` con:
> ```powershell
> git submodule update --init --recursive
> ```
> Si querés pre-descargar manualmente `libmpv-2.dll` (116 MB, verificado con SHA-256), ejecutá `.\setup-native-runtime.ps1`.

---

## Estructura de módulos

- `library-jvm` — Núcleo multiplataforma de [CloudStream](https://github.com/recloudstream/cloudstream) (`MainAPI`, modelos, extractores) compilado en JVM.
- `android-stubs` — Implementaciones JVM de APIs de Android esperadas por extensiones `.cs3`.
- `storage` — Persistencia SQLite (historial por serie/episodio, historial de búsqueda, marcadores, repositorios, descargas) y rutas portables.
- `plugin-runtime` — Carga DEX -> JVM de archivos `.cs3`, network/DNS/DoH y ejecución segura con circuit breaker + streaming de enlaces.
- `player` — Binding JNA a `libmpv-2.dll`, `MpvController`, `LocalStreamProxy` (HTTP/HLS) y gestor nativo de descargas.
- `desktop-app` — Interfaz Compose Multiplatform para escritorio, integración Win32 fullscreen sin destrucción de `HWND` y empaquetado `.exe`.

---

## Licencia y aviso

Distribuido bajo la licencia **GNU General Public License v3.0 (GPL-3.0)** — ver [LICENSE](./LICENSE). Este proyecto es un cliente independiente y no provee, aloja ni enlaza contenido audiovisual por defecto.
