package com.instalogger.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Authentic Instagram-style vector iconography (24x24 viewport) with crisp
 * Outlined / Filled pairs for navigation, profile tabs, and media chrome.
 */
object InstagramIcons {

    private val StrokeBrush = SolidColor(Color.Black)

    // ─── Navigation Icons ────────────────────────────────────────────────

    val HomeOutlined: ImageVector by lazy {
        igVector("IGHomeOutlined") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 10.2f)
                lineTo(12f, 3.2f)
                lineTo(20.5f, 10.2f)
                verticalLineTo(19.5f)
                curveTo(20.5f, 20.33f, 19.83f, 21f, 19f, 21f)
                horizontalLineTo(15f)
                verticalLineTo(14.8f)
                curveTo(15f, 14.25f, 14.55f, 13.8f, 14f, 13.8f)
                horizontalLineTo(10f)
                curveTo(9.45f, 13.8f, 9f, 14.25f, 9f, 14.8f)
                verticalLineTo(21f)
                horizontalLineTo(5f)
                curveTo(4.17f, 21f, 3.5f, 20.33f, 3.5f, 19.5f)
                close()
            }
        }
    }

    val HomeFilled: ImageVector by lazy {
        igVector("IGHomeFilled") {
            path(fill = StrokeBrush) {
                moveTo(12f, 2.5f)
                curveTo(11.6f, 2.5f, 11.22f, 2.64f, 10.92f, 2.89f)
                lineTo(3.12f, 9.35f)
                curveTo(2.73f, 9.67f, 2.5f, 10.15f, 2.5f, 10.66f)
                verticalLineTo(19.8f)
                curveTo(2.5f, 20.74f, 3.26f, 21.5f, 4.2f, 21.5f)
                horizontalLineTo(9.2f)
                curveTo(9.75f, 21.5f, 10.2f, 21.05f, 10.2f, 20.5f)
                verticalLineTo(15.2f)
                curveTo(10.2f, 14.65f, 10.65f, 14.2f, 11.2f, 14.2f)
                horizontalLineTo(12.8f)
                curveTo(13.35f, 14.2f, 13.8f, 14.65f, 13.8f, 15.2f)
                verticalLineTo(20.5f)
                curveTo(13.8f, 21.05f, 14.25f, 21.5f, 14.8f, 21.5f)
                horizontalLineTo(19.8f)
                curveTo(20.74f, 21.5f, 21.5f, 20.74f, 21.5f, 19.8f)
                verticalLineTo(10.66f)
                curveTo(21.5f, 10.15f, 21.27f, 9.67f, 20.88f, 9.35f)
                lineTo(13.08f, 2.89f)
                curveTo(12.78f, 2.64f, 12.4f, 2.5f, 12f, 2.5f)
                close()
            }
        }
    }

    val HeartOutlined: ImageVector by lazy {
        igVector("IGHeartOutlined") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 20.3f)
                curveTo(12f, 20.3f, 3.5f, 14.8f, 3.5f, 8.9f)
                curveTo(3.5f, 5.9f, 5.8f, 3.8f, 8.5f, 3.8f)
                curveTo(10.2f, 3.8f, 11.4f, 4.7f, 12f, 5.9f)
                curveTo(12.6f, 4.7f, 13.8f, 3.8f, 15.5f, 3.8f)
                curveTo(18.2f, 3.8f, 20.5f, 5.9f, 20.5f, 8.9f)
                curveTo(20.5f, 14.8f, 12f, 20.3f, 12f, 20.3f)
                close()
            }
        }
    }

    val HeartFilled: ImageVector by lazy {
        igVector("IGHeartFilled") {
            path(fill = StrokeBrush) {
                moveTo(12f, 21.2f)
                curveTo(11.72f, 21.2f, 11.44f, 21.12f, 11.2f, 20.96f)
                curveTo(10.55f, 20.52f, 2.6f, 15.1f, 2.6f, 8.9f)
                curveTo(2.6f, 5.42f, 5.26f, 2.9f, 8.45f, 2.9f)
                curveTo(10.12f, 2.9f, 11.35f, 3.66f, 12f, 4.72f)
                curveTo(12.65f, 3.66f, 13.88f, 2.9f, 15.55f, 2.9f)
                curveTo(18.74f, 2.9f, 21.4f, 5.42f, 21.4f, 8.9f)
                curveTo(21.4f, 15.1f, 13.45f, 20.52f, 12.8f, 20.96f)
                curveTo(12.56f, 21.12f, 12.28f, 21.2f, 12f, 21.2f)
                close()
            }
        }
    }

    val ProfileOutlined: ImageVector by lazy {
        igVector("IGProfileOutlined") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Outer circle ring
                moveTo(12f, 2.8f)
                arcTo(9.2f, 9.2f, 0f, true, true, 11.99f, 2.8f)
                close()
                // Head
                moveTo(12f, 6.8f)
                arcTo(3.1f, 3.1f, 0f, true, true, 11.99f, 6.8f)
                close()
                // Shoulders arc inside circle
                moveTo(6.3f, 18.7f)
                curveTo(7.4f, 16.4f, 9.5f, 15.2f, 12f, 15.2f)
                curveTo(14.5f, 15.2f, 16.6f, 16.4f, 17.7f, 18.7f)
            }
        }
    }

    val ProfileFilled: ImageVector by lazy {
        igVector("IGProfileFilled") {
            path(
                fill = StrokeBrush,
                pathFillType = PathFillType.EvenOdd
            ) {
                // Outer solid disc
                moveTo(12f, 2.2f)
                arcTo(9.8f, 9.8f, 0f, true, true, 11.99f, 2.2f)
                close()
                // Cutout head
                moveTo(12f, 6.4f)
                arcTo(3.2f, 3.2f, 0f, true, false, 12.01f, 6.4f)
                close()
                // Cutout shoulders
                moveTo(6.6f, 18.2f)
                curveTo(7.8f, 15.8f, 9.7f, 14.8f, 12f, 14.8f)
                curveTo(14.3f, 14.8f, 16.2f, 15.8f, 17.4f, 18.2f)
                curveTo(15.9f, 19.6f, 14.05f, 20.4f, 12f, 20.4f)
                curveTo(9.95f, 20.4f, 8.1f, 19.6f, 6.6f, 18.2f)
                close()
            }
        }
    }

    val SettingsOutlined: ImageVector by lazy {
        igVector("IGSettingsOutlined") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6.5f)
                horizontalLineTo(20f)
                moveTo(4f, 12f)
                horizontalLineTo(20f)
                moveTo(4f, 17.5f)
                horizontalLineTo(20f)
            }
        }
    }

    val SettingsFilled: ImageVector by lazy {
        igVector("IGSettingsFilled") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 2.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.8f, 6.5f)
                horizontalLineTo(20.2f)
                moveTo(3.8f, 12f)
                horizontalLineTo(20.2f)
                moveTo(3.8f, 17.5f)
                horizontalLineTo(20.2f)
            }
        }
    }

    val CreateBox: ImageVector by lazy {
        igVector("IGCreateBox") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Rounded square frame
                moveTo(7.2f, 3.2f)
                horizontalLineTo(16.8f)
                curveTo(19.01f, 3.2f, 20.8f, 4.99f, 20.8f, 7.2f)
                verticalLineTo(16.8f)
                curveTo(20.8f, 19.01f, 19.01f, 20.8f, 16.8f, 20.8f)
                horizontalLineTo(7.2f)
                curveTo(4.99f, 20.8f, 3.2f, 19.01f, 3.2f, 16.8f)
                verticalLineTo(7.2f)
                curveTo(3.2f, 4.99f, 4.99f, 3.2f, 7.2f, 3.2f)
                close()
                // Center plus
                moveTo(12f, 8f)
                verticalLineTo(16f)
                moveTo(8f, 12f)
                horizontalLineTo(16f)
            }
        }
    }

    val Search: ImageVector by lazy {
        igVector("IGSearch") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10.8f, 3.5f)
                arcTo(7.3f, 7.3f, 0f, true, true, 10.79f, 3.5f)
                close()
                moveTo(16.2f, 16.2f)
                lineTo(20.8f, 20.8f)
            }
        }
    }

    // ─── Profile Tab Icons ───────────────────────────────────────────────

    val PostsGrid: ImageVector by lazy {
        igVector("IGPostsGrid") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Outer 3x3 grid frame
                moveTo(3.5f, 3.5f)
                horizontalLineTo(20.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(3.5f)
                close()
                // Vertical grid dividers
                moveTo(9.17f, 3.5f)
                verticalLineTo(20.5f)
                moveTo(14.83f, 3.5f)
                verticalLineTo(20.5f)
                // Horizontal grid dividers
                moveTo(3.5f, 9.17f)
                horizontalLineTo(20.5f)
                moveTo(3.5f, 14.83f)
                horizontalLineTo(20.5f)
            }
        }
    }

    val Reels: ImageVector by lazy {
        igVector("IGReels") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Clapperboard rounded box
                moveTo(7.2f, 3.2f)
                horizontalLineTo(16.8f)
                curveTo(19.01f, 3.2f, 20.8f, 4.99f, 20.8f, 7.2f)
                verticalLineTo(16.8f)
                curveTo(20.8f, 19.01f, 19.01f, 20.8f, 16.8f, 20.8f)
                horizontalLineTo(7.2f)
                curveTo(4.99f, 20.8f, 3.2f, 19.01f, 3.2f, 16.8f)
                verticalLineTo(7.2f)
                curveTo(3.2f, 4.99f, 4.99f, 3.2f, 7.2f, 3.2f)
                close()
                // Top clapper bar & angled slashes
                moveTo(3.4f, 8.2f)
                horizontalLineTo(20.6f)
                moveTo(8.5f, 3.3f)
                lineTo(10.7f, 8.2f)
                moveTo(14.2f, 3.3f)
                lineTo(16.4f, 8.2f)
            }
            // Crisp center play triangle
            path(fill = StrokeBrush) {
                moveTo(10.2f, 11.1f)
                lineTo(15.6f, 14.3f)
                lineTo(10.2f, 17.5f)
                close()
            }
        }
    }

    val Reposts: ImageVector by lazy {
        igVector("IGReposts") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Top loop going right -> down
                moveTo(17.5f, 14.5f)
                verticalLineTo(8.2f)
                curveTo(17.5f, 6.43f, 16.07f, 5f, 14.3f, 5f)
                horizontalLineTo(7.5f)
                // Arrowhead on top-left
                moveTo(9.8f, 2.8f)
                lineTo(7.2f, 5f)
                lineTo(9.8f, 7.2f)
                // Bottom loop going left -> up
                moveTo(6.5f, 9.5f)
                verticalLineTo(15.8f)
                curveTo(6.5f, 17.57f, 7.93f, 19f, 9.7f, 19f)
                horizontalLineTo(16.5f)
                // Arrowhead on bottom-right
                moveTo(14.2f, 16.8f)
                lineTo(16.8f, 19f)
                lineTo(14.2f, 21.2f)
            }
        }
    }

    val Tagged: ImageVector by lazy {
        igVector("IGTagged") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Instagram tagged pointer frame
                moveTo(6.2f, 5.2f)
                horizontalLineTo(9.5f)
                lineTo(12f, 2.7f)
                lineTo(14.5f, 5.2f)
                horizontalLineTo(17.8f)
                curveTo(19.46f, 5.2f, 20.8f, 6.54f, 20.8f, 8.2f)
                verticalLineTo(17.8f)
                curveTo(20.8f, 19.46f, 19.46f, 20.8f, 17.8f, 20.8f)
                horizontalLineTo(6.2f)
                curveTo(4.54f, 20.8f, 3.2f, 19.46f, 3.2f, 17.8f)
                verticalLineTo(8.2f)
                curveTo(3.2f, 6.54f, 4.54f, 5.2f, 6.2f, 5.2f)
                close()
                // Person head
                moveTo(12f, 9.2f)
                arcTo(2.4f, 2.4f, 0f, true, true, 11.99f, 9.2f)
                close()
                // Person shoulders
                moveTo(7.4f, 19.8f)
                curveTo(8.2f, 17.4f, 9.9f, 16.2f, 12f, 16.2f)
                curveTo(14.1f, 16.2f, 15.8f, 17.4f, 16.6f, 19.8f)
            }
        }
    }

    val StoriesRing: ImageVector by lazy {
        igVector("IGStoriesRing") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Outer circle
                moveTo(12f, 2.8f)
                arcTo(9.2f, 9.2f, 0f, true, true, 11.99f, 2.8f)
                close()
                // Inner accent ring
                moveTo(12f, 6.2f)
                arcTo(5.8f, 5.8f, 0f, true, true, 11.99f, 6.2f)
                close()
            }
            path(fill = StrokeBrush) {
                moveTo(10.8f, 9.6f)
                lineTo(14.8f, 12f)
                lineTo(10.8f, 14.4f)
                close()
            }
        }
    }

    val ArchiveHistory: ImageVector by lazy {
        igVector("IGArchiveHistory") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Reverse circular archive arrow
                moveTo(4.2f, 12f)
                arcTo(7.8f, 7.8f, 0f, true, true, 6.4f, 17.4f)
                moveTo(4.2f, 7.6f)
                verticalLineTo(12f)
                horizontalLineTo(8.5f)
                // Clock hands
                moveTo(12f, 7.8f)
                verticalLineTo(12.2f)
                lineTo(15.2f, 14f)
            }
        }
    }

    // ─── Post & Media Action Chrome ──────────────────────────────────────

    val CommentBubble: ImageVector by lazy {
        igVector("IGCommentBubble") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Instagram's iconic round speech bubble with bottom-right tail
                moveTo(20.6f, 20.6f)
                lineTo(16.1f, 19.3f)
                curveTo(14.88f, 19.95f, 13.48f, 20.3f, 12f, 20.3f)
                curveTo(7.25f, 20.3f, 3.4f, 16.58f, 3.4f, 12f)
                curveTo(3.4f, 7.42f, 7.25f, 3.7f, 12f, 3.7f)
                curveTo(16.75f, 3.7f, 20.6f, 7.42f, 20.6f, 12f)
                curveTo(20.6f, 13.65f, 20.1f, 15.18f, 19.24f, 16.46f)
                close()
            }
        }
    }

    val SharePlane: ImageVector by lazy {
        igVector("IGSharePlane") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Instagram tilted paper plane
                moveTo(21.2f, 3.6f)
                lineTo(2.8f, 10.6f)
                lineTo(10.1f, 13.8f)
                lineTo(13.4f, 21.1f)
                close()
                moveTo(21.2f, 3.6f)
                lineTo(10.1f, 13.8f)
            }
        }
    }

    val SaveOutlined: ImageVector by lazy {
        igVector("IGSaveOutlined") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 3.5f)
                horizontalLineTo(18.5f)
                verticalLineTo(20.6f)
                lineTo(12f, 15.6f)
                lineTo(5.5f, 20.6f)
                close()
            }
        }
    }

    val SaveFilled: ImageVector by lazy {
        igVector("IGSaveFilled") {
            path(fill = StrokeBrush) {
                moveTo(5.2f, 2.8f)
                horizontalLineTo(18.8f)
                curveTo(19.35f, 2.8f, 19.8f, 3.25f, 19.8f, 3.8f)
                verticalLineTo(20.8f)
                curveTo(19.8f, 21.3f, 19.22f, 21.6f, 18.82f, 21.3f)
                lineTo(12f, 16.1f)
                lineTo(5.18f, 21.3f)
                curveTo(4.78f, 21.6f, 4.2f, 21.3f, 4.2f, 20.8f)
                verticalLineTo(3.8f)
                curveTo(4.2f, 3.25f, 4.65f, 2.8f, 5.2f, 2.8f)
                close()
            }
        }
    }

    val Carousel: ImageVector by lazy {
        igVector("IGCarousel") {
            // Front crisp solid rounded square
            path(fill = StrokeBrush) {
                moveTo(6.2f, 3.2f)
                horizontalLineTo(17.8f)
                curveTo(19.46f, 3.2f, 20.8f, 4.54f, 20.8f, 6.2f)
                verticalLineTo(15.2f)
                curveTo(20.8f, 16.86f, 19.46f, 18.2f, 17.8f, 18.2f)
                horizontalLineTo(8.8f)
                curveTo(7.14f, 18.2f, 5.8f, 16.86f, 5.8f, 15.2f)
                verticalLineTo(6.2f)
                curveTo(5.8f, 4.54f, 7.14f, 3.2f, 8.8f, 3.2f)
                close()
            }
            // Rear stacked corner L-frame
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.2f, 8.6f)
                verticalLineTo(17.8f)
                curveTo(3.2f, 19.46f, 4.54f, 20.8f, 6.2f, 20.8f)
                horizontalLineTo(15.4f)
            }
        }
    }

    val VideoPlay: ImageVector by lazy {
        igVector("IGVideoPlay") {
            path(fill = StrokeBrush) {
                moveTo(7.4f, 4.7f)
                curveTo(6.6f, 4.24f, 5.6f, 4.82f, 5.6f, 5.74f)
                verticalLineTo(18.26f)
                curveTo(5.6f, 19.18f, 6.6f, 19.76f, 7.4f, 19.3f)
                lineTo(18.5f, 13.04f)
                curveTo(19.3f, 12.58f, 19.3f, 11.42f, 18.5f, 10.96f)
                close()
            }
        }
    }

    val Verified: ImageVector by lazy {
        igVector("IGVerified") {
            path(
                fill = StrokeBrush,
                pathFillType = PathFillType.EvenOdd
            ) {
                // Scalloped Instagram verified seal
                moveTo(12f, 2f)
                lineTo(14.4f, 3.7f)
                lineTo(17.3f, 3.5f)
                lineTo(18.5f, 6.2f)
                lineTo(21f, 7.8f)
                lineTo(20.6f, 10.7f)
                lineTo(22f, 13.3f)
                lineTo(20.1f, 15.5f)
                lineTo(19.9f, 18.4f)
                lineTo(17.1f, 19.3f)
                lineTo(15.3f, 21.6f)
                lineTo(12.5f, 20.9f)
                lineTo(9.7f, 21.6f)
                lineTo(7.9f, 19.3f)
                lineTo(5.1f, 18.4f)
                lineTo(4.9f, 15.5f)
                lineTo(3f, 13.3f)
                lineTo(4.4f, 10.7f)
                lineTo(4f, 7.8f)
                lineTo(6.5f, 6.2f)
                lineTo(7.7f, 3.5f)
                lineTo(10.6f, 3.7f)
                close()
                // Cutout crisp checkmark
                moveTo(10.6f, 15.7f)
                lineTo(7.4f, 12.5f)
                lineTo(8.8f, 11.1f)
                lineTo(10.6f, 12.9f)
                lineTo(15.3f, 8.2f)
                lineTo(16.7f, 9.6f)
                close()
            }
        }
    }

    val PrivateLock: ImageVector by lazy {
        igVector("IGPrivateLock") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7.6f, 10.6f)
                verticalLineTo(7.8f)
                curveTo(7.6f, 5.37f, 9.57f, 3.4f, 12f, 3.4f)
                curveTo(14.43f, 3.4f, 16.4f, 5.37f, 16.4f, 7.8f)
                verticalLineTo(10.6f)
                // Lock body
                moveTo(6.4f, 10.6f)
                horizontalLineTo(17.6f)
                curveTo(18.7f, 10.6f, 19.6f, 11.5f, 19.6f, 12.6f)
                verticalLineTo(18.4f)
                curveTo(19.6f, 19.5f, 18.7f, 20.4f, 17.6f, 20.4f)
                horizontalLineTo(6.4f)
                curveTo(5.3f, 20.4f, 4.4f, 19.5f, 4.4f, 18.4f)
                verticalLineTo(12.6f)
                curveTo(4.4f, 11.5f, 5.3f, 10.6f, 6.4f, 10.6f)
                close()
            }
        }
    }

    val MoreHorizontal: ImageVector by lazy {
        igVector("IGMoreHorizontal") {
            path(fill = StrokeBrush) {
                moveTo(5.8f, 10.4f)
                arcTo(1.6f, 1.6f, 0f, true, true, 5.79f, 10.4f)
                close()
                moveTo(12f, 10.4f)
                arcTo(1.6f, 1.6f, 0f, true, true, 11.99f, 10.4f)
                close()
                moveTo(18.2f, 10.4f)
                arcTo(1.6f, 1.6f, 0f, true, true, 18.19f, 10.4f)
                close()
            }
        }
    }

    val AudioOn: ImageVector by lazy {
        igVector("IGAudioOn") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 5.4f)
                lineTo(6.5f, 9f)
                horizontalLineTo(3.6f)
                verticalLineTo(15f)
                horizontalLineTo(6.5f)
                lineTo(11f, 18.6f)
                close()
                moveTo(15.2f, 8.8f)
                curveTo(16.6f, 10.2f, 16.6f, 13.8f, 15.2f, 15.2f)
                moveTo(18.1f, 6.2f)
                curveTo(20.8f, 8.9f, 20.8f, 15.1f, 18.1f, 17.8f)
            }
        }
    }

    val AudioOff: ImageVector by lazy {
        igVector("IGAudioOff") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 5.4f)
                lineTo(6.5f, 9f)
                horizontalLineTo(3.6f)
                verticalLineTo(15f)
                horizontalLineTo(6.5f)
                lineTo(11f, 18.6f)
                close()
                moveTo(15.4f, 9.4f)
                lineTo(20.6f, 14.6f)
                moveTo(20.6f, 9.4f)
                lineTo(15.4f, 14.6f)
            }
        }
    }

    val EyeViews: ImageVector by lazy {
        igVector("IGEyeViews") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(2.4f, 12f)
                curveTo(4.6f, 7.6f, 8.1f, 5.6f, 12f, 5.6f)
                curveTo(15.9f, 5.6f, 19.4f, 7.6f, 21.6f, 12f)
                curveTo(19.4f, 16.4f, 15.9f, 18.4f, 12f, 18.4f)
                curveTo(8.1f, 18.4f, 4.6f, 16.4f, 2.4f, 12f)
                close()
                moveTo(12f, 9.2f)
                arcTo(2.8f, 2.8f, 0f, true, true, 11.99f, 9.2f)
                close()
            }
        }
    }

    val NametagQr: ImageVector by lazy {
        igVector("IGNametagQr") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Top-left finder
                moveTo(4f, 4f)
                horizontalLineTo(9.5f)
                verticalLineTo(9.5f)
                horizontalLineTo(4f)
                close()
                // Top-right finder
                moveTo(14.5f, 4f)
                horizontalLineTo(20f)
                verticalLineTo(9.5f)
                horizontalLineTo(14.5f)
                close()
                // Bottom-left finder
                moveTo(4f, 14.5f)
                horizontalLineTo(9.5f)
                verticalLineTo(20f)
                horizontalLineTo(4f)
                close()
                // Bottom-right pattern
                moveTo(14.5f, 14.5f)
                horizontalLineTo(17f)
                verticalLineTo(17f)
                moveTo(14.5f, 20f)
                horizontalLineTo(20f)
                verticalLineTo(14.5f)
            }
        }
    }

    val BackChevron: ImageVector by lazy {
        igVector("IGBackChevron") {
            path(
                stroke = StrokeBrush,
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15.2f, 4.6f)
                lineTo(7.8f, 12f)
                lineTo(15.2f, 19.4f)
            }
        }
    }

    private inline fun igVector(
        name: String,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply(block).build()
}
