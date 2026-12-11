package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.SubcomposeAsyncImage
import com.instalogger.app.R
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.engine.comments.CommentAuthorInsight
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import java.util.Locale

data class CommentAuthorSelection(
    val username: String,
    val fullName: String = "",
    val avatarUrl: String? = null,
    val authorId: String? = null,
    val isVerified: Boolean = false
) {
    companion object {
        fun fromComment(comment: PostCommentEntity): CommentAuthorSelection = CommentAuthorSelection(
            username = comment.authorUsername,
            fullName = comment.authorFullName,
            avatarUrl = comment.authorAvatarUrl,
            authorId = comment.authorId,
            isVerified = comment.isAuthorVerified
        )

        fun fromInsight(author: CommentAuthorInsight): CommentAuthorSelection = CommentAuthorSelection(
            username = author.username,
            fullName = author.fullName,
            avatarUrl = author.avatarUrl,
            authorId = null,
            isVerified = author.isVerified
        )
    }
}

/**
 * Reliable circular commenter avatar that falls back cleanly to a tinted monogram initial
 * whenever the remote Instagram CDN avatar URL is missing or expired.
 */
@Composable
fun CommentAuthorAvatar(
    username: String,
    avatarUrl: String?,
    size: Dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cleanUser = username.trim().trimStart('@')
    val initial = cleanUser.take(1).uppercase(Locale.US).ifBlank { "?" }
    val baseMod = modifier
        .size(size)
        .clip(CircleShape)
        .background(AccentBlue.copy(alpha = 0.16f))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Box(
        modifier = baseMod,
        contentAlignment = Alignment.Center
    ) {
        if (!avatarUrl.isNullOrBlank()) {
            SubcomposeAsyncImage(
                model = avatarUrl,
                contentDescription = "@$cleanUser",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {
                    Text(
                        text = initial,
                        style = if (size >= 36.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue
                    )
                },
                error = {
                    Text(
                        text = initial,
                        style = if (size >= 36.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue
                    )
                }
            )
        } else {
            Text(
                text = initial,
                style = if (size >= 36.dp) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = AccentBlue
            )
        }
    }
}

fun openInstagramProfileExternally(context: Context, username: String) {
    val clean = username.trim().trimStart('@')
    if (clean.isBlank()) return
    val url = "https://www.instagram.com/$clean/"
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }.onFailure {
        Toast.makeText(
            context,
            context.getString(R.string.error_open_instagram),
            Toast.LENGTH_SHORT
        ).show()
    }
}

/**
 * Quick profile action card for any comment author.
 * Lets the user open the commenter's Instagram profile, inspect their HD avatar,
 * filter the thread by that commenter, track them, or copy their handle.
 */
@Composable
fun CommentAuthorProfileDialog(
    author: CommentAuthorSelection,
    isFilteredByAuthor: Boolean,
    onToggleFilterAuthor: (String) -> Unit,
    onTrackAuthor: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val cleanUser = remember(author.username) { author.username.trim().trimStart('@') }
    var showHdAvatarPreview by remember(cleanUser) { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .testTag("comment_author_profile_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Tappable Avatar -> HD Preview
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(2.dp, AccentBlue.copy(alpha = 0.45f), CircleShape)
                        .clickable { showHdAvatarPreview = true }
                        .testTag("comment_author_avatar_preview_trigger"),
                    contentAlignment = Alignment.Center
                ) {
                    CommentAuthorAvatar(
                        username = cleanUser,
                        avatarUrl = author.avatarUrl,
                        size = 66.dp
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "@$cleanUser",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (author.isVerified) {
                            Icon(
                                imageVector = Icons.Default.Verified,
                                contentDescription = "Verified",
                                tint = AccentBlue,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (author.fullName.isNotBlank()) {
                        Text(
                            text = author.fullName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Primary: Open on Instagram
                    Button(
                        onClick = {
                            openInstagramProfileExternally(context, cleanUser)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("comment_author_open_instagram_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.comment_author_open_instagram),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // View HD Profile Photo
                    FilledTonalButton(
                        onClick = { showHdAvatarPreview = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("comment_author_view_photo_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoCamera,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.comment_author_view_avatar_hd),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Filter comments by this author
                    OutlinedButton(
                        onClick = {
                            onToggleFilterAuthor(cleanUser)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("comment_author_filter_btn")
                    ) {
                        Icon(
                            imageVector = if (isFilteredByAuthor) Icons.Default.FilterAltOff else Icons.Default.FilterAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (isFilteredByAuthor) R.string.comment_author_clear_filter
                                else R.string.comment_author_filter_comments
                            ),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Secondary row: Track + Copy @username
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onTrackAuthor(cleanUser)
                                onDismiss()
                            },
                            shape = ShapeTokens.PillShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("comment_author_track_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsNone,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.comment_author_track_short),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Instagram Username", "@$cleanUser"))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.comment_author_copied_toast, "@$cleanUser"),
                                    Toast.LENGTH_SHORT
                                ).show()
                                onDismiss()
                            },
                            shape = ShapeTokens.PillShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("comment_author_copy_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.comment_author_copy_handle),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHdAvatarPreview) {
        ImagePreviewDialog(
            imagePath = author.avatarUrl?.takeIf { it.isNotBlank() } ?: "",
            username = cleanUser,
            remoteHdUrl = author.avatarUrl?.takeIf { it.isNotBlank() },
            userId = author.authorId?.takeIf { it.isNotBlank() },
            onDismiss = { showHdAvatarPreview = false }
        )
    }
}
