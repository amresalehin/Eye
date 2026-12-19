package com.amresalehin.emregallery.capcraft

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Composable
import io.github.artcraftandroid.capcraft.CapCraftProjectInfo
import io.github.artcraftandroid.capcraft.CapCraftRuntime
import io.github.artcraftandroid.capcraft.CapCraftTimelineEditorScreen

/**
 * Active platform bridge wired to the build-time bundled native video editing engine.
 */
object CapCraftPlatformBridge {
    const val isBundled: Boolean = true

    fun onTrimMemory(level: Int) {
        CapCraftRuntime.onTrimMemory(level)
    }

    suspend fun ensureReady(application: Application): Result<Unit> =
        CapCraftRuntime.ensureReady(application)

    suspend fun listProjects(): Result<List<VideoProjectSummary>> = runCatching {
        CapCraftRuntime.listProjects().map { it.toSummary() }
    }

    suspend fun createProject(name: String): Result<VideoProjectSummary> = runCatching {
        CapCraftRuntime.createProject(name = name, width = 1080, height = 1920, fps = 30).toSummary()
    }

    suspend fun renameProject(path: String, name: String): Result<VideoProjectSummary> = runCatching {
        CapCraftRuntime.renameProject(path, name).toSummary()
    }

    suspend fun duplicateProject(path: String, name: String): Result<VideoProjectSummary> = runCatching {
        CapCraftRuntime.duplicateProject(path, name).toSummary()
    }

    suspend fun trashProject(path: String): Result<Unit> = runCatching {
        CapCraftRuntime.trashProject(path)
    }

    @Composable
    fun EmbeddedTimelineEditor(
        projectPath: String,
        incomingUris: List<Uri>,
        initialTool: String?,
        darkTheme: Boolean,
        onClose: () -> Unit,
    ) {
        CapCraftTimelineEditorScreen(
            projectPath = projectPath,
            incomingUris = incomingUris,
            initialTool = initialTool,
            darkTheme = darkTheme,
            onClose = onClose,
        )
    }

    private fun CapCraftProjectInfo.toSummary(): VideoProjectSummary = VideoProjectSummary(
        path = path,
        name = name,
        width = width,
        height = height,
        durationUs = durationUs,
        modifiedMs = modifiedMs,
        sizeBytes = sizeBytes,
        coverPath = coverPath,
    )
}
