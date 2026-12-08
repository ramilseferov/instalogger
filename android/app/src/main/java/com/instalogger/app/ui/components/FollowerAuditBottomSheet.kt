package com.instalogger.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.google.gson.Gson
import com.instalogger.app.R
import com.instalogger.app.data.local.FollowerAuditEntity
import com.instalogger.app.engine.InstagramUserSummary
import com.instalogger.app.ui.animation.bouncyClickable
import com.instalogger.app.ui.theme.AccentBlue
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusAmber
import com.instalogger.app.ui.theme.StatusGreen
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.ArchiveDirectoryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

private val RedLost = StatusRed
private val OrangeLost = StatusAmber
private val GreenGained = StatusGreen
private val BlueGained = AccentBlue

data class FilterPill(
    val eventType: String,
    val titleRes: Int,
    val color: Color,
    val icon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowerAuditBottomSheet(
    targetUsername: String,
    initialTab: Int = 0,
    initialFilter: String = "follower_lost",
    audits: List<FollowerAuditEntity>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val app = context.applicationContext as com.instalogger.app.InstaLoggerApp
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(initialTab) }
    var selectedFilter by remember { mutableStateOf(initialFilter) }
    var searchQuery by remember { mutableStateOf("") }

    var followersList by remember { mutableStateOf<List<InstagramUserSummary>>(emptyList()) }
    var followingList by remember { mutableStateOf<List<InstagramUserSummary>>(emptyList()) }
    var isLoadingLists by remember { mutableStateOf(true) }
    var isAuditingLive by remember { mutableStateOf(false) }

    val gson = remember { Gson() }

    fun parseUserListSafe(rawJson: String?): List<InstagramUserSummary> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = gson.fromJson(rawJson, Array<InstagramUserSummary?>::class.java) ?: return@runCatching emptyList()
            val seen = LinkedHashSet<String>()
            val cleaned = ArrayList<InstagramUserSummary>(arr.size)
            for (item in arr) {
                if (item == null) continue
                @Suppress("USELESS_ELVIS")
                val safeUser = (item.username ?: "").trim()
                if (safeUser.isBlank()) continue
                @Suppress("USELESS_ELVIS")
                val safeId = (item.id ?: "").trim()
                @Suppress("USELESS_ELVIS")
                val safeFull = (item.fullName ?: "").trim()
                val dedupKey = safeUser.lowercase(Locale.ROOT)
                if (seen.add(dedupKey)) {
                    cleaned.add(
                        InstagramUserSummary(
                            id = safeId,
                            username = safeUser,
                            fullName = safeFull,
                            profilePicUrl = item.profilePicUrl,
                            isPrivate = item.isPrivate,
                            isVerified = item.isVerified
                        )
                    )
                }
            }
            cleaned
        }.getOrDefault(emptyList())
    }

    suspend fun loadListsFromDisk() {
        val safeTargetSegment = targetUsername.trim().trimStart('@').replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.isNotBlank() && it != "." && it != ".." }
        // 1. Read followers.json safely (never throw uncaught FileNotFoundException / EACCES)
        val followersJson = runCatching {
            ArchiveDirectoryManager.getUserArchiveJson(context, targetUsername, "followers.json")
                ?: safeTargetSegment?.let { seg ->
                    File("/storage/emulated/0/instalogger/archives/$seg/followers.json")
                        .takeIf { it.exists() && it.canRead() }?.readText()
                }
        }.getOrNull()
        val parsedFollowers = parseUserListSafe(followersJson)

        // 2. Read following.json safely
        val followingJson = runCatching {
            ArchiveDirectoryManager.getUserArchiveJson(context, targetUsername, "following.json")
                ?: safeTargetSegment?.let { seg ->
                    File("/storage/emulated/0/instalogger/archives/$seg/following.json")
                        .takeIf { it.exists() && it.canRead() }?.readText()
                }
        }.getOrNull()
        val parsedFollowing = parseUserListSafe(followingJson)

        withContext(Dispatchers.Main) {
            followersList = parsedFollowers
            followingList = parsedFollowing
            isLoadingLists = false
        }
    }

    fun triggerLiveFollowerFetch() {
        if (isAuditingLive) return
        scope.launch {
            isAuditingLive = true
            withContext(Dispatchers.IO) {
                try {
                    // Use ProfileInspector's completeness-guarded & 2-scan verified sync
                    // so partial API slices never overwrite followers.json or cause phantom unfollows.
                    app.profileInspector.refreshRelationshipsForTarget(targetUsername)
                    loadListsFromDisk()
                } catch (_: Exception) {}
            }
            isAuditingLive = false
        }
    }

    LaunchedEffect(targetUsername) {
        isLoadingLists = true
        val canFetchAudience = withContext(Dispatchers.IO) {
            loadListsFromDisk()
            val target = app.database.targetDao().getTarget(targetUsername)
            val allowSession = target?.resolvedSessionPolicy() != com.instalogger.app.data.local.TargetSessionPolicy.NO_SESSION
            (allowSession && app.sessionManager.hasSession()) ||
                app.relayGatewayManager.isOperational(com.instalogger.app.engine.gateway.GatewayFeature.AUDIENCE)
        }
        if (followersList.isEmpty() && followingList.isEmpty() && canFetchAudience) {
            triggerLiveFollowerFetch()
        }
    }

    val filterPills = listOf(
        FilterPill("follower_lost", R.string.filter_unfollowers, RedLost, Icons.Rounded.PersonRemoveAlt1),
        FilterPill("following_lost", R.string.filter_unfollowed_by_target, OrangeLost, Icons.Rounded.PersonOff),
        FilterPill("follower_gained", R.string.filter_new_followers, GreenGained, Icons.Rounded.PersonAddAlt1),
        FilterPill("following_gained", R.string.filter_new_following, BlueGained, Icons.Rounded.GroupAdd)
    )

    val filteredAudits = remember(audits, selectedFilter) {
        audits.filter { it.eventType == selectedFilter }
    }

    val filteredFollowers = remember(followersList, searchQuery) {
        if (searchQuery.isBlank()) followersList
        else followersList.filter {
            it.username.contains(searchQuery.trim(), ignoreCase = true) ||
            it.fullName.contains(searchQuery.trim(), ignoreCase = true)
        }
    }

    val filteredFollowing = remember(followingList, searchQuery) {
        if (searchQuery.isBlank()) followingList
        else followingList.filter {
            it.username.contains(searchQuery.trim(), ignoreCase = true) ||
            it.fullName.contains(searchQuery.trim(), ignoreCase = true)
        }
    }

    val maxSheetHeight = rememberUniformSheetMaxHeight()

    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismissSheet ->
        val handleBackOrClose: () -> Unit = {
            if (searchQuery.isNotEmpty()) {
                searchQuery = ""
            } else {
                dismissSheet()
            }
        }
        BackHandler(enabled = searchQuery.isNotEmpty()) {
            searchQuery = ""
        }
        com.instalogger.app.util.LanguageManager.ProvideLocalizedContext {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(maxSheetHeight)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.audit_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "@$targetUsername",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RotatingRefreshButton(
                        isRefreshing = isAuditingLive || isLoadingLists,
                        onClick = { triggerLiveFollowerFetch() }
                    )

                    SheetCloseButton(
                        onClick = handleBackOrClose,
                        contentDescription = stringResource(R.string.action_close)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Main 3-Tab Navigator (Followers, Following, Changes)
            SlidingPillTabRow(
                tabs = listOf(
                    TabItem(
                        title = stringResource(R.string.tab_followers_list, followersList.size),
                        icon = Icons.Default.People
                    ),
                    TabItem(
                        title = stringResource(R.string.tab_following_list, followingList.size),
                        icon = Icons.Default.PersonAdd
                    ),
                    TabItem(
                        title = stringResource(R.string.tab_audit_diffs, audits.size),
                        icon = Icons.Default.History
                    )
                ),
                selectedIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            when (selectedTab) {
                0 -> {
                    // Followers Tab
                    UserListTabContent(
                        users = filteredFollowers,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        emptyTitle = stringResource(R.string.audit_empty_title),
                        emptyDesc = stringResource(R.string.empty_followers_desc),
                        isLoading = isLoadingLists || isAuditingLive,
                        onRefresh = { triggerLiveFollowerFetch() },
                        context = context
                    )
                }
                1 -> {
                    // Following Tab
                    UserListTabContent(
                        users = filteredFollowing,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        emptyTitle = stringResource(R.string.audit_empty_title),
                        emptyDesc = stringResource(R.string.empty_following_desc),
                        isLoading = isLoadingLists || isAuditingLive,
                        onRefresh = { triggerLiveFollowerFetch() },
                        context = context
                    )
                }
                2 -> {
                    // Changes / Audit Diffs Tab
                    AuditDiffsTabContent(
                        filterPills = filterPills,
                        selectedFilter = selectedFilter,
                        onFilterSelect = { selectedFilter = it },
                        audits = audits,
                        filteredAudits = filteredAudits,
                        context = context
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun UserListTabContent(
    users: List<InstagramUserSummary>,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    emptyTitle: String,
    emptyDesc: String,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    context: Context
) {
    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text(stringResource(R.string.search_users_placeholder), fontSize = 14.sp) },
            leadingIcon = {
                Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            singleLine = true,
            shape = ShapeTokens.PillShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedBorderColor = AccentBlue,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            )
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (isLoading && users.isEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                userScrollEnabled = false
            ) {
                items(6) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(ShapeTokens.MediumShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.45f)
                                    .height(12.dp)
                                    .clip(ShapeTokens.PillShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.28f)
                                    .height(10.dp)
                                    .clip(ShapeTokens.PillShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                            )
                        }
                    }
                }
            }
        } else if (users.isEmpty()) {
            UnifiedEmptyState(
                title = emptyTitle,
                description = emptyDesc,
                icon = Icons.Default.Group,
                actionLabel = stringResource(R.string.action_refresh_list),
                actionIcon = Icons.Default.Refresh,
                onActionClick = onRefresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(users, key = { idx, u -> "${u.id}_${u.username}_$idx" }) { _, user ->
                    UserSummaryCard(
                        user = user,
                        onCopyUsername = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("username", user.username)
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, context.getString(R.string.msg_username_copied, user.username), Toast.LENGTH_SHORT).show()
                        },
                        onOpenInstagram = {
                            val uri = Uri.parse("https://instagram.com/${user.username}")
                            val intent = Intent(Intent.ACTION_VIEW, uri)
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, context.getString(R.string.error_open_instagram), Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun UserSummaryCard(
    user: InstagramUserSummary,
    onCopyUsername: () -> Unit,
    onOpenInstagram: () -> Unit
) {
    val cardShape = ShapeTokens.MediumShape
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, cardShape),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // User Avatar
            if (!user.profilePicUrl.isNullOrBlank()) {
                AsyncImage(
                    model = user.profilePicUrl,
                    contentDescription = user.username,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // User Info
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "@${user.username}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (user.isPrivate) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Private",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                if (user.fullName.isNotBlank()) {
                    Text(
                        text = user.fullName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Action Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(
                    onClick = onCopyUsername,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }

                IconButton(
                    onClick = onOpenInstagram,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Open",
                        tint = AccentBlue,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AuditDiffsTabContent(
    filterPills: List<FilterPill>,
    selectedFilter: String,
    onFilterSelect: (String) -> Unit,
    audits: List<FollowerAuditEntity>,
    filteredAudits: List<FollowerAuditEntity>,
    context: Context
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filterPills) { pill ->
                val isSelected = selectedFilter == pill.eventType
                val count = audits.count { it.eventType == pill.eventType }

                Surface(
                    modifier = Modifier
                        .clip(ShapeTokens.PillShape)
                        .bouncyClickable(pressScale = 0.94f) { onFilterSelect(pill.eventType) },
                    shape = ShapeTokens.PillShape,
                    color = if (isSelected) pill.color.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (isSelected) {
                        androidx.compose.foundation.BorderStroke(1.5.dp, pill.color)
                    } else {
                        androidx.compose.foundation.BorderStroke(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = pill.icon,
                            contentDescription = null,
                            tint = if (isSelected) pill.color else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(pill.titleRes),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) pill.color else MaterialTheme.colorScheme.onSurface
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isSelected) pill.color else MaterialTheme.colorScheme.outlineVariant)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "$count",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (filteredAudits.isEmpty()) {
            val currentPill = filterPills.firstOrNull { it.eventType == selectedFilter }
            UnifiedEmptyState(
                title = stringResource(R.string.audit_empty_title),
                description = stringResource(R.string.audit_empty_desc),
                icon = currentPill?.icon ?: Icons.Default.Group,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredAudits, key = { it.id }) { audit ->
                    FollowerAuditItemCard(
                        audit = audit,
                        onCopyUsername = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText("username", audit.username)
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, context.getString(R.string.msg_username_copied, audit.username), Toast.LENGTH_SHORT).show()
                        },
                        onOpenInstagram = {
                            val uri = Uri.parse("https://instagram.com/${audit.username}")
                            val intent = Intent(Intent.ACTION_VIEW, uri)
                            try {
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, context.getString(R.string.error_open_instagram), Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FollowerAuditItemCard(
    audit: FollowerAuditEntity,
    onCopyUsername: () -> Unit,
    onOpenInstagram: () -> Unit
) {
    val cardShape = ShapeTokens.MediumShape
    val timeFormat = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    val formattedDate = remember(audit.timestamp) { timeFormat.format(Date(audit.timestamp)) }
    val spec = remember(audit.eventType) { resolveEventVisualSpec(audit.eventType) }
    val badgeColor = spec.accentColor
    val isGain = audit.eventType.endsWith("_gained")

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .border(1.dp, badgeColor.copy(alpha = 0.28f), cardShape),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(badgeColor.copy(alpha = 0.85f))
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(52.dp),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    val avatarModel by produceState<Any?>(
                        initialValue = audit.profilePicUrl?.takeIf { it.isNotBlank() },
                        key1 = audit.localAvatarPath,
                        key2 = audit.profilePicUrl
                    ) {
                        value = withContext(Dispatchers.IO) {
                            val localFile = audit.localAvatarPath?.let { File(it) }
                            when {
                                localFile != null && localFile.exists() && localFile.length() > 0L -> localFile
                                !audit.profilePicUrl.isNullOrBlank() -> audit.profilePicUrl
                                else -> null
                            }
                        }
                    }

                    if (avatarModel != null) {
                        AsyncImage(
                            model = avatarModel,
                            contentDescription = audit.username,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .border(1.5.dp, badgeColor.copy(alpha = 0.45f), CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(badgeColor.copy(alpha = 0.12f))
                                .border(1.5.dp, badgeColor.copy(alpha = 0.35f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = spec.icon,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    // Expressive semantic circular badge on bottom-right of avatar
                    Box(
                        modifier = Modifier
                            .offset(x = 2.dp, y = 2.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                            .border(2.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = spec.icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }

                // User Info + Structured Event Status Pill
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "@${audit.username}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (audit.fullName.isNotBlank()) {
                        Text(
                            text = audit.fullName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = badgeColor.copy(alpha = 0.14f),
                            border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = if (isGain) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown,
                                    contentDescription = null,
                                    tint = badgeColor,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(spec.badgeLabelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Text(
                            text = formattedDate,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            fontSize = 11.sp
                        )
                    }
                }

                // Quick Actions
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = onCopyUsername,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    IconButton(
                        onClick = onOpenInstagram,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open",
                            tint = AccentBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
