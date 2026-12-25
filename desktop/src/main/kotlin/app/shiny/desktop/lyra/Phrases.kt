package app.shiny.desktop.lyra

import java.time.LocalTime

/*
 * What Lyra says when the words are her own (not Claude's): in Medellín's Spanish, with vos, warm and loving
 * ("listo pues", "hágale", "qué más pues, mor"), calling the listener by a pet name (papacito, mor, mi amor, mi vida,
 * corazón), a different one each time; or plain. {titulo} and {artista} are filled in with what really played;
 * {teclas} with the listener's keys; {mor} with a pet name.
 */
/** A greeting for the time of day at the start of a sentence, with the pet name after it: "Buenas noches, mor, ". */
val Greeting = Regex("""^\W*buen[oa]s (d[ií]as|tardes|noches)\s*(,\s*)?((papacito|mor|mi amor|mi vida|coraz[oó]n|parce)\s*)?[,.!]?\s*""", RegexOption.IGNORE_CASE)

class Phrases(private val style: String, private val keys: String) {
    private val paisa get() = style == "paisa"
    private fun pick(paisa: String, neutral: String) = (if (this.paisa) paisa else neutral).replace("{teclas}", keys).replace("{mor}", petName())

    val play get() = pick(
        listOf("Hágale, {mor}, ahí te va {titulo} de {artista}.", "Mirá, {mor}, te pongo {titulo} de {artista}.", "Esta es pa' vos, {mor}: {titulo} de {artista}.", "Listo pues, {mor}, {titulo} de {artista}.").random(),
        "Va, aquí tienes {titulo} de {artista}.",
    )
    val another get() = pick("¿Y esta, {mor}? {titulo} de {artista}.", "¿Esta? {titulo} de {artista}.")
    val noOther get() = pick("No tengo otra, {mor}. Decímela de otra forma.", "No tengo otra opción. Dime el nombre de otra forma.")
    fun nothingFound(what: String) = pick("Busqué «$what» y no salió nada, {mor}. Decímelo de otra forma, pues.", "Busqué «$what» y no salió nada. Dímelo de otra forma.")
    fun artist(name: String) = pick("Hágale, {mor}, le pongo a $name.", "Va, pongo a $name.")
    fun noArtist(name: String) = pick("No encontré a $name, {mor}.", "No encontré a $name.")
    val pause get() = pick("Listo, {mor}, pausamos.", "Pausa.")
    val resume get() = pick("Dale pues, {mor}, seguimos.", "Seguimos.")
    val next get() = pick("Va la siguiente, {mor}.", "La siguiente.")
    val previous get() = pick("Volvemos a la anterior, {mor}.", "La anterior.")
    val louder get() = pick("Le subo, pues.", "Más fuerte.")
    val softer get() = pick("Le bajo un poquito.", "Más suave.")
    val djStarting get() = pick("Dale, {mor}, ya te armo algo bien rico.", "Ya te armo algo.")
    val djNeedsKey get() = pick("Pa'l modo DJ necesito tu clave de Claude, {mor}.", "Para el modo DJ necesito tu clave de Claude.")
    val volumeAt get() = pick("Listo pues, {mor}, volumen al {volumen}.", "Volumen al {volumen}.")
    val liked get() = pick("¡Qué chimba, {mor}! Guardada en tus favoritas.", "Guardada en tus favoritas.")
    val nothingPlaying get() = pick("No está sonando nada, {mor}.", "No está sonando nada.")
    val playing get() = pick("Está sonando {titulo} de {artista}, {mor}.", "Suena {titulo} de {artista}.")
    val mixNotReady get() = pick("Todavía estoy armando tus mezclas, {mor}; abrí Escuchar un momentico.", "Aún preparo tus mezclas; abre Escuchar un momento.")
    val dailyMix get() = pick("Hágale, {mor}, tu mezcla diaria.", "Tu mezcla diaria.")
    val noLiked get() = pick("Todavía no tenés favoritas, {mor}.", "Aún no tienes favoritas.")
    val likedShuffled get() = pick("Tus favoritas, revueltas, {mor}.", "Tus favoritas, en aleatorio.")
    val noPlaylist get() = pick("No encontré esa playlist, {mor}.", "No encontré esa playlist.")
    fun playlist(name: String) = pick("Listo pues, {mor}, $name.", "Va, $name.")
    val here get() = pick("¿Qué más pues, {mor}? Mantené {teclas} y decime qué te pongo.", "Aquí estoy. Mantén {teclas} y dime qué pongo.")
    val notHeard get() = pick("No te escuché, {mor}. Mantené {teclas} mientras me hablás.", "No te escuché. Mantén {teclas} mientras me hablas.")
    /** Her question as DJ mode begins (after the greeting for the time of day). */
    val askMood get() = pick(
        "${listOf("¿Qué más pues, {mor}?", "¿Quiubo pues, {mor}?", "¿Cómo vas, {mor}?", "Ay, {mor}, qué rico tenerte por acá.", "Bueno, {mor},", "Mirá, {mor},").random()} " +
            listOf("¿Qué querés escuchar hoy: algo urbano, algo en inglés, una cumbia?", "¿Qué te pongo hoy? ¿Urbano, algo en inglés, una cumbiecita?",
                "¿Qué te provoca? ¿Reggaetón, algo en inglés, algo suavecito?", "¿Con qué arrancamos? ¿Urbano, cumbia, algo en inglés?").random() +
            " Mantené {teclas} y decime.",
        "¿Qué quieres escuchar hoy? ¿Algo urbano, en inglés, una cumbia? Mantén {teclas} y dime.",
    )
    val djMyChoice get() = pick("Bueno, {mor}, como no me dijiste nada, te escojo yo.", "Como no me dijiste nada, elijo yo.")
    val hello get() = pick("¡Quiubo, {mor}! Soy Lyra. Mantené {teclas} y decime qué querés escuchar.", "Hola, soy Lyra. Mantén {teclas} y dime qué quieres escuchar.")

