# ShinyMusic — transferencia del proyecto

Documento para que otra persona o modelo continúe el desarrollo **sin empezar de nuevo**.
Estado a 15 de noviembre de 2026. Tareas pendientes ordenadas: [TODO.md](TODO.md).

## 0. Reglas que no se negocian

- **No reconstruir** lo que ya funciona, **no cambiar el diseño** existente y **no eliminar** funciones.
- Las funciones nuevas son **portes** de la app de Android que vive en este mismo repositorio: antes de
  escribir nada, leer el archivo de Android que se indica en la sección 8.
- `CLAUDE.md` (raíz) contiene las reglas de diseño del proyecto original: negro `#000`, tres tipografías
  por función, movimiento con resortes, nada falso (ningún botón sin acción, ningún dato inventado).
  Aplican también a la versión de PC.
- Licencia **GPL-3.0**. Los archivos portados conservan sus avisos.
- La interfaz está **en español**. Los comentarios del código están en inglés (así venía el proyecto).

## 1. Qué es esto

Un repositorio con **dos aplicaciones** que comparten código:

| App | Carpeta | Estado |
|---|---|---|
| **Shiny para Android** | `app/`, `player/`, `core/data`, `core/designsystem`, `sources/local` | Completa. Es un fork de AETHER 2.3 ([GHOSTxASR/AETHER](https://github.com/GHOSTxASR/AETHER)) traducido al español, renombrado a "Shiny" y con funciones añadidas. APK: `Shiny-2.3-es-debug.apk`. |
| **Shiny para PC** (Windows) | `desktop/` | En desarrollo avanzado. Escrita desde cero con Compose Multiplatform, reutilizando los módulos puros. Ejecutable: `Shiny-PC/Shiny.exe`. |

Código compartido (Kotlin puro, sin Android): `ytmusic/`, `core/model/`, `core/lyrics/`, `sources/youtube/`,
`sources/addon/`, `sources/apple/`.

El proyecto **está en git** desde el 15-nov-2026 (rama `main`, repositorio local, sin remoto). Git for Windows se
instaló con `winget` en `C:\Program Files\Git`. `.gitignore` deja fuera compilaciones, APKs, secretos y `Shiny-PC/`.
Hacer un commit por tarea.

## 2. Arquitectura y tecnologías

### Módulos (`settings.gradle.kts`)

```
ytmusic            Cliente y analizador de YouTube Music (puro)
core:model         Tipos (Track, Album…), interfaz MusicSource, matemática del ecualizador,
                   y app/aether/ImportMatch.kt (emparejar canciones por nombre; compartido)
core:lyrics        Letras: 7 bibliotecas, LRC, TTML, tiempos por palabra (puro)
sources:youtube    MusicSource de YouTube + resolución de streams (puro)
sources:addon      Fuentes propias por dirección (puro)        — no usado en PC
sources:apple      Arte de artista/álbum desde páginas públicas de Apple (puro) — no usado en PC todavía
sources:local      Música del teléfono (Android)
core:data          Base de datos Room, ajustes (Android)
core:designsystem  Tema, cristal, sombreadores, componentes (Android)
player             Servicio Media3, cola, descargas, ecualizador, fundido (Android)
app                Pantallas de Android
desktop            ← La app de PC
```

`desktop` depende solo de: `core:model`, `ytmusic`, `sources:youtube`, `core:lyrics`.

### Versiones

- Kotlin 2.4.20 · Gradle 9.8.0 (wrapper) · AGP 9.4.1 · objetivo JVM 17
- **Compose Multiplatform 1.12.2** (`org.jetbrains.compose`, declarado en `build.gradle.kts` raíz)
- Coil 3.6.3 (imágenes) · OkHttp 4.12.0 · kotlinx-coroutines 1.11.0 (+ `-swing`) · kotlinx-serialization-json 1.11.0
- **JavaCV 1.5.14 + FFmpeg 8.1.2-1.5.14** (`org.bytedeco`, nativos `windows-x86_64`) para decodificar audio
- JNA 5.19.1 (barra de título oscura de Windows)

### Entorno de este equipo

- Windows 11. **No hay git** instalado.
- Java para compilar: el de Android Studio, `C:\Program Files\Android\Android Studio\jbr` (JDK 25, **sin `jpackage`**).
  El `java` del PATH es Java 8 y no sirve: hay que poner `JAVA_HOME` (ver sección 6).
- SDK de Android: `%LOCALAPPDATA%\Android\Sdk` (API 37), indicado en `local.properties`.

### Estructura de `desktop/`

```
desktop/build.gradle.kts            Dependencias y tareas (run, portableLibs, snapshot, audioProbe, libraryCheck)
desktop/package-windows.ps1         Arma la carpeta Shiny-PC con Shiny.exe
desktop/shiny.ico                   Icono del lanzador
desktop/src/main/resources/icon.png Icono de la ventana
desktop/src/main/kotlin/app/shiny/desktop/
  Main.kt          Ventanas (principal y la de "Solo letra"), teclas, animación de inicio
  Services.kt      Crea todo una vez: catálogo, reproductor, biblioteca, ajustes, letras
  Player.kt        Cola y control de reproducción
  Library.kt       Biblioteca en disco (JSON) + Importer (Spotify / YouTube)
  Settings.kt      Ajustes en disco (JSON)
  audio/AudioEngine.kt   Motor de audio (FFmpeg → PCM → tarjeta de sonido)
  audio/AudioProbe.kt    Prueba en vivo del audio
  Snapshot.kt      Dibuja una pantalla a PNG con datos reales (verificación sin ventana)
  LibraryCheck.kt  Prueba en vivo de biblioteca, playlists, ajustes e importación
  ui/Theme.kt      Colores (Ink), tipografías (Type), Motion, Txt, Icon, Glyph
  ui/Parts.kt      Componentes: Picture, Pill, RoundKey, TrackRow, TrackGrid, EntityCard, SectionBlock, Bar…
  ui/Shell.kt      Ventana: barra lateral, navegación (Nav, Route, Room), barra de reproducción, paneles
  ui/Pages.kt      Escuchar, Descubrir, Álbum, Artista, Playlist del catálogo, Browse
  ui/LibraryPages.kt  Biblioteca, playlist propia, paneles (menú de canción, pregunta, confirmar, elegir versión)
  ui/MorePages.kt  Ajustes y Perfil
  ui/NowPlaying.kt Panel Reproduciendo, letras, modo "Solo letra" y su panel lateral
  ui/Constellations.kt  Letras estilo Constelaciones   (portado de Android)
  ui/Verse.kt, ui/VerseModel.kt, ui/LyricClock.kt   Letras estilo Verso (portados de Android)
  ui/EqualiserPage.kt   Pantalla del ecualizador
  ui/PlaylistHead.kt    Cabecera grande de playlists propias (foto, artista) y selector de foto
  audio/Decoder.kt, audio/Output.kt, audio/Shaping.kt, audio/MixCheck.kt   Motor de audio (ver §3)
  EqualiserStore.kt     Ajustes del ecualizador y lista de audífonos
  ui/Fluid.kt      Resortes de Apple                   (copiado de Android)
  ui/Glass.kt      Cristal esmerilado para PC
  ui/Boot.kt       Animación de inicio (lente líquida) (reescrito para Skia)
  ui/LensFilm.kt, ui/LensShader.kt   Línea de tiempo y sombreador de la lente (copiados de Android)
  ui/Treated.kt, ui/ArtShaders.kt    Portadas con tratamiento; sombreadores copiados de Android
  ui/ProfileStats.kt  Estadísticas de escucha          (copiado de Android)
  ui/PhosphorPaths.kt Iconos                           (copiado de Android)
```

### Dónde guarda datos la app de PC

`%APPDATA%\Shiny\` → `library.json` (me gusta, playlists, historial), `settings.json`, `lyrics\` (caché de letras).
Nada se envía a ningún servidor.

## 3. Cómo funciona el reproductor de audio (PC)

> **Actualización (15-nov-2026): el motor se rediseñó** para el ecualizador y el fundido cruzado. Esta subsección
> describe el motor actual; la descripción anterior queda debajo como historial.

Archivos: `audio/Decoder.kt`, `audio/AudioEngine.kt`, `audio/Output.kt`, `audio/Shaping.kt`, `Player.kt`, `EqualiserStore.kt`.

1. **`Decoder`** — una canción, con **su propio hilo**. `FFmpegFrameGrabber` abre la URL (con el `User-Agent` y las
   cabeceras del stream, reconexión activada) y entrega **float estéreo a 48 kHz** (`AV_SAMPLE_FMT_FLT`, `sampleRate = MixRate`:
   FFmpeg convierte la frecuencia si hace falta). Los trozos (`Chunk`, con su posición en ms y su "generación" de salto)
   van a una cola de ~250 trozos, unos segundos por delante de lo que suena. Una conexión lenta hace esperar a este hilo,
   no al sonido.
2. **`AudioEngine`** — **un solo hilo mezclador** (`shiny-mixer`) y **una sola salida**. Cada ~21 ms (1024 cuadros):
   lee de la canción actual, y durante un fundido también de la siguiente; mezcla con las curvas de igual potencia de
   Android (`CrossfadeRules.fadeOut/fadeIn`), y solo durante el solapamiento redondea los picos por encima de 0,9
   (`soft`) en vez de cortarlos; pasa el **ecualizador**; aplica el **volumen**; escribe en la salida.
3. **`AudioOutput`** — `SoundCardOutput` (Java Sound, 16 bits: el único punto donde el float pasa a 16 bits, con
   búfer de 1/5 s) o `RecordingOutput` (en memoria, para las pruebas; `paced = true` va al ritmo del reloj).
4. **Siguiente canción**: `Player.prepareNext()` espera a que falten 30 s (+ el fundido), pide el stream de la siguiente
   y llama a `engine.preload(stream, track, mayFade)`. `mayFade` es falso entre pistas consecutivas del mismo álbum
   (`CrossfadeRules.gapless`). Al acabar la actual:
   - con fundido (`crossfadeMs > 0`, ambas canciones ≥ 3 × fundido): la siguiente entra al quedar `crossfadeMs`;
   - sin fundido: empieza **en el mismo instante** (sin pausa).
   En ambos casos el motor llama a `onAdvanced(track)` y el `Player` mueve la cola, guarda el historial y prepara la
   siguiente. Si la siguiente no estaba lista, `onEnded` → `Player.next()` la carga como antes.
   Cambiar la cola (`playNext`, `addToQueue` cuando no había siguiente, `jumpTo`, `play`) vuelve a preparar.
5. **Ecualizador** (`Shaping.kt`, portado de `player/.../Equaliser.kt`): biquads RBJ de `core:model` (`EqMath`),
   bajando antes el volumen por el pico de la curva para que un realce no sature. Sin perfil, o en "Plano", las muestras
   **no se tocan**. Un cambio de perfil se funde en 30 ms. El perfil viene de `EqualiserStore.shaping` (conectado en
   `Services.kt`) y se guarda en `%APPDATA%\Shiny\equaliser.json`. Los 39 audífonos son el mismo
   `core/data/src/main/assets/eq_headphones.json` de Android (lo copia la tarea Gradle `catalogues`).
6. **Pausa**: el mezclador para la salida y espera. **Adelantar**: `Decoder.seek` (descarta lo decodificado de antes
   por la generación), vacía la salida y la memoria del ecualizador; funciona también en pausa. Un salto cancela un fundido.
7. **Posición**: la del trozo leído menos lo que aún espera en la tarjeta (`pendingMs`), publicada cada 250 ms.

API pública que usa el resto de la app (sin cambios respecto al motor anterior): `sound`, `onEnded`, `volume`,
`load`, `setPlaying`, `seekTo`, `stop`. Nuevo: `onAdvanced`, `crossfadeMs`, `setEqualiser`, `preload`,
`cancelPreload`, `preloadReady`, `openedDurationMs`.

Limitaciones: salida a 16 bits (las fuentes sin pérdida a 24 bits se reducen); sin reintento si un stream falla a
mitad de canción; los nativos de FFmpeg son solo `windows-x86_64`.

### Motor anterior (historial, ya no existe)

Archivos: `desktop/.../audio/AudioEngine.kt` y `desktop/.../Player.kt`.

1. **`Player`** tiene la cola (`Playback(queue, index, resolving, error)` en un `StateFlow`).
   Al tocar una canción llama a `source.stream(track.id, efficient = ahorroDeDatos)` del `MusicSource` de YouTube,
   que devuelve un `Stream` (URL + cabeceras; normalmente **Opus en WebM a ~150 kbps**).
2. **`AudioEngine.load(stream)`** abre **un hilo por canción** (`Session`):
   - `FFmpegFrameGrabber(url)` con el `User-Agent` y cabeceras del stream, reconexión activada,
     salida forzada a **PCM 16 bits estéreo** (`AV_SAMPLE_FMT_S16`), a la frecuencia propia del stream (48 kHz).
   - Abre un `SourceDataLine` de Java Sound con un búfer de 1/5 de segundo.
   - Bucle: `grabSamples()` → multiplica por el volumen → `line.write()`.
3. **Posición**: se calcula con `line.longFramePosition` y se publica cada 250 ms en `sound: StateFlow<Sound>`
   (`loading, playing, positionMs, durationMs, error`).
4. **Pausa**: detiene la línea. **Adelantar**: `grabber.setAudioTimestamp()` + `line.flush()`.
5. **Fin de canción**: `line.drain()` y `onEnded()` → `Player.next()`.
6. Cargar otra canción cancela la sesión anterior (interrumpe su hilo).
7. Si una canción llega sin artista (pasa con algunas filas de la búsqueda), `Player` lo completa con `source.upNext()`
   al empezar a sonar; de eso dependen las letras.

**Punto de extensión clave:** las muestras PCM pasan por el bucle de `Session.run()` antes de `line.write()`.
Ahí es donde se insertan el **ecualizador** (filtrar las muestras) y el **fundido cruzado** (mezclar dos decodificadores).
Hoy solo hay **una** sesión a la vez: el fundido exige que convivan dos.

Limitaciones actuales: sin fundido, sin ecualizador, sin reproducción sin pausas entre pistas, sin caché en disco,
16 bits fijos (el decodificador entrega más en fuentes sin pérdida).

## 4. Estado real de la versión de PC

### Leyenda de verificación

- **[vivo]** probado automáticamente contra el servicio real (`libraryCheck`, `audioProbe`).
- **[dibujado]** pantalla generada con datos reales y revisada en imagen (`snapshot`).
- **[ventana]** comprobado en la ventana real del programa.
- **[sin ratón]** nadie ha comprobado todavía los clics, el arrastre ni el desplazamiento a mano desde aquí
  (solo el usuario, de forma informal). Aplica a casi toda la interfaz.

### 4.1 Implementado y funcionando

| Función | Dónde | Verificación |
|---|---|---|
| Abrir como programa (`Shiny-PC/Shiny.exe`), icono propio, barra de título negra | `Main.kt`, `package-windows.ps1` | [ventana] |
| Animación de inicio de lente líquida con "Shiny" | `ui/Boot.kt` | [dibujado] 3 momentos; [ventana] solo el final |
| Barra lateral: Escuchar, Descubrir, Biblioteca, Perfil, Ajustes | `ui/Shell.kt` | [dibujado] [ventana] |
| **Escuchar**: inicio de YouTube Music con filtros de ánimo y carga de más secciones | `ui/Pages.kt` | [dibujado] [ventana] |
| **Descubrir**: búsqueda al escribir (canciones, artistas, álbumes, videos, playlists) | `ui/Pages.kt` | [dibujado] |
| Páginas de álbum, artista, playlist del catálogo y "Ver todo" | `ui/Pages.kt` | [dibujado] |
| Reproducción: reproducir, pausar, siguiente, anterior, adelantar, volumen | `Player.kt`, `audio/AudioEngine.kt` | [vivo] reproduce y adelanta; controles [sin ratón] |
| Cola: reproducir a continuación, añadir a la cola, saltar a una canción | `Player.kt`, `ui/NowPlaying.kt` | [dibujado] |
| Barra de reproducción flotante de cristal | `ui/Shell.kt`, `ui/Glass.kt` | [dibujado] [ventana] |
| **Biblioteca**: canciones que te gustan, historial por días | `Library.kt`, `ui/LibraryPages.kt` | [vivo] [dibujado] |
| **Playlists propias**: crear, renombrar, eliminar, añadir, quitar canciones | `Library.kt`, `ui/LibraryPages.kt` | [vivo] [dibujado] |
| **Importar playlist** de Spotify (playlist o álbum público) y de YouTube / YouTube Music | `Library.kt` (`Importer`) | [vivo] Spotify 50/50; YouTube 210 canciones |
| Canciones "No encontradas" y **"Cambiar versión de YouTube"** (con escucha previa) | `ui/LibraryPages.kt` (`VersionPane`) | [vivo] la búsqueda de versiones; el panel [dibujado] no |
| Menú de cada canción (tres puntos) | `ui/LibraryPages.kt` (`TrackPane`) | [dibujado] |
| **Letras estilo Constelaciones**, palabra por palabra, 7 bibliotecas | `ui/Constellations.kt`, `ui/NowPlaying.kt`, `Services.kt` | [dibujado] con 2 canciones |
| **Modo "Solo letra"**: ventana sin bordes a pantalla completa que no se minimiza al perder el foco | `Main.kt`, `ui/NowPlaying.kt` | [ventana] tamaño, sin barra, no se minimiza |
| Panel lateral en "Solo letra" (cola y buscador) al acercar el ratón al borde derecho | `ui/NowPlaying.kt` (`EdgeDrawer`) | [dibujado]; el gesto [sin ratón] |
| Portadas con tratamiento: Original, Mono, Semitono, ASCII, Tramado | `ui/Treated.kt` | [dibujado] Semitono y ASCII |
| **Foto personalizada en playlists propias**: añadir, cambiar, quitar; cabecera a color y portada de la casilla | `Library.kt` (`setPhoto`), `ui/PlaylistHead.kt`, `ui/LibraryPages.kt` | [vivo] guardado, reinicio, borrado; [dibujado]; el selector de archivo [sin ratón] |
| **Cabecera de artista** en playlists cuyo nombre contiene a un artista (foto en blanco y negro) | `ui/PlaylistHead.kt` (`artistNamed`, `rememberPlaylistArtist`) | [vivo] "Lo mejor de Bad Bunny" → Bad Bunny; [dibujado] |
| **Ecualizador**: 7 preajustes, 39 audífonos, importar perfiles ParametricEQ/GraphicEQ, curva animada | `audio/Shaping.kt`, `EqualiserStore.kt`, `ui/EqualiserPage.kt` | [vivo] Plano idéntico muestra a muestra, preajuste sin saturar; [dibujado]; no escuchado por altavoces |
| **Letras estilo Verso**: página que se canta, barrido por palabra, desenfoque de las demás líneas, dúos a la derecha; también en "Solo letra" | `ui/Verse.kt`, `ui/VerseModel.kt`, `ui/LyricClock.kt` (portados), `ui/NowPlaying.kt`, `ui/MorePages.kt` | `VerseModelTest` 9/9; [dibujado] con una canción real; pulsar una línea [sin ratón] |
| **Fundido cruzado** (No, 2, 4, 6, 8, 12 s) y **sin pausas** entre canciones | `audio/AudioEngine.kt`, `Player.kt` (`prepareNext`), `ui/MorePages.kt` | [vivo] 6 s de solapamiento sin silencio; la app entra sola en la siguiente; no escuchado por altavoces |
| **Perfil**: minutos, reproducciones, artistas, racha, top, horas, tipos | `ui/MorePages.kt`, `ui/ProfileStats.kt` | [dibujado] |
| **Ajustes**: ahorro de datos, letras sincronizadas, portada, borrar historial | `Settings.kt`, `ui/MorePages.kt` | [vivo] se guardan; [dibujado] |
| Volumen recordado entre sesiones | `Settings.kt`, `ui/Shell.kt` | [vivo] |
| Teclas multimedia (con la ventana en primer plano), Esc / Alt+← para volver | `Main.kt` | sin verificar |
| Resortes al pulsar, transiciones de página | `ui/Parts.kt`, `ui/Shell.kt` | sin verificar visualmente |

Cifras de la última verificación (15-nov-2026, tras el motor nuevo): `audioProbe -Pplay=mix` 14 de 14;
`libraryCheck` 23 de 23 comprobaciones; `audioProbe` correcto; **105 tests unitarios, 0 fallos**
(`:ytmusic:test :core:model:test :core:lyrics:test :app:testDebugUnitTest :player:testDebugUnitTest`).

### 4.2 Parcialmente implementado

| Función | Qué hay | Qué falta |
|---|---|---|
| Letras | Constelaciones, Línea y Verso; letra sin tiempos como texto | Lectura en letras latinas (coreano, chino, japonés) |
| Página de artista | Foto del catálogo en blanco y negro, top canciones, estantes | Retrato, tipografía propia y video de Apple (`sources:apple`) |
| Cristal | Esmerilado (difumina) con borde de luz | El "líquido" de Android, que curva la luz en los bordes |
| Importación de Spotify | Lee la página pública | Solo las primeras ~100 canciones que muestra esa página; solo playlists públicas |
| Playlists propias | Crear, renombrar, eliminar, añadir, quitar, foto propia, cabecera de artista | Reordenar canciones, buscar dentro, ordenar por título/artista; retrato y video de artista en la cabecera |
| Ajustes | Ahorro de datos, ecualizador, fundido cruzado, letras sincronizadas, portada, historial | Elegir estilo de letra, elegir bibliotecas de letras, cristal simple/líquido |
| Teclas multimedia | Con la ventana activa | Globales (ventana en segundo plano) |
| Búsqueda | Resultados mezclados | Filtros (solo canciones, solo álbumes…) y "ver más" |
| Empaquetado | Carpeta portátil con `Shiny.exe` | Instalador `.msi`/`setup.exe` (necesita un JDK con `jpackage`); `.exe` sin firmar |
| Reproducción | Sin pausas entre canciones, fundido cruzado, ecualizador | Reintento automático si un stream falla; salida a más de 16 bits |

### 4.3 No implementado en PC

- Videos musicales (los de artista, álbum y canción ya están: §8.4).
- Inicio de sesión en YouTube Music (**descartado por el usuario**: no hacerlo).
- Música local del equipo y fuentes propias por dirección.
- Tarjeta de perfil exportable, mazo de artistas, anillos y banda de estadísticas animados.
- Pantalla de bienvenida (onboarding), actualizaciones automáticas.
- Charts con selector de país, página de "Estados de ánimo y géneros".

## 5. Estado de la app de Android (referencia)

Funciona completa. Cambios hechos sobre AETHER 2.3 en esta etapa:

- Renombrada a **Shiny** (firma caligráfica, nombre de la app, carpetas `Music/Shiny` y `Pictures/Shiny`).
- **Traducida al español** (666 textos en 44 archivos, escritos directamente en el código; no hay `strings.xml` de interfaz).
- **Importar playlist** desde Spotify / YouTube (`app/.../PlaylistImport.kt`, `core/model/.../ImportMatch.kt`).
- "No encontradas" y **cambiar versión de YouTube** (`app/.../ui/library/VersionPicker.kt`).
- **Botón de descarga** en playlists propias.
- **Cabecera de artista** en playlists cuyo nombre contiene un artista, y **foto personalizada** (`app/.../ui/library/PlaylistHead.kt`).
- El analizador de YouTube Music reconoce las etiquetas en español (`ytmusic/.../YouTubeMusicParser.kt`).

Identificador del APK: `app.aether.debug` (se instala junto a la AETHER oficial). Firmado con la clave de depuración.
No se probó en un teléfono desde aquí: lo verificado es que compila y que sus tests pasan.

## 6. Cómo construir

Todos los comandos desde la raíz del proyecto, en PowerShell. **Primero siempre:**

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

### Volver a generar el `.exe`

```powershell
powershell -ExecutionPolicy Bypass -File desktop\package-windows.ps1
```

Qué hace (`desktop/package-windows.ps1`):
1. `gradlew :desktop:portableLibs` → compila y reúne los 68 `.jar` en `desktop/build/portable/lib`.
2. Borra y recrea `Shiny-PC\`, copia los `.jar` a `Shiny-PC\app\lib`.
3. Copia el Java de Android Studio a `Shiny-PC\runtime` (sin herramientas de compilación).
4. Compila el lanzador `Shiny.exe` con el compilador de C# de Windows
   (`C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe`), con el icono `desktop\shiny.ico`.

Resultado: carpeta portátil de ~167 MB. `Shiny.exe` ejecuta
`runtime\bin\javaw.exe -cp "app\lib\*" app.shiny.desktop.MainKt`.

Avisos:
- **Cerrar Shiny antes** de empaquetar: si está abierto, sus archivos están en uso y no se pueden reemplazar.
- El script puede **parecer colgado al final** cuando su salida va a una tubería: el proceso de Gradle
  conserva la tubería abierta. La carpeta ya está lista; redirigir a un archivo lo evita
  (`cmd /c "powershell -File desktop\package-windows.ps1 > pack.log 2>&1"`).
- No se usa `jpackage` porque este equipo no lo tiene. Con un JDK completo (17 o superior) funcionaría
  `gradlew :desktop:createDistributable` / `packageMsi` (ya configurado en `desktop/build.gradle.kts`).

### Ejecutar sin empaquetar

```powershell
.\gradlew.bat :desktop:run        # o doble clic en Shiny-PC.bat
```

### Verificar sin abrir la ventana

```powershell
.\gradlew.bat :desktop:libraryCheck                 # biblioteca, playlists, ajustes, importación (en vivo)
.\gradlew.bat :desktop:audioProbe                   # resuelve y reproduce una canción en silencio
.\gradlew.bat :desktop:audioProbe -Pplay=mix        # ecualizador, fundido, sin pausas y el reproductor completo (~1 min)
.\gradlew.bat :desktop:snapshot -Ppage=home -Pout=home.png      # dibuja una pantalla a PNG
```

Opciones de `snapshot` (ver `desktop/.../Snapshot.kt`): `-Ppage=` `home` · `search:<texto>` · `artist:<texto>` ·
`album:<texto>` · `playlist:<texto>` · `library` · `mine` · `menu` · `profile` · `settings` ·
`photo` (playlist con foto propia) · `photolib` (su casilla en Biblioteca) · `named` (playlist con nombre de artista) ·
`equaliser` (con unos audífonos elegidos);
`-Pplaying=<texto>` pone una canción (en silencio); `-Plyrics=true|only|drawer|search`; `-Pcover=0..4`;
`-Pboot=<segundos>` dibuja un momento de la animación de inicio; `-Pseconds=`, `-Pwidth=`, `-Pheight=`.
Usa una biblioteca temporal: **nunca toca la del usuario**.

`SHINY_DEMO=lyrics` (variable de entorno) hace que la app abra sola el modo "Solo letra" con una canción en silencio;
sirve para comprobar la pantalla completa sin usar el ratón.

### Android

```powershell
.\gradlew.bat :app:assembleDebug          # APK en app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat :ytmusic:test :core:model:test :core:lyrics:test :app:testDebugUnitTest :player:testDebugUnitTest
```

## 7. Cosas que conviene saber antes de tocar nada

- **Dos apps de Shiny abiertas a la vez** se confunden si se buscan por el título de la ventana. Al automatizar
  pruebas, identificar el proceso propio por su PID (ya pasó: se cerró por error la copia del usuario).
- **La app de Claude (de escritorio) corre en un contenedor de Windows (MSIX).** Todo lo que un agente escribe en
  `%APPDATA%` desde su terminal va a una copia privada (`%LOCALAPPDATA%\Packages\Claude_…\LocalCache\Roaming\Shiny`),
  no a la carpeta real que ve Shiny abierto desde el Explorador. Ya pasó: los modelos de Lyra se descargaron solo en
  la copia y Lyra no arrancaba para el usuario. Para probar como el usuario, abrir con
  `Start-Process explorer.exe -ArgumentList '"…\Shiny-PC\Shiny.exe"'`; para escribir en la carpeta real, un `.cmd`
  abierto igual por el Explorador. La salida de la app (y cada línea de `lyra.log`) queda en
  `%APPDATA%\Shiny\shiny-errores.log` cuando se abre sin consola.
- El proceso de Shiny es `javaw.exe` (`app.shiny.desktop.MainKt` en su línea de comandos): `Shiny.exe` solo lo lanza y sale.
- El módulo `desktop` **copia** archivos de Android en lugar de depender de `core:designsystem` (que es un módulo de Android).
  Los copiados son: `Fluid.kt`, `LensFilm.kt`, `LensShader.kt`, `ArtShaders.kt`, `ProfileStats.kt`, `PhosphorPaths.kt`,
  y la mayor parte de `Constellations.kt`. Si se corrigen en un lado, hay que corregirlos en el otro.
- Las fuentes tipográficas no se duplican: la tarea Gradle `faces` las toma de `core/designsystem/src/main/res/font`.
- Los sombreadores AGSL de Android **funcionan tal cual** en PC con `org.jetbrains.skia.RuntimeEffect` (son SkSL).
  El patrón está en `ui/Boot.kt` y `ui/Treated.kt`.
- En Compose para escritorio un sombreador de Skia se dibuja con `drawIntoCanvas { it.nativeCanvas.drawRect(rect, paint) }`
  (`ShaderBrush` no acepta el tipo de Skia directamente).
- El cristal (`ui/Glass.kt`) necesita que el contenido de fondo se grabe con `Modifier.backdropSource(backdrop)` y que el
  panel de cristal **no** esté dentro de ese contenido.
- YouTube Music a veces devuelve filas de canción **sin artista** en español. No es un fallo del analizador.
- `core/model/src/main/kotlin/app/aether/ImportMatch.kt` está en el paquete `app.aether` aunque vive en `core:model`:
  es deliberado, para que las dos apps lo compartan sin cambiar importaciones.
- La barra de reproducción flota sobre las páginas: toda página nueva debe dejar `PageFoot` (150 dp) de margen inferior.
- Windows minimiza una ventana en pantalla completa "exclusiva" al perder el foco. Por eso "Solo letra" es una
  ventana sin bordes del tamaño del monitor (`Main.kt`), no `WindowPlacement.Fullscreen`. No cambiarlo.

## 8. Archivos a modificar para las funciones pendientes

Para cada una: **archivo de Android a portar** (la referencia) y **archivos de PC a tocar**.

### 8.1 Letras en estilo Verso y Línea — AMBOS HECHOS (15-nov-2026)

Línea: `desktop/.../ui/line/`. `InkPath`, `LineComposition`, `LineHand`, `LineHandGlyphs`, `LineMotifs`,
`LinePhraseSetter`, `LinePlayhead` y `LineScript` se copiaron cambiando solo el paquete (son lógica pura). Usa el
`ui/LyricClock.kt` ya portado. Dos archivos se rehicieron con Skia:
- `LinePainter.kt`: `android.graphics` → `org.jetbrains.skia`. **Ojo:** la Skia de este Compose (skiko 0.150) tiene
  `Path` inmutable: se construye con `PathBuilder` y se toma con `detach()`/`snapshot()`; los degradados piden un
  `Gradient(Gradient.Colors(...))`. `drawLines` no acepta desplazamiento: se copia el tramo (`copyOfRange`).
- `ContinuousLine.kt`: `OutlineGlyphs` (caracteres que la mano no escribe) usa `TextLine.make` (texto con forma) +
  `Font.getPath` por glifo, `Path.makeCombining(UNION)` y `PathMeasure` para recorrer contornos (Android usaba
  `getTextPath` y `approximate`). Si la fuente del sistema no tiene un carácter, se pide la de reserva de Windows.
- Sin "reducir movimiento" en PC (fijo en falso, como Verso). La hinchazón con el bajo no existe tampoco en Android.
- `Prefs.lyricsStyle` acepta 0, 1 y 2; en Ajustes aparece "Línea" entre Constelaciones y Verso. Con estilo Línea, una
  canción instrumental también se dibuja (`LineScript.instrumental`).

Verso: `Verse.kt`, `VerseModel.kt` y `LyricClock.kt` se copiaron de Android cambiando solo el paquete y dos
comprobaciones propias de Android (`Build.VERSION`: en PC el desenfoque siempre funciona; `LocalReduceMotion`: fijo en
falso). `Theme.kt` ganó los pesos 700 y 800 de EB Garamond, que Verso usa para la palabra cantada. El estilo se guarda
en `Prefs.lyricsStyle` con la numeración de Android (0 Constelaciones, 2 Verso; 1 queda para Línea).
Lo que sigue es el texto original de la tarea.

| | |
|---|---|
| Referencia Android | `app/src/main/kotlin/app/aether/ui/lyrics/Verse.kt` (47 KB), `VerseModel.kt` (21 KB, lógica pura con test `VerseModelTest`); para Línea, toda la carpeta `ui/lyrics/line/` (11 archivos, ~120 KB) |
| Crear en PC | `desktop/.../ui/Verse.kt`, `ui/VerseModel.kt`, y `ui/line/*` |
| Modificar en PC | `ui/NowPlaying.kt` (`LyricsSky`: elegir estilo), `Settings.kt` (`Prefs.lyricsStyle`), `ui/MorePages.kt` (ajuste "Cómo se dibujan las letras") |

Notas: `Constellations.kt` es el ejemplo de cómo se portó un estilo (cambiar paquete, quitar `Romaniser` y `LocalReduceMotion`).
Línea es un dibujo a mano alzada con glifos propios (`LineHandGlyphs.kt`): es el porte más grande del proyecto.
`Romaniser.kt` usa una biblioteca del sistema Android (ICU `Transliterator`): en PC haría falta `com.ibm.icu:icu4j`.

### 8.2 Ecualizador — HECHO (15-nov-2026), ver §3. Lo que sigue es el texto original de la tarea.

| | |
|---|---|
| Referencia Android | `core/model/.../Equaliser.kt` (**puro, ya disponible en PC**: perfiles, filtros, lectura de archivos ParametricEQ/GraphicEQ), `player/.../Equaliser.kt` (aplicación al audio en Media3), `core/data/.../EqualiserStore.kt` (guardado; incluye 39 modelos de audífonos), `app/.../ui/settings/Equaliser.kt` (pantalla) |
| Crear en PC | `desktop/.../audio/Equaliser.kt` (filtros bicuadráticos sobre las muestras PCM), `ui/EqualiserPage.kt` |
| Modificar en PC | `audio/AudioEngine.kt` (aplicar el filtro en `Session.run()` antes de `line.write()`), `Settings.kt` (perfil elegido), `ui/MorePages.kt` (entrada en Ajustes), `ui/Shell.kt` (`Route.Equaliser`) |

Notas: la matemática de los coeficientes ya está en `core:model` y tiene tests. Conviene pasar el motor de 16 bits
a coma flotante antes de filtrar, para que los realces no recorten. Buscar de dónde carga Android los datos de los
audífonos (`EqualiserStore.kt`) antes de asumir que hay que recrearlos.

### 8.3 Fundido cruzado — HECHO (15-nov-2026), ver §3. Lo que sigue es el texto original de la tarea.

| | |
|---|---|
| Referencia Android | `player/.../Crossfader.kt` (23 KB), `player/.../Crossfade.kt` (curvas), `player/.../SoundAlignment.kt` |
| Modificar en PC | `audio/AudioEngine.kt` (**cambio estructural**: dos decodificadores a la vez mezclados en una sola línea de salida), `Player.kt` (preparar la siguiente canción antes de que acabe la actual), `Settings.kt` y `ui/MorePages.kt` (segundos de fundido: no, 2 a 12) |

Notas: hoy `AudioEngine` tiene una sola `Session` y cada una abre su propia línea de salida. Hay que separar
"decodificador" de "salida": una salida única y un mezclador que reciba una o dos fuentes. Regla de Android a respetar:
nunca fundir entre canciones de un álbum que van enlazadas. **Hacer el ecualizador y el fundido en el mismo
rediseño del motor**, no por separado.

### 8.4 Videos de artista y de portada

| | |
|---|---|
| Referencia Android | `app/.../ui/detail/ArtistHero.kt` (cabecera de artista + `HeroFilm`), `app/.../ui/detail/AlbumHero.kt`, `app/.../ui/player/SongFilm.kt`, `app/.../ui/player/MusicVideo.kt`, `sources/apple/.../AppleArt.kt` (**puro**: de dónde salen retrato, tipografía y video) |
| Crear en PC | `desktop/.../ui/Film.kt` (reproductor de video en bucle y sin sonido: decodificar con `FFmpegFrameGrabber` y dibujar cada cuadro), `ui/ArtistHero.kt` |
| Modificar en PC | `desktop/build.gradle.kts` (añadir `implementation(project(":sources:apple"))`), `Services.kt` (crear el proveedor de arte; ver cómo lo construye `app/.../AetherApp.kt`), `ui/Shell.kt` (`AppServices`), `ui/Pages.kt` (`ArtistPage`, `AlbumPage`), `ui/NowPlaying.kt` (film de la canción), `Settings.kt` + `ui/MorePages.kt` (ajustes "Imágenes de artistas y álbumes" y "Video de la canción") |

Notas: los videos son listas HLS sin sonido ni cifrado; FFmpeg ya está en el proyecto y las lee. En Android el video
va en blanco y negro en las cabeceras (`mono = true`) y a color en Reproduciendo. Respetar el ahorro de datos: sin video.

**HECHO el 15-nov-2026.** Cómo quedó:
- `FilmPlayer.kt`: hilo propio con `FFmpegFrameGrabber` (solo imagen, RGBA), elige de la lista maestra la copia más rica
  que no pase de `widest` px; reparte cuadros por la marca de tiempo del video y vuelve al inicio al terminar. Con
  `playing = false` no decodifica. `release()` al salir de la página. Nunca toca el audio.
- `ui/ArtistHero.kt` (no `Film.kt`): `Film` (dibuja el cuadro recortado, `focusY` para elegir la franja; matriz mono con
  contraste 1.2 como `filmMatrix` de Android), `RisingPicture`, `ArtistBanner` (foto del catálogo → retrato de Apple →
  video, cada uno aparece con resorte cuando ya está; tipografía propia en blanco en lugar del nombre),
  `rememberAlbumFilm`, `rememberSongFilm`. Las cabeceras de artista van en blanco y negro; el video de álbum (sobre
  la portada cuadrada de `CollectionHead`) y el de la canción (sobre la portada de Reproduciendo, solo con la portada
  "Original") van a color, porque son la portada.
- Los videos se detienen cuando no se ven (`pageInSight()`: Reproduciendo o "Solo letra" encima).
- `Settings.kt`: `artistArt`, `songVideo` (por defecto activados, como en Android). Sin video con ahorro de datos.
- `:desktop:filmProbe` (red): busca artista/álbum/canción con video, reproduce cada uno 8 s y mide. Medido: copias
  1080×1080 / 1080×1440, ~16–17 cuadros/s, **4 % del procesador** del equipo, montón de Java 17–29 MB. Guarda el último
  cuadro en `%TEMP%\shiny-film-*.png`.
- Fallo de Compose evitado: `aspectRatio` + `graphicsLayer` en el logotipo tumbaba la composición
  (`LayoutNode not found in RectList`); el logotipo usa ahora un tamaño fijo calculado de su proporción.
- Sin hacer: los videos musicales (`MusicVideo.kt`) y usar `ArtistBanner(page, title = …)` en las playlists con nombre
  de artista (`ui/PlaylistHead.kt` sigue con la foto del catálogo).

### 8.5 Estatuas de puntos de la pantalla de inicio — HECHO (15-nov-2026)

Cómo quedó: `ui/DotMorph.kt` porta el emparejamiento de Android tal cual (curva de Hilbert, 24 franjas de brillo,
retardo de abajo arriba) y hace en la CPU, cada fotograma, las cuentas que en Android hace el sombreador de vértices
(~4–10 ms con ~77 000 puntos). Cada punto se dibuja como un cuadradito con la textura de un disco blanco, en lotes de
16 000 con `drawVertices` (índices de 16 bits). **Medido:** `drawPoints` con extremos redondos daba ~16 fotogramas/s en
ventana real; los sprites, **60 fotogramas/s** (mediana 16,4 ms; 95 % en 25 ms) en `:desktop:statueWindowProbe`.
`:desktop:statueProbe` mide el tiempo de preparación (0,1–0,5 s) y las cuentas. `ui/Masthead.kt`: la figura ocupa el
62 % derecho de la cabecera de Escuchar (540 dp) a su escala, «Escuchar» en la parte izquierda; se cambia cada 9 s de
estar a la vista, solo con la página quieta 3,5 s y la ventana activa, y se detiene a mitad si se hace scroll (resorte
crítico de 3,6 s, como Android). Las 12 imágenes están en `desktop/src/main/resources/statues/` (créditos en
`third_party/STATUE_PHOTOS.md`). Lo que sigue es el texto original de la tarea.

| | |
|---|---|
| Referencia Android | `core/designsystem/.../art/DotMorph.kt` (usa "mesh shaders" de Android 14, que **no existen en Skia de escritorio**), `app/.../ui/home/Home.kt` (`Masthead`, lista `Statues`), imágenes en `app/src/main/res/drawable-nodpi/art_god_*.jpg` y `art_statue.jpg`, créditos en `third_party/STATUE_PHOTOS.md` |
| Crear en PC | `desktop/.../ui/DotMorph.kt`, copiar las 13 imágenes a `desktop/src/main/resources/` |
| Modificar en PC | `ui/Pages.kt` (`HomePage`: cabecera) |

Notas: es el porte con más riesgo técnico. El efecto (cada punto vuela de una estatua a la siguiente cada nueve
segundos) hay que **reimplementarlo** dibujando los puntos con `Canvas.drawPoints` o un sombreador de fragmentos, porque
el original se apoya en una función gráfica que el escritorio no tiene.

### 8.7 Inicio personalizado («Hecho con lo que escuchas») — HECHO (15-nov-2026, pedido por el usuario)

`ForYou.kt`: `tasteOf(shelf)` lee el gusto de la biblioteca local (cada escucha pierde la mitad de peso cada 21 días;
una favorita cuenta 3; una canción en una playlist propia, 0,5; los artistas reparten el peso, el primero entero y los
invitados la mitad). `forYou(source, taste)` hace una docena de consultas a la vez: la radio de YouTube Music
(`upNext`) de las canciones favoritas y la página de los 6 artistas principales. Con eso arma:
- **Tus mezclas**: «Tu mezcla diaria» (1 favorita por cada 2 que van con ellas), «Mezcla de <artista>» para los 4
  principales (su canción más tuya + su radio) y «Descubrimientos» (solo canciones nunca escuchadas, primero de
  artistas nuevos). Máximo 4 canciones por artista (2 en Descubrimientos), sin repetidas. El orden usa el día como
  semilla: igual todo el día, distinto al siguiente.
- **Canciones para ti** (nuevas, las que aparecen en más radios), **Vuelve a escuchar**, **Tus artistas** (con su
  número de reproducciones), **Artistas que te pueden gustar** (los «similares» de sus páginas que no escuchas) y
  **Nuevo de tus artistas** (álbumes y sencillos de este año y el anterior).
`ForYouStore` lo rehace al abrir Escuchar si cambió el día o hay 10 canciones nuevas escuchadas. Se guarda en
`%APPDATA%\Shiny\for_you.json` (~150 KB, escrito entero o nada mediante un archivo temporal) y al abrir la app se
muestra lo guardado al instante, aunque sea de otro día; lo nuevo lo sustituye en cuanto está listo. Un archivo dañado
se ignora. Al borrar el historial (sin gusto que leer) el archivo se borra. `libraryCheck` lo comprueba (4 pruebas). `Route.Mix` / `MixPage`: reproducir, aleatorio y «Guardar
en Biblioteca» (crea una playlist propia). Sin historial muestra un aviso y el inicio de YouTube Music. El inicio de
YouTube Music sigue debajo, bajo «Explorar en YouTube Music». Captura de prueba: `snapshot -Ppage=foryou` / `-Ppage=mix`.
Nota: `SectionBlock` ahora tiene `asCards`, y una canción en una fila de tarjetas reproduce la fila desde ella.

### 8.8 Descargas y escuchar sin conexión — HECHO (15-nov-2026, pedido por el usuario)

Porte de `player/.../Downloads.kt` y `KeptFiles.kt`. `Downloads.kt`: pide el stream (`efficient = false`), lo baja
en trozos de 4 MB con `Range` (YouTube frena las descargas de una vez; cada trozo se reintenta 4 veces), 2 a la vez.
Lo escribe en **`%USERPROFILE%\Music\Shiny`** como «Artista - Título.opus» (el Opus del WebM pasado a Ogg Opus sin
recodificar, `kept/OggOpus.kt`, que en PC lee el WebM con FFmpeg `grabPacket`) o `.m4a` (`kept/Mp4Tags.kt`, copiado
tal cual), con título, artista, álbum, año, portada (JPEG) y letra (LRC) en las etiquetas. Lista en
`%APPDATA%\Shiny\kept.json` (canción completa + archivo). `Player` recibe `kept`: si la canción está descargada suena
desde el archivo, también al prepararla para el fundido. Al abrir se quitan de la lista los archivos que el usuario
borró a mano. UI (`ui/KeepParts.kt`): «Descargar / Cancelar / Quitar descarga / Reintentar» en el menú de 3 puntos,
marca ↓ (o anillo de progreso) en cada fila, botón «Descargar / Descargando x de y / Descargada» en playlists propias,
álbumes, playlists del catálogo y mezclas, pestaña «Descargadas» en Biblioteca, y «Descargas» en Ajustes (tamaño,
abrir carpeta, borrar todas). `services(keptIn = …)` permite otra carpeta: las capturas y `downloadCheck` usan una
temporal y **nunca** la Música del usuario. `:desktop:downloadCheck` (13 pruebas, red): descarga real, archivo con
etiquetas, portada y letra, decodifica, **suena con una fuente sin conexión**, se recuerda tras reiniciar, se borra.
Sin hacer: las portadas sin conexión dependen de la caché de Coil (la del sistema temporal); no se probó desconectando
la red de verdad (la prueba usa una fuente que falla).

### 8.9 Playlists propias: buscar, ordenar y reordenar — HECHO (15-nov-2026, pedido por el usuario)

`Library.kt`: `move(id, from, to)`, `setSort`, `LocalPlaylist.sort` (`PlaylistSort`: Tu orden, Título, Artista, Álbum;
se guarda en `library.json` solo si no es «Tu orden»), `playlistView(tracks, sort, query)` (índices a mostrar; la
búsqueda ignora tildes y mayúsculas, busca en título, artistas y álbum, todas las palabras). Ordenar nunca cambia el
orden propio. `ui/LibraryPages.kt`: `PlaylistTools` (buscador + pastillas), asa ⋮⋮ para arrastrar (solo en «Tu orden»
y sin búsqueda; las filas que pasa se apartan con resorte), «Mover al principio / al final» en el menú. Reproducir
desde la lista mostrada sigue su orden. `libraryCheck`: 7 pruebas nuevas (33 en total).

### 8.10 Arranque — de ~10–14 s a ~6 s (15-nov-2026)

Medido con `SHINY_TIMING=1` (escribe `%TEMP%\shiny-startup.txt`: main, servicios, ventana compuesta, primer
fotograma) y muestras de `jstack`. Cambios: FFmpeg se carga en un hilo propio (antes bloqueaba el hilo de la ventana
1–2 s); **caché AOT de Java** (`app\shiny.aot`, ~75 MB) hecha por `package-windows.ps1` (paso 5: abre Shiny con
`SHINY_TRAIN=1` y `APPDATA` temporal, se cierra solo a los 12 s); classpath y caché con rutas relativas, así sigue
valiendo si se mueve la carpeta; el bucle del sombreador de la película de inicio de 12 a 8 pasos (los que usa).
Probado y **descartado: OpenGL** (`-Dskiko.renderApi=OPENGL`): abría 3 s antes pero en este equipo congelaba todas las
animaciones (1 fotograma en 9 s). Lo que queda (~3,5 s) es Direct3D compilando el sombreador de la película en su
primer fotograma; Skia de escritorio no permite guardar esa compilación. `SHINY_TIMING_PART=boot|shell` deja fuera
parte de la ventana para medir.

### 8.11 DJ Lyra, asistente de voz — PRIMERA PARTE HECHA (15-nov-2026, pedida por el usuario)

Paquete `desktop/.../lyra/`. **Tab + Q mantenidas a la vez** (gancho de teclado global `WH_KEYBOARD_LL`, `Hotkey.kt`;
la lógica pura en `KeyPair`, con pruebas): al pulsar baja la música y abre el micrófono (`Microphone.kt`, 16 kHz, en
memoria); al soltar, `Ears.kt` transcribe con **Whisper small q5** en el equipo (whisper-jni 1.7.1; ventana de audio
recortada a la duración + 1 s, mínimo 4 s: ~0,6–1 s por orden; sin reintentos de temperatura; `withoutRepeats` corta
los bucles; los nombres de tus artistas y canciones van como pista, en mayúsculas/minúsculas normales con `asName`).
`Brain.kt`: con la clave de Claude del usuario (`ClaudeUnderstanding`, SDK `com.anthropic:anthropic-java:3.8.0`, salida
JSON con esquema, modelo elegido en Ajustes, Haiku 5.5 por defecto sin pensamiento y esfuerzo bajo) o con `Rules`
(español, tolera una letra mal en palabras de orden, corrige contra tus artistas por letras y por sonido `sounds`).
`candidates` busca en el catálogo las dos lecturas (la de Claude y la literal de las reglas, más el título solo si el
artista no se reconoce) y puntúa por parecido, por el orden del propio catálogo (relevancia y popularidad), por tu gusto
y contra versiones raras y videos. Las instrucciones a Claude le prohíben cambiar la canción por otra: solo corrige cómo
se escribe. Tras una canción pedida sigue su radio (`upNext`); «otra» pone la siguiente opción.
La respuesta usa {titulo}/{artista} rellenados con lo que de verdad sonó. `Voice.kt`: **Piper** (es_MX-claude-high)
abierto en segundo plano con `--json-input`; **ElevenLabs** opcional (clave y voz del usuario, `pcm_22050`) con Piper de
respaldo. Claves cifradas con **DPAPI** (`Secrets.kt`, `%APPDATA%\Shiny\secrets.json`). Widget (`ui/LyraWidget.kt`):
ventana transparente siempre encima, `WS_EX_NOACTIVATE | TOOLWINDOW | TRANSPARENT` (no roba foco ni clics, no sale en
la barra de tareas), círculo centrado en el borde (cuarto en esquina, medio en orilla), 8 lugares y pantalla elegibles;
desactivado, se dibuja dentro de la ventana de Shiny. Ajustes → «III DJ Lyra». Modelos en `%APPDATA%\Shiny\lyra\`
(whisper 190 MB, piper 22 MB, voz 63 MB) **no van en el paquete**: en otro equipo falta un descargador (TODO).
Comprobaciones: `:desktop:lyraClaudeCheck` (Claude con la clave guardada en Ajustes, leída cifrada y nunca impresa: 5 frases mal oídas, 15/15 en tres pasadas, ~1 s cada una; la conexión se abre al pulsar las teclas con `ClaudeUnderstanding.warm()`), `:desktop:lyraProbe` (voz de Piper → Whisper → entender → catálogo, sin Claude y sin sonar),
`KeyPairTest` (6). Snapshot `-Plyra=1` dibuja el widget en sus cuatro momentos. **Sin probar:** la tecla pulsada por una persona dentro de un juego, con un micrófono real.

**Arreglos tras la primera prueba del usuario (15-nov-2026):** el gancho de teclado hacía el trabajo (abrir el
micrófono) dentro de la llamada de Windows, que quita en silencio un gancho que tarda >300 ms → ahora solo anota y
pasa el trabajo a un hilo propio (`Hotkey.work`). Un pedido que terminaba tarde pisaba el estado del siguiente →
número de turno (`Lyra.turn`). Piper se abre al arrancar (la primera frase ya no tarda 3 s). Silencio o ruido: si el
momento más fuerte del audio es < 0,03 no se transcribe; `withoutInventions` descarta lo que Whisper inventa con el
silencio; Claude puede responder `Nothing`. ElevenLabs: modelo `eleven_flash_v2_5`, PCM y si el plan no lo permite
MP3 decodificado con FFmpeg; la causa de cada fallo queda en el registro. **Registro:** `%APPDATA%\Shiny\lyra.log`
(pasos, tiempos y errores; sin audio). Pruebas en la app empaquetada: `SHINY_LYRA_SELFTEST=1` (prueba la voz) y
`SHINY_LYRA_KEYS=0x86,0x87` (cambia Tab+Q por F23+F24, que ningún programa usa, para pulsarlas con `keybd_event`).
`:desktop:speakerCheck` reproduce una frase y abre el micrófono.

**Teclas y forma de hablar (16-nov-2026):** la combinación se elige en Ajustes (`Prefs.lyraKeys`, códigos de tecla de
Windows; por defecto Ctrl izq. + F): «Cambiar» pone el gancho en modo grabar (`Hotkey.record`: la mayor combinación
mantenida a la vez, de 1 a 3 teclas; Esc cancela; mientras graba ninguna tecla llega a otras ventanas). `KeyNames` las
nombra en español. Forma de hablar (`Prefs.lyraStyle`): «paisa» (voseo antioqueño y alguna expresión de Medellín) o
neutra; `Phrases.kt` tiene todas sus frases propias en los dos estilos y lo que se le pide a Claude. **Ojo al
empaquetar:** `Shiny.exe` solo lanza Java y se cierra; la app es `javaw.exe` con `app.shiny.desktop.MainKt`. Comprobar
ese proceso (el script ya se niega si está abierto): empaquetar con Shiny abierto deja al usuario usando la versión vieja.

**Página DJ Lyra (16-nov-2026, pedida por el usuario):** sala propia en la barra lateral (`Room.Lyra`, `Route.Lyra`,
`ui/LyraPage.kt`, icono de micrófono dibujado a mano en `Theme.kt`). Anillo de 1400 partículas blancas
(`ParticleRing`, `drawPoints` en dos tamaños) que respira en reposo, se agita con el micrófono, gira al pensar, late con
su voz (`Lyra.voiceLevel`, medido por `Speaker.play` cada 40 ms) y se mueve con la música (`AudioEngine.level`, medido
antes del volumen). Botón «Mantén pulsado y háblale» (mismo camino que las teclas, para cuando las teclas no llegan),
línea para escribirle (`Lyra.ask`), portada a color de lo que suena y la conversación reciente (`Lyra.talk`).
**La tecla no funcionaba al abrir Shiny el usuario:** su proceso no tenía el hilo `lyra-keys` (Lyra no arrancó) y
no escribía en `lyra.log`; un arranque limpio mío sí arrancaba. Causa no confirmada; ahora Lyra arranca salvo que sea
de verdad el entrenamiento del empaquetador (`SHINY_TRAIN` **y** `APPDATA` en la carpeta de entrenamiento) y el
registro anota «app opened» y el resultado de `start()`.

### 8.6 Cabecera de artista y foto personalizada en playlists propias — HECHO (15-nov-2026)

Implementado en `Library.kt` (`LocalPlaylist.photo`, `photoArtwork`, `setPhoto`, `delete` borra la foto),
`ui/PlaylistHead.kt` (nuevo: `PlaylistBanner`, `artistNamed`, `rememberPlaylistArtist`, `pickImage`),
`ui/LibraryPages.kt` (cabecera y botones; sin foto ni artista la cabecera queda como antes) y `ui/Parts.kt`
(`pictureModel`: las fotos locales `file:` se pasan a Coil como ruta de archivo; como texto no las cargaba).
Comprobado por `libraryCheck` (10 comprobaciones nuevas) y por `snapshot -Ppage=photo|photolib|named`.
Lo que sigue es el texto original de la tarea, como referencia.

| | |
|---|---|
| Referencia Android | `app/.../ui/library/PlaylistHead.kt` (`HeroHead`, `PhotoHero`, `rememberPlaylistArtist`, `savePlaylistPhoto`), su uso en `app/.../ui/library/Library.kt` (`LocalPlaylistScreen`), y `ImportMatch.names()` en `core:model` (**ya disponible**) |
| Modificar en PC | `Library.kt` (`LocalPlaylist`: añadir `photo: String?` y leerlo/escribirlo en el JSON), `ui/LibraryPages.kt` (`LocalPlaylistPage`: cabecera; `Tile`: usar la foto como portada; botones "Añadir foto personalizada" / "Cambiar foto" / "Quitar foto") |

Notas: es la **más sencilla** de las cuatro y no depende de las demás. Para elegir la foto en PC usar el selector de
archivos del sistema (`java.awt.FileDialog`) y copiar la imagen a `%APPDATA%\Shiny\playlist_art\`.
La cabecera de artista puede reutilizar la que ya dibuja `ArtistPage` en `ui/Pages.kt` (foto en blanco y negro con el
nombre encima), cambiando el nombre por el título de la playlist. Si se hace antes que 8.4, sale con foto y sin video.
Lección aprendida en Android: no guardar "no hay artista" cuando la consulta falla por red; reintentar.

### 8.12 Modo DJ de Lyra — PRIMERA PARTE HECHA (16-nov-2026, pedida por el usuario: "como el DJ de Spotify")

- `lyra/DjMode.kt`: tandas de ~6 canciones con un ambiente. Claude (con la clave del oyente) elige el ambiente, los
  **artistas** y, solo si está segura, el título; el catálogo pone la canción (si el título no existe, una de las más
  conocidas del artista, sin versiones en vivo). Así no suena nada inventado. Cambia de ambiente cada ~20 min, según la
  hora y lo que se viene escuchando, o al pedirlo ("algo para relajarme", "cámbiame el ambiente", `Action.Dj`).
- Habla al empezar la tanda y, según "Cuánto habla" (`lyraDjTalk`: poco/normal/mucho), al empezar otras canciones, sobre
  los primeros segundos con la música bajada (`Lyra.speakAside`). La voz de la siguiente frase se hace mientras suena
  la canción anterior. Los nombres que Claude escriba por error se cambian por los de la canción que suena.
- La siguiente tanda se pide dos canciones antes del final de la cola. Poner cualquier otra cosa apaga el modo.
- Página DJ Lyra: panel "Modo DJ" (encender, ambientes Relajarme/Energía/Urbano/Sorpréndeme, cuánto habla).
- Prueba: `./gradlew :desktop:djCheck` (tres tandas reales y el modo completo sin sonido; cuesta ~3 centavos).
- Pendiente (segunda parte): mezclar conocidas/nuevas con más control, recordar ambientes que gustan, que el oyente
  diga "esta no" y aprenda.

### 8.13 Transiciones editables y BPM / tono en las playlists — PARTES 1 Y 2 HECHAS (16-nov-2026)

- `audio/Analysis.kt`: BPM (flujo espectral + autocorrelación, golpe afinado a 5 ms), tono (croma + perfiles de
  Temperley → rueda Camelot), onda y graves cada 50 ms. Desconocido si no es claro (no se muestra nada).
  Contra Spotify: BPM 4/5 exactos (el 5º, la mitad: 85 vs 170), tono 3/5 exactos y 2 en el vecino (5B vs 4B).
  `audio/AnalysisStore.kt`: mide en segundo plano, una a la vez, y guarda en `%APPDATA%\Shiny\analysis\`. Con ahorro
  de datos solo mide las descargadas. Pruebas: `AnalysisTest`; real: `:desktop:analysisPeek -Pq="canción=92/12B|…"`.
- Playlists propias: columnas BPM, Tono (marco Camelot) y Duración (la medida si el catálogo no la da).
- `audio/Transitions.kt`: `Transition` (sale en, entra en, duración, curva de volumen, ecualizador, filtro, eco, estilo),
  9 estilos, `Transition.auto` (por la energía y en el golpe), `Deck` (estantes 180 Hz / campana 1 kHz / 5 kHz, paso
  bajo y alto, eco) y `Biquad`. El motor (`AudioEngine`) hace la transición del oyente cuando la canción llega a su
  punto de salida; `Player.play(…, from = playlistId)` hace que apliquen; `Player.tryTransition` para «Escuchar».
  Se guardan en la playlist (`transitions`, clave "idA>idB"). Pruebas: `DeckTest`, `:desktop:transitionCheck`
  (36 comprobaciones con canciones reales: entrega en el punto exacto, entrada desde su punto, sin silencios, sin saturar).
- `ui/TransitionEditor.kt`: cápsula «Transición» entre canciones (solo en «Tu orden»), panel a la derecha con las dos
  ondas arrastrables (y la marca de duración), estilos, Volumen/Ecualizador/Filtro, Eco, Escuchar, Guardar, Quitar.
  El panel NO usa `Modifier.glass` (está dentro de la página que el cristal muestrea: se dibujaría a sí mismo y la
  app se cae por desbordamiento de pila). Captura: `:desktop:snapshot -Ppage=mine -Ptransition=0`.
- Parte 3 HECHA: sincronizar ritmos. `audio/Stretcher.kt` (WSOLA propio, no `atempo`): la canción que sale va al tempo
  de la que entra durante la mezcla (`Transition.speed`, de `matchSpeed`: razón de tempos, o ×2 / ÷2, si está a menos
  del 12 %), sin cambiar el tono; empieza y termina en golpe, así que los golpes coinciden. Al acabar la mezcla esa
  canción ya no suena: nunca hay que devolverle su tempo. Pruebas: `StretcherTest` (tono, velocidad, sin costuras) y
  `transitionCheck` (la mezcla de Roses 99,8 + Closer 95,2 mide 95,5 BPM sincronizada; 99,1 sin sincronizar).
- Curvas a mano (16-nov-2026): «Personalizada» en Volumen, Ecualizador (graves) y Filtro (qué tan abierto está un paso
  bajo) = puntos por canción (`Transition.outVolume/inVolume/outBass/inBass/outFilter/inFilter`, `CurvePoint(p, v)`,
  rectas entre puntos). En las pistas: tocar la línea crea un punto, arrastrarlo lo mueve (los extremos solo arriba y
  abajo), doble clic lo quita; la pestaña de abajo a la derecha alarga la mezcla. **Colores solo en este editor**
  (azul volumen, amarillo ecualizador, rosado filtro), pedidos por el usuario para distinguir las líneas: es la única
  excepción al blanco y negro. Pruebas: `CurveTest`, `CurveEditTest`.
- Mezclar toda la playlist (`AutoMix.kt`, menú ⋯): una transición por par (automática si los tempos se igualan,
  fade de 4 barras si no), respetando las personalizadas. «Mixear» (`LocalPlaylist.mixing`) las activa o desactiva.
  El ▶ de la cápsula usa `Player.playAcross`. Prueba: `:desktop:autoMixCheck`.
- «Mezclan bien» (`MixSuggestions.kt`): candidatas de las radios (`upNext`) de las canciones de la playlist, cada una
  medida, y solo las de tono igual o vecino en la rueda Camelot (`keyDistance`) y tempo a menos del 6 % (o ×2 / ÷2,
  `tempoDistance`). Rinden poco a propósito (~1 de cada 10). «Buscar más» sigue con candidatas nuevas. «Añadir» la pone
  justo después de la canción con la que va. Pruebas: `MixRulesTest`, `:desktop:mixSuggestCheck`.
- Pendiente: mejorar el tono (2 de 5 caen en el vecino de la rueda).

### 8.14 Android: lo de mezclar, portado (16-nov-2026, pedido por el usuario: «empieza todo»)

- **`core:mix`** (Kotlin puro, `app.aether.mix`): Analyzer/SongAnalysis, Transition y sus curvas, Deck/Biquad, Stretcher,
  DjMix, MixRules (keyDistance, tempoDistance, TempoReach). Lo usan el PC (`desktop`) y Android (`:app`, `:player`).
  Pruebas: `./gradlew :core:mix:test`.
- **Medir en el teléfono**: `app/.../PhoneAnalysis.kt` (MediaExtractor+MediaCodec). YouTube frena las descargas de un
  tirón a velocidad de reproducción: se baja por trozos de 512 KB (`fetched`) a un temporal. Solo descargadas o Wi-Fi
  sin ahorro de datos. Guarda en `files/analysis` (versión 2, igual que el PC). Log `ShinyMix`.
- **Columnas** BPM/Tono en `ui/detail/Sleeve.kt` (`sleeveTracks(measures=…, between=…)`, `KeyMark`).
- **Transiciones**: `app/.../Transitions.kt` (`Transitions`: `files/transitions.json` por playlist, mixing + pares;
  `PhoneAutoMix` con DjMix). El reproductor: `player/TransitionProcessor.kt` (un Deck por reproductor; gana por reloj
  `elapsedRealtime`), `Crossfader` (fase SHAPING: empieza en outStart, el helper lleva la que sale con
  `PlaybackParameters(speed)`, `main` salta a la siguiente desde inStart cuando se empieza a oír, `heardFrom`),
  `PlaybackEnvironment.transitionBetween/anyTransitions/transitionsChanged` (lo implementa `AetherApp`).
  El reproductor busca la transición por par de canciones en cualquier playlist con Mixear.
- **Pantalla de playlist** (`ui/library/Library.kt`): Automix (cápsula verde líquida), Mixear, cápsula por transición
  con ▶ (`playback.play(…, positionMs = outStart − 6 s)`).
- Comprobado en el teléfono (Honor ALI-NX3, Android 15, 1200×2652): medición, Automix con estilos variados y una
  transición Impulso sonando (La Isla Bonita → Stayin' Alive).
- **Editor de transiciones** (`ui/library/TransitionEditor.kt`): el del PC a pantalla completa (Dialog), abierto
  al tocar el nombre de la transición en la playlist; entre canciones sin transición aparece «Transición» para crear
  una. Ondas arrastrables, vista general, puntos azul/amarillo/rosa (toque doble para quitar), pestaña de duración,
  barras 1–16, ▶/■ en el centro (toca la playlist desde 6 s antes), estilos en una fila con flechas, volumen /
  ecualizador / filtro, sincronizar ritmos y eco, guardado al momento y «¿Te quedas con los cambios?» al salir.
  Comprobado en el teléfono: Fade aplicado y deshecho.
- **DJ Lyra** (`lyra/PhoneLyra.kt`, `ui/LyraBubble.kt`): burbuja sobre toda la pantalla (fuera del dock), tocar o
  mantener para hablar; una sola respuesta por escucha (el reconocedor a veces avisa dos veces), motivo del fallo
  dicho (permiso, conexión, micrófono ocupado), lo oído a medias se usa. Registro con la etiqueta `ShinyLyra`.
- **Modo DJ** (`lyra/PhoneDj.kt`): el del PC (tandas de 6 elegidas por Claude, frases sobre la música, la siguiente
  tanda dos canciones antes del final, se apaga al poner otra cosa). Con Haiku hay que desactivar el pensamiento
  (`"thinking": {"type": "disabled"}`) o devuelve el texto vacío; espera de 90 s solo para esta llamada.
- **Página de DJ Lyra** (`ui/LyraScreen.kt`, `Route.Lyra`): se abre con la cápsula «DJ Lyra» arriba a la derecha de
  Escuchar (mismo cristal que la de la fecha). Anillo de partículas (late con tu voz, gira pensando, late hablando),
  interruptor del modo DJ, ambientes (Relajarme, Energía, Urbano, Sorpréndeme), cuánto habla (poco/normal/mucho,
  guardado en `lyra` prefs), mantener para hablar y línea para escribirle. Sin conversación, a petición. La burbuja se
  oculta en esta página.
- Depuración: `adb shell am start -n app.aether.debug/app.aether.MainActivity --es aether.lyra "'pon el modo DJ'"`
  le pasa palabras a Lyra como si se las hubieran dicho (solo builds de depuración).
- **Cometas** en las constelaciones de la letra (`ui/lyrics/Constellations.kt`), como en el PC; no con «reducir movimiento».
- **Sincronización PC ↔ teléfono por Wi-Fi** (`core:sync`, `desktop/.../PhoneLink.kt`, `app/.../PhoneSync.kt`,
  `ui/settings/LinkScanner.kt`): el PC (Ajustes → V Tu teléfono → Vincular) muestra un QR con sus IP, el puerto 47823
  y una clave de 32 bytes; el teléfono (Ajustes → IX Tu computadora → Vincular) lo lee con CameraX + ZXing. Cada
  mensaje va sellado con AES-GCM con esa clave (sellada con DPAPI en el PC y el Keystore en el teléfono). El teléfono
  hace la mezcla de tres vías (`SyncMerge.plan`, con lo acordado la última vez en `files/sync.json`): playlists
  (nombre, nota, canciones, transiciones, Mixear), me gusta; la primera vez empareja por nombre. Mira cada 20 s
  mientras Shiny está delante; las fotos de las playlists no viajan todavía. Windows pide permiso de red la primera vez.
- **«Mezclan bien»** (`PhoneMixSuggestions.kt`, al final de la playlist): como en el PC, solo con Wi-Fi (cada candidata
  se mide entera); «Añadir» la pone justo después de la canción con la que va. **«Quitar Automix»** en el menú ⋯.
- **Página de Lyra**: con letra sincronizada, el anillo se deshace en las constelaciones de la letra
  (`rememberTimedLines`, `SkyOfWords`); vuelve mientras escucha o habla.
- **Modo DJ pregunta** qué quieres oír (interruptor o «pon el modo DJ»): espera 40 s la respuesta, que Claude lee
  como Dj con ese ambiente; sin respuesta elige ella.
- **Canciones que te gustan**: el «+» (añadía a la cola sin avisar) cambiado por «Descargar todas»; interruptor
  «Descargar automáticamente» (`KeepSync.Liked`: cada me gusta nuevo se descarga con Wi-Fi); al final «Te pueden
  gustar», de las radios de cinco me gusta al azar, con un corazón para añadir y «Otras».
- **Pendiente en Android**: nada de lo pedido; sin sincronizar todavía: fotos de playlists e historial.
- Nota: el debug de este teléfono **no es depurable** (`run-as` falla): para pasar archivos a la app, usar su carpeta
  externa `/sdcard/Android/data/app.aether.debug/files/`.

### 8.15 Transiciones precisas al sample (17-nov-2026)

- **PC** (`desktop/.../audio/AudioEngine.kt`, `Decoder.kt`, `Player.kt`, `ui/TransitionEditor.kt`): un solo reloj, las
  muestras enviadas (`framesOut`). La transición empieza en la muestra exacta del punto de salida (se parte el bloque);
  la entrante se oye desde su muestra exacta (con ritmos sincronizados, en un pulso: `heardMs`); el decodificador recorta
  lo que FFmpeg entrega antes del punto pedido. Un seek antes/dentro/después de la transición la recalcula (la entrante
  vuelve a su punto, o se coloca donde estaría, o se pasa a ella). La pausa la congela. `Passage` = posición del pasaje
  tal como se oye; el cursor del editor la lee cada fotograma (una sola línea, nunca retrocede). La vista previa (▶)
  espera a que la entrante esté abierta y decodificada antes de sonar; `session` descarta esperas viejas.
  `Transition.matchSpeed` exige rejilla de pulsos en las dos; el editor explica por qué no se puede sincronizar.
  Registro: `SHINY_MIX_DEBUG=1`. Pruebas: `:desktop:beatSyncCheck` (pistas de clics sintéticas, 95→102 y 120→121,
  pausa, tres seeks; 19/19), `:desktop:passageCheck -Plibrary=… -Pplaylist=Mix -Pfrom=Yoshi` (canción real),
  `:desktop:transitionCheck` (51/51), `previewCheck` (9/9), `autoMixCheck` (11/11).
- **Teléfono** (`player/.../Crossfader.kt`): la que sale pasa al ayudante 4 s antes (cargado por delante, alineado en
  silencio hasta 2×); la entrante se precarga en silencio y se coloca en su punto al oírse; la mezcla arranca en la
  posición real de la canción. Barrido/Impulso ya mezclan (curva `LateCut` nueva). Depuración `--es aether.mixtest`.
  Pendiente: quitar los registros `ShinyMix` de prueba.

## 9. Verificación pedida en la auditoría

| Función | Resultado |
|---|---|
| Biblioteca (me gusta, historial) | **Funciona.** Se guarda y se recupera al reabrir. [vivo] |
| Listas de reproducción | **Funciona.** Crear, renombrar, añadir, quitar, reemplazar, eliminar. [vivo] La auditoría encontró un defecto y lo corrigió **en el código**: dos playlists creadas en el mismo milisegundo recibían el mismo identificador, y borrar una borraba las dos (`Library.createPlaylist`). A mano es casi imposible provocarlo. |

> **Actualización (15-nov-2026, 13:31):** el `.exe` se volvió a empaquetar y ya incluye esa corrección y la foto /
> cabecera de artista en playlists (§8.6). Lo que sigue en este aviso queda como historial.
>
> **El `.exe` actual es anterior a esa corrección y a la foto / cabecera de artista en playlists (§8.6).** `Shiny-PC/Shiny.exe` se construyó el 15-nov-2026 a las 11:45;
> la corrección es posterior y no se volvió a empaquetar (se pidió no reconstruir). El resto del `.exe` coincide con
> el código. La próxima vez que se ejecute `desktop\package-windows.ps1` quedará incluida. También es posterior al
> `.exe` el archivo de comprobación `LibraryCheck.kt`, que no afecta al programa.
| Importación de listas | **Funciona.** Spotify 50 de 50 canciones; YouTube 210 canciones; enlace inválido da su mensaje. [vivo] |
| Descargas | **No existe en PC.** Existe en Android. |
| Reproducción sin conexión | **No existe en PC.** Sin conexión no reproduce nada. Existe en Android. |

Lo que esta auditoría **no** cubrió: uso real con ratón y teclado de cada pantalla, sesiones largas de escucha,
comportamiento con la red cortada a mitad de canción, y el `.exe` en un equipo distinto a este.
