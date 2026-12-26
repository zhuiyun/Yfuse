package com.yfuse.feature.personal

import com.yfuse.core.model.SavedServer
import com.yfuse.core.personal.PersonalEntry
import com.yfuse.core.personal.PersonalLibraryState

/** Only the slice read by PersonalContentScreen. Account and family stores stay out of this target. */
internal data class PersonalCenterState(
    val library: PersonalLibraryState,
    val scopeToken: String,
    val pendingRemoval: PersonalEntry?,
    val busy: Boolean,
    val failure: String? = null,
    val message: String? = null,
) {
    // An Emby refresh updates server favourites, not both lists as the phone's import promises.
    val canImport: Boolean get() = false
}

internal sealed interface PersonalCenterIntent {
    data class RemoveEntry(val entry: PersonalEntry) : PersonalCenterIntent
    data class ImportFromServers(val servers: List<SavedServer>) : PersonalCenterIntent
    data object RetryFailure : PersonalCenterIntent
}
