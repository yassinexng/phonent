package local.phonent

/** A snapshot of MemoryInfo.totalMem, availMem and the local model sizes, all in bytes. */
object Fit {
    data class Model(val name: String, val bytes: Long)

    sealed interface Choice
    data class Use(val model: Model) : Choice
    data class RulesOnly(val reason: String) : Choice
    data class NotNow(val reason: String) : Choice

    private const val GB = 1_000_000_000L
    private const val OVERHEAD = 1_200_000_000L // chosen, not measured

    fun choose(totalMem: Long, availMem: Long, lowMemory: Boolean, models: List<Model>, preferred: String? = null): Choice {
        val files = models.filter { it.bytes > 0 && it.name.isNotBlank() }
        if (files.isEmpty()) return RulesOnly("No usable model found. Add a .litertlm file.")

        // Android says some of availMem is needed for the system to run well, even before lowMemory.
        // https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo#availMem
        val total = totalMem.coerceAtLeast(0)
        val margin = total / 10 // 10% of total RAM, chosen, not measured
        val limit = minOf(total / 2, total - OVERHEAD - margin)
        val eligible = files.filter { it.bytes <= limit }
        if (eligible.isEmpty()) return RulesOnly("These models are too large for this phone. Add a smaller model.")

        val budget = availMem.coerceIn(0, total) - OVERHEAD - margin
        val fits = eligible.filter { it.bytes <= budget }
        val best = fits.firstOrNull { it.name == preferred } ?: fits.maxByOrNull { it.bytes }
        if (lowMemory || best == null) return NotNow("Not enough memory now. Close other apps and try again.")
        return Use(best)
    }

    fun lite(totalMem: Long) = totalMem < 6 * GB

    fun idleMs(totalMem: Long): Long = when {
        totalMem >= 8 * GB -> 300_000L // chosen, not measured
        lite(totalMem) -> 15_000L // chosen, not measured
        else -> 60_000L // chosen, not measured
    }
}
