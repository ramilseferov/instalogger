package com.instalogger.app.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.TargetSessionPolicy
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

@Composable
fun ImagePreviewDialog(
    imagePath: String,
    username: String? = null,
    remoteHdUrl: String? = null,
    userId: String? = null,
    hasActiveStory: Boolean = false,
    onOpenActiveStory: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var activeLocalFile by remember(imagePath) {
        mutableStateOf<File?>(null)
    }
    var activeModel by remember(imagePath) {
        mutableStateOf<Any>(if (imagePath.startsWith("http")) imagePath else File(imagePath))
    }
    var imageWidth by remember(imagePath) { mutableIntStateOf(0) }
    var imageHeight by remember(imagePath) { mutableIntStateOf(0) }
    var isUpgradingHd by remember(imagePath) { mutableStateOf(false) }
    var isHdUpgraded by remember(imagePath) { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var justSaved by remember { mutableStateOf(false) }
    var isSharing by remember { mutableStateOf(false) }

    // Smooth zoom & pan state
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val entryAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entryAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 420f
            )
        )
    }

    // Measure local image resolution and upgrade to true 1080x1080 HD if currently low-res (< 640px)
    LaunchedEffect(imagePath, username, remoteHdUrl, userId) {
        withContext(Dispatchers.IO) {
            val resolvedFile = if (!imagePath.startsWith("http")) {
                File(imagePath).takeIf { it.exists() && it.length() > 0L }
            } else {
                null
            }
            if (resolvedFile != null) {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(resolvedFile.absolutePath, opts)
                withContext(Dispatchers.Main) {
                    activeLocalFile = resolvedFile
                    activeModel = resolvedFile
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        imageWidth = opts.outWidth
                        imageHeight = opts.outHeight
                    }
                }
            }

            val currentWidth = withContext(Dispatchers.Main) { imageWidth }
            val needsHdUpgrade = (currentWidth in 1..639 || currentWidth == 0) && (!username.isNullOrBlank() || !remoteHdUrl.isNullOrBlank())
            if (needsHdUpgrade) {
                withContext(Dispatchers.Main) { isUpgradingHd = true }
                try {
                    val targetPolicy = username?.takeIf { it.isNotBlank() }?.let {
                        app.database.targetDao().getTarget(it)?.resolvedSessionPolicy()
                    }
                    val cookie = if (targetPolicy == TargetSessionPolicy.NO_SESSION) {
                        null
                    } else {
                        app.sessionManager.getCookieString().takeIf { it.isNotBlank() }
                    }
                    val bestUrl = if (!username.isNullOrBlank()) {
                        app.instagramEngine.fetchBestHdAvatarUrl(username, userId, cookie) ?: remoteHdUrl
                    } else {
                        remoteHdUrl
                    }
                    if (!bestUrl.isNullOrBlank()) {
                        val safeName = (username ?: "avatar").replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val hdCacheFile = File(context.cacheDir, "hd_preview_${safeName}_${System.currentTimeMillis()}.jpg")
                        val bytes = app.instagramEngine.downloadImage(bestUrl, hdCacheFile)
                        if (bytes > 0 && hdCacheFile.exists() && hdCacheFile.length() > 0L) {
                            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(hdCacheFile.absolutePath, opts)
                            val newW = opts.outWidth
                            val newH = opts.outHeight
                            if (newW >= imageWidth && newW > 0) {
                                withContext(Dispatchers.Main) {
                                    activeLocalFile = hdCacheFile
                                    activeModel = hdCacheFile
                                    imageWidth = newW
                                    imageHeight = newH
                                    isHdUpgraded = newW >= 640
                                }
                            } else {
                                hdCacheFile.delete()
                            }
                        } else {
                            hdCacheFile.delete()
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    withContext(Dispatchers.Main) { isUpgradingHd = false }
                }
            }
        }
    }

    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (zoomScale * zoomChange).coerceIn(1f, 4f)
        zoomScale = nextScale
        if (nextScale <= 1.01f) {
            panOffset = Offset.Zero
        } else {
            val maxX = (viewportSize.width * (nextScale - 1f)) / 2f
            val maxY = (viewportSize.height * (nextScale - 1f)) / 2f
            panOffset = Offset(
                x = (panOffset.x + panChange.x).coerceIn(-maxX, maxX),
                y = (panOffset.y + panChange.y).coerceIn(-maxY, maxY)
            )
        }
    }

    val animatedScale by animateFloatAsState(
        targetValue = zoomScale,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "avatar_zoom_scale"
    )

    suspend fun resolveReadableFile(): File? = withContext(Dispatchers.IO) {
        val current = activeLocalFile
        if (current != null && current.exists() && current.length() > 0L) {
            return@withContext current
        }
        val url = (activeModel as? String)?.takeIf { it.startsWith("http") } ?: remoteHdUrl
        if (!url.isNullOrBlank()) {
            val tmp = File(context.cacheDir, "playback_tmp/avatar_export_${System.currentTimeMillis()}.jpg")
            tmp.parentFile?.mkdirs()
            val bytes = app.instagramEngine.downloadImage(url, tmp)
            if (bytes > 0 && tmp.exists() && tmp.length() > 0L) {
                activeLocalFile = tmp
                return@withContext tmp
            }
        }
        null
    }

    fun handleSaveToGallery() {
        if (isSaving) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            isSaving = true
            val ok = try {
                val src = resolveReadableFile()
                if (src != null) {
                    saveImageFileToGallery(
                        context = context,
                        sourceFile = src,
                        username = username ?: "profile"
                    )
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            }
            isSaving = false
            if (ok) {
                justSaved = true
                Toast.makeText(context, context.getString(R.string.avatar_viewer_saved_gallery), Toast.LENGTH_SHORT).show()
                delay(2200)
                justSaved = false
            } else {
                Toast.makeText(context, context.getString(R.string.avatar_viewer_save_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun handleShareImage() {
        if (isSharing) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            isSharing = true
            try {
                val src = resolveReadableFile()
                if (src != null) {
                    val shareUri = withContext(Dispatchers.IO) {
                        val shareDir = File(context.cacheDir, "playback_tmp").apply { mkdirs() }
                        val safeUser = (username ?: "avatar").trim().trimStart('@').replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val shareFile = File(shareDir, "${safeUser}_avatar_hd.jpg")
                        src.copyTo(shareFile, overwrite = true)
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareFile)
                    }
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, shareUri)
                        if (!username.isNullOrBlank()) {
                            putExtra(Intent.EXTRA_SUBJECT, "@$username")
                        }
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.avatar_viewer_share)))
                } else {
                    Toast.makeText(context, context.getString(R.string.avatar_viewer_save_failed), Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(context, context.getString(R.string.avatar_viewer_save_failed), Toast.LENGTH_SHORT).show()
            } finally {
                isSharing = false
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        BackHandler { onDismiss() }

        val aspectRatio = remember(imageWidth, imageHeight) {
            if (imageWidth > 0 && imageHeight > 0) {
                (imageWidth.toFloat() / imageHeight.toFloat()).coerceIn(0.6f, 1.8f)
            } else {
                1f
            }
        }
        val isHd = imageWidth >= 640 || isHdUpgraded

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF508080A).copy(alpha = 0.96f * entryAnim.value))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = 2.4f
                            }
                        }
                    )
                }
        ) {
            // Centered true 1:1 / natural aspect ratio HD photo canvas (NEVER vertically stretched!)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { viewportSize = it }
                    .transformable(state = transformableState),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .aspectRatio(aspectRatio)
                        .graphicsLayer {
                            val s = (0.90f + 0.10f * entryAnim.value) * animatedScale
                            scaleX = s
                            scaleY = s
                            translationX = panOffset.x
                            translationY = panOffset.y
                            alpha = entryAnim.value
                        }
                        .clip(RoundedCornerShape(if (zoomScale > 1.05f) 4.dp else 22.dp))
                        .background(Color(0xFF141417)),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(activeModel)
                            .size(Size.ORIGINAL)
                            .crossfade(220)
                            .listener(
                                onSuccess = { _, result ->
                                    val d = result.drawable
                                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                                        if (imageWidth == 0 || d.intrinsicWidth >= imageWidth) {
                                            imageWidth = d.intrinsicWidth
                                            imageHeight = d.intrinsicHeight
                                        }
                                    }
                                }
                            )
                            .build(),
                        contentDescription = stringResource(R.string.preview_title),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            // Top translucent gradient scrim + Header Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (!username.isNullOrBlank()) "@${username.trimStart('@')}" else stringResource(R.string.preview_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (imageWidth > 0 && imageHeight > 0) {
                                Surface(
                                    shape = ShapeTokens.PillShape,
                                    color = if (isHd) StatusGreen.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.14f),
                                    border = BorderStroke(
                                        0.75.dp,
                                        if (isHd) StatusGreen.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.22f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (isHd) {
                                            Icon(
                                                imageVector = Icons.Rounded.HighQuality,
                                                contentDescription = null,
                                                tint = StatusGreen,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = if (isHd) "${imageWidth}×${imageHeight} · HD" else "${imageWidth}×${imageHeight}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isHd) StatusGreen else Color.White.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = isUpgradingHd,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(180))
                            ) {
                                Surface(
                                    shape = ShapeTokens.PillShape,
                                    color = AccentBlue.copy(alpha = 0.20f),
                                    border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = AccentBlue,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.avatar_viewer_loading_hd),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White.copy(alpha = 0.92f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasActiveStory && onOpenActiveStory != null) {
                            Surface(
                                shape = ShapeTokens.PillShape,
                                color = Color(0xFFDD2A7B).copy(alpha = 0.24f),
                                border = BorderStroke(0.9.dp, Color(0xFFDD2A7B).copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .bouncyClickable(pressScale = 0.92f) {
                                        onDismiss()
                                        onOpenActiveStory()
                                    }
                                    .testTag("avatar_viewer_open_story_btn")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayCircleOutline,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.badge_active_story),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        SheetCloseButton(
                            onClick = onDismiss,
                            contentDescription = stringResource(R.string.dialog_close),
                            isDarkOverlay = true
                        )
                    }
                }
            }

            // Bottom floating glass action dock (Download to Gallery, Share, Zoom)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0xFF18181C).copy(alpha = 0.92f),
                    border = BorderStroke(0.85.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Save to Gallery
                        AvatarDockActionButton(
                            icon = if (justSaved) Icons.Rounded.Check else Icons.Rounded.Download,
                            label = if (justSaved) stringResource(R.string.avatar_viewer_saved_short) else stringResource(R.string.avatar_viewer_download),
                            accent = if (justSaved) StatusGreen else AccentBlue,
                            isBusy = isSaving,
                            filled = true,
                            onClick = { handleSaveToGallery() },
                            modifier = Modifier.testTag("avatar_viewer_download_btn")
                        )

                        // Share
                        AvatarDockActionButton(
                            icon = Icons.Rounded.Share,
                            label = stringResource(R.string.avatar_viewer_share),
                            accent = Color.White,
                            isBusy = isSharing,
                            filled = false,
                            onClick = { handleShareImage() },
                            modifier = Modifier.testTag("avatar_viewer_share_btn")
                        )

                        // Zoom Toggle
                        val isZoomed = zoomScale > 1.05f
                        Surface(
                            shape = CircleShape,
                            color = if (isZoomed) AccentBlue.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                            border = BorderStroke(0.8.dp, if (isZoomed) AccentBlue.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.14f)),
                            modifier = Modifier
                                .size(44.dp)
                                .bouncyClickable(pressScale = 0.90f) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (isZoomed) {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        zoomScale = 2.4f
                                    }
                                }
                                .testTag("avatar_viewer_zoom_btn")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isZoomed) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                                    contentDescription = stringResource(R.string.avatar_viewer_zoom),
                                    tint = if (isZoomed) AccentBlue else Color.White,
                                    modifier = Modifier.size(20.dp)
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
private fun AvatarDockActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    isBusy: Boolean,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (filled) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f),
        border = BorderStroke(0.85.dp, if (filled) accent.copy(alpha = 0.50f) else Color.White.copy(alpha = 0.14f)),
        modifier = modifier.bouncyClickable(enabled = !isBusy, pressScale = 0.94f, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = accent
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (filled) accent else Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

private suspend fun saveImageFileToGallery(
    context: Context,
    sourceFile: File,
    username: String
): Boolean = withContext(Dispatchers.IO) {
    val safeUser = username.trim().trimStart('@').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "profile" }
    val fileName = "${safeUser}_avatar_${System.currentTimeMillis()}.jpg"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/InstaLogger")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        try {
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out)
                }
            } ?: return@withContext false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    } else {
        try {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "InstaLogger").apply { mkdirs() }
            val dest = File(dir, fileName)
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
