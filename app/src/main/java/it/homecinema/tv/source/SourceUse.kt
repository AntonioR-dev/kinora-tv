package it.homecinema.tv.source

/** A profile reads the source it chose, else the registry's default (see [SourceRepository]). */
fun profilesUsing(
    sourceId: String,
    profileIds: List<String>,
    choiceOf: (String) -> String?,
    defaultId: String?,
): List<String> = profileIds.filter { (choiceOf(it) ?: defaultId) == sourceId }
