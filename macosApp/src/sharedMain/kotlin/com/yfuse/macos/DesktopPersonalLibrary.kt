package com.yfuse.macos

import com.yfuse.core.personal.PersonalAccessPolicy
import com.yfuse.core.personal.PersonalLibraryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The macOS snapshot owns persistence. The shared settings section observes this projection. */
internal class DesktopPersonalLibrary(library: PersonalLibraryState) {
    val state: StateFlow<PersonalLibraryState> = MutableStateFlow(library)
    val policy: StateFlow<PersonalAccessPolicy> = MutableStateFlow(
        PersonalAccessPolicy(library.activeProfile.id, library.activeProfile.child, library.activeProfile.serverIds),
    )
}
