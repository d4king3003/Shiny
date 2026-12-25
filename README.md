<h1 align="center">Shiny</h1>

<p align="center">Un reproductor de música para Android: YouTube Music y tus propios archivos, en negro y vidrio.</p>

<p align="center">
  <a href="https://github.com/d4king3003/Shiny/releases/latest"><img alt="Última versión" src="https://img.shields.io/github/v/release/d4king3003/Shiny?style=for-the-badge&labelColor=000000&color=ffffff" /></a>
  <a href="LICENSE"><img alt="Licencia: GPL-3.0" src="https://img.shields.io/badge/Licencia-GPL--3.0-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <img alt="Android 10 o superior" src="https://img.shields.io/badge/Android-10%2B-ffffff?style=for-the-badge&labelColor=000000" />
</p>

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/setup_player_0.webp" width="16%" alt="Reproductor Dial">
  <img src="app/src/main/res/drawable-nodpi/setup_player_1.webp" width="16%" alt="Reproductor Cartel">
  <img src="app/src/main/res/drawable-nodpi/setup_player_2.webp" width="16%" alt="Reproductor Vinilo">
  <img src="app/src/main/res/drawable-nodpi/setup_player_3.webp" width="16%" alt="Reproductor Clásico">
  <img src="app/src/main/res/drawable-nodpi/setup_player_4.webp" width="16%" alt="Reproductor Carrusel">
  <img src="app/src/main/res/drawable-nodpi/setup_player_5.webp" width="16%" alt="Reproductor A tu medida">
</p>

Shiny está hecho sobre [AETHER](https://github.com/GHOSTxASR/AETHER) de GHOSTxASR, con cambios y pantallas propias.

## Descargar

1. Descarga el APK de la [última versión](https://github.com/d4king3003/Shiny/releases/latest).
2. Ábrelo en tu teléfono. Android pide una vez permiso para instalar desde el navegador o el administrador de archivos.
3. Abre Shiny y sigue el menú de inicio.

Necesita Android 10 o superior. Cuando sale una versión nueva, Shiny avisa dentro de la app y la instala encima, sin perder tu biblioteca.

## Qué tiene

- **Un menú de inicio a tu manera.** Eliges tus artistas, que salen en Inicio hasta que los que más escuchas toman su lugar; tu reproductor, viéndolos tal como son; si lo quieres a color o en blanco y negro; las letras y lo básico.
- **Seis reproductores.** Dial, Cartel, Vinilo, Clásico, Carrusel y uno a tu medida que armas tú, además de mods del reproductor en el formato de Mochy Music.
- **Toda la música de YouTube Music**, como invitado o con tu cuenta (Shiny solo la lee: no da me gusta ni cambia tus playlists), y tus propios archivos FLAC, ALAC y WAV.
- **Letras sincronizadas** de varias bibliotecas abiertas, en tres estilos: Verso, Constelaciones y Línea.
- **Automix DJ y fundido cruzado** entre canciones, ecualizador con correcciones para tus audífonos y volumen extra.
- **Tu perfil**: lo más escuchado, tus horas, tu racha y cómo escuchas, calculado en el teléfono.
- **Descargas** para escuchar sin conexión.

## Privacidad

Sin anuncios, sin rastreo y sin cuentas propias: tus me gusta, playlists, historial y estadísticas se quedan en tu teléfono. Aparte de la música, Shiny solo hace estas consultas, y cada una se puede apagar en Ajustes:

| Para | Pregunta a | Envía |
|---|---|---|
| Letras sincronizadas | lrc.red, BiniLyrics, BetterLyrics, LyricsPlus, Unison, LRCLIB y KuGou | Título, artista, álbum y duración de la canción |
| Fotos de artistas y álbumes | Las páginas públicas de Apple | El nombre del artista y del álbum |
| Video de la canción | Las páginas públicas de Apple | Título y artista de la canción |
| Actualizaciones | La lista de versiones de Shiny en GitHub | Nada: solo lee el número de la versión más nueva |

## Compilar

Necesitas JDK 17 o superior y el SDK de Android con API 37, con `local.properties` apuntando al SDK.

```sh
./gradlew :app:installDebug       # compilar e instalar en un teléfono
./gradlew :app:assembleRelease    # APK final
```

La versión final se firma con la llave que diga `keystore.properties`, que nunca se sube a git. Cómo publicar una versión está en [`docs/releasing.md`](docs/releasing.md).

## Créditos

- **[AETHER](https://github.com/GHOSTxASR/AETHER)** de GHOSTxASR (GPL-3.0): la base de Shiny.
- **[BitChord](https://github.com/kushagrasinghx/BitChord)** de kushagrasinghx (GPL-3.0): el vidrio, las filas de canciones, la página de artista y la búsqueda de fotos.
- **PODIUM** (GPL-3.0): las letras en una línea, las carpetas de música y el ecualizador.
- **[Mochy Music](https://github.com/realidkroo/Mochy-Music)** (GPL-3.0): el formato de los mods del reproductor.
- Media3, Coil, Backdrop de Kyant, [AutoEq](https://github.com/jaakkopasanen/AutoEq), Phosphor Icons, y las fuentes Pinyon Script, EB Garamond, Cormorant Garamond, Montserrat, JetBrains Mono y Tinos (SIL OFL 1.1).
- Video y fotos de [Pexels](https://www.pexels.com) (Licencia de Pexels).

La lista completa, con la licencia de cada parte, está en [`third_party/NOTICES.md`](third_party/NOTICES.md).

## Licencia

[GPL-3.0](LICENSE). Cada parte de terceros conserva su propia licencia y sus avisos.
