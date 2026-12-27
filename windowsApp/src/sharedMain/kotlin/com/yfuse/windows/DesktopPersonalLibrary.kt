package com.yfuse.windows

import com.yfuse.core.personal.PersonalAccessPolicy
import com.yfuse.core.personal.PersonalLibraryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The desktop snapshot owns persistence. The settings section only observes this projection. */
internal class DesktopPersonalLibrary(library: PersonalLibraryState) {
    val state: StateFlow<PersonalLibraryState> = MutableStateFlow(library)
    val policy: StateFlow<PersonalAccessPolicy> = MutableStateFlow(
        PersonalAccessPolicy(library.activeProfile.id, library.activeProfile.child, library.activeProfile.serverIds),
    )
}
