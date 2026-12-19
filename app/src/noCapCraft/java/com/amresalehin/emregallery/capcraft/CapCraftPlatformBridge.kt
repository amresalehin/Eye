package com.amresalehin.emregallery.capcraft

import android.app.Application
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Fallback platform bridge used when -PenableCapCraft=false (for fast JVM unit tests).
 */
object CapCraftPlatformBridge {
    const val isBundled: Boolean = false

    fun onTrimMemory(@Suppress("UNUSED_PARAMETER") level: Int) = Unit

    suspend fun ensureReady(@Suppress("UNUSED_PARAMETER") application: Application): Result<Unit> =
        Result.failure(IllegalStateException("Video Editor native engine is not included in this build."))

    suspend fun listProjects(): Result<List<VideoProjectSummary>> = Result.success(emptyList())

    suspend fun createProject(@Suppress("UNUSED_PARAMETER") name: String): Result<VideoProjectSummary> =
        Result.failure(IllegalStateException("Video Editor native engine is not included in this build."))

    suspend fun renameProject(
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") name: String,
    ): Result<VideoProjectSummary> =
        Result.failure(IllegalStateException("Video Editor native engine is not included in this build."))

    suspend fun duplicateProject(
        @Suppress("UNUSED_PARAMETER") path: String,
        @Suppress("UNUSED_PARAMETER") name: String,
    ): Result<VideoProjectSummary> =
        Result.failure(IllegalStateException("Video Editor native engine is not included in this build."))

    suspend fun trashProject(@Suppress("UNUSED_PARAMETER") path: String): Result<Unit> =
        Result.failure(IllegalStateException("Video Editor native engine is not included in this build."))

    @Composable
    fun EmbeddedTimelineEditor(
        @Suppress("UNUSED_PARAMETER") projectPath: String,
        @Suppress("UNUSED_PARAMETER") incomingUris: List<Uri>,
        @Suppress("UNUSED_PARAMETER") initialTool: String?,
        @Suppress("UNUSED_PARAMETER") darkTheme: Boolean,
        onClose: () -> Unit,
    ) {
        BackHandler(onBack = onClose)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Text(
                    text = "Video Editor is not bundled in this build.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Button(onClick = onClose) {
                    Text("Back")
                }
            }
        }
    }
}
