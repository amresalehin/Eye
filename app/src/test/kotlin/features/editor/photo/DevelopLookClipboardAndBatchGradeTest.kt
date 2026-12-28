package com.amresalehin.emre.imagestudio.develop

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.gallery.collections.GalleryBatchGradeHelper
import com.amresalehin.emre.imagestudio.OutputImageFormat
import com.amresalehin.emre.imagestudio.ResizeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DevelopLookClipboardAndBatchGradeTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        EmreDevelopRecipeClipboard.clear()
        EmreDevelopRecipeClipboard.saveToPrefs(context)
    }

    @Test
    fun activeCopyGroups_detectsOnlyModifiedSections() {
        val identity = EmreDevelopSettings()
        assertTrue(identity.activeCopyGroups().isEmpty())

        val graded = EmreDevelopSettings(
            light = LightSettings(exposure = 0.65f, contrast = 18f),
            color = ColorSettings(vibrance = 22f),
            lut = DevelopLutSettings(uri = "content://luts/film.cube", name = "film.cube", intensity = 75f),
            grain = GrainSettings(amount = 30f)
        )
        val active = graded.activeCopyGroups()
        assertEquals(
            setOf(
                DevelopCopyGroup.LIGHT,
                DevelopCopyGroup.COLOR,
                DevelopCopyGroup.EFFECTS,
                DevelopCopyGroup.LUT
            ),
            active
        )
    }

    @Test
    fun mergeFrom_copiesOnlySelectedGroupsAndPreservesOthers() {
        val target = EmreDevelopSettings(
            light = LightSettings(exposure = -0.5f),
            detail = DetailSettings(sharpenAmount = 40f)
        )
        val source = EmreDevelopSettings(
            light = LightSettings(exposure = 1.2f, shadows = 35f),
            color = ColorSettings(saturation = -20f),
            lut = DevelopLutSettings(uri = "content://luts/kodak.cube", name = "kodak.cube", intensity = 90f),
            detail = DetailSettings(sharpenAmount = 10f)
        )

        val merged = target.mergeFrom(source, setOf(DevelopCopyGroup.COLOR, DevelopCopyGroup.LUT))

        // Unselected groups preserved from target
        assertEquals(-0.5f, merged.light.exposure, 1e-4f)
        assertEquals(40f, merged.detail.sharpenAmount, 1e-4f)

        // Selected groups merged from source
        assertEquals(-20f, merged.color.saturation, 1e-4f)
        assertEquals("content://luts/kodak.cube", merged.lut.uri)
        assertEquals(90f, merged.lut.intensity, 1e-4f)
    }

    @Test
    fun clipboard_persistsAndRestoresAcrossPrefs() {
        val look = EmreDevelopSettings(
            treatment = DevelopTreatment.BLACK_AND_WHITE,
            light = LightSettings(contrast = 32f),
            grain = GrainSettings(amount = 45f)
        )
        EmreDevelopRecipeClipboard.copy(
            settings = look,
            sourceName = "IMG_2026.jpg"
        )
        EmreDevelopRecipeClipboard.saveToPrefs(context)

        // Simulate fresh process by clearing in-memory state
        EmreDevelopRecipeClipboard.clear()
        assertFalse(EmreDevelopRecipeClipboard.hasRecipe)

        val restored = EmreDevelopRecipeClipboard.loadFromPrefs(context)
        assertNotNull(restored)
        assertTrue(EmreDevelopRecipeClipboard.hasRecipe)
        assertEquals("IMG_2026.jpg", EmreDevelopRecipeClipboard.copiedSourceName)
        assertEquals(DevelopTreatment.BLACK_AND_WHITE, restored!!.treatment)
        assertEquals(32f, restored.light.contrast, 0.01f)
        assertEquals(45f, restored.grain.amount, 0.01f)
        assertTrue(DevelopCopyGroup.LIGHT in EmreDevelopRecipeClipboard.copiedGroups)
        assertTrue(DevelopCopyGroup.COLOR in EmreDevelopRecipeClipboard.copiedGroups)
        assertTrue(DevelopCopyGroup.EFFECTS in EmreDevelopRecipeClipboard.copiedGroups)
    }

    @Test
    fun batchGradeHelper_buildsFilteredSnapshotAndResizeOptions() {
        val fullLook = EmreDevelopSettings(
            light = LightSettings(exposure = 0.8f),
            color = ColorSettings(vibrance = 30f),
            grain = GrainSettings(amount = 25f)
        )
        val snap = GalleryBatchGradeHelper.buildBatchSnapshot(
            recipe = fullLook,
            selectedGroups = setOf(DevelopCopyGroup.COLOR)
        )
        assertEquals(0f, snap.develop.light.exposure, 1e-4f)
        assertEquals(30f, snap.develop.color.vibrance, 1e-4f)
        assertEquals(0f, snap.develop.grain.amount, 1e-4f)

        val desc = GalleryBatchGradeHelper.describeActiveGroups(
            setOf(DevelopCopyGroup.LUT, DevelopCopyGroup.LIGHT)
        )
        assertEquals("Light · Custom LUT", desc)

        val opts = GalleryBatchGradeHelper.defaultResizeOptions(OutputImageFormat.WEBP_LOSSY, 88)
        assertEquals(ResizeMode.KEEP_SIZE, opts.mode)
        assertEquals(OutputImageFormat.WEBP_LOSSY, opts.format)
        assertEquals(88, opts.quality)
        assertTrue(opts.preserveExif)
    }
}
