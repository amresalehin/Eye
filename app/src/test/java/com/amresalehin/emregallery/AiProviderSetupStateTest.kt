package com.amresalehin.emregallery

import com.amresalehin.emregallery.ui.shouldShowNewAiProviderForm
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProviderSetupStateTest {

    @Test
    fun firstTimeSetupWaitsUntilProvidersAreLoaded() {
        assertFalse(
            shouldShowNewAiProviderForm(
                providersLoaded = false,
                configuredProviderCount = 0,
                isAddingProvider = false,
                editingProviderId = null
            )
        )
    }

    @Test
    fun emptyProviderListShowsBlankSetupForm() {
        assertTrue(
            shouldShowNewAiProviderForm(
                providersLoaded = true,
                configuredProviderCount = 0,
                isAddingProvider = false,
                editingProviderId = null
            )
        )
    }

    @Test
    fun existingConfiguredProviderDoesNotOpenAddFormAutomatically() {
        assertFalse(
            shouldShowNewAiProviderForm(
                providersLoaded = true,
                configuredProviderCount = 1,
                isAddingProvider = false,
                editingProviderId = null
            )
        )
    }

    @Test
    fun explicitAddOpensFormWithoutReplacingExistingProvider() {
        assertTrue(
            shouldShowNewAiProviderForm(
                providersLoaded = true,
                configuredProviderCount = 2,
                isAddingProvider = true,
                editingProviderId = null
            )
        )
    }

    @Test
    fun editingProviderHidesSeparateNewProviderForm() {
        assertFalse(
            shouldShowNewAiProviderForm(
                providersLoaded = true,
                configuredProviderCount = 1,
                isAddingProvider = true,
                editingProviderId = "provider-1"
            )
        )
    }
}
