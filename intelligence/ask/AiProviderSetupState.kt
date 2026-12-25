package com.amresalehin.emregallery.intelligence.ask

/**
 * Keeps provider creation separate from editing the currently selected provider.
 *
 * The provider list must have finished loading before the screen decides whether
 * first-time setup should be shown. An explicitly requested add form is shown
 * only when no provider is currently being edited.
 */
internal fun shouldShowNewAiProviderForm(
    providersLoaded: Boolean,
    configuredProviderCount: Int,
    isAddingProvider: Boolean,
    editingProviderId: String?
): Boolean = providersLoaded &&
    editingProviderId == null &&
    (isAddingProvider || configuredProviderCount == 0)
