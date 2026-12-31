# Third-party notices

- **Backdrop** by Kyant0 (Apache License 2.0, `licenses/Apache-2.0-Kyant-backdrop.txt`), v2.0.0, vendored
  in `core/designsystem/.../glass/backdrop` from BitChord (kushagrasinghx/BitChord, GPL-3.0), which added a
  backdrop resolution scale. Each file keeps its notice.
- **Fonts** under the SIL Open Font License 1.1 (`licenses/OFL-*.txt`): Pinyon Script, Cormorant Garamond, EB Garamond,
  Montserrat, JetBrains Mono, Tinos, Nunito Sans.
- **FFmpeg** 6.0 (GPL; https://ffmpeg.org), as built for Media3 by Jellyfin (`org.jellyfin.media3:media3-ffmpeg-decoder`
  1.9.0+1, https://github.com/jellyfin/jellyfin-androidx-media, where its sources and build are): the prebuilt
  `libffmpegJNI.so` in `player/src/main/jniLibs`, unchanged. Shiny's own decoder, off unless chosen in Settings.
- **Media3 FFmpeg extension** (androidx/media 1.9.0, Apache License 2.0): its Java side, vendored in
  `player/src/main/java/androidx/media3/decoder/ffmpeg`; each file keeps its notice and says what Shiny changed.
- **Phosphor Icons** 2.1.1 (MIT, `licenses/MIT-phosphor-icons.txt`): path data in
  `core/designsystem/.../component/PhosphorPaths.kt`.
- **Welcome water**: "Dark Rippling Water with Subtle Light Reflections", Pexels video 27700444, under
  the Pexels License (free to use and modify, no attribution required); graded, slowed and looped
  for AETHER as `app/src/main/res/raw/welcome_water.mp4`.
- **Statue photographs** behind Listen: eleven photographs from Wikimedia Commons, some CC BY-SA, listed with their
  photographers and licences in `STATUE_PHOTOS.md`; cropped, relit and made black and white.
- **Mood and genre photographs**: 53 Pexels photographs under the Pexels License, reduced and made black
  and white; listed in `MOOD_PHOTOS.md`.
- **Artist and album art lookup** (`sources/apple`): after BitChord's `AppleArtistArt.kt` and `AppleCatalogue.kt`
  (kushagrasinghx/BitChord, GPL-3.0). The pictures and films it shows are Apple Music's and the artists',
  fetched at run time for the listener and not part of AETHER.
- **Continuous line lyrics** (`app/.../ui/lyrics/line`): from PODIUM (`feature/nowplaying/line` and
  `LyricClock`, GPL-3.0), with its hand-authored single-stroke letters. Ink changed to white on black.
- **Phone music folders** (`core/model/.../Folders.kt`, `ui/settings/MusicFolders.kt`): from PODIUM
  (`sources/api/Folders.kt`, `feature/settings/MusicFolders.kt`, GPL-3.0).
- **Made-to-measure player and its editor** (`app/.../ui/player/CustomPlayer.kt`): after the player editor of Mochy
  Music (realidkroo/Mochy-Music, GPL-3.0): its choices of backdrop, cover, buttons and seek bar, and controls held and
  dragged into place. Written anew for Shiny's own parts.
- **Equaliser** (`player/.../Equaliser.kt`): the audio processor from PODIUM (`player/service/EqualizerProcessor.kt`, GPL-3.0).
- **Headphone corrections** (`core/data/src/main/assets/eq_headphones.json`): parametric results from AutoEq by Jaakko
  Pasanen (MIT, `licenses/MIT-AutoEq.txt`), from measurements by oratory1990, HypetheSonics, Rtings, kr0mka and
  Kuulokenurkka, each named beside its headphones in the app.
- **Orbit rings and stats band** (`app/.../ui/profile`): rebuilt in Compose after Orbit Ring Stats by ham7a311 and
  Stats Band by kuratlielia (21st.dev, MIT).
- **Liquid-lens boot film**: optical model adapted from Travis Fischer's MIT-licensed recreation, via the
  HorizonX "Liquid Lens Logo" export the listener supplied.

## Mochy Music: formato de mods del reproductor

Los mods del reproductor (app/src/main/kotlin/app/aether/ui/player/mods) leen el formato de módulos de reproductor de
Mochy Music (https://github.com/realidkroo/Mochy-Music, GPL-3.0): los campos del manifest.json, los bloques, colores,
marcadores, condiciones, animaciones y las reglas del zip. El código que los lee y los dibuja está escrito para Shiny.
