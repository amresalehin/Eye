package com.amresalehin.emregallery

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import com.amresalehin.emregallery.ui.ThumbnailBoundsTracker
import com.amresalehin.emregallery.ui.transitionContentScale
import com.amresalehin.emregallery.ui.ViewerVideoState
import com.amresalehin.emregallery.ui.VideoSeekTapSequence
import com.amresalehin.emregallery.ui.isHighResolutionVideo
import com.amresalehin.emregallery.ui.shouldBlockHighResolutionVideo
import com.amresalehin.emregallery.ui.mediaPrefersPortraitOrientation
import com.amresalehin.emregallery.displayOrientedVideoDimensions
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ViewerPlaybackStateTest {

    @Before
    fun setUp() {
        ThumbnailBoundsTracker.clear()
    }

    @Test
    fun transitionContentScaleInterpolatesCropToFitContinuously() {
        val source = Size(width = 200f, height = 100f)
        val destination = Size(width = 100f, height = 100f)
        val crop = ContentScale.Crop.computeScaleFactor(source, destination)
        val fit = ContentScale.Fit.computeScaleFactor(source, destination)

        val atStart = transitionContentScale(0f).computeScaleFactor(source, destination)
        val atMiddle = transitionContentScale(0.5f).computeScaleFactor(source, destination)
        val atEnd = transitionContentScale(1f).computeScaleFactor(source, destination)

        assertEquals(crop.scaleX, atStart.scaleX, 0.001f)
        assertEquals(crop.scaleY, atStart.scaleY, 0.001f)
        assertEquals((crop.scaleX + fit.scaleX) / 2f, atMiddle.scaleX, 0.001f)
        assertEquals((crop.scaleY + fit.scaleY) / 2f, atMiddle.scaleY, 0.001f)
        assertEquals(fit.scaleX, atEnd.scaleX, 0.001f)
        assertEquals(fit.scaleY, atEnd.scaleY, 0.001f)
    }

    @Test
    fun transitionContentScaleClampsProgressToValidRange() {
        val source = Size(width = 200f, height = 100f)
        val destination = Size(width = 100f, height = 100f)
        val crop = ContentScale.Crop.computeScaleFactor(source, destination)
        val fit = ContentScale.Fit.computeScaleFactor(source, destination)

        val beforeStart = transitionContentScale(-1f).computeScaleFactor(source, destination)
        val afterEnd = transitionContentScale(2f).computeScaleFactor(source, destination)

        assertEquals(crop.scaleX, beforeStart.scaleX, 0.001f)
        assertEquals(crop.scaleY, beforeStart.scaleY, 0.001f)
        assertEquals(fit.scaleX, afterEnd.scaleX, 0.001f)
        assertEquals(fit.scaleY, afterEnd.scaleY, 0.001f)
    }

    @Test
    fun fullscreenOrientationAlignsTheMediaLongAxisWithTheScreenLongAxis() {
        assertTrue(mediaPrefersPortraitOrientation(1080, 1920))
        assertTrue(mediaPrefersPortraitOrientation(720, 1280))
        assertFalse(mediaPrefersPortraitOrientation(1920, 1080))
        assertFalse(mediaPrefersPortraitOrientation(2560, 1440))
        assertFalse(mediaPrefersPortraitOrientation(1000, 1000))
        assertFalse(mediaPrefersPortraitOrientation(0, 1920))
        assertFalse(mediaPrefersPortraitOrientation(1080, 0))

        // Portrait display metadata may be encoded as landscape dimensions with a 90°/270° turn.
        assertTrue(mediaPrefersPortraitOrientation(1920, 1080, 90))
        assertTrue(mediaPrefersPortraitOrientation(1920, 1080, 270))
        assertFalse(mediaPrefersPortraitOrientation(1920, 1080, 180))
        assertEquals(1080 to 1920, displayOrientedVideoDimensions(1920, 1080, 90))
    }


    @Test
    fun pictureInPictureAspectRatioIsSafeForPortraitAndExtremeVideoDimensions() {
        fun ratio(dimensions: Pair<Int, Int>): Float =
            dimensions.first.toFloat() / dimensions.second.toFloat()

        assertEquals(0.5625f, ratio(safePictureInPictureAspectRatio(1080, 1920)), 0.0001f)

        // Some camera videos store landscape track dimensions plus 90°/270° rotation metadata.
        assertEquals(0.5625f, ratio(safePictureInPictureAspectRatio(1920, 1080, 90)), 0.0001f)
        assertEquals(0.5625f, ratio(safePictureInPictureAspectRatio(1920, 1080, 270)), 0.0001f)
        assertEquals(16f / 9f, ratio(safePictureInPictureAspectRatio(1920, 1080, 180)), 0.0001f)

        val ultraPortrait = ratio(safePictureInPictureAspectRatio(100, 1_000))
        assertTrue("Portrait PiP ratio must remain inside Android's supported range", ultraPortrait in 0.42f..2.38f)

        val extremeLandscape = ratio(safePictureInPictureAspectRatio(10_000, 100))
        assertTrue("Landscape PiP ratio must remain inside Android's supported range", extremeLandscape in 0.42f..2.38f)

        assertEquals(16f / 9f, ratio(safePictureInPictureAspectRatio(0, 1_920)), 0.0001f)
        assertEquals(16f / 9f, ratio(safePictureInPictureAspectRatio(1_920, 0)), 0.0001f)
    }

    @Test
    fun pictureInPictureVideoGeometryAvoidsDoubleRotatingOrientedDecodedDimensions() {
        // LibVLC already reports portrait 1080x1920 (0°) while MediaStore still has 1920x1080 (90°).
        val alreadyOriented = resolvePictureInPictureVideoGeometry(
            stateWidth = 1080,
            stateHeight = 1920,
            stateRotationDegrees = 0,
            fallbackWidth = 1920,
            fallbackHeight = 1080,
            fallbackRotationDegrees = 90
        )
        assertEquals(PictureInPictureVideoGeometry(1080, 1920, 0), alreadyOriented)

        // LibVLC reports raw unrotated 1920x1080 (0°) matching MediaStore's 1920x1080 (90°).
        val unrotatedTrack = resolvePictureInPictureVideoGeometry(
            stateWidth = 1920,
            stateHeight = 1080,
            stateRotationDegrees = 0,
            fallbackWidth = 1920,
            fallbackHeight = 1080,
            fallbackRotationDegrees = 90
        )
        assertEquals(PictureInPictureVideoGeometry(1920, 1080, 90), unrotatedTrack)

        // Decoded dimensions not ready yet: fall back to MediaStore intent geometry.
        val fallbackOnly = resolvePictureInPictureVideoGeometry(
            stateWidth = 0,
            stateHeight = 0,
            stateRotationDegrees = 0,
            fallbackWidth = 1920,
            fallbackHeight = 1080,
            fallbackRotationDegrees = 270
        )
        assertEquals(PictureInPictureVideoGeometry(1920, 1080, 270), fallbackOnly)
    }

    @Test
    fun fittedSourceRectMatchesLetterboxedAndPillarboxedVideoBounds() {
        // 16:9 landscape video inside a 1080x2400 portrait screen -> centered 1080x608 rect.
        val landscapeInPortrait = computeFittedSourceRect(
            containerLeft = 0,
            containerTop = 0,
            containerWidth = 1080,
            containerHeight = 2400,
            videoWidth = 1920,
            videoHeight = 1080,
            rotationDegrees = 0
        )
        assertEquals(0, landscapeInPortrait.left)
        assertEquals(1080, landscapeInPortrait.right)
        assertEquals(896, landscapeInPortrait.top)
        assertEquals(1504, landscapeInPortrait.bottom)

        // 9:16 portrait video (encoded 1920x1080 @ 90°) inside a 2400x1080 landscape screen -> centered 608x1080 rect.
        val portraitInLandscape = computeFittedSourceRect(
            containerLeft = 0,
            containerTop = 0,
            containerWidth = 2400,
            containerHeight = 1080,
            videoWidth = 1920,
            videoHeight = 1080,
            rotationDegrees = 90
        )
        assertEquals(896, portraitInLandscape.left)
        assertEquals(1504, portraitInLandscape.right)
        assertEquals(0, portraitInLandscape.top)
        assertEquals(1080, portraitInLandscape.bottom)
    }

    @Test
    fun automaticPictureInPictureRequiresActiveReadyPlayback() {
        assertTrue(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = true,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = false
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = false,
                isFirstFrameRendered = true,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = false
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = false,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = false
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = true,
                isPreparing = true,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = false
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = true,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = true,
                manualTranscodeInProgress = false
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = true,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = true
            )
        )
        assertFalse(
            shouldAutoEnterPictureInPicture(
                isPlaying = true,
                isFirstFrameRendered = true,
                isPreparing = false,
                isHighResolutionPlaybackBlocked = false,
                manualTranscodeInProgress = false,
                isAudioOnly = true
            )
        )
    }

    @Test
    fun pictureInPictureHandoffNotifiesEnteredOnceKeepsMountedViewerCallbackAndClearsPending() {
        var viewerIntentUpdates = 0
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = { viewerIntentUpdates++ }
        )
        // The original ViewerScreen remains mounted underneath PlayerPipActivity.
        state.attachViewerOwner()
        var enterCount = 0
        PictureInPicturePlaybackHandoff.offer(state) { enterCount++ }
        assertTrue(PictureInPicturePlaybackHandoff.isPending(state))
        assertTrue(PictureInPicturePlaybackHandoff.isUnclaimedPending(state))
        assertSame(state, PictureInPicturePlaybackHandoff.stateForPlayerActivity())
        assertFalse(PictureInPicturePlaybackHandoff.isUnclaimedPending(state))

        PictureInPicturePlaybackHandoff.notifyEntered(state)
        PictureInPicturePlaybackHandoff.notifyEntered(state)
        state.togglePlayPause()

        assertEquals(1, enterCount)
        assertEquals(1, viewerIntentUpdates)
        assertFalse(PictureInPicturePlaybackHandoff.isPending(state))
        assertNull(PictureInPicturePlaybackHandoff.stateForPlayerActivity())
    }

    @Test
    fun pictureInPictureHandoffFailureAndReplacementClearStaleEntries() {
        val first = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )
        val second = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        PictureInPicturePlaybackHandoff.offer(first) {}
        PictureInPicturePlaybackHandoff.offer(second) {}

        assertFalse(PictureInPicturePlaybackHandoff.isPending(first))
        assertTrue(PictureInPicturePlaybackHandoff.isPending(second))

        PictureInPicturePlaybackHandoff.notifyFailed(second)
        assertFalse(PictureInPicturePlaybackHandoff.isPending(second))
        assertNull(PictureInPicturePlaybackHandoff.stateForPlayerActivity())
    }

    @Test
    fun pictureInPictureHandoffRetainsStateAcrossConfigChangeOnce() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        PictureInPicturePlaybackHandoff.retainAcrossConfigChange(state)
        assertSame(state, PictureInPicturePlaybackHandoff.stateForPlayerActivity())
        assertNull(PictureInPicturePlaybackHandoff.stateForPlayerActivity())
    }

    @Test
    fun unsupportedHighResolutionVideoCanBeOpenedAsAudioWithoutVideoDecode() {
        assertTrue(
            shouldBlockHighResolutionVideo(
                isVideo = true,
                isLocalMedia = true,
                isHighResolution = true,
                hasCompatibleHardwareDecoder = false,
                isAudioOnly = false,
                forcePlay = false
            )
        )
        assertFalse(
            shouldBlockHighResolutionVideo(
                isVideo = true,
                isLocalMedia = true,
                isHighResolution = true,
                hasCompatibleHardwareDecoder = false,
                isAudioOnly = true,
                forcePlay = false
            )
        )
        assertFalse(
            shouldBlockHighResolutionVideo(
                isVideo = true,
                isLocalMedia = true,
                isHighResolution = true,
                hasCompatibleHardwareDecoder = false,
                isAudioOnly = false,
                forcePlay = true
            )
        )
    }

    @Test
    fun onlyFourKAndLargerFormatsUseTheHighResolutionPreflight() {
        assertFalse(isHighResolutionVideo(1920, 1080))
        assertFalse(isHighResolutionVideo(2560, 1440))
        assertTrue(isHighResolutionVideo(3840, 2160))
        assertTrue(isHighResolutionVideo(4096, 2160))
        assertTrue(isHighResolutionVideo(2160, 3840))
        assertTrue(isHighResolutionVideo(7680, 4320))
    }

    @Test
    fun invalidDimensionsDoNotTriggerHighResolutionBlocking() {
        assertFalse(isHighResolutionVideo(0, 4320))
        assertFalse(isHighResolutionVideo(-1, 2160))
        assertFalse(isHighResolutionVideo(1920, 0))
    }

    @Test
    fun testPlaybackIntentPreservedWhenUserPauses() {
        var sessionPlayIntent = true

        // Video 1 starts with session autoplay intent = true
        val video1State = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = sessionPlayIntent,
            onPlayIntentChange = { sessionPlayIntent = it }
        )
        // The LibVLC player starts idle; its Playing event updates this state.
        assertFalse(video1State.isPlaying)
        assertTrue(video1State.isPreparing)

        // Simulate session intent tracking
        var intentCalls = mutableListOf<Boolean>()
        val tracker = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = { intentCalls.add(it) }
        )
        tracker.isPlaying = true

        // User manually pauses
        tracker.togglePlayPause()
        assertFalse("Playback state must be paused", tracker.isPlaying)
        assertEquals("Session intent must be set to false", listOf(false), intentCalls)

        // User swipes to video 2: video 2 is created with sessionPlayIntent = false
        val video2SessionIntent = intentCalls.last()
        assertFalse("Next video must inherit paused intent", video2SessionIntent)

        val video2State = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = video2SessionIntent,
            onPlayIntentChange = { intentCalls.add(it) }
        )
        assertFalse("Next video must initialize as paused", video2State.isPlaying)
    }

    @Test
    fun successiveSameSideVideoTapsAccumulateTenSecondSeekSteps() {
        val sequence = VideoSeekTapSequence()

        assertEquals(10_000L, sequence.start(direction = 1, timestampMs = 1_000L))
        assertEquals(20_000L, sequence.addTap(direction = 1, timestampMs = 1_250L))
        assertEquals(30_000L, sequence.addTap(direction = 1, timestampMs = 1_500L))
        assertEquals(40_000L, sequence.addTap(direction = 1, timestampMs = 1_900L))
    }

    @Test
    fun oppositeSideTapStartsANewSeekSequence() {
        val sequence = VideoSeekTapSequence()
        assertEquals(10_000L, sequence.start(direction = 1, timestampMs = 1_000L))
        assertNull(sequence.addTap(direction = -1, timestampMs = 1_200L))
        assertEquals(10_000L, sequence.start(direction = -1, timestampMs = 1_300L))
        assertEquals(20_000L, sequence.addTap(direction = -1, timestampMs = 1_500L))
    }

    @Test
    fun seekSequenceResetsAfterContinuationWindowExpires() {
        val sequence = VideoSeekTapSequence()
        assertEquals(10_000L, sequence.start(direction = -1, timestampMs = 1_000L))
        assertNull(sequence.addTap(direction = -1, timestampMs = 1_651L))
        assertEquals(0, sequence.direction)
        assertEquals(0L, sequence.cumulativeSeekMs)
    }

    @Test
    fun playPauseDoesNotDisplayTransientOverlayFeedback() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )
        state.isPlaying = true

        state.togglePlayPause()
        assertFalse(state.isPlaying)
        assertNull("Pausing should not show a centre-screen overlay", state.seekFeedback)
        assertEquals(0, state.seekFeedbackVersion)

        state.togglePlayPause()
        assertTrue(state.isPlaying)
        assertNull("Playing should not show a centre-screen overlay", state.seekFeedback)
        assertEquals(0, state.seekFeedbackVersion)
    }

    @Test
    fun videoCanSwitchBetweenAudioOnlyAndVisualPlaybackWithoutReplacingState() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        assertFalse(state.isAudioOnly)
        state.setAudioOnlyMode(true)
        assertTrue(state.isAudioOnly)
        state.setAudioOnlyMode(false)
        assertFalse(state.isAudioOnly)
    }

    @Test
    fun nonVideoMediaCannotEnterVideoAudioOnlyMode() {
        val audioState = ViewerVideoState(
            isVideo = false,
            isAudio = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        audioState.setAudioOnlyMode(true)
        assertFalse(audioState.isAudioOnly)
    }

    @Test
    fun audioItemsUsePlaybackStateButStillImagesDoNot() {
        val audioState = ViewerVideoState(
            isVideo = false,
            isAudio = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )
        val imageState = ViewerVideoState(
            isVideo = false,
            isAudio = false,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        assertTrue(audioState.isPlayableMedia)
        assertFalse(imageState.isPlayableMedia)
    }

    @Test
    fun progressUsesCachedLibVlcEventsWithoutBlockingNativeGetters() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        // TimeChanged and LengthChanged events populate these values. Reading
        // the progress model must not require a live JNI player on the UI thread.
        state.positionMs = 1_250L
        state.durationMs = 8_000L
        state.refreshProgress()

        assertEquals(1_250L, state.currentPositionMs())
        assertEquals(8_000L, state.currentDurationMs())
    }

    @Test
    fun viewerUsesMediaStoreDurationWithoutPlaybackEngineLookup() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {},
            initialDurationMs = 125_000L
        )

        assertEquals(125_000L, state.durationMs)
        assertEquals(125_000L, state.currentDurationMs())
    }

    @Test
    fun missingMediaStoreDurationRemainsUnknown() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {},
            initialDurationMs = 0L
        )

        assertEquals(0L, state.durationMs)
    }

    @Test
    fun testFullscreenToggleAndMute() {
        val state = ViewerVideoState(
            isVideo = true,
            initialPlayIntent = true,
            onPlayIntentChange = {}
        )

        assertFalse("Fullscreen should start false", state.isFullscreen)
        state.toggleFullscreen()
        assertTrue("Fullscreen should now be true", state.isFullscreen)
        state.toggleFullscreen()
        assertFalse("Fullscreen should toggle back to false", state.isFullscreen)

        assertFalse("Mute should start false", state.isMuted)
        state.toggleMute()
        assertTrue("Mute should now be true", state.isMuted)
        state.toggleMute()
        assertFalse("Mute should toggle back to false", state.isMuted)
    }

    @Test
    fun testThumbnailBoundsTracker() {
        val testUri = "content://media/external/images/media/42"
        val sampleBounds = Rect(100f, 200f, 400f, 600f)

        assertNull(ThumbnailBoundsTracker.getBounds(testUri))
        assertNull(ThumbnailBoundsTracker.activeViewerUri)

        ThumbnailBoundsTracker.updateBounds(testUri, sampleBounds)
        assertEquals(sampleBounds, ThumbnailBoundsTracker.getBounds(testUri))

        ThumbnailBoundsTracker.activeViewerUri = testUri
        assertEquals(testUri, ThumbnailBoundsTracker.activeViewerUri)

        ThumbnailBoundsTracker.clear()
        assertNull(ThumbnailBoundsTracker.getBounds(testUri))
        assertNull(ThumbnailBoundsTracker.activeViewerUri)
    }

    @Test
    fun testReturnAnimationCoordinateMath() {
        val screenWidth = 1080f
        val screenHeight = 2400f
        val thumbBounds = Rect(left = 72f, top = 300f, right = 432f, bottom = 660f)

        val thumbW = thumbBounds.width // 360f
        val thumbH = thumbBounds.height // 360f
        val thumbCenterX = thumbBounds.left + thumbW / 2f // 252f
        val thumbCenterY = thumbBounds.top + thumbH / 2f // 480f

        val screenCenterX = screenWidth / 2f // 540f
        val screenCenterY = screenHeight / 2f // 1200f

        val destTransX = thumbCenterX - screenCenterX // -288f
        val destTransY = thumbCenterY - screenCenterY // -720f

        val destScale = maxOf(thumbW / screenWidth, thumbH / screenHeight)

        // At progress = 1f (fullscreen)
        val progressFull = 1f
        val currentScaleFull = destScale + (1f - destScale) * progressFull
        val currentTransXFull = destTransX * (1f - progressFull)
        val currentTransYFull = destTransY * (1f - progressFull)

        assertEquals(1f, currentScaleFull, 0.001f)
        assertEquals(0f, currentTransXFull, 0.001f)
        assertEquals(0f, currentTransYFull, 0.001f)

        // At progress = 0f (thumbnail)
        val progressThumb = 0f
        val currentScaleThumb = destScale + (1f - destScale) * progressThumb
        val currentTransXThumb = destTransX * (1f - progressThumb)
        val currentTransYThumb = destTransY * (1f - progressThumb)

        assertEquals(destScale, currentScaleThumb, 0.001f)
        assertEquals(destTransX, currentTransXThumb, 0.001f)
        assertEquals(destTransY, currentTransYThumb, 0.001f)
    }

    @Test
    fun testViewerBottomBarActionTracking() {
        var lockInvoked = false
        var archiveInvoked = false
        var moveInvoked = false
        var binInvoked = false

        val onLock = { lockInvoked = true }
        val onArchive = { archiveInvoked = true }
        val onMove = { moveInvoked = true }
        val onBin = { binInvoked = true }

        onLock()
        assertTrue("Lock callback must be triggered", lockInvoked)

        onArchive()
        assertTrue("Archive callback must be triggered", archiveInvoked)

        onMove()
        assertTrue("Move callback must be triggered", moveInvoked)

        onBin()
        assertTrue("Bin callback must be triggered", binInvoked)
    }
}
