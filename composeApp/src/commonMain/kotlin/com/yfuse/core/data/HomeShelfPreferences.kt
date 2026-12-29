package com.yfuse.core.data

import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where [HomeShelfLayout] is kept between launches. */
class HomeShelfPreferences(
    private val settings: Settings,
) {
    private companion object {
        const val KEY_ORDER = "home.shelves.order"
        const val KEY_HIDDEN = "home.shelves.hidden"

        /** Ids are ASCII plus a shelf's title, which never holds a line break. */
        const val SEPARATOR = "\n"
    }

    private val _layout = MutableStateFlow(read())
    val layout: StateFlow<HomeShelfLayout> = _layout.asStateFlow()

    fun update(layout: HomeShelfLayout) {
        settings.putString(KEY_ORDER, layout.order.joinToString(SEPARATOR))
        settings.putString(KEY_HIDDEN, layout.hidden.joinToString(SEPARATOR))
        _layout.value = layout
    }

    /** Back to the page's own order with every shelf showing. */
    fun reset() {
        settings.remove(KEY_ORDER)
        settings.remove(KEY_HIDDEN)
        _layout.value = HomeShelfLayout()
    }

    private fun read(): HomeShelfLayout = HomeShelfLayout(order = list(KEY_ORDER), hidden = list(KEY_HIDDEN).toSet())

    private fun list(key: String): List<String> =
        settings
            .getStringOrNull(key)
            ?.split(SEPARATOR)
            ?.filter { it.isNotBlank() }
            .orEmpty()
}
