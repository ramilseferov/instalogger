package com.instalogger.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.instalogger.app.InstaLoggerApp
import com.instalogger.app.R
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.data.local.PostEntity
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentArchiveLauncherSheet(
    username: String,
    posts: List<PostEntity>,
    allComments: List<PostCommentEntity>,
    onStartArchive: (selectedPosts: List<PostEntity>, concurrency: Int, maxPerPost: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as InstaLoggerApp
    val activePosts = remember(posts) {
        posts.filter { !it.isVanished }.sortedByDescending { it.postedAt }
    }
    val commentsByPost = remember(allComments) { allComments.groupBy { it.postId } }
    val unscannedPostIds = remember(activePosts, commentsByPost) {
        activePosts.filter { commentsByPost[it.id].isNullOrEmpty() }.map { it.id }.toSet()
    }

    val savedConcurrency by app.settingsManager.commentArchiveConcurrency.collectAsStateWithLifecycle()
    val savedMaxPerPost by app.settingsManager.commentArchiveMaxPerPost.collectAsStateWithLifecycle()

    var selectedIds by remember(activePosts) {
        mutableStateOf(
            if (unscannedPostIds.isNotEmpty()) unscannedPostIds
            else activePosts.map { it.id }.toSet()
        )
    }
    var searchQuery by remember { mutableStateOf("") }

    val filteredPosts = remember(activePosts, searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) activePosts
        else activePosts.filter { p ->
            p.id.contains(q, ignoreCase = true) ||
                p.caption.orEmpty().contains(q, ignoreCase = true)
        }
    }

    val selectedPosts = remember(activePosts, selectedIds) {
        activePosts.filter { it.id in selectedIds }
    }

    val maxSheetHeight = rememberUniformSheetMaxHeight()

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismissSheet ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .testTag("comment_archive_launcher_sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.comment_archive_sheet_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.comment_archive_sheet_subtitle, "@$username"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SheetCloseButton(
                        onClick = dismissSheet,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }

                // Parallelism & Limit controls card
                Surface(
                    shape = ShapeTokens.LargeShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 0.dp,
                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.comment_archive_parallel_label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${savedConcurrency}x",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = AccentBlue
                            )
                        }
                        val workerValues = remember { listOf(1, 2, 3, 4, 5) }
                        AnimatedSegmentedSelector(
                            options = workerValues.map { SegmentedOption("${it}x") },
                            selectedIndex = workerValues.indexOf(savedConcurrency).coerceAtLeast(0),
                            onSelected = { idx ->
                                app.settingsManager.setCommentArchiveConcurrency(workerValues[idx])
                            },
                            height = 36.dp
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.comment_archive_limit_label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        val limitValues = remember { listOf(500, 1000, 2500, 0) }
                        AnimatedSegmentedSelector(
                            options = listOf(
                                SegmentedOption("500"),
                                SegmentedOption("1000"),
                                SegmentedOption("2500"),
                                SegmentedOption(stringResource(R.string.max_posts_limit_all))
                            ),
                            selectedIndex = limitValues.indexOf(savedMaxPerPost).let { if (it >= 0) it else 0 },
                            onSelected = { idx ->
                                app.settingsManager.setCommentArchiveMaxPerPost(limitValues[idx])
                            },
                            height = 36.dp
                        )
                    }
                }

                // Quick selection presets + combined Select All / Clear toggle
                val allPostIds = remember(activePosts) { activePosts.map { it.id }.toSet() }
                val isAllSelected = activePosts.isNotEmpty() && selectedIds.size == allPostIds.size
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = isAllSelected,
                        onClick = {
                            selectedIds = if (isAllSelected) emptySet() else allPostIds
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isAllSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (isAllSelected) {
                                    stringResource(R.string.comments_export_clear_selection)
                                } else {
                                    stringResource(R.string.comments_select_all_count, activePosts.size)
                                },
                                fontSize = 11.5.sp
                            )
                        },
                        modifier = Modifier.testTag("comment_archive_select_toggle")
                    )
                    if (unscannedPostIds.isNotEmpty() && unscannedPostIds.size < activePosts.size) {
                        FilterChip(
                            selected = selectedIds == unscannedPostIds,
                            onClick = { selectedIds = unscannedPostIds },
                            label = {
                                Text(
                                    stringResource(R.string.comment_archive_preset_unscanned, unscannedPostIds.size),
                                    fontSize = 11.5.sp
                                )
                            }
                        )
                    }
                    if (activePosts.size > 25) {
                        val top25 = activePosts.take(25).map { it.id }.toSet()
                        FilterChip(
                            selected = selectedIds == top25,
                            onClick = { selectedIds = top25 },
                            label = { Text(stringResource(R.string.comment_archive_preset_last_n, 25), fontSize = 11.5.sp) }
                        )
                    }
                    if (activePosts.size > 50) {
                        val top50 = activePosts.take(50).map { it.id }.toSet()
                        FilterChip(
                            selected = selectedIds == top50,
                            onClick = { selectedIds = top50 },
                            label = { Text(stringResource(R.string.comment_archive_preset_last_n, 50), fontSize = 11.5.sp) }
                        )
                    }
                }

                // Search posts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.comment_archive_search_posts_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp
                            ),
                            cursorBrush = SolidColor(AccentBlue),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { searchQuery = "" }
                        )
                    }
                }

                // Scrollable post picker list
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 120.dp, max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredPosts, key = { it.id }) { post ->
                        val checked = post.id in selectedIds
                        val archivedCount = commentsByPost[post.id].orEmpty().size
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (checked) AccentBlue.copy(alpha = 0.10f) else Color.Transparent)
                                .clickable {
                                    selectedIds = if (checked) selectedIds - post.id else selectedIds + post.id
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                modifier = Modifier.size(20.dp)
                            )
                            val thumbModel by produceState<Any?>(
                                initialValue = post.displayUrl.takeIf { it.isNotBlank() },
                                key1 = post.localThumbPath,
                                key2 = post.localPath,
                                key3 = post.displayUrl
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    val thumbFile = post.localThumbPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                                    val localFile = post.localPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                                    thumbFile ?: localFile ?: post.displayUrl.takeIf { it.isNotBlank() }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                if (thumbModel != null) {
                                    AsyncImage(
                                        model = thumbModel,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = post.caption?.replace("\n", " ")?.takeIf { it.isNotBlank() } ?: post.id,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (archivedCount > 0) {
                                        stringResource(R.string.comments_post_badge_comments, archivedCount)
                                    } else {
                                        stringResource(R.string.comments_post_badge_not_scanned)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (archivedCount > 0) StatusGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Launch background archive CTA
                Button(
                    onClick = {
                        if (selectedPosts.isNotEmpty()) {
                            onStartArchive(selectedPosts, savedConcurrency, savedMaxPerPost)
                            dismissSheet()
                        }
                    },
                    enabled = selectedPosts.isNotEmpty(),
                    shape = ShapeTokens.MediumShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("comment_archive_start_bg_btn")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            R.string.comment_archive_btn_start_bg,
                            selectedPosts.size,
                            savedConcurrency
                        ),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}
