package app.aether.core.model

/** Which headphone profile a connected device's name (its Bluetooth or USB name) is, if any. */
object HeadphoneMatch {
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * The profile whose model the [device] name holds: with its maker's name, or alone where the model's name is long
     * enough not to be a common word. The longest such wins (AirPods Pro 2 over AirPods Pro).
     */
    fun find(device: String, profiles: List<EqProfile>): EqProfile? {
        val d = norm(device)
        if (d.length < 3) return null
        return profiles.filter { p ->
            val model = norm(p.name)
            val full = norm(p.group.orEmpty() + p.name)
            model.isNotEmpty() && (d.contains(full) || (model.length >= 6 && d.contains(model)))
        }.maxByOrNull { norm(it.name).length }
    }
}
