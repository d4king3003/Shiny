# Mods del reproductor

Un mod cambia por completo la pantalla de Reproduciendo. Es un `manifest.json`, solo o dentro de un `.zip` con sus
imágenes (`.png .jpg .webp .gif`) y letras (`.ttf .otf`). Shiny usa el mismo formato que los reproductores de
[Mochy Music](https://github.com/realidkroo/Mochy-Music/wiki), así que un reproductor hecho para Mochy abre aquí.
Nada de un mod se ejecuta como código: solo se lee y se dibuja.

**Añadir uno:** Ajustes → Mods del reproductor → *Archivo* (un .zip o .json) o *Enlace* (un manifest.json, un .zip, o
la página de un repositorio de GitHub, que lee su `main/manifest.json`). Pulsa *Usar* para verlo; pulsa *En uso* para
volver a tu diseño. Añadir un mod con el mismo `id` lo actualiza.

## El manifest

```json
{
  "id": "mi-mod", "name": "Mi mod", "version": "1.0", "author": "tú",
  "description": "Qué hace", "icon": "icon.png",
  "font": { "regular": "fonts/Sora-Regular.ttf", "bold": "fonts/Sora-Bold.ttf" },
  "player": {
    "background": { "type": "blurredCover" },
    "dim": 0.3, "padding": 24, "align": "center",
    "header": [ { "type": "text", "text": "{queue}" } ],
    "blocks": [
      { "type": "space", "grow": true },
      { "type": "cover", "shape": "circle", "size": 0.7, "spin": true },
      { "type": "title" }, { "type": "artist" },
      { "type": "progress" }, { "type": "controls" },
      { "type": "space", "grow": true }
    ]
  }
}
```

El zip: `manifest.json` en la raíz o dentro de una carpeta; hasta 200 archivos, 24 MB por archivo y 48 MB en total.

## Lo que Shiny entiende

- **Fondos** (uno o una lista de hasta 4): `ambient`, `blurredCover`, `coverBlur`, `darkGradient`, `solid`, `tones`,
  `color`, `gradient`, `image`. `liveCover` y `shader` usan su `fallback` (o la portada difuminada).
- **Bloques:** `space`, `row`, `column`, `stack`, `box` (vidrio, relleno, degradado, borde, `action`), `scroll`,
  `cover`, `title`, `artist`, `album`, `text`, `time`, `lyrics` (normal y `flow`), `progress`, `controls`,
  `bottomBar`, `queue`, `volume`, `button`, `image`, `shape`, `path` (SVG), `blur`, `visualizer`.
- **En todo bloque:** `x`, `y`, `rotate`, `scale`, `opacity`, `blur`, `origin`, `when`, `states` + `transition`,
  `animate` (`float`, `sway`, `breathe`, `pulse`, `spin`, `beat`, `shake`, `drift`, `zoom`), `enter` (`fade`, `rise`,
  `drop`, `zoom`, `slideStart`, `slideEnd`, con `delay`, `duration` y `"on": "song"`).
- **Colores:** `#RRGGBB`, `#AARRGGBB`, `ink`, `inkSoft`, `played`, `remaining`, `chip`, `cover`, `accent`.
- **Marcadores:** `{title}`, `{artist}`, `{album}`, `{year}`, `{line}`, `{prevLine}`, `{nextLine}`, `{elapsed}`,
  `{remaining}`, `{length}`, `{percent}`, `{next}`…`{next10}` (+`Artist`, `Length`), `{prev}`, `{queue}`,
  `{queuePosition}`, `{queueSize}`, `{queueLeft}`. Uno que Shiny no conoce se muestra como –.
- **Condiciones:** `@playing`, `@paused`, `@liked`, `@shuffle`, `@repeat`, `@repeatOne`, `@lyrics`, `@landscape`,
  `@singing`, `@hasNext`, `@hasPrev`, con `!` para negar.
- **Acciones** (`button`, `box`): `playPause`, `previous`, `next`, `shuffle`, `repeat`, `forward`, `rewind`, `like`,
  `lyrics`, `queue`, `close`, `menu`, y `link` (https).

Todavía no: `keyframes`, `styles`/`class`, `on` (eventos), shaders, `surface`, ajustes propios del mod (`$clave`) y el
menú propio. Un bloque o campo desconocido se ignora, así que el resto del mod se sigue viendo.

El visualizador de Shiny no escucha el audio: sus barras se mueven al ritmo de la reproducción.

`aurora/` es un mod de ejemplo (`aurora.zip` es el mismo, listo para añadir).
