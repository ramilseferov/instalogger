package com.instalogger.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.instalogger.app.R
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.StatusAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.cleanDisplayText
import java.io.File
import java.text.NumberFormat
import java.util.Locale

data class EventVisualSpec(
    val icon: ImageVector,
    val accentColor: Color,
    val secondaryColor: Color,
    val badgeLabelRes: Int,
    val cornerPipIcon: ImageVector? = null,
    val cornerPipColor: Color? = null
)

private val numericArrowRegex = Regex("""(\d[\d,.\s]*)\s*(?:->|→)\s*(\d[\d,.\s]*)""")
private val signedDeltaRegex = Regex("""\(([+-]\d+)\)""")

private fun parseCleanNumber(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    val cleaned = raw.replace(",", "").replace(" ", "").replace(".", "").trim()
    return cleaned.toLongOrNull()
}

private fun detectDeltaDirection(
    oldValue: String? = null,
    newValue: String? = null,
    hintText: String? = null
): Int {
    val o = parseCleanNumber(oldValue)
    val n = parseCleanNumber(newValue)
    if (o != null && n != null) {
        return when {
            n > o -> 1
            n < o -> -1
            else -> 0
        }
    }
    if (!hintText.isNullOrBlank()) {
        val m = numericArrowRegex.find(hintText)
        if (m != null) {
            val a = parseCleanNumber(m.groupValues[1])
            val b = parseCleanNumber(m.groupValues[2])
            if (a != null && b != null) {
                return when {
                    b > a -> 1
                    b < a -> -1
                    else -> 0
                }
            }
        }
        val dm = signedDeltaRegex.find(hintText)?.groupValues?.getOrNull(1)
        if (!dm.isNullOrBlank()) {
            if (dm.startsWith("+")) return 1
            if (dm.startsWith("-")) return -1
        }
    }
    return 0
}

fun resolveProfileTabForEvent(eventType: String): Int {
    return when (eventType.lowercase(Locale.ROOT)) {
        "post_added", "post_vanished", "post_count_change" -> 1
        "comment_tracker_new", "comment_tracker_deleted", "comment_deleted" -> 2
        "repost_added", "repost_vanished" -> 3
        "story_posted", "story_added", "story_vanished",
        "highlight_added", "highlight_updated", "highlight_vanished", "highlight_item_vanished" -> 4
        "avatar_change" -> 5
        else -> 0
    }
}

fun isRichMediaEventType(eventType: String): Boolean {
    return eventType.lowercase(Locale.ROOT) in setOf(
        "post_added",
        "post_vanished",
        "repost_added",
        "repost_vanished",
        "story_posted",
        "story_added",
        "story_vanished",
        "highlight_added",
        "highlight_updated",
        "highlight_vanished",
        "highlight_item_vanished",
        "avatar_change"
    )
}

