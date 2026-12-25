# ShinyMusic para PC — tareas pendientes

Ordenadas por prioridad. El contexto, la arquitectura y los archivos de referencia están en [HANDOFF.md](HANDOFF.md);
los números entre paréntesis (§8.x) remiten a sus secciones.

Reglas: no reconstruir lo que funciona, no cambiar el diseño, no quitar funciones. Cada tarea es un **porte** del
archivo de Android indicado. Tras cada una: `gradlew :desktop:libraryCheck`, `gradlew :desktop:audioProbe`, un
`snapshot` de la pantalla tocada, y volver a empaquetar con `desktop\package-windows.ps1`.

Tamaño: **S** unas horas · **M** un día · **L** varios días · **XL** una semana o más.

## P0 — Antes de empezar

- [x] **Volver a empaquetar el `.exe`.** Última vez: 15-nov-2026 a las 18:04, con el motor de audio nuevo, el
      ecualizador, el fundido cruzado, las letras en Verso y en Línea, los videos de artista y portada, el inicio personalizado y las estatuas (abrió en 9, 15 y 16 s en tres pruebas). Comprobado que abre. Volver a empaquetar tras cada tarea
      (cerrar Shiny antes y ejecutar `desktop\package-windows.ps1`).
- [x] **Poner el proyecto bajo control de versiones** — hecho el 15-nov-2026 (Git instalado con winget; rama `main`, sin remoto).
      Sin esto no hay forma de deshacer un cambio. *(S)*
- [ ] **Prueba manual completa con ratón y teclado** de la versión de PC: casi toda la interfaz se verificó en
      imágenes generadas, no con clics. Anotar lo que falle antes de añadir funciones. Lista mínima:
  - [ ] Reproducir, pausar, siguiente, anterior, arrastrar la barra de progreso y la de volumen.
  - [ ] Que al terminar una canción pase sola a la siguiente.
  - [ ] Flechas de las filas de tarjetas; botón de volver; Esc y Alt+←.
  - [ ] Menú de tres puntos de una canción: cada opción.
  - [ ] Crear, renombrar y eliminar una playlist; añadir y quitar canciones.
  - [ ] Importar una playlist de Spotify y otra de YouTube desde la ventana.
  - [ ] "Cambiar versión de YouTube": escuchar una candidata y elegirla.
  - [ ] Modo "Solo letra": entrar, panel del borde derecho (cola y buscador), salir.
  - [ ] Teclas multimedia del teclado.
  - [ ] Ver la animación de inicio completa.
- [ ] Probar `Shiny-PC` en **otro equipo** con Windows de 64 bits (solo se probó en este). *(S)*

## P1 — Funciones pedidas, de menor a mayor riesgo

