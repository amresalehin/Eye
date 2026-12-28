package com.amresalehin.emregallery.files.rclone

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Monochrome 24dp brand and provider vector icons for Rclone and its bundled cloud/NAS/virtual remotes.
 */
internal object RcloneIcons {

    private val FillBrush = SolidColor(Color.Black)

    /**
     * Rclone emblem: interlocking swirling sync arcs around a central ring.
     */
    val RcloneLogo: ImageVector by lazy {
        ImageVector.Builder(
            name = "RcloneLogo",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Upper-right swirling crescent blade with arrow tip
            path(fill = FillBrush, pathFillType = PathFillType.NonZero) {
                moveTo(12f, 2.5f)
                curveTo(6.9f, 2.5f, 2.8f, 6.4f, 2.5f, 11.4f)
                lineTo(5.6f, 11.4f)
                curveTo(5.9f, 8.1f, 8.6f, 5.5f, 12f, 5.5f)
                curveTo(14.1f, 5.5f, 16.0f, 6.5f, 17.2f, 8.1f)
                lineTo(14.9f, 9.6f)
                lineTo(20.8f, 10.6f)
                lineTo(19.9f, 4.7f)
                lineTo(18.0f, 6.0f)
                curveTo(16.4f, 3.8f, 14.3f, 2.5f, 12f, 2.5f)
                close()
            }
            // Lower-left swirling crescent blade with arrow tip
            path(fill = FillBrush, pathFillType = PathFillType.NonZero) {
                moveTo(12f, 21.5f)
                curveTo(17.1f, 21.5f, 21.2f, 17.6f, 21.5f, 12.6f)
                lineTo(18.4f, 12.6f)
                curveTo(18.1f, 15.9f, 15.4f, 18.5f, 12f, 18.5f)
                curveTo(9.9f, 18.5f, 8.0f, 17.5f, 6.8f, 15.9f)
                lineTo(9.1f, 14.4f)
                lineTo(3.2f, 13.4f)
                lineTo(4.1f, 19.3f)
                lineTo(6.0f, 18.0f)
                curveTo(7.6f, 20.2f, 9.7f, 21.5f, 12f, 21.5f)
                close()
            }
            // Center node
            path(fill = FillBrush) {
                moveTo(12f, 9.5f)
                arcTo(2.5f, 2.5f, 0f, true, true, 11.99f, 9.5f)
                close()
            }
        }.build()
    }

    /** Google Drive 3-ribbon triangle. */
    val GoogleDrive: ImageVector by lazy {
        ImageVector.Builder(
            name = "GoogleDrive",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Top-right ribbon
            path(fill = FillBrush) {
                moveTo(8.7f, 3.5f)
                lineTo(15.3f, 3.5f)
                lineTo(21.4f, 14.0f)
                lineTo(14.8f, 14.0f)
                close()
            }
            // Left ribbon
            path(fill = FillBrush) {
                moveTo(7.8f, 4.8f)
                lineTo(11.1f, 10.5f)
                lineTo(5.6f, 20.0f)
                lineTo(2.3f, 14.3f)
                close()
            }
            // Bottom ribbon
            path(fill = FillBrush) {
                moveTo(8.4f, 15.2f)
                lineTo(21.4f, 15.2f)
                lineTo(18.1f, 20.5f)
                lineTo(5.3f, 20.5f)
                close()
            }
        }.build()
    }

    /** Microsoft OneDrive dual overlapping cloud silhouette. */
    val OneDrive: ImageVector by lazy {
        ImageVector.Builder(
            name = "OneDrive",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Back-left larger cloud
            path(fill = FillBrush) {
                moveTo(6.2f, 17.5f)
                curveTo(3.9f, 17.5f, 2.2f, 15.8f, 2.2f, 13.6f)
                curveTo(2.2f, 11.6f, 3.6f, 10.0f, 5.5f, 9.7f)
                curveTo(6.1f, 7.2f, 8.3f, 5.5f, 11.0f, 5.5f)
                curveTo(13.6f, 5.5f, 15.8f, 7.1f, 16.4f, 9.5f)
                lineTo(13.3f, 10.8f)
                curveTo(11.6f, 11.5f, 10.6f, 13.1f, 10.6f, 14.9f)
                curveTo(10.6f, 15.9f, 10.9f, 16.8f, 11.5f, 17.5f)
                close()
            }
            // Front-right overlapping cloud
            path(fill = FillBrush) {
                moveTo(14.5f, 11.0f)
                curveTo(16.6f, 11.0f, 18.3f, 12.1f, 18.9f, 13.8f)
                curveTo(20.6f, 14.0f, 21.8f, 15.2f, 21.8f, 16.7f)
                curveTo(21.8f, 18.2f, 20.5f, 19.3f, 18.9f, 19.3f)
                lineTo(13.0f, 19.3f)
                curveTo(11.3f, 19.3f, 10.0f, 18.0f, 10.0f, 16.3f)
                curveTo(10.0f, 14.7f, 11.2f, 13.4f, 12.8f, 13.3f)
                curveTo(13.1f, 12.0f, 13.7f, 11.0f, 14.5f, 11.0f)
                close()
            }
        }.build()
    }

