package com.amresalehin.emre.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

data class EmreWidgetDescriptor(
    val title: String,
    val sizeLabel: String,
    val icon: ImageVector,
    val providerClass: Class<out AppWidgetProvider>
)

object EmreWidgetUpdater {

    val allDescriptors: List<EmreWidgetDescriptor> = listOf(
        EmreWidgetDescriptor(
            title = "Search",
            sizeLabel = "4×1",
            icon = Icons.Outlined.Search,
            providerClass = EmreSearchWidgetProvider::class.java
        ),
        EmreWidgetDescriptor(
            title = "Photo Frame",
            sizeLabel = "2×2+",
            icon = Icons.Outlined.PhotoLibrary,
            providerClass = EmrePhotoFrameWidgetProvider::class.java
        ),
        EmreWidgetDescriptor(
            title = "Quick Actions",
            sizeLabel = "4×2",
            icon = Icons.Outlined.Apps,
            providerClass = EmreQuickActionsWidgetProvider::class.java
        ),
        EmreWidgetDescriptor(
            title = "Library Pulse",
            sizeLabel = "4×2",
            icon = Icons.Outlined.AutoAwesome,
            providerClass = EmrePulseWidgetProvider::class.java
        )
    )

    fun getWidgetIds(
        context: Context,
        providerClass: Class<out AppWidgetProvider>
    ): IntArray = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, providerClass))
    }.getOrDefault(IntArray(0))

    fun refreshAllWidgets(context: Context) {
        val appContext = context.applicationContext
        allDescriptors.forEach { descriptor ->
            val ids = getWidgetIds(appContext, descriptor.providerClass)
            if (ids.isNotEmpty()) {
                val updateIntent = Intent(appContext, descriptor.providerClass).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                runCatching { appContext.sendBroadcast(updateIntent) }
            }
        }
    }

    fun isPinSupported(context: Context): Boolean = runCatching {
        AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported
    }.getOrDefault(false)

    fun requestPinWidget(
        context: Context,
        providerClass: Class<out AppWidgetProvider>
    ): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) return false
        manager.requestPinAppWidget(ComponentName(context, providerClass), null, null)
    }.getOrDefault(false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmreWidgetPickerSheet(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val pinSupported = remember(context) { EmreWidgetUpdater.isPinSupported(context) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Widgets",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )

            EmreWidgetUpdater.allDescriptors.forEach { widget ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = widget.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = widget.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = widget.sizeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    val requested = EmreWidgetUpdater.requestPinWidget(
                                        context = context,
                                        providerClass = widget.providerClass
                                    )
                                    if (requested) {
                                        onDismiss()
                                    } else {
                                        statusMessage = "Add from your launcher's widget picker"
                                    }
                                }
                        ) {
                            Text(
                                text = "Add",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            if (!pinSupported || statusMessage != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = statusMessage ?: "Long-press your home screen to place Emre widgets",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