- [x] **Cabecera de artista y foto personalizada en playlists propias** (§8.6). *(M)* — **hecho el 15-nov-2026.**
  - [x] `Library.kt`: campo `photo` en `LocalPlaylist`, leído y escrito en `library.json` sin romper los archivos existentes.
  - [x] `ui/LibraryPages.kt`: botones "Añadir foto personalizada" / "Cambiar foto" / "Quitar foto".
  - [x] Selector de archivo del sistema; copiar la imagen a `%APPDATA%\Shiny\playlist_art\`; borrarla al quitarla o al eliminar la playlist.
  - [x] Cabecera con la foto a color y el título encima; usarla también como portada de la casilla en Biblioteca.
  - [x] Si el título contiene el nombre completo de un artista (`ImportMatch.names`), cabecera con su foto en blanco y negro. Prioridad: foto propia > artista > portada de la primera canción.
  - [x] No guardar "no hay artista" cuando la consulta falla por red; reintentar.
  - [x] Añadir comprobaciones a `LibraryCheck.kt` (la foto sobrevive a un reinicio; una playlist antigua sin foto sigue cargando).
  - [ ] **Pendiente de verificar a mano:** el selector de archivo (`pickImage()`) no se ha abierto nunca desde aquí; el resto está comprobado.
  - Nota: la cabecera de artista usa la foto del catálogo. El retrato y el video de Apple llegarán con la tarea de videos (§8.4).

- [x] **Ecualizador y fundido cruzado: rediseño del motor de audio** (§8.2, §8.3). *(L)* — **hecho el 15-nov-2026.**
  - [x] `audio/AudioEngine.kt`: separar decodificador de salida; una sola línea de salida y un mezclador.
  - [x] Pasar el camino interno a coma flotante y convertir a 16 bits solo al escribir.
  - [x] Mantener intacto lo que hoy funciona: pausa, adelantar, posición, volumen, fin de canción. `audioProbe` sigue pasando.
  - [x] **Ecualizador**: filtros bicuadráticos con los coeficientes de `core/model/.../Equaliser.kt`; sin perfil elegido, las muestras pasan sin tocarse.
  - [x] Pantalla del ecualizador (preajustes, audífonos, importar perfil) portada de `app/.../ui/settings/Equaliser.kt`; entrada en Ajustes.
  - [x] **Fundido**: preparar la siguiente canción antes del final; mezclar entre 2 y 12 segundos; nunca entre canciones enlazadas de un álbum.
  - [x] Ajuste "Fundido cruzado" (No, 2 a 12 s) guardado en `settings.json`.
  - [x] `audioProbe -Pplay=mix`: 14 comprobaciones con canciones reales (ver HANDOFF §6).
  - [ ] **Pendiente de verificar a mano:** escuchar un fundido y un cambio de preajuste por los altavoces; el selector de archivo de "Importar un perfil" no se ha abierto nunca.

- [x] **Letras en estilo Verso** (§8.1). *(L)* — **hecho el 15-nov-2026.**
  - [x] Portar `VerseModel.kt` (lógica pura) con su test `VerseModelTest` (9 de 9 en `:desktop:test`).
  - [x] Portar `Verse.kt` siguiendo el patrón de `ui/Constellations.kt` (también `LyricClock.kt`).
  - [x] `Settings.kt`: `lyricsStyle`; `ui/MorePages.kt`: ajuste "Cómo se dibujan las letras"; `ui/NowPlaying.kt`: elegir estilo en `LyricsSky`.
  - [x] Que funcione también en el modo "Solo letra".
  - [ ] **Pendiente de verificar a mano:** pulsar una línea para saltar a ella, y arrastrar la página con el ratón (en Android se arrastra con el dedo; en PC es la rueda).

- [x] **Videos de artista y de portada** (§8.4). *(L)* — **hecho el 15-nov-2026.**
  - [x] Añadir `:sources:apple` a `desktop/build.gradle.kts` y crear el proveedor en `Services.kt`.
  - [x] Video en bucle, sin sonido, que se detiene cuando no se ve y no toca el audio (`FilmPlayer.kt`, `Film` en `ui/ArtistHero.kt`).
  - [x] Página de artista: retrato, tipografía propia y video sobre la foto del catálogo.
  - [x] Página de álbum y Reproduciendo: video de la portada donde exista.
  - [x] Ajustes "Imágenes de artistas y álbumes" y "Video de la canción"; sin video con ahorro de datos.
  - [x] Medido con `:desktop:filmProbe`: 4 % del procesador, 17–29 MB de montón, ~16 cuadros/s.
  - [ ] **Pendiente de verificar a mano:** abrir varias páginas seguidas y comprobar en el Administrador de tareas que la memoria no crece (cada video se libera al salir).
  - [ ] Pendiente (pequeño): usar `ArtistBanner(page, title = …)` en las playlists con nombre de artista, para que también tengan retrato y video. *(S)*
  - [ ] Pendiente: videos musicales (`MusicVideo.kt` de Android). *(M)*

- [x] **Letras en estilo Línea** (§8.1). *(XL)* — **hecho el 15-nov-2026.** Portado a `desktop/.../ui/line/`
      (8 archivos copiados sin cambios salvo el paquete; `LinePainter` y `ContinuousLine` pasados a Skia). Ajuste
      "Línea" (valor 1), también para canciones instrumentales y en "Solo letra".
  - [ ] **Pendiente de verificar a mano:** que se vea fluido en pantalla real (las capturas no miden fotogramas), un salto
        con la barra de progreso (la pluma debe volver por su camino) y una letra en coreano/japonés (contornos de la fuente del sistema).

- [x] **Estatuas de puntos del inicio** (§8.5). — **hecho el 15-nov-2026.** Prueba previa: puntos redondos ~16 fps
      en ventana real (descartado); sprites con `drawVertices`, 60 fps. Comprobaciones: `statueProbe`, `statueWindowProbe`.
  - [ ] **Pendiente de verificar a mano:** ver un cambio completo en la app (tarda 9 s de estar a la vista + 3,5 s quieto) y que el scroll lo pause.

- [x] **Inicio personalizado** (§8.7), pedido por el usuario. — **hecho el 15-nov-2026.** Mezclas diarias, por
      artista y de descubrimientos; canciones, artistas y lanzamientos según lo que escuchas.
  - [x] Guardar las recomendaciones en disco para que aparezcan al instante al abrir (`for_you.json`; 4 pruebas en `libraryCheck`).
  - [ ] **Pendiente de verificar a mano:** abrir una mezcla, «Guardar en Biblioteca» y ver la playlist creada.

- [x] **DJ Lyra, primera parte** (§8.11), pedida por el usuario: Tab+Q, Whisper, Piper, entender con reglas o Claude, widget y ajustes.
  - [x] Probado con la clave de Claude del usuario: `lyraClaudeCheck` 15/15 en tres pasadas, ~1 s por orden.
  - [ ] **Probar a mano:** mantener Tab+Q dentro de un juego en ventana sin bordes; oír la respuesta; «otra»; el widget en cada lugar y en la segunda pantalla.
  - [ ] Descargador de los modelos de Lyra desde Ajustes, para otro equipo (hoy están solo en este, en `%APPDATA%\Shiny\lyra`). *(S)*
  - [x] Elegir la combinación de teclas en Ajustes (por defecto Ctrl izq. + F) y la forma de hablar (paisa o neutra).
  - [ ] Segunda parte: que despierte al oír «Lyra» sin tocar teclas (palabra de activación). *(M)*

## P2 — Faltantes detectados en la auditoría (no pedidos, pero reales)

- [x] **Descargas y reproducción sin conexión** (§8.8) — hecho el 15-nov-2026. `downloadCheck` 13/13.
  - [ ] **Pendiente de verificar a mano:** descargar una playlist, desconectar el wifi y reproducirla; abrir un archivo de Música\Shiny con otro reproductor.
- [x] Playlists propias: reordenar, buscar dentro, ordenar por título / artista / álbum (§8.9) — hecho el 15-nov-2026.
  - [ ] **Pendiente de verificar a mano:** arrastrar una canción con el ratón (el arrastre no se puede probar en capturas).
- [ ] Reintento automático cuando un stream falla a mitad de canción (Android lo hace: `PlaybackService.kt`). *(M)*
- [x] Reproducción sin pausas entre pistas (salió del rediseño del motor: la siguiente canción se prepara antes y empieza en el mismo instante).
- [x] **Arranque lento** (§8.10): de ~10–14 s a ~6 s hasta el primer fotograma (ventana a los ~2,7 s). Lo que queda es
      Direct3D compilando la película de inicio. OpenGL probado y descartado (congela las animaciones).
- [ ] Búsqueda: filtros por tipo y "ver más resultados". *(M)*
- [ ] Importación de Spotify limitada a las ~100 primeras canciones de la página pública. Alternativa: API oficial con claves del usuario. *(M)*
- [ ] Teclas multimedia con la ventana en segundo plano (integración con el control de medios de Windows). *(M)*
- [ ] Lectura en letras latinas para coreano, chino y japonés (`Romaniser.kt`; necesita `icu4j`). *(S)*
- [ ] Controles mínimos en el modo "Solo letra" (hoy solo teclas multimedia y el panel lateral). *(S)*
- [ ] Instalador `.msi` y firma del `.exe` (requiere un JDK con `jpackage` y un certificado). *(M)*
- [ ] Ajuste para elegir qué bibliotecas de letras se consultan. *(S)*

## P3 — Paridad con Android, baja prioridad

- [ ] Cristal "líquido" que curva la luz en los bordes (hoy es esmerilado).
- [ ] Perfil: mazo de artistas, anillos, banda de estadísticas animada, tarjeta exportable.
- [ ] Charts con selector de país; página de estados de ánimo y géneros.
- [ ] Música local del equipo y fuentes propias por dirección (`sources:addon`).
- [ ] Pantalla de bienvenida y aviso de actualizaciones.
- [ ] Versiones para macOS y Linux (el código es multiplataforma; el empaquetado y los nativos de FFmpeg son solo de Windows).

## No hacer

- **Inicio de sesión en YouTube Music**: descartado por el usuario.
- Cambiar `WindowPlacement` del modo "Solo letra" a pantalla completa exclusiva: se minimiza al perder el foco.
- Sustituir el motor de audio por otro (VLC, JavaFX): el actual funciona y es el que permite ecualizador y fundido.
