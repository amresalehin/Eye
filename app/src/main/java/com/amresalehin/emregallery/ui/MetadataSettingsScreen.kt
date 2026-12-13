package com.amresalehin.emregallery.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.metadata.MetadataWriteMode
import com.amresalehin.emregallery.metadata.SidecarSyncManager
import com.amresalehin.emregallery.metadata.UnifiedMetadataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MetadataSettingsScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var writeMode by remember { mutableStateOf(SidecarSyncManager.getDefaultWriteMode(context)) }
    var autoSidecar by remember { mutableStateOf(SidecarSyncManager.isAutoSidecarEnabled(context)) }
    var namingStyle by remember { mutableStateOf(SidecarSyncManager.getSidecarNamingStyle(context)) }
    var scrubOnShare by remember { mutableStateOf(SidecarSyncManager.isScrubOnShareDefault(context)) }
    var audit by remember { mutableStateOf<UnifiedMetadataStore.MetadataAuditSummary?>(null) }
    var isAuditing by remember { mutableStateOf(true) }
    var auditJob by remember { mutableStateOf<Job?>(null) }

    fun refreshAudit() {
        auditJob?.cancel()
        auditJob = scope.launch {
            isAuditing = true
            try {
                audit = withContext(Dispatchers.IO) {
                    UnifiedMetadataStore.getInstance(context).computeAuditSummary()
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                isAuditing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshAudit()
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("metadata_settings_screen")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = 28.dp + navBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isAuditing) {
                item(key = "metadata_loading") {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .clip(CircleShape)
                    )
                }
            }

            // Write Strategy & Sidecars Card
            item(key = "metadata_write_strategy") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = cardBorder
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Default Write Strategy",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when (writeMode) {
                                    MetadataWriteMode.AUTO -> "Automatically chooses embedded EXIF/XMP or a sidecar file depending on media format."
                                    MetadataWriteMode.EMBEDDED_ONLY -> "Writes metadata directly inside supported image and video files."
                                    MetadataWriteMode.SIDECAR_ONLY -> "Saves edits non-destructively in portable .xmp sidecar files."
                                    MetadataWriteMode.BOTH -> "Updates both embedded metadata and a companion .xmp sidecar."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetadataWriteMode.entries.forEach { mode ->
                                val selected = writeMode == mode
                                val label = when (mode) {
                                    MetadataWriteMode.AUTO -> "Smart"
                                    MetadataWriteMode.EMBEDDED_ONLY -> "Embedded"
                                    MetadataWriteMode.SIDECAR_ONLY -> ".xmp"
                                    MetadataWriteMode.BOTH -> "Both"
                                }
                                MetadataChoicePill(
                                    label = label,
                                    selected = selected,
                                    onClick = {
                                        writeMode = mode
                                        SidecarSyncManager.setDefaultWriteMode(context, mode)
                                    }
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Auto-write .xmp sidecars",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Keep portable XMP sidecars synced on every edit",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = autoSidecar,
                                onCheckedChange = {
                                    autoSidecar = it
                                    SidecarSyncManager.setAutoSidecarEnabled(context, it)
                                }
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Sidecar Naming Convention",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SidecarSyncManager.SidecarNamingStyle.entries.forEach { style ->
                                    val selected = namingStyle == style
                                    val label = if (style == SidecarSyncManager.SidecarNamingStyle.BASE_XMP) {
                                        "IMG.xmp"
                                    } else {
                                        "IMG.jpg.xmp"
                                    }
                                    MetadataChoicePill(
                                        label = label,
                                        selected = selected,
                                        onClick = {
                                            namingStyle = style
                                            SidecarSyncManager.setSidecarNamingStyle(context, style)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Share & Privacy Card
            item(key = "metadata_privacy") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = cardBorder
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Privacy-scrub on Share",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Strip GPS, camera serial & software by default when sharing",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = scrubOnShare,
                            onCheckedChange = {
                                scrubOnShare = it
                                SidecarSyncManager.setScrubOnShareDefault(context, it)
                            }
                        )
                    }
                }
            }

            // Library Metadata Audit Card
            item(key = "metadata_audit") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = cardBorder
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Library Metadata Audit",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val currentAudit = audit
                        if (currentAudit == null) {
                            Text(
                                text = if (isAuditing) "Scanning indexed metadata…" else "No metadata audit available yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            MetadataAuditMetricRow("Indexed items", currentAudit.totalScanned.toString())
                            MetadataAuditMetricRow("With GPS location", currentAudit.withGpsCount.toString())
                            MetadataAuditMetricRow("HDR videos", currentAudit.hdrVideoCount.toString())
                            MetadataAuditMetricRow("C2PA credentials", currentAudit.withC2paCount.toString())
                            MetadataAuditMetricRow(".xmp sidecars", currentAudit.withSidecarCount.toString())
                            MetadataAuditMetricRow("Takeout JSON", currentAudit.withTakeoutCount.toString())
                            MetadataAuditMetricRow(
                                label = "Metadata conflicts",
                                value = currentAudit.conflictCount.toString(),
                                highlightError = currentAudit.conflictCount > 0
                            )
                        }
                    }
                }
            }
        }

        // Floating Top Bar matching StorageAndDataScreen
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = cardBorder,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = cardBorder
            ) {
                Text(
                    text = "Metadata & Sidecars",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            Surface(
                onClick = { if (!isAuditing) refreshAudit() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = cardBorder,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "Refresh metadata audit",
                        tint = if (!isAuditing) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun MetadataAuditMetricRow(
    label: String,
    value: String,
    highlightError: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
}