fun resolveEventVisualSpec(
    eventType: String,
    oldValue: String? = null,
    newValue: String? = null,
    hintText: String? = null,
    mediaType: String? = null
): EventVisualSpec {
    val type = eventType.lowercase(Locale.ROOT)
    val dir = detectDeltaDirection(oldValue, newValue, hintText)
    val mType = mediaType.orEmpty().lowercase(Locale.ROOT)

    return when (type) {
        "follower_gained" -> EventVisualSpec(
            icon = Icons.Rounded.PersonAddAlt1,
            accentColor = StatusGreen,
            secondaryColor = Color(0xFF059669),
            badgeLabelRes = R.string.notif_badge_follower_gained,
            cornerPipIcon = Icons.Rounded.Add,
            cornerPipColor = StatusGreen
        )
        "follower_lost" -> EventVisualSpec(
            icon = Icons.Rounded.PersonRemoveAlt1,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFE11D48),
            badgeLabelRes = R.string.notif_badge_follower_lost,
            cornerPipIcon = Icons.Rounded.Remove,
            cornerPipColor = StatusRed
        )
        "following_gained" -> EventVisualSpec(
            icon = Icons.Rounded.GroupAdd,
            accentColor = AccentBlue,
            secondaryColor = Color(0xFF2563EB),
            badgeLabelRes = R.string.notif_badge_following_gained,
            cornerPipIcon = Icons.Rounded.Add,
            cornerPipColor = AccentBlue
        )
        "following_lost" -> EventVisualSpec(
            icon = Icons.Rounded.PersonOff,
            accentColor = StatusAmber,
            secondaryColor = Color(0xFFEA580C),
            badgeLabelRes = R.string.notif_badge_following_lost,
            cornerPipIcon = Icons.Rounded.Remove,
            cornerPipColor = StatusAmber
        )
        "followers_change", "follower_count_change" -> {
            if (dir < 0) {
                EventVisualSpec(
                    icon = Icons.AutoMirrored.Rounded.TrendingDown,
                    accentColor = StatusRed,
                    secondaryColor = Color(0xFFE11D48),
                    badgeLabelRes = R.string.notif_badge_followers,
                    cornerPipIcon = Icons.Rounded.SouthEast,
                    cornerPipColor = StatusRed
                )
            } else {
                EventVisualSpec(
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    accentColor = StatusGreen,
                    secondaryColor = Color(0xFF059669),
                    badgeLabelRes = R.string.notif_badge_followers,
                    cornerPipIcon = Icons.Rounded.NorthEast,
                    cornerPipColor = StatusGreen
                )
            }
        }
        "following_change", "following_count_change" -> {
            if (dir < 0) {
                EventVisualSpec(
                    icon = Icons.Rounded.GroupRemove,
                    accentColor = StatusAmber,
                    secondaryColor = Color(0xFFEA580C),
                    badgeLabelRes = R.string.notif_badge_following,
                    cornerPipIcon = Icons.Rounded.SouthEast,
                    cornerPipColor = StatusAmber
                )
            } else {
                EventVisualSpec(
                    icon = Icons.Rounded.Groups,
                    accentColor = Color(0xFF6366F1),
                    secondaryColor = AccentBlue,
                    badgeLabelRes = R.string.notif_badge_following,
                    cornerPipIcon = Icons.Rounded.NorthEast,
                    cornerPipColor = Color(0xFF6366F1)
                )
            }
        }
        "follower_spike" -> EventVisualSpec(
            icon = Icons.Rounded.Bolt,
            accentColor = StatusAmber,
            secondaryColor = Color(0xFFF97316),
            badgeLabelRes = R.string.notif_badge_spike,
            cornerPipIcon = Icons.AutoMirrored.Rounded.TrendingUp,
            cornerPipColor = StatusAmber
        )
        "follower_pool_flush", "following_pool_flush" -> EventVisualSpec(
            icon = Icons.Rounded.Layers,
            accentColor = AccentBlue,
            secondaryColor = Color(0xFF6366F1),
            badgeLabelRes = R.string.notif_badge_pool
        )
        "avatar_change" -> EventVisualSpec(
            icon = Icons.Rounded.FaceRetouchingNatural,
            accentColor = Color(0xFF8B5CF6),
            secondaryColor = Color(0xFFEC4899),
            badgeLabelRes = R.string.notif_badge_avatar
        )
        "bio_change", "name_change" -> EventVisualSpec(
            icon = Icons.Rounded.EditNote,
            accentColor = Color(0xFF14B8A6),
            secondaryColor = Color(0xFF0EA5E9),
            badgeLabelRes = R.string.notif_badge_profile
        )
        "privacy_change" -> {
            val isNowPrivate = newValue?.contains("GİZLİ", true) == true ||
                newValue?.contains("PRIVATE", true) == true ||
                newValue?.contains("ЗАКРЫТ", true) == true ||
                hintText?.contains("-> GİZLİ", true) == true ||
                hintText?.contains("-> PRIVATE", true) == true
            EventVisualSpec(
                icon = if (isNowPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                accentColor = if (isNowPrivate) StatusAmber else StatusGreen,
                secondaryColor = if (isNowPrivate) Color(0xFFEA580C) else Color(0xFF059669),
                badgeLabelRes = R.string.notif_badge_privacy
            )
        }
        "post_added" -> EventVisualSpec(
            icon = when {
                mType.contains("video") || mType.contains("reel") -> Icons.Rounded.VideoLibrary
                mType.contains("carousel") -> Icons.Rounded.Collections
                else -> Icons.Rounded.AddPhotoAlternate
            },
            accentColor = StatusGreen,
            secondaryColor = AccentBlue,
            badgeLabelRes = R.string.notif_badge_new_post,
            cornerPipIcon = Icons.Rounded.Add,
            cornerPipColor = StatusGreen
        )
        "post_count_change" -> EventVisualSpec(
            icon = Icons.Rounded.GridView,
            accentColor = AccentBlue,
            secondaryColor = Color(0xFF0EA5E9),
            badgeLabelRes = R.string.notif_badge_posts,
            cornerPipIcon = if (dir < 0) Icons.Rounded.Remove else Icons.Rounded.Add,
            cornerPipColor = if (dir < 0) StatusRed else AccentBlue
        )
        "post_vanished" -> EventVisualSpec(
            icon = Icons.Rounded.HideImage,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFE11D48),
            badgeLabelRes = R.string.notif_badge_posts,
            cornerPipIcon = Icons.Rounded.DeleteOutline,
            cornerPipColor = StatusRed
        )
        "repost_added" -> EventVisualSpec(
            icon = Icons.Rounded.Repeat,
            accentColor = Color(0xFF9333EA),
            secondaryColor = Color(0xFFEC4899),
            badgeLabelRes = R.string.notif_badge_repost
        )
        "repost_vanished" -> EventVisualSpec(
            icon = Icons.Rounded.DeleteSweep,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFE11D48),
            badgeLabelRes = R.string.notif_badge_repost
        )
        "comment_tracker_new" -> EventVisualSpec(
            icon = Icons.Rounded.Forum,
            accentColor = AccentBlue,
            secondaryColor = Color(0xFF0EA5E9),
            badgeLabelRes = R.string.notif_badge_comment,
            cornerPipIcon = Icons.Rounded.NotificationsActive,
            cornerPipColor = AccentBlue
        )
        "comment_tracker_deleted", "comment_deleted" -> EventVisualSpec(
            icon = Icons.Rounded.CommentsDisabled,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFE11D48),
            badgeLabelRes = R.string.notif_badge_comment_deleted,
            cornerPipIcon = Icons.Rounded.DeleteOutline,
            cornerPipColor = StatusRed
        )
        "story_posted", "story_added" -> EventVisualSpec(
            icon = Icons.Rounded.PlayCircle,
            accentColor = Color(0xFFEC4899),
            secondaryColor = Color(0xFFF97316),
            badgeLabelRes = R.string.notif_badge_story
        )
        "story_vanished" -> EventVisualSpec(
            icon = Icons.Rounded.HistoryToggleOff,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFEC4899),
            badgeLabelRes = R.string.notif_badge_story
        )
        "highlight_added", "highlight_updated" -> EventVisualSpec(
            icon = Icons.Rounded.CollectionsBookmark,
            accentColor = Color(0xFF06B6D4),
            secondaryColor = AccentBlue,
            badgeLabelRes = R.string.notif_badge_highlight
        )
        "highlight_vanished", "highlight_item_vanished" -> EventVisualSpec(
            icon = Icons.Rounded.LayersClear,
            accentColor = StatusRed,
            secondaryColor = Color(0xFFF97316),
            badgeLabelRes = R.string.notif_badge_highlight
        )
        else -> EventVisualSpec(
            icon = Icons.Rounded.NotificationsActive,
            accentColor = AccentBlue,
            secondaryColor = Color(0xFF6366F1),
            badgeLabelRes = R.string.notif_badge_system
        )
    }
}