    /** Dropbox 5-diamond open-box emblem. */
    val Dropbox: ImageVector by lazy {
        ImageVector.Builder(
            name = "Dropbox",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            fun addDiamond(cx: Float, cy: Float) {
                path(fill = FillBrush) {
                    moveTo(cx, cy - 2.9f)
                    lineTo(cx + 4.4f, cy)
                    lineTo(cx, cy + 2.9f)
                    lineTo(cx - 4.4f, cy)
                    close()
                }
            }
            addDiamond(7.4f, 6.4f)
            addDiamond(16.6f, 6.4f)
            addDiamond(7.4f, 12.7f)
            addDiamond(16.6f, 12.7f)
            addDiamond(12.0f, 16.9f)
        }.build()
    }

    /** Google Photos 4-petal pinwheel. */
    val GooglePhotos: ImageVector by lazy {
        ImageVector.Builder(
            name = "GooglePhotos",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Left petal (flat bottom on y=11.5, dome up)
            path(fill = FillBrush) {
                moveTo(3.0f, 11.5f)
                arcTo(4.25f, 4.25f, 0f, false, true, 11.5f, 11.5f)
                close()
            }
            // Top petal (flat left on x=12.5, dome right)
            path(fill = FillBrush) {
                moveTo(12.5f, 3.0f)
                arcTo(4.25f, 4.25f, 0f, false, true, 12.5f, 11.5f)
                close()
            }
            // Right petal (flat top on y=12.5, dome down)
            path(fill = FillBrush) {
                moveTo(21.0f, 12.5f)
                arcTo(4.25f, 4.25f, 0f, false, true, 12.5f, 12.5f)
                close()
            }
            // Bottom petal (flat right on x=11.5, dome left)
            path(fill = FillBrush) {
                moveTo(11.5f, 21.0f)
                arcTo(4.25f, 4.25f, 0f, false, true, 11.5f, 12.5f)
                close()
            }
        }.build()
    }

