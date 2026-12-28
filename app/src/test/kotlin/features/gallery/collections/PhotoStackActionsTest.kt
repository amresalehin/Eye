package com.amresalehin.emre.gallery.collections

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emre.ai.embeddings.QuantizedVector
import com.amresalehin.emre.ai.embeddings.SemanticVectorMath
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.preferences.PreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhotoStackActionsTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private fun photo(id: Long, timeMillis: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = timeMillis / 1000L,
        dateTakenMillis = timeMillis,
        sizeBytes = 2_000_000L + id,
        width = 4000,
        height = 3000,
        relativePath = "DCIM/Camera/",
        isVideo = false
    )

    private fun embedding(vararg values: Float): QuantizedVector =
        SemanticVectorMath.quantizeInt8(SemanticVectorMath.l2Normalize(values))

    @Test
    fun `planKeepBestShot keeps selected top pick and bins all other photos without keeping duplicates`() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 1_000L)
        val c = photo(3, t0 + 2_000L)
        val d = photo(4, t0 + 3_000L)
        val stack = PhotoStack(id = "stack_1", topPick = a, items = listOf(a, b, c, d))

        val plan = PhotoStackActionPlanner.planKeepBestShot(stack, a.uri)
        assertNotNull(plan)
        assertEquals(a.uri, plan!!.keptItem.uri)
        assertEquals(3, plan.binCount)
        assertEquals(setOf(b.uri, c.uri, d.uri), plan.urisToBin)
        assertFalse("Kept shot must never be in bin set", a.uri in plan.urisToBin)
    }

    @Test
    fun `planKeepBestShot allows keeping a non-top-pick shot and bins the old top pick`() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 1_000L)
        val c = photo(3, t0 + 2_000L)
        val stack = PhotoStack(id = "stack_2", topPick = a, items = listOf(a, b, c))

        val plan = PhotoStackActionPlanner.planKeepBestShot(stack, b.uri)
        assertNotNull(plan)
        assertEquals(b.uri, plan!!.keptItem.uri)
        assertEquals(setOf(a.uri, c.uri), plan.urisToBin)
        assertEquals(listOf(a, c), plan.itemsToBin)
        assertFalse(b.uri in plan.urisToBin)
    }

    @Test
    fun `planKeepBestShot falls back to topPick on unknown uri and returns null for singleton stack`() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 1_000L)
        val twoStack = PhotoStack(id = "stack_3", topPick = a, items = listOf(a, b))

        val fallbackPlan = PhotoStackActionPlanner.planKeepBestShot(twoStack, "content://missing/999")
        assertNotNull(fallbackPlan)
        assertEquals(a.uri, fallbackPlan!!.keptItem.uri)
        assertEquals(setOf(b.uri), fallbackPlan.urisToBin)

        val singleton = PhotoStack(id = "stack_single", topPick = a, items = listOf(a))
        assertNull(PhotoStackActionPlanner.planKeepBestShot(singleton, a.uri))
    }

    @Test
    fun `planKeepBestShot deduplicates repeated member URIs`() {
        val t0 = 1_700_000_000_000L
        val a = photo(1, t0)
        val b = photo(2, t0 + 1_000L)
        val stack = PhotoStack(id = "stack_dup", topPick = a, items = listOf(a, b, b))

        val plan = PhotoStackActionPlanner.planKeepBestShot(stack, a.uri)
        assertNotNull(plan)
        assertEquals(1, plan!!.binCount)
        assertEquals(setOf(b.uri), plan.urisToBin)
    }

    @Test
    fun `multi-photo keep best shot bins others, dissolves stack, and restores cleanly on Undo`() = runBlocking {
        val t0 = 1_700_000_000_000L
        val a = photo(101, t0)
        val b = photo(102, t0 + 1_000L)
        val c = photo(103, t0 + 2_000L)
        val d = photo(104, t0 + 3_000L)
        val allPhotos = listOf(a, b, c, d)
        val vec = embedding(0.92f, 0.35f, 0.15f, 0.05f)
        val signals = PhotoStackVisualSignals(
            embeddings = allPhotos.associate { it.uri to vec }
        )

        val prefs = PreferencesRepository.getInstance(context)
        prefs.setInBinBatch(allPhotos.map { it.uri }.toSet(), false)

        val initialProjection = PhotoStackEngine.project(allPhotos, visualSignals = signals)
        assertEquals(1, initialProjection.stackByTopUri.size)
        val stack = initialProjection.stackByMemberUri[a.uri]!!
        assertEquals(4, stack.count)

        // User chooses photo B as the best shot and bins the other 3 at once
        val plan = PhotoStackActionPlanner.planKeepBestShot(stack, b.uri)!!
        assertEquals(b.uri, plan.keptItem.uri)
        assertEquals(setOf(a.uri, c.uri, d.uri), plan.urisToBin)

        prefs.setInBinBatch(plan.urisToBin, true)
        val inBinAfter = prefs.inBin.first()
        assertTrue(plan.urisToBin.all { it in inBinAfter })
        assertFalse(b.uri in inBinAfter)

        // Re-project remaining non-binned photos: stack dissolves and only B remains
        val remaining = allPhotos.filterNot { it.uri in inBinAfter }
        val afterBinProjection = PhotoStackEngine.project(remaining, visualSignals = signals)
        assertEquals(listOf(b.uri), afterBinProjection.displayMedia.map { it.uri })
        assertTrue(afterBinProjection.stackByTopUri.isEmpty())
        assertNull(PhotoStackActionPlanner.resolveLiveStack(afterBinProjection, stack.id, b.uri))

        // Simulate Undo: restore all 3 binned photos at once
        prefs.setInBinBatch(plan.urisToBin, false)
        val inBinAfterUndo = prefs.inBin.first()
        assertTrue(plan.urisToBin.none { it in inBinAfterUndo })

        val restoredProjection = PhotoStackEngine.project(
            allPhotos.filterNot { it.uri in inBinAfterUndo },
            visualSignals = signals
        )
        val restoredStack = PhotoStackActionPlanner.resolveLiveStack(restoredProjection, stack.id, b.uri)
        assertNotNull(restoredStack)
        assertEquals(4, restoredStack!!.count)
    }

    @Test
    fun `resolveLiveStack tracks top pick changes and dismisses after unstack`() = runBlocking {
        val t0 = 1_700_000_000_000L
        val a = photo(201, t0)
        val b = photo(202, t0 + 1_000L)
        val c = photo(203, t0 + 2_000L)
        val allPhotos = listOf(a, b, c)
        val vec = embedding(0.95f, 0.25f, 0.10f, 0.05f)
        val signals = PhotoStackVisualSignals(
            embeddings = allPhotos.associate { it.uri to vec }
        )

        val prefs = PreferencesRepository.getInstance(context)
        val initial = PhotoStackEngine.project(allPhotos, visualSignals = signals)
        val stack = initial.stackByMemberUri[a.uri]!!

        // Set C as top pick
        prefs.setPhotoStackTopPick(stack.id, c.uri)
        val topPicks = prefs.stackTopPicks.first()
        val afterTopPick = PhotoStackEngine.project(
            sortedMedia = allPhotos,
            customTopPicks = topPicks,
            visualSignals = signals
        )
        val liveAfterTopPick = PhotoStackActionPlanner.resolveLiveStack(afterTopPick, stack.id, a.uri)
        assertNotNull(liveAfterTopPick)
        assertEquals(c.uri, liveAfterTopPick!!.topPick.uri)

        // Unstack
        prefs.unstackPhotoStack(stack.id)
        val unstackedIds = prefs.unstackedStackIds.first()
        val afterUnstack = PhotoStackEngine.project(
            sortedMedia = allPhotos,
            unstackedIds = unstackedIds,
            customTopPicks = topPicks,
            visualSignals = signals
        )
        assertNull(PhotoStackActionPlanner.resolveLiveStack(afterUnstack, stack.id, a.uri))
        assertEquals(3, afterUnstack.displayMedia.size)
    }
}