/**
 * Animated dual-tone rounded icon badge with semantic gradient ring and optional corner direction pip.
 * Replaces dull flat icons across notifications, audit timelines, and follower audits.
 */
@Composable
fun AnimatedEventIconBadge(
    spec: EventVisualSpec,
    isHighlighted: Boolean = true,
    animatePulse: Boolean = false,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier,
    animateEntry: Boolean = true
) {
    var entered by remember { mutableStateOf(!animateEntry) }
    LaunchedEffect(Unit) {
        if (!entered) entered = true
    }

    val entryScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.90f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "event_badge_entry_scale"
    )
    val entryAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0.45f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "event_badge_entry_alpha"
    )

    val badgeShape = RoundedCornerShape(13.dp)
    val primaryTint = if (isHighlighted) spec.accentColor else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = entryScale
                scaleY = entryScale
                alpha = entryAlpha
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(badgeShape)
                .background(
                    if (isHighlighted) {
                        Brush.linearGradient(
                            colors = listOf(
                                spec.accentColor.copy(alpha = 0.22f),
                                spec.secondaryColor.copy(alpha = 0.10f)
                            )
                        )
                    } else {
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        )
                    }
                )
                .border(
                    width = if (isHighlighted) 1.25.dp else 0.75.dp,
                    brush = Brush.linearGradient(
                        colors = if (isHighlighted) {
                            listOf(
                                spec.accentColor.copy(alpha = 0.65f),
                                spec.secondaryColor.copy(alpha = 0.30f)
                            )
                        } else {
                            listOf(
                                MaterialTheme.colorScheme.outlineVariant,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    ),
                    shape = badgeShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = primaryTint,
                modifier = Modifier.size(size * 0.50f)
            )
        }

        if (spec.cornerPipIcon != null && isHighlighted) {
            val pipColor = spec.cornerPipColor ?: spec.accentColor
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 3.dp, y = 3.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(pipColor)
                    .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = spec.cornerPipIcon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

/**
 * Rich structured diff visual for audit logs and notifications — completely eliminates raw ASCII
 * "old -> new" strings by rendering animated Material 3 pills, directional icons, and delta chips.
 */
@Composable
fun VisualDiffTransitionBlock(
    eventType: String,
    oldValue: String?,
    newValue: String?,
    fallbackMessage: String? = null,
    actorAvatarUrl: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val type = eventType.lowercase(Locale.ROOT)
    val cleanOld = oldValue?.cleanDisplayText()?.trim().orEmpty()
    val cleanNew = newValue?.cleanDisplayText()?.trim().orEmpty()
    val cleanFallback = fallbackMessage?.cleanDisplayText()?.trim().orEmpty()
    val numberFmt = remember { NumberFormat.getNumberInstance(Locale.getDefault()) }

    // 1. Relationship Actor Events (follower_gained, follower_lost, following_gained, following_lost)
    if (type in setOf("follower_gained", "follower_lost", "following_gained", "following_lost")) {
        val isGain = type.endsWith("_gained")
        val accent = when (type) {
            "follower_gained" -> StatusGreen
            "follower_lost" -> StatusRed
            "following_gained" -> AccentBlue
            else -> StatusAmber
        }
        val actorHandle = when {
            cleanNew.startsWith("@") -> cleanNew
            cleanOld.startsWith("@") -> cleanOld
            cleanNew.isNotBlank() && !cleanNew.contains(" ") -> "@$cleanNew"
            cleanOld.isNotBlank() && !cleanOld.contains(" ") -> "@$cleanOld"
            else -> Regex("@([A-Za-z0-9._]+)").find(cleanFallback)?.value.orEmpty()
        }
        val displaySubtitle = cleanFallback.takeIf { it.isNotBlank() && !it.equals(actorHandle, true) }

        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = accent.copy(alpha = 0.09f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.28f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f))
                        .border(1.25.dp, accent.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (!actorAvatarUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = remember(actorAvatarUrl) {
                                ImageRequest.Builder(context)
                                    .data(actorAvatarUrl)
                                    .size(120)
                                    .crossfade(true)
                                    .build()
                            },
                            contentDescription = actorHandle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = if (isGain) Icons.Rounded.PersonAddAlt1 else Icons.Rounded.PersonRemoveAlt1,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    if (actorHandle.isNotBlank()) {
                        Text(
                            text = actorHandle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!displaySubtitle.isNullOrBlank()) {
                        Text(
                            text = displaySubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.18f),
                    border = BorderStroke(0.75.dp, accent.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = if (isGain) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isGain) "+1" else "-1",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = accent
                        )
                    }
                }
            }
        }
        return
    }

    // 2. Numeric Transition (either explicit old/new numbers or parsed from "120 -> 125" in message)
    val explicitOldNum = parseCleanNumber(cleanOld)
    val explicitNewNum = parseCleanNumber(cleanNew)
    val parsedArrow = if (explicitOldNum == null || explicitNewNum == null) {
        numericArrowRegex.find(cleanFallback)
    } else null

    val numOld = explicitOldNum ?: parsedArrow?.groupValues?.getOrNull(1)?.let(::parseCleanNumber)
    val numNew = explicitNewNum ?: parsedArrow?.groupValues?.getOrNull(2)?.let(::parseCleanNumber)

    if (numOld != null && numNew != null) {
        val delta = numNew - numOld
        val isPositive = delta >= 0L
        val deltaColor = when {
            delta > 0L -> StatusGreen
            delta < 0L -> StatusRed
            else -> AccentBlue
        }
        val deltaText = if (delta > 0L) "+${numberFmt.format(delta)}" else numberFmt.format(delta)

        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text = numberFmt.format(numOld),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = deltaColor,
                    modifier = Modifier.size(16.dp)
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = deltaColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, deltaColor.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = numberFmt.format(numNew),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Surface(
                    shape = CircleShape,
                    color = deltaColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, deltaColor.copy(alpha = 0.48f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = if (isPositive) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = deltaColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = deltaText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = deltaColor
                        )
                    }
                }
            }
        }
        return
    }

    // 3. Privacy State Transition (Lock -> LockOpen pills)
    if (type == "privacy_change" && cleanOld.isNotBlank() && cleanNew.isNotBlank()) {
        val oldPrivate = cleanOld.contains("GİZLİ", true) || cleanOld.contains("PRIVATE", true) || cleanOld.contains("ЗАКРЫТ", true)
        val newPrivate = cleanNew.contains("GİZLİ", true) || cleanNew.contains("PRIVATE", true) || cleanNew.contains("ЗАКРЫТ", true)
        val newColor = if (newPrivate) StatusAmber else StatusGreen

        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (oldPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = cleanOld,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = newColor,
                modifier = Modifier.size(16.dp)
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = newColor.copy(alpha = 0.14f),
                border = BorderStroke(1.25.dp, newColor.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (newPrivate) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        tint = newColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = cleanNew,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = newColor
                    )
                }
            }
        }
        return
    }

    // 4. Structured Before / After Diff Block (Bio, Name, etc. — zero ASCII "->")
    if (cleanOld.isNotBlank() && cleanNew.isNotBlank() && cleanOld != cleanNew) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DiffLineStrip(
                label = stringResource(R.string.audit_diff_before),
                value = cleanOld,
                icon = Icons.Rounded.RemoveCircleOutline,
                accent = StatusRed
            )
            DiffLineStrip(
                label = stringResource(R.string.audit_diff_after),
                value = cleanNew,
                icon = Icons.Rounded.AddCircleOutline,
                accent = StatusGreen
            )
        }
        return
    }

    // 5. Single structured value / rich info strip
    val singleText = when {
        cleanNew.isNotBlank() -> cleanNew
        cleanOld.isNotBlank() -> cleanOld
        else -> cleanFallback
    }
    if (singleText.isNotBlank()) {
        val spec = resolveEventVisualSpec(eventType, oldValue, newValue, singleText)
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = spec.accentColor.copy(alpha = 0.08f),
            border = BorderStroke(0.75.dp, spec.accentColor.copy(alpha = 0.24f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = spec.accentColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = singleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun DiffLineStrip(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.07f),
        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.26f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(15.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Rich visual media preview card embedded inside Notifications and Profile Audit Timeline entries.
 * Displays a crisp sized thumbnail (Vault file or CDN URL), media type pill (Photo/Video/Carousel/Reel/Story/Highlight/Repost),
 * context line (original author for reposts, highlight title, or shortcode), caption snippet, and archive/deleted status pill.
 */
@Composable
fun RichEventMediaPreviewCard(
    eventType: String,
    mediaThumbnailPath: String?,
    mediaType: String?,
    refId: String?,
    subtitleMeta: String?,
    detailMessage: String?,
    onMediaClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    animateEntry: Boolean = true,
    username: String = ""
) {
    val context = LocalContext.current
    val type = eventType.lowercase(Locale.ROOT)
    val mType = mediaType.orEmpty().lowercase(Locale.ROOT)
    val spec = remember(type, mType) {
        resolveEventVisualSpec(eventType = type, mediaType = mType)
    }

    var entered by remember { mutableStateOf(!animateEntry) }
    LaunchedEffect(Unit) {
        if (!entered) entered = true
    }
    val enterScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.97f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "rich_media_enter"
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "rich_media_alpha"
    )

    val isVanished = type.endsWith("_vanished")
    val isStoryOrHighlight = type.startsWith("story_") || type.startsWith("highlight_")
    val isAvatar = type == "avatar_change" || mType == "avatar"
    val isRepost = type.startsWith("repost_") || mType.startsWith("repost_")
    val isVideo = mType.contains("video") || mType.contains("reel")
    val isCarousel = mType.contains("carousel")

    val resolvedPreview by produceState(
        initialValue = com.instalogger.app.util.ResolvedNotificationPreview(
            model = null,
            hasLocalFile = false,
            isVideoSource = isVideo
        ),
        eventType,
        username,
        mediaThumbnailPath,
        mediaType,
        refId
    ) {
        value = com.instalogger.app.util.NotificationMediaPreviewHelper.resolvePreview(
            context = context,
            eventType = eventType,
            username = username,
            mediaThumbnailPath = mediaThumbnailPath,
            mediaType = mediaType,
            refId = refId,
            subtitleMeta = subtitleMeta
        )
    }

    val hasLocalVaultFile = resolvedPreview.hasLocalFile
    val imageModel = resolvedPreview.model
    val effectiveIsVideo = isVideo || resolvedPreview.isVideoSource

    val mediaTypeLabel = when {
        isAvatar -> stringResource(R.string.notif_badge_avatar)
        mType == "story_video" || (type.startsWith("story_") && effectiveIsVideo) ->
            "${stringResource(R.string.notif_media_type_story)} · ${stringResource(R.string.notif_media_type_video)}"
        mType == "story_image" || type.startsWith("story_") -> stringResource(R.string.notif_media_type_story)
        mType == "highlight_video" || (type.startsWith("highlight_") && effectiveIsVideo) ->
            "${stringResource(R.string.notif_media_type_highlight)} · ${stringResource(R.string.notif_media_type_video)}"
        mType == "highlight_image" || type.startsWith("highlight_") -> stringResource(R.string.notif_media_type_highlight)
        isRepost && effectiveIsVideo -> "${stringResource(R.string.notif_media_type_repost)} · ${stringResource(R.string.notif_media_type_video)}"
        isRepost && isCarousel -> "${stringResource(R.string.notif_media_type_repost)} · ${stringResource(R.string.notif_media_type_carousel)}"
        isRepost -> stringResource(R.string.notif_media_type_repost)
        mType.contains("reel") -> stringResource(R.string.notif_media_type_reel)
        effectiveIsVideo -> stringResource(R.string.notif_media_type_video)
        isCarousel -> stringResource(R.string.notif_media_type_carousel)
        else -> stringResource(R.string.notif_media_type_photo)
    }

    val mediaTypeIcon = when {
        isAvatar -> Icons.Rounded.AccountCircle
        isRepost -> Icons.Rounded.Repeat
        type.startsWith("highlight_") -> Icons.Rounded.CollectionsBookmark
        type.startsWith("story_") -> Icons.Rounded.PlayCircle
        effectiveIsVideo -> Icons.Rounded.Videocam
        isCarousel -> Icons.Rounded.Collections
        else -> Icons.Rounded.Photo
    }

    val archiveStage = com.instalogger.app.util.AdaptiveNotificationSync.extractStage(subtitleMeta)
    val cleanSub = com.instalogger.app.util.AdaptiveNotificationSync.stripStage(subtitleMeta).cleanDisplayText().trim()
    val cleanDetail = detailMessage?.cleanDisplayText()?.trim().orEmpty()
    val primaryContext = when {
        isRepost && cleanSub.startsWith("@") -> {
            val author = cleanSub.substringBefore("·").trim()
            stringResource(R.string.notif_repost_by_format, author)
        }
        cleanSub.isNotBlank() -> cleanSub
        !refId.isNullOrBlank() && (type.startsWith("post_") || isRepost) -> "/p/$refId"
        else -> ""
    }
    val secondaryCaption = when {
        isRepost && cleanSub.contains("·") -> cleanSub.substringAfter("·").trim()
        cleanDetail.isNotBlank() && !cleanDetail.equals(primaryContext, ignoreCase = true) -> cleanDetail
        else -> ""
    }

    val cardShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = enterScale
                scaleY = enterScale
                alpha = enterAlpha
            }
            .clip(cardShape)
            .then(
                if (onMediaClick != null) {
                    Modifier.clickable(onClick = onMediaClick)
                } else {
                    Modifier
                }
            ),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.62f),
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left Thumbnail Box (Portrait 3:4 for Story/Highlight, Circle for Avatar, Square for Post/Repost/Video)
            val thumbShape = when {
                isAvatar -> CircleShape
                else -> RoundedCornerShape(12.dp)
            }
            val thumbModifier = when {
                isAvatar -> Modifier.size(54.dp)
                isStoryOrHighlight -> Modifier.width(54.dp).height(72.dp)
                else -> Modifier.size(66.dp)
            }

            Box(
                modifier = thumbModifier
                    .clip(thumbShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                spec.accentColor.copy(alpha = 0.14f),
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        )
                    )
                    .border(
                        width = if (isAvatar) 1.25.dp else 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        shape = thumbShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (imageModel != null) {
                    AsyncImage(
                        model = remember(imageModel) {
                            ImageRequest.Builder(context)
                                .data(imageModel)
                                .size(260)
                                .crossfade(180)
                                .build()
                        },
                        contentDescription = mediaTypeLabel,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (effectiveIsVideo && !isAvatar) {
                        // Subtle bottom scrim + clean centered play pill so playable videos stand out calmly
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.16f))
                        )
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.58f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                } else {
                    Icon(
                        imageVector = mediaTypeIcon,
                        contentDescription = null,
                        tint = spec.accentColor.copy(alpha = 0.9f),
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Corner overlay indicator for vanished / carousel / repost
                if (!isAvatar) {
                    val cornerIcon = when {
                        isVanished -> Icons.Rounded.DeleteOutline
                        isCarousel -> Icons.Rounded.Collections
                        isRepost && !effectiveIsVideo -> Icons.Rounded.Repeat
                        else -> null
                    }
                    if (cornerIcon != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isVanished) StatusRed.copy(alpha = 0.88f)
                                    else Color.Black.copy(alpha = 0.62f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = cornerIcon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }

            // Right Metadata Column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = spec.accentColor.copy(alpha = 0.13f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = mediaTypeIcon,
                                contentDescription = null,
                                tint = spec.accentColor,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = mediaTypeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = spec.accentColor,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }

                    if (isVanished) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = StatusRed.copy(alpha = 0.13f)
                        ) {
                            Text(
                                text = stringResource(R.string.notif_status_vanished_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusRed,
                                fontSize = 10.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    } else if (hasLocalVaultFile || archiveStage == com.instalogger.app.util.AdaptiveNotificationSync.STAGE_ARCHIVED) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = StatusGreen.copy(alpha = 0.12f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = StatusGreen,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = stringResource(R.string.notif_status_archived_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = StatusGreen,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    } else if (archiveStage == com.instalogger.app.util.AdaptiveNotificationSync.STAGE_DOWNLOADING) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = AccentBlue.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = stringResource(R.string.notif_status_downloading_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentBlue,
                                fontSize = 10.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    } else if (archiveStage == com.instalogger.app.util.AdaptiveNotificationSync.STAGE_FAILED) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = StatusRed.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = stringResource(R.string.notif_status_failed_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusRed,
                                fontSize = 10.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    } else if (archiveStage == com.instalogger.app.util.AdaptiveNotificationSync.STAGE_QUEUED) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = StatusAmber.copy(alpha = 0.12f)
                        ) {
                            Text(
                                text = stringResource(R.string.notif_status_queued_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = StatusAmber,
                                fontSize = 10.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    }
                }

                if (primaryContext.isNotBlank()) {
                    Text(
                        text = primaryContext,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (secondaryCaption.isNotBlank()) {
                    Text(
                        text = secondaryCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
            }

            if (onMediaClick != null) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (effectiveIsVideo) Icons.Rounded.PlayArrow else Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
