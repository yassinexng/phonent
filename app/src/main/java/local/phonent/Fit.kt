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
        val room = total - OVERHEAD - margin
        // The person's own choice may use more than half of a normal phone's memory, as it always could.
        val wanted = files.firstOrNull { it.name == preferred && !lite(total) && it.bytes <= room }
        val eligible = files.filter { it.bytes <= minOf(total / 2, room) || it == wanted }
        if (eligible.isEmpty()) return RulesOnly("These models are too large for this phone. Add a smaller model.")

        val budget = availMem.coerceIn(0, total) - OVERHEAD - margin
        val fits = eligible.filter { it.bytes <= budget }
        // Android frees memory as a model loads. Outside Lite, free memory only decides between several models.
        val best = wanted ?: fits.firstOrNull { it.name == preferred } ?: fits.maxByOrNull { it.bytes }
            ?: if (lite(total)) null else eligible.minByOrNull { it.bytes }
        if (lowMemory || best == null) return NotNow("Not enough memory now. Close other apps and try again.")
        return Use(best)
    }

    // Phones report less than the memory on their label: 6 GB can read as 5.5, and 8 GB as 7.4.
    fun lite(totalMem: Long) = totalMem < 5 * GB

    fun idleMs(totalMem: Long): Long = when {
        totalMem >= 7 * GB -> 300_000L // chosen, not measured
        lite(totalMem) -> 15_000L // chosen, not measured
        else -> 60_000L // chosen, not measured
    }
}
