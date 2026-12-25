package app.shiny.desktop.lyra

/**
 * Where Lyra's widget stands on its screen: in a corner, as a quarter of a circle tucked into it, or at the middle
 * of an edge, as half a circle against it.
 */
enum class LyraPlace(val label: String, val corner: Boolean, val x: Float, val y: Float) {
    TopLeft("Arriba izq.", true, 0f, 0f),
    Top("Arriba", false, 0.5f, 0f),
    TopRight("Arriba der.", true, 1f, 0f),
    Right("Derecha", false, 1f, 0.5f),
    BottomRight("Abajo der.", true, 1f, 1f),
    Bottom("Abajo", false, 0.5f, 1f),
    BottomLeft("Abajo izq.", true, 0f, 1f),
    Left("Izquierda", false, 0f, 0.5f);

    companion object {
        fun of(name: String) = entries.firstOrNull { it.name == name } ?: BottomRight
    }
}
