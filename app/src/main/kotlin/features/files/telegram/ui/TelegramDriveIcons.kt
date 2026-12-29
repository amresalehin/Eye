package com.amresalehin.emre.files.telegram

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Monochrome 24dp vector icon for Emre Telegram Drive.
 */
internal object TelegramDriveIcons {
    private val FillBrush = SolidColor(Color.Black)

    val TelegramLogo: ImageVector by lazy {
        ImageVector.Builder(
            name = "TelegramLogo",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush, pathFillType = PathFillType.NonZero) {
                moveTo(21.4f, 3.6f)
                curveTo(21.0f, 3.3f, 20.4f, 3.2f, 19.8f, 3.4f)
                lineTo(2.9f, 10.1f)
                curveTo(2.1f, 10.4f, 2.1f, 11.5f, 2.9f, 11.8f)
                lineTo(7.4f, 13.4f)
                lineTo(17.1f, 7.2f)
                lineTo(10.0f, 14.3f)
                lineTo(9.8f, 18.8f)
                curveTo(9.8f, 19.5f, 10.6f, 19.9f, 11.2f, 19.4f)
                lineTo(13.7f, 17.0f)
                lineTo(17.7f, 19.9f)
                curveTo(18.3f, 20.3f, 19.2f, 20.0f, 19.4f, 19.2f)
                lineTo(22.0f, 5.0f)
                curveTo(22.1f, 4.4f, 21.8f, 3.9f, 21.4f, 3.6f)
                close()
            }
        }.build()
    }
}
