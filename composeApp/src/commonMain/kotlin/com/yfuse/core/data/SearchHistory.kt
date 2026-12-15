package com.yfuse.core.data

import com.russhwolf.settings.Settings

/** Recent search terms, newest first, persisted across launches. */
class SearchHistory(
    private val raw: Settings,
    private val owner: com.yfuse.core.personal.PersonalLibraryRepository? = null,
) {
    internal val namespace get() = owner?.namespace
    private val settings: Settings get() {
        val scope = owner?.storageNamespace ?: return raw
        return com.yfuse.core.personal
            .PersonalScopedSettings(raw) { scope }
    }

    private companion object {
        const val KEY = "search.recent"

        /** Newline, not space: search terms routinely contain spaces. */
        const val SEPARATOR = "\n"

        const val LIMIT = 8
    }

    fun load(): List<String> =
        settings
            .getStringOrNull(KEY)
            ?.split(SEPARATOR)
            ?.filter { it.isNotBlank() }
            .orEmpty()

    /** Moves [term] to the front, de-duplicated and capped at [LIMIT]. */
    fun remember(term: String): List<String> {
        val trimmed = term.trim()
        if (trimmed.isEmpty()) return load()
        val updated = (listOf(trimmed) + load().filterNot { it == trimmed }).take(LIMIT)
        settings.putString(KEY, updated.joinToString(SEPARATOR))
        return updated
    }

    /** A late server response must not put another profile's query into the current history. */
    internal fun rememberIfCurrent(
        term: String,
        expectedNamespace: String?,
    ): List<String>? =
        synchronized(owner?.coordinationLock ?: this) {
            if (namespace?.value == expectedNamespace) remember(term) else null
        }

    fun remove(term: String): List<String> {
        val updated = load().filterNot { it == term }
        settings.putString(KEY, updated.joinToString(SEPARATOR))
        return updated
    }

    fun clear(): List<String> {
        settings.remove(KEY)
        return emptyList()
    }
}
