package dev.akkord.audio

/** Музыкальный профиль сцены: критерии подбора трека для конкретного настроения. */
data class MusicProfile(
    val mood: Mood,
    val targetBpm: Int,
    val preferredGenres: Set<String>,
    val preferredKeywords: Set<String>,
    val energy: Float,
) {
    init {
        require(targetBpm in 30..300)
        require(energy in 0f..1f)
    }
}

/** Встроенные профили не требуют сети, AI или миграции пользовательской базы. */
object MusicProfiles {
    private val profiles = mapOf(
        Mood.CALM to MusicProfile(
            Mood.CALM, 64,
            setOf("ambient", "piano", "classical", "jazz", "new age", "acoustic", "lo-fi"),
            setOf("soft", "peaceful", "rain", "relax", "meditation", "warm"),
            0.18f,
        ),
        Mood.DAWN to MusicProfile(
            Mood.DAWN, 88,
            setOf("soundtrack", "orchestral", "cinematic", "classical", "adventure", "pop"),
            setOf("hope", "sunrise", "heroic", "uplifting", "light", "dream"),
            0.62f,
        ),
        Mood.MYSTERY to MusicProfile(
            Mood.MYSTERY, 72,
            setOf("dark ambient", "ambient", "soundtrack", "new age", "classical", "electronic"),
            setOf("mystery", "secret", "night", "ethereal", "space", "suspense"),
            0.38f,
        ),
        Mood.TENSION to MusicProfile(
            Mood.TENSION, 104,
            setOf("cinematic", "industrial", "darkwave", "electronic", "trailer", "soundtrack"),
            setOf("tension", "suspense", "danger", "pulse", "dramatic", "dark"),
            0.76f,
        ),
        Mood.CHASE to MusicProfile(
            Mood.CHASE, 136,
            setOf("drum and bass", "dnb", "metal", "rock", "punk", "electronic", "soundtrack"),
            setOf("battle", "fight", "action", "fast", "chase", "speed", "epic"),
            0.96f,
        ),
        Mood.SORROW to MusicProfile(
            Mood.SORROW, 56,
            setOf("piano", "classical", "ambient", "soundtrack", "acoustic", "orchestral"),
            setOf("sad", "loss", "grief", "melancholy", "lonely", "emotional"),
            0.24f,
        ),
    )

    fun forMood(mood: Mood): MusicProfile = profiles.getValue(mood)

    /** Адаптирует темп и энергетический профиль под интенсивность конкретной сцены. */
    fun forScene(mood: Mood, intensity: Float): MusicProfile {
        val base = profiles.getValue(mood)
        val energy = intensity.coerceIn(0f, 1f)
        val tempoShift = ((energy - base.energy) * 42f).toInt()
        return base.copy(
            targetBpm = (base.targetBpm + tempoShift).coerceIn(35, 190),
            energy = (base.energy * 0.35f + energy * 0.65f).coerceIn(0f, 1f),
        )
    }
}
