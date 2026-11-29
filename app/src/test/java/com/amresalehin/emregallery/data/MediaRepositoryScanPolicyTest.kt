package com.amresalehin.emregallery.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRepositoryScanPolicyTest {

    @Test
    fun validGenerationCheckpointUsesIncrementalScanByDefault() {
        assertFalse(
            shouldRunFullMediaSync(
                forceFullRescan = false,
                supportsGenerations = true,
                generationAtStart = 120L,
                previousVersion = "version-1",
                currentVersion = "version-1",
                previousPermissionScope = "full-access",
                currentPermissionScope = "full-access",
                partialVisualAccess = false
            )
        )
    }

    @Test
    fun explicitRelaunchRescanOverridesValidGenerationCheckpoint() {
        assertTrue(
            shouldRunFullMediaSync(
                forceFullRescan = true,
                supportsGenerations = true,
                generationAtStart = 120L,
                previousVersion = "version-1",
                currentVersion = "version-1",
                previousPermissionScope = "full-access",
                currentPermissionScope = "full-access",
                partialVisualAccess = false
            )
        )
    }

    @Test
    fun invalidOrChangedSyncStateStillRequiresFullScan() {
        assertTrue(
            shouldRunFullMediaSync(
                forceFullRescan = false,
                supportsGenerations = true,
                generationAtStart = 120L,
                previousVersion = "version-1",
                currentVersion = "version-2",
                previousPermissionScope = "full-access",
                currentPermissionScope = "full-access",
                partialVisualAccess = false
            )
        )
        assertTrue(
            shouldRunFullMediaSync(
                forceFullRescan = false,
                supportsGenerations = true,
                generationAtStart = 120L,
                previousVersion = "version-1",
                currentVersion = "version-1",
                previousPermissionScope = "full-access",
                currentPermissionScope = "partial-access",
                partialVisualAccess = false
            )
        )
        assertTrue(
            shouldRunFullMediaSync(
                forceFullRescan = false,
                supportsGenerations = false,
                generationAtStart = -1L,
                previousVersion = "version-1",
                currentVersion = "version-1",
                previousPermissionScope = "full-access",
                currentPermissionScope = "full-access",
                partialVisualAccess = false
            )
        )
    }
}
