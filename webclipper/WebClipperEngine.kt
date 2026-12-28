package com.amresalehin.emregallery.pkm.webclipper

/**
 * Composed public entry point for Emre's Web Clipper & Read-It-Later engine.
 * Delegates all domain operations to focused internal modules via Kotlin interface delegation.
 */
object WebClipperEngine :
    WebClipperNetworkContract by WebClipperNetworkGuard,
    WebClipperDomExtractionContract by WebClipperDomExtractor,
    WebClipperSettingsContract by WebClipperSettingsStore,
    WebClipperRulesAndListsContract by WebClipperRulesAndListsStore,
    WebClipperMetadataContract by WebClipperMetadataMutator,
    WebClipperStorageContract by WebClipperStorageDao,
    WebClipperTrashContract by WebClipperTrashManager,
    WebClipperUrlClippingContract by WebClipperUrlClipper,
    WebClipperClipSavingContract by WebClipperClipSaver,
    WebClipperMediaBookmarkContract by WebClipperMediaBookmarkService,
    WebClipperImportExportContract by WebClipperImportExportService,
    WebClipperExternalEnrichmentContract by WebClipperExternalEnricher,
    WebClipperSearchContract by WebClipperSearchService,
    WebClipperAiPromptContract by WebClipperAiPromptParser,
    WebClipperAiEnrichmentContract by WebClipperAiEnricher {

    const val DOM_MARKDOWN_EXTRACTOR_JS: String = WebClipperDomScript.DOM_MARKDOWN_EXTRACTOR_JS

    enum class UrlSafetyCheck {
        SAFE,
        BLOCKED_UNSAFE,
        DNS_ERROR
    }

    data class AiClipEnrichment(
        val summary: String?,
        val tags: List<String>
    )

    sealed class AiEnrichmentOutcome {
        data object Success : AiEnrichmentOutcome()
        data class Failure(val reason: String) : AiEnrichmentOutcome()
    }
}