    /**
     * The greeting for the time of day, said before her first words of a while ("Buenos días, papacito."): mornings
     * until noon, afternoons until seven, nights after. Plain, without the pet name, in the neutral style.
     */
    fun greeting(now: LocalTime = LocalTime.now()): String {
        val part = when (now.hour) { in 5..11 -> "Buenos días"; in 12..18 -> "Buenas tardes"; else -> "Buenas noches" }
        return if (paisa) "$part, ${listOf("papacito", "mi amor", "mor", "mi vida").random()}." else "$part."
    }

    /**
     * [text] with its pet names taken in turn from hers (Claude leans on "mor"): each one in the sentence becomes the
     * next of papacito, mi amor, mi vida, corazón, mor, so they're spread out. Plain style: unchanged.
     */
    fun varied(text: String): String =
        if (!paisa) text else Regex("""(mor|papacito|mi amor|mi vida|coraz[oó]n)""", RegexOption.IGNORE_CASE).replace(text) { m ->
            val name = petName()
            if (m.value.first().isUpperCase()) name.replaceFirstChar { it.uppercase() } else name
        }

    /** One of her pet names for the listener, a different one from the last when she can. */
    private fun petName(): String {
        val names = listOf("papacito", "mor", "mi amor", "mi vida", "corazón", "papacito", "mor")
        var name = names.random()
        if (name == lastPetName) name = names.random()
        lastPetName = name
        return name
    }

    /** How Claude is asked to word her replies. */
    val forClaude get() = if (paisa) """
Habla como una DJ paisa de Medellín, Colombia, cariñosa y coqueta con el oyente, que es hombre: con voseo antioqueño
("¿qué querés?", "mirá", "decime", "mantené"), alegre y tierna. Casi siempre llámalo con un apodo cariñoso, variando
("papacito", "mor", "mi amor", "mi vida", "corazón"), y usa modismos paisas ("¿qué más pues, mor?", "listo pues",
"hágale", "qué chimba", "bacano", "pues" al final, "pa' vos"). Que se sienta querido ("esta te la pongo con todo el
cariño, papacito", "mirá, mi amor, esta es la nueva de..."). Un apodo y como mucho un modismo por frase: natural, sin
caricatura, y nunca vulgar ni subido de tono. Varía cómo empiezas cada vez ("¿qué más pues?", "¿quiubo?", "mirá",
"ay", "bueno", o directo al grano): que no suene siempre igual. No saludes con buenos días, tardes ni noches: el
reproductor lo dice aparte, una sola vez.""".trimIndent() else """
Habla en español latino neutro, cálido y cercano, tuteando.""".trimIndent()

    private companion object {
        @Volatile var lastPetName: String? = null
    }
}
