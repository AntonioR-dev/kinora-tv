package it.homecinema.tv.profile

/** Which data a deletion interrupted by a crash left behind. */
object ProfileSweep {
    private val STATE_FILE = Regex("""state-(p\d+)\.json""")

    private val PREF_KEY = Regex(""".+@(p\d+)""")

    /**
     * Ids with data but no profile. [registry] must be trustworthy (see [ProfileRepository.trusted]).
     * Only ids this registry has issued count, found in the state file names and in the preference keys.
     * "default", which holds the data saved before profiles, counts once a profile has claimed it and is gone.
     */
    fun orphans(registry: ProfilesFile?, stateFileNames: List<String>, prefKeys: List<String> = emptyList()): List<String> {
        if (registry == null) return emptyList()
        val known = registry.profiles.mapTo(HashSet()) { it.id }
        val found = stateFileNames.mapNotNull { STATE_FILE.matchEntire(it)?.groupValues?.get(1) } +
            prefKeys.mapNotNull { PREF_KEY.matchEntire(it)?.groupValues?.get(1) }
        val issued = found.distinct()
            .filter { it !in known && (it.drop(1).toIntOrNull() ?: Int.MAX_VALUE) < registry.nextId }
        // Its "default" keys carry no suffix: deleting what is not there costs nothing.
        val legacy = ProfileKeys.DEFAULT_ID.takeIf { !ProfileRules.legacyDataAlive(registry) }
        return issued + listOfNotNull(legacy)
    }
}
