package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.instalogger.app.R
import com.instalogger.app.data.local.NotificationEntity
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusRed
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun NotificationItem(
    notification: NotificationEntity,
    onMarkRead: () -> Unit,
    onDelete: () -> Unit,
    onOpenTarget: (String, Int) -> Unit = { _, _ -> },
    onOpenMedia: ((NotificationEntity) -> Unit)? = null,
    modifier: Modifier = Modifier,
    animateEntry: Boolean = true
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val cardShape = ShapeTokens.LargeShape
    val currentLang by com.instalogger.app.util.LanguageManager.currentLanguage.collectAsState()

    val formattedTime = remember(notification.timestamp, currentLang) {
        formatRelativeTimestamp(context, notification.timestamp)
    }
    val (localizedTitle, localizedMessage) = remember(
        notification.id,
        notification.title,
        notification.message,
        notification.eventType,
        notification.mediaType,
        notification.subtitleMeta,
        currentLang
    ) {
        com.instalogger.app.util.LanguageManager.localizeNotification(context, notification)
    }
    val visuals = remember(notification.eventType, notification.mediaType, localizedTitle, localizedMessage) {
        resolveEventVisualSpec(
            eventType = notification.eventType,
            hintText = "$localizedTitle $localizedMessage",
            mediaType = notification.mediaType
        )
    }
    val targetTab = remember(notification.eventType) {
        resolveProfileTabForEvent(notification.eventType)
    }
    val showRichMediaCard = remember(notification.eventType, notification.mediaThumbnailPath, notification.mediaType) {
        isRichMediaEventType(notification.eventType)
    }
    val canDirectOpenMedia = remember(notification.eventType) {
        val t = notification.eventType.lowercase(Locale.ROOT)
        t in setOf("repost_added", "repost_vanished", "post_added", "post_vanished")
    }

    val isUnread = !notification.isRead

    val containerColor by animateColorAsState(
        targetValue = if (isUnread) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(260),
        label = "notif_container_color"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isUnread) visuals.accentColor.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        animationSpec = tween(260),
        label = "notif_border_color"
    )
    val unreadStripAlpha by animateFloatAsState(
        targetValue = if (isUnread) 1f else 0.22f,
        animationSpec = tween(260),
        label = "notif_unread_strip"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(if (isUnread) 1.25.dp else ShapeTokens.BorderSubtle, borderColor, cardShape)
            .bouncyClickable(pressScale = 0.985f) {
                if (isUnread) onMarkRead()
                if (notification.username.isNotBlank()) {
                    onOpenTarget(notification.username, targetTab)
                }
            },
        shape = cardShape,
        color = containerColor,
        tonalElevation = if (isUnread) 2.dp else 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            // Permanent left semantic accent bar
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(visuals.accentColor.copy(alpha = unreadStripAlpha))
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedEventIconBadge(
                        spec = visuals,
                        isHighlighted = isUnread,
                        animatePulse = false,
                        size = 42.dp,
                        animateEntry = animateEntry
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (notification.username.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = "@${notification.username}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = visuals.accentColor.copy(alpha = if (isUnread) 0.16f else 0.10f)
                            ) {
                                Text(
                                    text = stringResource(visuals.badgeLabelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isUnread) visuals.accentColor else visuals.accentColor.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = formattedTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Action Slot: Mark-Read Button (hides cleanly once read) + Delete Button
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val actionShape = ShapeTokens.SmallShape

                        AnimatedVisibility(
                            visible = isUnread,
                            enter = fadeIn(tween(180)) + expandHorizontally(tween(200), expandFrom = Alignment.End),
                            exit = fadeOut(tween(150)) + shrinkHorizontally(tween(200), shrinkTowards = Alignment.End)
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .size(38.dp)
                                    .bouncyClickable(pressScale = 0.88f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onMarkRead()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(actionShape)
                                        .background(AccentBlue.copy(alpha = 0.14f))
                                        .border(ShapeTokens.BorderSubtle, AccentBlue.copy(alpha = 0.45f), actionShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = stringResource(R.string.action_mark_read),
                                        tint = AccentBlue,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .bouncyClickable(pressScale = 0.85f) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDelete()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(actionShape)
                                    .background(StatusRed.copy(alpha = 0.10f))
                                    .border(ShapeTokens.BorderSubtle, StatusRed.copy(alpha = 0.22f), actionShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = StatusRed,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                // Title + Rich Media Preview Card OR Structured Visual Diff Strip
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = localizedTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isUnread) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (canDirectOpenMedia && onOpenMedia != null) {
                            Modifier.bouncyClickable(pressScale = 0.98f) {
                                if (isUnread) onMarkRead()
                                onOpenMedia(notification)
                            }
                        } else {
                            Modifier
                        }
                    )

                    if (showRichMediaCard) {
                        RichEventMediaPreviewCard(
                            eventType = notification.eventType,
                            mediaThumbnailPath = notification.mediaThumbnailPath,
                            mediaType = notification.mediaType,
                            refId = notification.refId,
                            subtitleMeta = notification.subtitleMeta,
                            detailMessage = localizedMessage,
                            onMediaClick = if (canDirectOpenMedia && onOpenMedia != null) {
                                {
                                    if (isUnread) onMarkRead()
                                    onOpenMedia(notification)
                                }
                            } else null,
                            animateEntry = animateEntry
                        )
                    } else if (localizedMessage.isNotBlank()) {
                        VisualDiffTransitionBlock(
                            eventType = notification.eventType,
                            oldValue = null,
                            newValue = null,
                            fallbackMessage = localizedMessage,
                            actorAvatarUrl = notification.mediaThumbnailPath
                        )
                    }
                }
            }
        }
    }
}

private fun formatRelativeTimestamp(context: android.content.Context, timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diffMs = (now - timestamp).coerceAtLeast(0L)
    val activeLocale = com.instalogger.app.util.LanguageManager.getLocale(
        com.instalogger.app.util.LanguageManager.currentLanguage.value
    )
    val clockStr = SimpleDateFormat("HH:mm", activeLocale).format(Date(timestamp))
    val dateStr = SimpleDateFormat("dd.MM HH:mm", activeLocale).format(Date(timestamp))

    return when {
        diffMs < 60_000L -> "${com.instalogger.app.util.LanguageManager.getString(context, R.string.time_just_now)} · $clockStr"
        diffMs < 3_600_000L -> "${com.instalogger.app.util.LanguageManager.getString(context, R.string.time_minutes_ago, (diffMs / 60_000L).toInt())} · $clockStr"
        diffMs < 86_400_000L -> "${com.instalogger.app.util.LanguageManager.getString(context, R.string.time_hours_ago, (diffMs / 3_600_000L).toInt())} · $clockStr"
        else -> dateStr
    }
}
