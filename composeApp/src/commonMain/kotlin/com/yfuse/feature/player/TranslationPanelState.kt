package com.yfuse.feature.player

enum class TranslationMode(
    val label: String,
) {
    Following("边看边译"),
    Whole("翻译整片"),
}

enum class TranslationDisplay(
    val label: String,
) {
    Bilingual("双语"),
    Translated("译文"),
    Original("原文"),
}

enum class SubtitleExport(
    val label: String,
    val suffix: String,
) {
    Translation("纯译文", "translated"),
    Bilingual("双语", "bilingual"),
    Source("原文", "original"),
}

data class TranslationOption(
    val index: Int,
    val label: String,
    val selected: Boolean,
)

data class TranslationPanelState(
    val glossary: String = "",
    val limit: String = "",
    val remaining: Int = 0,
    val sent: Int = 0,
    val sources: List<TranslationOption> = emptyList(),
    val source: String? = null,
    val target: String = "",
    val model: String = "",
    val mode: TranslationMode = TranslationMode.Following,
    val display: TranslationDisplay = TranslationDisplay.Bilingual,
    val reverse: Boolean = false,
    val running: Boolean = false,
    val exporting: Boolean = false,
    val visible: Boolean = false,
    val ready: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val message: String? = null,
) {
    val complete: Boolean get() = total > 0 && completed == total
}

data class TranslationPanelActions(
    val onGlossary: (String) -> Unit = {},
    val onLimit: (String) -> Unit = {},
    val onSource: (Int) -> Unit = {},
    val onOnline: (String) -> Unit = {},
    val onFile: () -> Unit = {},
    val onDisplay: (TranslationDisplay) -> Unit = {},
    val onReverse: () -> Unit = {},
    val onMode: (TranslationMode) -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onHide: () -> Unit = {},
    val onExport: (SubtitleExport) -> Unit = {},
    val onClear: () -> Unit = {},
)