    /** Box geometric "box" wordmark emblem. */
    val BoxCloud: ImageVector by lazy {
        ImageVector.Builder(
            name = "BoxCloud",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // 'b' stem & bowl
            path(
                stroke = FillBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.2f, 7.2f)
                lineTo(3.2f, 16.5f)
                moveTo(3.2f, 13.7f)
                arcTo(2.7f, 2.7f, 0f, true, true, 3.2f, 13.71f)
            }
            // 'o'
            path(
                stroke = FillBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12.6f, 11.1f)
                arcTo(2.7f, 2.7f, 0f, true, true, 12.59f, 11.1f)
                close()
            }
            // 'x'
            path(
                stroke = FillBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(17.2f, 11.2f)
                lineTo(21.0f, 16.4f)
                moveTo(21.0f, 11.2f)
                lineTo(17.2f, 16.4f)
            }
        }.build()
    }

    /** pCloud cloud outline with 'p' monogram. */
    val PCloud: ImageVector by lazy {
        ImageVector.Builder(
            name = "PCloud",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.8f, 18.8f)
                lineTo(17.8f, 18.8f)
                curveTo(20.0f, 18.8f, 21.6f, 17.2f, 21.6f, 15.1f)
                curveTo(21.6f, 13.2f, 20.2f, 11.6f, 18.3f, 11.4f)
                curveTo(17.8f, 7.8f, 14.8f, 5.2f, 11.2f, 5.2f)
                curveTo(7.9f, 5.2f, 5.2f, 7.5f, 4.5f, 10.6f)
                curveTo(3.2f, 11.3f, 2.4f, 12.7f, 2.4f, 14.3f)
                curveTo(2.4f, 16.8f, 4.4f, 18.8f, 6.8f, 18.8f)
                close()
            }
            // Stylized 'p'
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.8f, 16.3f)
                lineTo(9.8f, 9.6f)
                lineTo(12.2f, 9.6f)
                curveTo(13.6f, 9.6f, 14.5f, 10.4f, 14.5f, 11.6f)
                curveTo(14.5f, 12.8f, 13.6f, 13.6f, 12.2f, 13.6f)
                lineTo(9.8f, 13.6f)
            }
        }.build()
    }

    /** Yandex Disk tilted saucer disc emblem. */
    val YandexDisk: ImageVector by lazy {
        ImageVector.Builder(
            name = "YandexDisk",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush, pathFillType = PathFillType.EvenOdd) {
                // Outer tilted disc
                moveTo(2.6f, 13.8f)
                curveTo(1.9f, 11.5f, 5.6f, 8.4f, 10.9f, 6.9f)
                curveTo(16.2f, 5.4f, 21.0f, 6.0f, 21.7f, 8.3f)
                curveTo(22.4f, 10.6f, 18.7f, 13.7f, 13.4f, 15.2f)
                curveTo(8.1f, 16.7f, 3.3f, 16.1f, 2.6f, 13.8f)
                close()
                // Inner cutout ring
                moveTo(8.5f, 12.2f)
                curveTo(8.2f, 11.2f, 9.8f, 9.9f, 12.1f, 9.2f)
                curveTo(14.4f, 8.6f, 16.4f, 8.8f, 16.7f, 9.8f)
                curveTo(17.0f, 10.8f, 15.4f, 12.1f, 13.1f, 12.8f)
                curveTo(10.8f, 13.4f, 8.8f, 13.2f, 8.5f, 12.2f)
                close()
            }
            // Lower dome base of saucer
            path(fill = FillBrush) {
                moveTo(7.4f, 16.6f)
                curveTo(9.3f, 17.6f, 12.0f, 17.8f, 14.8f, 17.0f)
                curveTo(17.1f, 16.3f, 18.9f, 15.1f, 19.7f, 13.8f)
                curveTo(18.6f, 16.4f, 15.7f, 18.5f, 12.0f, 18.5f)
                curveTo(10.1f, 18.5f, 8.5f, 17.8f, 7.4f, 16.6f)
                close()
            }
        }.build()
    }

    /** MEGA circular badge with bold 'M'. */
    val Mega: ImageVector by lazy {
        ImageVector.Builder(
            name = "Mega",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush, pathFillType = PathFillType.EvenOdd) {
                moveTo(12f, 2.5f)
                arcTo(9.5f, 9.5f, 0f, true, true, 11.99f, 2.5f)
                close()
                // Cutout 'M'
                moveTo(6.8f, 16.2f)
                lineTo(6.8f, 7.8f)
                lineTo(9.0f, 7.8f)
                lineTo(12.0f, 11.5f)
                lineTo(15.0f, 7.8f)
                lineTo(17.2f, 7.8f)
                lineTo(17.2f, 16.2f)
                lineTo(15.1f, 16.2f)
                lineTo(15.1f, 11.2f)
                lineTo(12.0f, 14.9f)
                lineTo(8.9f, 11.2f)
                lineTo(8.9f, 16.2f)
                close()
            }
        }.build()
    }

    /** Koofr geometric suitcase/cloud with bold 'K'. */
    val Koofr: ImageVector by lazy {
        ImageVector.Builder(
            name = "Koofr",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Rounded briefcase/box outline
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 6.5f)
                lineTo(18.5f, 6.5f)
                curveTo(19.9f, 6.5f, 21.0f, 7.6f, 21.0f, 9.0f)
                lineTo(21.0f, 17.5f)
                curveTo(21.0f, 18.9f, 19.9f, 20.0f, 18.5f, 20.0f)
                lineTo(5.5f, 20.0f)
                curveTo(4.1f, 20.0f, 3.0f, 18.9f, 3.0f, 17.5f)
                lineTo(3.0f, 9.0f)
                curveTo(3.0f, 7.6f, 4.1f, 6.5f, 5.5f, 6.5f)
                close()
                // Top handle
                moveTo(9.0f, 6.5f)
                lineTo(9.0f, 4.8f)
                curveTo(9.0f, 4.0f, 9.7f, 3.5f, 10.5f, 3.5f)
                lineTo(13.5f, 3.5f)
                curveTo(14.3f, 3.5f, 15.0f, 4.0f, 15.0f, 4.8f)
                lineTo(15.0f, 6.5f)
            }
            // Bold 'K' inside
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.2f, 9.8f)
                lineTo(9.2f, 16.8f)
                moveTo(14.8f, 9.8f)
                lineTo(9.8f, 13.3f)
                lineTo(15.0f, 16.8f)
            }
        }.build()
    }

    /** Amazon S3 / R2 / MinIO object storage bucket. */
    val S3Bucket: ImageVector by lazy {
        ImageVector.Builder(
            name = "S3Bucket",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Top rim ellipse
                moveTo(4.5f, 7.2f)
                curveTo(4.5f, 5.5f, 7.9f, 4.2f, 12.0f, 4.2f)
                curveTo(16.1f, 4.2f, 19.5f, 5.5f, 19.5f, 7.2f)
                curveTo(19.5f, 8.9f, 16.1f, 10.2f, 12.0f, 10.2f)
                curveTo(7.9f, 10.2f, 4.5f, 8.9f, 4.5f, 7.2f)
                close()
                // Tapered bucket body
                moveTo(4.5f, 7.2f)
                lineTo(6.4f, 18.2f)
                curveTo(6.7f, 19.6f, 9.1f, 20.5f, 12.0f, 20.5f)
                curveTo(14.9f, 20.5f, 17.3f, 19.6f, 17.6f, 18.2f)
                lineTo(19.5f, 7.2f)
                // Curved bucket handle across front
                moveTo(5.6f, 11.4f)
                curveTo(7.6f, 13.8f, 16.4f, 13.8f, 18.4f, 11.4f)
            }
        }.build()
    }

    /** Backblaze B2 flame emblem. */
    val BackblazeB2: ImageVector by lazy {
        ImageVector.Builder(
            name = "BackblazeB2",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush, pathFillType = PathFillType.EvenOdd) {
                // Outer flame
                moveTo(12.4f, 2.6f)
                curveTo(15.6f, 5.4f, 18.6f, 8.8f, 18.6f, 13.4f)
                curveTo(18.6f, 17.5f, 15.7f, 20.8f, 11.9f, 20.8f)
                curveTo(8.1f, 20.8f, 5.4f, 17.8f, 5.4f, 13.8f)
                curveTo(5.4f, 11.1f, 6.8f, 8.6f, 8.8f, 6.7f)
                curveTo(8.7f, 8.2f, 9.2f, 9.3f, 10.1f, 10.0f)
                curveTo(9.8f, 7.4f, 10.9f, 4.7f, 12.4f, 2.6f)
                close()
                // Inner flame cutout
                moveTo(12.2f, 12.2f)
                curveTo(11.1f, 13.5f, 10.2f, 14.8f, 10.2f, 16.2f)
                curveTo(10.2f, 17.4f, 11.0f, 18.3f, 12.1f, 18.3f)
                curveTo(13.2f, 18.3f, 14.1f, 17.4f, 14.1f, 16.1f)
                curveTo(14.1f, 14.7f, 13.3f, 13.5f, 12.2f, 12.2f)
                close()
            }
        }.build()
    }

    /** WebDAV network globe + document node. */
    val WebDav: ImageVector by lazy {
        ImageVector.Builder(
            name = "WebDav",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3.2f)
                arcTo(8.8f, 8.8f, 0f, true, true, 11.99f, 3.2f)
                close()
                moveTo(3.5f, 12f)
                lineTo(20.5f, 12f)
                moveTo(12f, 3.2f)
                curveTo(14.5f, 5.8f, 15.8f, 8.8f, 15.8f, 12f)
                curveTo(15.8f, 15.2f, 14.5f, 18.2f, 12f, 20.8f)
                moveTo(12f, 3.2f)
                curveTo(9.5f, 5.8f, 8.2f, 8.8f, 8.2f, 12f)
                curveTo(8.2f, 15.2f, 9.5f, 18.2f, 12f, 20.8f)
            }
        }.build()
    }

    /** SFTP / SSH secure terminal prompt. */
    val Sftp: ImageVector by lazy {
        ImageVector.Builder(
            name = "Sftp",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Terminal frame
                moveTo(4.5f, 4.5f)
                lineTo(19.5f, 4.5f)
                curveTo(20.6f, 4.5f, 21.5f, 5.4f, 21.5f, 6.5f)
                lineTo(21.5f, 17.5f)
                curveTo(21.5f, 18.6f, 20.6f, 19.5f, 19.5f, 19.5f)
                lineTo(4.5f, 19.5f)
                curveTo(3.4f, 19.5f, 2.5f, 18.6f, 2.5f, 17.5f)
                lineTo(2.5f, 6.5f)
                curveTo(2.5f, 5.4f, 3.4f, 4.5f, 4.5f, 4.5f)
                close()
                // Prompt >_
                moveTo(6.5f, 9.5f)
                lineTo(10.0f, 12.2f)
                lineTo(6.5f, 14.9f)
                moveTo(11.8f, 14.9f)
                lineTo(16.8f, 14.9f)
            }
        }.build()
    }

    /** FTP bidirectional file transfer server. */
    val Ftp: ImageVector by lazy {
        ImageVector.Builder(
            name = "Ftp",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Folder outline
                moveTo(3.0f, 6.5f)
                curveTo(3.0f, 5.4f, 3.9f, 4.5f, 5.0f, 4.5f)
                lineTo(9.5f, 4.5f)
                lineTo(11.5f, 6.8f)
                lineTo(19.0f, 6.8f)
                curveTo(20.1f, 6.8f, 21.0f, 7.7f, 21.0f, 8.8f)
                lineTo(21.0f, 17.5f)
                curveTo(21.0f, 18.6f, 20.1f, 19.5f, 19.0f, 19.5f)
                lineTo(5.0f, 19.5f)
                curveTo(3.9f, 19.5f, 3.0f, 18.6f, 3.0f, 17.5f)
                close()
                // Bidirectional transfer arrows inside
                moveTo(8.0f, 11.8f)
                lineTo(16.0f, 11.8f)
                moveTo(14.0f, 9.8f)
                lineTo(16.0f, 11.8f)
                lineTo(14.0f, 13.8f)
                moveTo(16.0f, 15.2f)
                lineTo(8.0f, 15.2f)
                moveTo(10.0f, 13.2f)
                lineTo(8.0f, 15.2f)
                lineTo(10.0f, 17.2f)
            }
        }.build()
    }

    /** SMB / NAS multi-bay network drive enclosure. */
    val SmbNas: ImageVector by lazy {
        ImageVector.Builder(
            name = "SmbNas",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Top drive bay
                moveTo(4.0f, 4.5f)
                lineTo(20.0f, 4.5f)
                curveTo(20.8f, 4.5f, 21.5f, 5.2f, 21.5f, 6.0f)
                lineTo(21.5f, 9.5f)
                curveTo(21.5f, 10.3f, 20.8f, 11.0f, 20.0f, 11.0f)
                lineTo(4.0f, 11.0f)
                curveTo(3.2f, 11.0f, 2.5f, 10.3f, 2.5f, 9.5f)
                lineTo(2.5f, 6.0f)
                curveTo(2.5f, 5.2f, 3.2f, 4.5f, 4.0f, 4.5f)
                close()
                // Bottom drive bay
                moveTo(4.0f, 13.0f)
                lineTo(20.0f, 13.0f)
                curveTo(20.8f, 13.0f, 21.5f, 13.7f, 21.5f, 14.5f)
                lineTo(21.5f, 18.0f)
                curveTo(21.5f, 18.8f, 20.8f, 19.5f, 20.0f, 19.5f)
                lineTo(4.0f, 19.5f)
                curveTo(3.2f, 19.5f, 2.5f, 18.8f, 2.5f, 18.0f)
                lineTo(2.5f, 14.5f)
                curveTo(2.5f, 13.7f, 3.2f, 13.0f, 4.0f, 13.0f)
                close()
                // Drive slot lines
                moveTo(6.0f, 7.8f)
                lineTo(12.5f, 7.8f)
                moveTo(6.0f, 16.2f)
                lineTo(12.5f, 16.2f)
            }
            // Status LEDs
            path(fill = FillBrush) {
                moveTo(17.8f, 6.8f)
                arcTo(1.0f, 1.0f, 0f, true, true, 17.79f, 6.8f)
                close()
                moveTo(17.8f, 15.2f)
                arcTo(1.0f, 1.0f, 0f, true, true, 17.79f, 15.2f)
                close()
            }
        }.build()
    }

    /** HTTP web link emblem. */
    val HttpRemote: ImageVector by lazy {
        ImageVector.Builder(
            name = "HttpRemote",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.5f, 15.5f)
                lineTo(6.8f, 15.5f)
                curveTo(4.7f, 15.5f, 3.0f, 13.9f, 3.0f, 12.0f)
                curveTo(3.0f, 10.1f, 4.7f, 8.5f, 6.8f, 8.5f)
                lineTo(9.5f, 8.5f)
                moveTo(14.5f, 8.5f)
                lineTo(17.2f, 8.5f)
                curveTo(19.3f, 8.5f, 21.0f, 10.1f, 21.0f, 12.0f)
                curveTo(21.0f, 13.9f, 19.3f, 15.5f, 17.2f, 15.5f)
                lineTo(14.5f, 15.5f)
                moveTo(8.5f, 12.0f)
                lineTo(15.5f, 12.0f)
            }
        }.build()
    }

    /** Crypt shield with keyhole. */
    val Crypt: ImageVector by lazy {
        ImageVector.Builder(
            name = "Crypt",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush, pathFillType = PathFillType.EvenOdd) {
                // Shield outer
                moveTo(12.0f, 2.5f)
                lineTo(4.0f, 5.8f)
                lineTo(4.0f, 11.4f)
                curveTo(4.0f, 16.4f, 7.4f, 20.6f, 12.0f, 21.8f)
                curveTo(16.6f, 20.6f, 20.0f, 16.4f, 20.0f, 11.4f)
                lineTo(20.0f, 5.8f)
                close()
                // Keyhole cutout
                moveTo(12.0f, 8.2f)
                arcTo(2.0f, 2.0f, 0f, true, true, 11.99f, 8.2f)
                close()
                moveTo(10.8f, 11.8f)
                lineTo(13.2f, 11.8f)
                lineTo(13.6f, 16.2f)
                lineTo(10.4f, 16.2f)
                close()
            }
        }.build()
    }

    /** Alias shortcut curved arrow. */
    val Alias: ImageVector by lazy {
        ImageVector.Builder(
            name = "Alias",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(14.0f, 5.5f)
                lineTo(20.0f, 11.0f)
                lineTo(14.0f, 16.5f)
                moveTo(20.0f, 11.0f)
                lineTo(10.5f, 11.0f)
                curveTo(6.6f, 11.0f, 4.0f, 13.6f, 4.0f, 17.5f)
                lineTo(4.0f, 19.0f)
            }
        }.build()
    }

    /** Union overlapping circles (merged remotes). */
    val Union: ImageVector by lazy {
        ImageVector.Builder(
            name = "Union",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(9.2f, 6.2f)
                arcTo(5.8f, 5.8f, 0f, true, true, 9.19f, 6.2f)
                close()
                moveTo(14.8f, 6.2f)
                arcTo(5.8f, 5.8f, 0f, true, true, 14.79f, 6.2f)
                close()
            }
        }.build()
    }

    /** Combine unified directory tree. */
    val Combine: ImageVector by lazy {
        ImageVector.Builder(
            name = "Combine",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.0f, 4.5f)
                lineTo(10.0f, 4.5f)
                lineTo(10.0f, 10.5f)
                lineTo(4.0f, 10.5f)
                close()
                moveTo(14.0f, 4.5f)
                lineTo(20.0f, 4.5f)
                lineTo(20.0f, 10.5f)
                lineTo(14.0f, 10.5f)
                close()
                moveTo(4.0f, 14.0f)
                lineTo(10.0f, 14.0f)
                lineTo(10.0f, 20.0f)
                lineTo(4.0f, 20.0f)
                close()
                moveTo(14.0f, 14.0f)
                lineTo(20.0f, 14.0f)
                lineTo(20.0f, 20.0f)
                lineTo(14.0f, 20.0f)
                close()
            }
        }.build()
    }

    /** Chunker segmented file blocks. */
    val Chunker: ImageVector by lazy {
        ImageVector.Builder(
            name = "Chunker",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = FillBrush) {
                moveTo(3.5f, 4.5f); lineTo(20.5f, 4.5f); lineTo(20.5f, 8.2f); lineTo(3.5f, 8.2f); close()
                moveTo(3.5f, 10.2f); lineTo(14.2f, 10.2f); lineTo(14.2f, 13.8f); lineTo(3.5f, 13.8f); close()
                moveTo(16.0f, 10.2f); lineTo(20.5f, 10.2f); lineTo(20.5f, 13.8f); lineTo(16.0f, 13.8f); close()
                moveTo(3.5f, 15.8f); lineTo(10.0f, 15.8f); lineTo(10.0f, 19.5f); lineTo(3.5f, 19.5f); close()
                moveTo(11.8f, 15.8f); lineTo(20.5f, 15.8f); lineTo(20.5f, 19.5f); lineTo(11.8f, 19.5f); close()
            }
        }.build()
    }

    /** Compress inward compression arrows. */
    val Compress: ImageVector by lazy {
        ImageVector.Builder(
            name = "Compress",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12.0f, 3.0f); lineTo(12.0f, 9.2f)
                moveTo(9.0f, 6.4f); lineTo(12.0f, 9.4f); lineTo(15.0f, 6.4f)
                moveTo(12.0f, 21.0f); lineTo(12.0f, 14.8f)
                moveTo(9.0f, 17.6f); lineTo(12.0f, 14.6f); lineTo(15.0f, 17.6f)
                moveTo(4.0f, 12.0f); lineTo(20.0f, 12.0f)
            }
        }.build()
    }

    /** Local Disk drive icon. */
    val LocalDisk: ImageVector by lazy {
        ImageVector.Builder(
            name = "LocalDisk",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 3.5f)
                lineTo(18.5f, 3.5f)
                curveTo(19.6f, 3.5f, 20.5f, 4.4f, 20.5f, 5.5f)
                lineTo(20.5f, 18.5f)
                curveTo(20.5f, 19.6f, 19.6f, 20.5f, 18.5f, 20.5f)
                lineTo(5.5f, 20.5f)
                curveTo(4.4f, 20.5f, 3.5f, 19.6f, 3.5f, 18.5f)
                lineTo(3.5f, 5.5f)
                curveTo(3.5f, 4.4f, 4.4f, 3.5f, 5.5f, 3.5f)
                close()
                moveTo(3.5f, 14.5f)
                lineTo(20.5f, 14.5f)
                moveTo(12.0f, 7.0f)
                arcTo(2.0f, 2.0f, 0f, true, true, 11.99f, 7.0f)
                close()
            }
            path(fill = FillBrush) {
                moveTo(16.8f, 16.5f)
                arcTo(1.0f, 1.0f, 0f, true, true, 16.79f, 16.5f)
                close()
            }
        }.build()
    }

    /** In-Memory RAM chip icon. */
    val MemoryChip: ImageVector by lazy {
        ImageVector.Builder(
            name = "MemoryChip",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = FillBrush,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7.0f, 7.0f); lineTo(17.0f, 7.0f); lineTo(17.0f, 17.0f); lineTo(7.0f, 17.0f); close()
                moveTo(9.5f, 3.5f); lineTo(9.5f, 7.0f)
                moveTo(14.5f, 3.5f); lineTo(14.5f, 7.0f)
                moveTo(9.5f, 17.0f); lineTo(9.5f, 20.5f)
                moveTo(14.5f, 17.0f); lineTo(14.5f, 20.5f)
                moveTo(3.5f, 9.5f); lineTo(7.0f, 9.5f)
                moveTo(3.5f, 14.5f); lineTo(7.0f, 14.5f)
                moveTo(17.0f, 9.5f); lineTo(20.5f, 9.5f)
                moveTo(17.0f, 14.5f); lineTo(20.5f, 14.5f)
            }
        }.build()
    }

    /**
     * Resolves the brand/protocol vector icon for any Rclone backend type.
     */
    fun forProvider(type: String): ImageVector = when (type.trim().lowercase(Locale.ROOT)) {
        "drive", "gdrive", "google drive" -> GoogleDrive
        "onedrive" -> OneDrive
        "dropbox" -> Dropbox
        "googlephotos", "gphotos", "google photos" -> GooglePhotos
        "box" -> BoxCloud
        "pcloud" -> PCloud
        "yandex" -> YandexDisk
        "mega" -> Mega
        "koofr" -> Koofr
        "s3" -> S3Bucket
        "b2" -> BackblazeB2
        "webdav" -> WebDav
        "sftp" -> Sftp
        "ftp" -> Ftp
        "smb" -> SmbNas
        "http" -> HttpRemote
        "crypt" -> Crypt
        "alias" -> Alias
        "union" -> Union
        "combine" -> Combine
        "chunker" -> Chunker
        "compress" -> Compress
        "local" -> LocalDisk
        "memory" -> MemoryChip
        else -> RcloneLogo
    }
}
