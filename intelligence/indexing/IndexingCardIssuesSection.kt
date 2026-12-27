package com.amresalehin.emregallery.intelligence.indexing

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat

/**
 * Shared dynamic Issues / Error section rendered directly below the progress line
 * inside every Indexing Status card. Both the failure summary and error message
 * scroll horizontally via [basicMarquee] instead of wrapping or truncating.
 */
@Composable
internal fun IndexingCardIssuesSection(
    failedCount: Int,
    errorMessage: String?,
    isRunning: Boolean,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier,
    failedSummaryText: String? = null,
    itemWordSingular: String = "item",
    itemWordPlural: String = "items",
    failedVerb: String = "failed",
    primaryActionLabel: String? = null,
    primaryActionIcon: ImageVector = Icons.Outlined.Refresh,
    primaryActionEnabled: Boolean = true,
    onPrimaryAction: (() -> Unit)? = null,
    dismissActionLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
    sectionTestTag: String = "indexing_error_section",
    countTestTag: String = "indexing_error_count_text",
    messageTestTag: String = "indexing_error_message",
    primaryActionTestTag: String = "indexing_error_primary_button",
    dismissActionTestTag: String = "indexing_error_dismiss_button",
    dismissIconTestTag: String = "indexing_error_dismiss_icon"
) {
    val normalizedError = errorMessage?.takeIf { it.isNotBlank() && it != "Cancelled" }
    val visible = failedCount > 0 || normalizedError != null

    AnimatedVisibility(visible = visible, modifier = modifier) {
        val sectionTitle = if (failedCount > 0) "Issues" else "Error"
        val resolvedDismissLabel = dismissActionLabel ?: if (failedCount > 0) "Clear" else "Dismiss"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(sectionTestTag),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                    )
                }

                if (!isRunning && onDismiss != null) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag(dismissIconTestTag)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Dismiss",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.24f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.32f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (failedCount > 0) {
                            val itemWord = if (failedCount == 1) itemWordSingular else itemWordPlural
                            val summary = failedSummaryText
                                ?: "${numberFormat.format(failedCount)} $itemWord $failedVerb"
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error
                                ),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(iterations = Int.MAX_VALUE)
                                    .testTag(countTestTag)
                            )
                        }
                        if (normalizedError != null) {
                            Text(
                                text = normalizedError,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .basicMarquee(iterations = Int.MAX_VALUE)
                                    .testTag(messageTestTag)
                            )
                        }
                    }

                    if (!isRunning && (onPrimaryAction != null && !primaryActionLabel.isNullOrBlank() || onDismiss != null)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onPrimaryAction != null && !primaryActionLabel.isNullOrBlank()) {
                                IndexingIssueActionPill(
                                    label = primaryActionLabel,
                                    leadingIcon = primaryActionIcon,
                                    emphasized = true,
                                    enabled = primaryActionEnabled,
                                    onClick = onPrimaryAction,
                                    testTag = primaryActionTestTag
                                )
                            }
                            if (onDismiss != null) {
                                IndexingIssueActionPill(
                                    label = resolvedDismissLabel,
                                    leadingIcon = Icons.Outlined.Close,
                                    emphasized = false,
                                    enabled = true,
                                    onClick = onDismiss,
                                    testTag = dismissActionTestTag
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun IndexingIssueActionPill(
    label: String,
    leadingIcon: ImageVector,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    }
    val borderColor = if (emphasized) {
        MaterialTheme.colorScheme.inverseSurface.copy(alpha = contentAlpha)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 0.45f else 0.25f)
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .height(34.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.5.sp,
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}
