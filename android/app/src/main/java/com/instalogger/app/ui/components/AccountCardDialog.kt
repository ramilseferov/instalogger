package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.R
import com.instalogger.app.data.local.TargetEntity
import com.instalogger.app.engine.InstagramAccountAbout
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.FormatUtils
import com.instalogger.app.util.QrCodeEncoder
import com.instalogger.app.util.QrMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun AccountCardDialog(
    target: TargetEntity,
    avatarSource: Any?,
    hasActiveStory: Boolean,
    localPostsCount: Int,
    onFetchAccountAbout: suspend (forceRefresh: Boolean) -> InstagramAccountAbout,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val cleanUsername = remember(target.username) { target.username.trim().trimStart('@') }
    val profileUrl = remember(cleanUsername) { "https://www.instagram.com/$cleanUsername/" }
    val displayUrl = remember(cleanUsername) { "instagram.com/$cleanUsername" }

    // Pre-compute QR matrix once off the main thread
    var qrMatrix by remember(profileUrl) { mutableStateOf<QrMatrix?>(null) }
    LaunchedEffect(profileUrl) {
        qrMatrix = withContext(Dispatchers.Default) {
            runCatching { QrCodeEncoder.encode(profileUrl) }.getOrNull()
        }
    }

    // Account "About This Account" live state (initialized from Room cache)
    var joinedDate by remember(target.username) { mutableStateOf(target.accountJoinedDate) }
    var accountCountry by remember(target.username) { mutableStateOf(target.accountCountry) }
    var isVerified by remember(target.username) { mutableStateOf(target.isVerified) }
    var requiresSession by remember(target.username) { mutableStateOf(false) }
    var isLoadingAbout by remember(target.username) { mutableStateOf(false) }
    var copiedLink by remember { mutableStateOf(false) }
    var isSharing by remember { mutableStateOf(false) }

    // Sync any DB updates into local state
    LaunchedEffect(target.accountJoinedDate, target.accountCountry, target.isVerified) {
        if (!target.accountJoinedDate.isNullOrBlank()) joinedDate = target.accountJoinedDate
        if (!target.accountCountry.isNullOrBlank()) accountCountry = target.accountCountry
        if (target.isVerified) isVerified = true
    }

    fun refreshAboutMetadata(force: Boolean) {
        if (isLoadingAbout) return
        scope.launch {
            isLoadingAbout = true
            try {
                val about = onFetchAccountAbout(force)
                if (!about.dateJoined.isNullOrBlank()) joinedDate = about.dateJoined
                if (!about.country.isNullOrBlank()) accountCountry = about.country
                if (about.isVerified != null) isVerified = about.isVerified
                requiresSession = about.requiresSession
            } catch (_: Exception) {
            } finally {
                isLoadingAbout = false
            }
        }
    }

    // Smooth GPU-only physics choreography for open, close, stagger, and interactive 3D tilt
    val openProgress = remember { Animatable(0f) }
    val scrimProgress = remember { Animatable(0f) }
    val contentStagger = remember { Animatable(0f) }
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    val dragDismissY = remember { Animatable(0f) }
    var isClosing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        launch {
            scrimProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            )
        }
        launch {
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = 340f
                )
            )
        }
        launch {
            delay(75)
            contentStagger.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        // Fetch live "About This Account" metadata in background (uses 24h Room cache when fresh)
        refreshAboutMetadata(force = false)
    }

    fun requestClose() {
        if (isClosing) return
        isClosing = true
        scope.launch {
            coroutineScope {
                launch {
                    scrimProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing)
                    )
                }
                launch {
                    openProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                    )
                }
                launch {
                    tiltX.animateTo(0f, tween(160))
                }
                launch {
                    tiltY.animateTo(0f, tween(160))
                }
            }
            onDismiss()
        }
    }

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f || isSystemInDarkTheme()
    val cardTopBg = if (isDark) Color(0xFF151C28) else Color(0xFFFFFFFF)
    val cardBottomBg = if (isDark) Color(0xFF0E131C) else Color(0xFFF4F7FC)
    val cardBorderColor = if (isDark) Color.White.copy(alpha = 0.11f) else Color(0xFFCBD5E1).copy(alpha = 0.75f)
    val innerTileBg = if (isDark) Color(0xFF1C2434).copy(alpha = 0.88f) else Color(0xFFEEF3FA)
    val innerTileBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFFD8E2F0)
    val mutedText = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryText = MaterialTheme.colorScheme.onSurface

    val cardShape = RoundedCornerShape(30.dp)
    val slideOffsetPx = with(density) { 64.dp.toPx() }
    val staggerShiftPx = with(density) { 18.dp.toPx() }
    val dismissThresholdPx = with(density) { 115.dp.toPx() }

    Dialog(
        onDismissRequest = { requestClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = !isClosing) {
            requestClose()
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("account_card_dialog")
                .background(Color.Black.copy(alpha = (0.68f * scrimProgress.value).coerceIn(0f, 0.68f)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { requestClose() }
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            // Card container — consumes taps and supports gentle 3D tilt + pull-down dismiss
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 410.dp)
                    .graphicsLayer {
                        val p = openProgress.value.coerceIn(0f, 1.06f)
                        val dismissFade = (1f - (dragDismissY.value / (dismissThresholdPx * 2.4f)).coerceIn(0f, 0.45f))
                        alpha = p.coerceIn(0f, 1f) * dismissFade
                        val scale = 0.87f + (0.13f * p) - (dragDismissY.value / (dismissThresholdPx * 14f)).coerceIn(0f, 0.06f)
                        scaleX = scale
                        scaleY = scale
                        translationY = (1f - p) * slideOffsetPx + dragDismissY.value
                        rotationX = (1f - p) * 9f + tiltX.value
                        rotationY = tiltY.value
                        cameraDistance = 14f * density.density
                    }
                    .clip(cardShape)
                    .background(Brush.verticalGradient(listOf(cardTopBg, cardBottomBg)))
                    .border(1.dp, cardBorderColor, cardShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .pointerInput(isClosing) {
                        if (isClosing) return@pointerInput
                        detectDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    if (dragDismissY.value > dismissThresholdPx) {
                                        requestClose()
                                    } else {
                                        launch {
                                            dragDismissY.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.72f, stiffness = 360f)
                                            )
                                        }
                                        launch {
                                            tiltX.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.68f, stiffness = 300f)
                                            )
                                        }
                                        launch {
                                            tiltY.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.68f, stiffness = 300f)
                                            )
                                        }
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    launch { dragDismissY.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 360f)) }
                                    launch { tiltX.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 320f)) }
                                    launch { tiltY.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 320f)) }
                                }
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                scope.launch {
                                    val nextY = (dragDismissY.value + dragAmount.y * 0.55f).coerceIn(-18f, dismissThresholdPx * 1.8f)
                                    dragDismissY.snapTo(nextY)
                                    val nextTiltY = (tiltY.value + dragAmount.x * 0.045f).coerceIn(-7.5f, 7.5f)
                                    val nextTiltX = (tiltX.value - dragAmount.y * 0.035f).coerceIn(-6.5f, 6.5f)
                                    tiltY.snapTo(nextTiltY)
                                    tiltX.snapTo(nextTiltX)
                                }
                            }
                        )
                    }
            ) {
                // Soft ambient top glow behind avatar (calm, eye-friendly depth)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(175.dp)
                ) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                AccentBlue.copy(alpha = if (isDark) 0.16f else 0.10f),
                                Color(0xFF6366F1).copy(alpha = if (isDark) 0.07f else 0.04f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.5f, 0f),
                            radius = size.width * 0.78f
                        )
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Drag indicator pill
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(mutedText.copy(alpha = 0.28f))
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Top bar: Account Card badge + Refresh + Close
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = ShapeTokens.PillShape,
                            color = AccentBlue.copy(alpha = if (isDark) 0.16f else 0.10f),
                            border = BorderStroke(0.75.dp, AccentBlue.copy(alpha = 0.30f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Badge,
                                    contentDescription = null,
                                    tint = AccentBlue,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = stringResource(R.string.account_card_title),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AccentBlue
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val refreshLabel = stringResource(R.string.account_card_refresh)
                            val closeLabel = stringResource(R.string.account_card_close)
                            val spinTransition = rememberInfiniteTransition(label = "about_refresh_spin")
                            val spinAngle by spinTransition.animateFloat(
                                initialValue = 0f,
                                targetValue = 360f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(900, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart
                                ),
                                label = "about_refresh_angle"
                            )

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("account_card_refresh_btn")
                                    .semantics {
                                        contentDescription = refreshLabel
                                        role = Role.Button
                                    }
                                    .bouncyClickable(pressScale = 0.88f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        refreshAboutMetadata(force = true)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(innerTileBg)
                                        .border(0.75.dp, innerTileBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = if (isLoadingAbout) AccentBlue else mutedText,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .graphicsLayer {
                                                rotationZ = if (isLoadingAbout) spinAngle else 0f
                                            }
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("account_card_close_btn")
                                    .semantics {
                                        contentDescription = closeLabel
                                        role = Role.Button
                                    }
                                    .bouncyClickable(pressScale = 0.88f) { requestClose() },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(innerTileBg)
                                        .border(0.75.dp, innerTileBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        tint = primaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Identity section: Avatar + Full Name + @username + badges
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val s = ((contentStagger.value - 0.0f) / 0.65f).coerceIn(0f, 1f)
                                alpha = 0.25f + 0.75f * s
                                translationY = (1f - s) * staggerShiftPx * 0.6f
                            }
                    ) {
                        val ringBrush = remember(hasActiveStory) {
                            if (hasActiveStory) {
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFFF58529),
                                        Color(0xFFDD2A7B),
                                        Color(0xFF8134AF),
                                        Color(0xFF515BD4)
                                    )
                                )
                            } else {
                                Brush.linearGradient(
                                    listOf(
                                        AccentBlue.copy(alpha = 0.85f),
                                        Color(0xFF60A5FA).copy(alpha = 0.65f)
                                    )
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(86.dp)
                                .clip(CircleShape)
                                .border(2.5.dp, ringBrush, CircleShape)
                                .padding(4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (avatarSource != null) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(avatarSource)
                                        .memoryCacheKey("card_avatar_${cleanUsername.lowercase()}_${target.avatarHash ?: target.lastCheckedAt ?: 0L}")
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = cleanUsername,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(innerTileBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Person,
                                        contentDescription = null,
                                        tint = mutedText,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        val displayName = target.fullName.trim().ifBlank { "@$cleanUsername" }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Text(
                                text = displayName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            if (isVerified) {
                                Spacer(modifier = Modifier.width(5.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = stringResource(R.string.account_card_verified),
                                    tint = AccentBlue,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(3.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "@$cleanUsername",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = AccentBlue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (target.isPrivate) {
                                Surface(
                                    shape = ShapeTokens.PillShape,
                                    color = innerTileBg,
                                    border = BorderStroke(0.75.dp, innerTileBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Lock,
                                            contentDescription = null,
                                            tint = mutedText,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.badge_private),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = mutedText
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Stats ribbon: Followers · Following · Posts
                    val postsDisplay = if (target.mediaCount > 0L) target.mediaCount else localPostsCount.toLong()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val s = ((contentStagger.value - 0.12f) / 0.65f).coerceIn(0f, 1f)
                                alpha = 0.15f + 0.85f * s
                                translationY = (1f - s) * staggerShiftPx
                            }
                            .clip(RoundedCornerShape(18.dp))
                            .background(innerTileBg)
                            .border(0.75.dp, innerTileBorder, RoundedCornerShape(18.dp))
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AccountCardStatColumn(
                            value = FormatUtils.formatCompactNumber(target.followersCount),
                            label = stringResource(R.string.followers),
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(26.dp)
                                .background(innerTileBorder)
                        )
                        AccountCardStatColumn(
                            value = FormatUtils.formatCompactNumber(target.followingCount),
                            label = stringResource(R.string.following),
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(26.dp)
                                .background(innerTileBorder)
                        )
                        AccountCardStatColumn(
                            value = FormatUtils.formatCompactNumber(postsDisplay),
                            label = stringResource(R.string.posts),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Account Origin Metadata Row: Creation Date + Country / Location
                    val unavailableText = if (requiresSession) {
                        stringResource(R.string.account_card_session_needed)
                    } else {
                        stringResource(R.string.account_card_unavailable)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .graphicsLayer {
                                val s = ((contentStagger.value - 0.24f) / 0.65f).coerceIn(0f, 1f)
                                alpha = 0.10f + 0.90f * s
                                translationY = (1f - s) * staggerShiftPx
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AccountOriginTile(
                            icon = Icons.Rounded.CalendarMonth,
                            label = stringResource(R.string.account_card_joined_label),
                            value = joinedDate,
                            fallbackValue = unavailableText,
                            isLoading = isLoadingAbout && joinedDate.isNullOrBlank(),
                            bgColor = innerTileBg,
                            borderColor = innerTileBorder,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        AccountOriginTile(
                            icon = Icons.Rounded.Public,
                            label = stringResource(R.string.account_card_country_label),
                            value = accountCountry,
                            fallbackValue = unavailableText,
                            isLoading = isLoadingAbout && accountCountry.isNullOrBlank(),
                            bgColor = innerTileBg,
                            borderColor = innerTileBorder,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Perforated ticket-style divider
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                    ) {
                        drawLine(
                            color = innerTileBorder,
                            start = Offset(0f, 0f),
                            end = Offset(size.width, 0f),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // High-contrast QR Code showcase
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val s = ((contentStagger.value - 0.34f) / 0.66f).coerceIn(0f, 1f)
                                alpha = s
                                val qrScale = 0.93f + 0.07f * s
                                scaleX = qrScale
                                scaleY = qrScale
                                translationY = (1f - s) * staggerShiftPx
                            }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = Color.White,
                            border = BorderStroke(
                                1.dp,
                                if (isDark) Color.White.copy(alpha = 0.14f) else Color(0xFFD5DFEC)
                            ),
                            shadowElevation = if (isDark) 0.dp else 2.dp
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(188.dp)
                                    .padding(14.dp)
                                    .testTag("account_card_qr_code"),
                                contentAlignment = Alignment.Center
                            ) {
                                val matrix = qrMatrix
                                if (matrix != null) {
                                    StyledQrCanvas(
                                        matrix = matrix,
                                        moduleColor = Color(0xFF0F172A),
                                        finderAccentColor = Color(0xFF0B5ED7),
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    ShimmerPlaceholderBar(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(12.dp)),
                                        baseColor = Color(0xFFE2E8F0)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = displayUrl,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Bottom Action Bar: Copy Link + Share Card
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                val s = ((contentStagger.value - 0.42f) / 0.58f).coerceIn(0f, 1f)
                                alpha = s
                                translationY = (1f - s) * (staggerShiftPx * 0.7f)
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val copySuccessMsg = stringResource(R.string.account_card_link_copied)
                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            color = if (copiedLink) StatusGreen.copy(alpha = 0.16f) else innerTileBg,
                            border = BorderStroke(
                                0.85.dp,
                                if (copiedLink) StatusGreen.copy(alpha = 0.45f) else innerTileBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("account_card_copy_btn")
                                .bouncyClickable(pressScale = 0.95f) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("instagram_url", profileUrl))
                                    copiedLink = true
                                    Toast.makeText(context, copySuccessMsg, Toast.LENGTH_SHORT).show()
                                    scope.launch {
                                        delay(1800)
                                        copiedLink = false
                                    }
                                }
                        ) {
                            AnimatedContent(
                                targetState = copiedLink,
                                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                                label = "copy_state"
                            ) { isCopied ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        tint = if (isCopied) StatusGreen else primaryText,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(7.dp))
                                    Text(
                                        text = if (isCopied) {
                                            stringResource(R.string.account_card_copied)
                                        } else {
                                            stringResource(R.string.account_card_copy_link)
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isCopied) StatusGreen else primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        val shareTitle = stringResource(R.string.account_card_share_title, cleanUsername)
                        val followersLabel = stringResource(R.string.followers)
                        val followingLabel = stringResource(R.string.following)
                        val joinedLabel = stringResource(R.string.account_card_joined_label)
                        val countryLabel = stringResource(R.string.account_card_country_label)

                        Surface(
                            shape = RoundedCornerShape(15.dp),
                            color = AccentBlue,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("account_card_share_btn")
                                .bouncyClickable(pressScale = 0.95f) {
                                    if (isSharing) return@bouncyClickable
                                    isSharing = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch {
                                        try {
                                            shareAccountCard(
                                                context = context,
                                                username = cleanUsername,
                                                fullName = target.fullName.trim(),
                                                followersCount = target.followersCount,
                                                followingCount = target.followingCount,
                                                joinedDate = joinedDate,
                                                country = accountCountry,
                                                profileUrl = profileUrl,
                                                qrMatrix = qrMatrix,
                                                shareChooserTitle = shareTitle,
                                                followersLabel = followersLabel,
                                                followingLabel = followingLabel,
                                                joinedLabel = joinedLabel,
                                                countryLabel = countryLabel
                                            )
                                        } finally {
                                            isSharing = false
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(7.dp))
                                Text(
                                    text = stringResource(R.string.account_card_share),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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
private fun AccountCardStatColumn(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AccountOriginTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String?,
    fallbackValue: String,
    isLoading: Boolean,
    bgColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier
) {
    val tileShape = RoundedCornerShape(16.dp)
    val hasRealValue = !value.isNullOrBlank()
    Column(
        modifier = modifier
            .clip(tileShape)
            .background(bgColor)
            .border(0.75.dp, borderColor, tileShape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(AccentBlue.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AccentBlue,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isLoading) {
            ShimmerPlaceholderBar(
                modifier = Modifier
                    .fillMaxWidth(0.78f)
                    .height(16.dp)
                    .clip(RoundedCornerShape(6.dp)),
                baseColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            )
        } else {
            Text(
                text = if (hasRealValue) value!! else fallbackValue,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (hasRealValue) FontWeight.SemiBold else FontWeight.Normal,
                color = if (hasRealValue) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 18.sp
            )
        }
    }
}

@Composable
private fun ShimmerPlaceholderBar(
    modifier: Modifier = Modifier,
    baseColor: Color
) {
    val transition = rememberInfiniteTransition(label = "card_shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.82f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "card_shimmer_alpha"
    )
    Box(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .background(baseColor)
    )
}

@Composable
private fun StyledQrCanvas(
    matrix: QrMatrix,
    moduleColor: Color,
    finderAccentColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val count = matrix.size
        if (count <= 0) return@Canvas
        val side = minOf(size.width, size.height)
        val cell = side / count.toFloat()
        val offsetX = (size.width - side) / 2f
        val offsetY = (size.height - side) / 2f
        val dotGap = cell * 0.08f
        val dotSize = cell - (dotGap * 2f)
        val dotRadius = CornerRadius(cell * 0.34f, cell * 0.34f)

        // Draw non-finder modules as smooth rounded dots
        for (y in 0 until count) {
            for (x in 0 until count) {
                if (matrix.isFinderZone(x, y)) continue
                if (matrix.get(x, y)) {
                    drawRoundRect(
                        color = moduleColor,
                        topLeft = Offset(offsetX + x * cell + dotGap, offsetY + y * cell + dotGap),
                        size = Size(dotSize, dotSize),
                        cornerRadius = dotRadius
                    )
                }
            }
        }

        // Draw the 3 iconic finder eyes with refined rounded geometry (100% scanner-compatible)
        val finderOrigins = arrayOf(
            0 to 0,
            (count - 7) to 0,
            0 to (count - 7)
        )
        for ((fx, fy) in finderOrigins) {
            val left = offsetX + fx * cell
            val top = offsetY + fy * cell
            val outerSize = 7f * cell
            val stroke = cell
            // Outer 7x7 ring (1-module stroke centered on ring)
            drawRoundRect(
                color = moduleColor,
                topLeft = Offset(left + stroke / 2f, top + stroke / 2f),
                size = Size(outerSize - stroke, outerSize - stroke),
                cornerRadius = CornerRadius(cell * 1.35f, cell * 1.35f),
                style = Stroke(width = stroke)
            )
            // Inner 3x3 eye
            drawRoundRect(
                color = finderAccentColor,
                topLeft = Offset(left + 2f * cell, top + 2f * cell),
                size = Size(3f * cell, 3f * cell),
                cornerRadius = CornerRadius(cell * 0.85f, cell * 0.85f)
            )
        }
    }
}

private suspend fun shareAccountCard(
    context: Context,
    username: String,
    fullName: String,
    followersCount: Long,
    followingCount: Long,
    joinedDate: String?,
    country: String?,
    profileUrl: String,
    qrMatrix: QrMatrix?,
    shareChooserTitle: String,
    followersLabel: String,
    followingLabel: String,
    joinedLabel: String,
    countryLabel: String
) {
    val summaryText = buildString {
        if (fullName.isNotBlank()) append("$fullName (@$username)\n") else append("@$username\n")
        append("$followersLabel: ${FormatUtils.formatCompactNumber(followersCount)} · $followingLabel: ${FormatUtils.formatCompactNumber(followingCount)}\n")
        if (!joinedDate.isNullOrBlank()) append("$joinedLabel: $joinedDate\n")
        if (!country.isNullOrBlank()) append("$countryLabel: $country\n")
        append(profileUrl)
    }

    val qrFile = withContext(Dispatchers.IO) {
        val matrix = qrMatrix ?: runCatching { QrCodeEncoder.encode(profileUrl) }.getOrNull()
        if (matrix == null) return@withContext null
        runCatching {
            val bmp = renderShareableQrBitmap(matrix, username, fullName)
            val shareDir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
            val outFile = File(shareDir, "account_card_${username.lowercase()}.png")
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bmp.recycle()
            outFile
        }.getOrNull()
    }

    withContext(Dispatchers.Main) {
        val intent = if (qrFile != null && qrFile.exists()) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", qrFile)
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, summaryText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, summaryText)
            }
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, shareChooserTitle))
        }
    }
}

private fun renderShareableQrBitmap(
    matrix: QrMatrix,
    username: String,
    fullName: String
): Bitmap {
    val width = 900
    val height = 1080
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)

    // Clean calm dark card background
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color(0xFF121824).toArgb() }
    canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 56f, 56f, bgPaint)

    // Header text
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 48f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AccentBlue.toArgb()
        textSize = 34f
        textAlign = Paint.Align.CENTER
    }
    val heading = fullName.ifBlank { "@$username" }
    canvas.drawText(heading, width / 2f, 118f, titlePaint)
    canvas.drawText("@$username", width / 2f, 170f, subPaint)

    // White QR plate
    val plateSize = 660f
    val plateLeft = (width - plateSize) / 2f
    val plateTop = 230f
    val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    canvas.drawRoundRect(
        RectF(plateLeft, plateTop, plateLeft + plateSize, plateTop + plateSize),
        48f,
        48f,
        whitePaint
    )

    val qrPadding = 56f
    val qrArea = plateSize - qrPadding * 2f
    val cell = qrArea / matrix.size.toFloat()
    val startX = plateLeft + qrPadding
    val startY = plateTop + qrPadding

    val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color(0xFF0F172A).toArgb() }
    val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color(0xFF0B5ED7).toArgb() }

    for (y in 0 until matrix.size) {
        for (x in 0 until matrix.size) {
            if (matrix.get(x, y)) {
                val cx = startX + x * cell
                val cy = startY + y * cell
                val isCenterEye = (x in 2..4 && y in 2..4) ||
                    (x in (matrix.size - 5)..(matrix.size - 3) && y in 2..4) ||
                    (x in 2..4 && y in (matrix.size - 5)..(matrix.size - 3))
                canvas.drawRoundRect(
                    RectF(cx + cell * 0.06f, cy + cell * 0.06f, cx + cell * 0.94f, cy + cell * 0.94f),
                    cell * 0.28f,
                    cell * 0.28f,
                    if (isCenterEye) accentPaint else darkPaint
                )
            }
        }
    }

    val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color(0xFF94A3B8).toArgb()
        textSize = 30f
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText("instagram.com/$username", width / 2f, 975f, footerPaint)

    return bitmap
}
