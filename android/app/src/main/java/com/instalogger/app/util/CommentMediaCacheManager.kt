package com.instalogger.app.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import coil.Coil
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.google.gson.JsonParser
import com.instalogger.app.data.local.AppDatabase
import com.instalogger.app.data.local.CommentMediaAssetEntity
import com.instalogger.app.data.local.PostCommentEntity
import com.instalogger.app.engine.InstagramEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class SavedCommentMediaResult(
    val success: Boolean,
    val savedDisplayPath: String? = null,
    val shareUri: Uri? = null,
    val mimeType: String = "image/gif",
    val errorMessage: String? = null
)

/**
 * Cloud-first, single-copy deduplicated cache and silent metadata hydrator for comment GIFs & stickers.
 *
 * Guarantees:
 * - Zero eager binary downloads: GIFs stream from cloud into Coil's bounded shared disk cache on view.
 * - Strict deduplication: every comment referencing the same GIF shares ONE cache key (`cgif_<dedupKey>`),
 *   so 100 comments using the same reaction GIF take disk space at most once.
 * - Silent background metadata hydration: persists & enriches metadata invisibly with zero UI noise.
 * - Explicit on-demand saving: binaries are only written to Downloads when the user taps Download.
 */
class CommentMediaCacheManager(
    private val context: Context,
    private val database: AppDatabase
) {
    private val silentScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hydratedOembedKeys = ConcurrentHashMap.newKeySet<String>()

    private val httpClient = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.MEDIA_DOWNLOAD,
        connectTimeoutSeconds = 12,
        readTimeoutSeconds = 20,
        followRedirects = true
    ).build()

    private val oembedClient = com.instalogger.app.engine.network.NetworkTransportFactory.buildOrFallback(
        category = com.instalogger.app.engine.network.TrafficCategory.INSTAGRAM_API,
        connectTimeoutSeconds = 4,
        readTimeoutSeconds = 5,
        followRedirects = true
    ).build()

    companion object {
        private const val CACHE_KEY_PREFIX = "cgif_"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun resolveDedupKey(comment: PostCommentEntity): String? {
            val existing = comment.mediaAttachmentKey?.trim()?.takeIf { it.isNotBlank() }
            if (existing != null) return existing
            val url = comment.mediaAttachmentUrl?.trim()?.takeIf { it.isNotBlank() }
                ?: comment.mediaPreviewUrl?.trim()?.takeIf { it.isNotBlank() }
                ?: return null
            return InstagramEngine.computeCommentMediaDedupKey(null, url)
        }

        fun diskCacheKeyFor(dedupKey: String, variantIndex: Int = 0): String =
            if (variantIndex <= 0) "$CACHE_KEY_PREFIX$dedupKey" else "${CACHE_KEY_PREFIX}${dedupKey}_v$variantIndex"

        /**
         * Builds an ordered, deduplicated list of direct loadable media URLs for a comment GIF/sticker.
         * Automatically converts Giphy HTML page URLs into direct `media.giphy.com` GIFs and appends
         * reliable Giphy CDN fallback variants when a Giphy ID is known.
         */
        fun buildCandidateUrls(comment: PostCommentEntity): List<String> {
            val out = LinkedHashSet<String>()
            fun addNormalized(raw: String?) {
                val trimmed = raw?.trim().orEmpty()
                if (trimmed.isBlank()) return
                val normalized = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper
                    .normalizeCommentMediaUrl(trimmed)
                    .ifBlank { if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else "" }
                if (normalized.isNotBlank()) out.add(normalized)
            }

            addNormalized(comment.mediaAttachmentUrl)
            addNormalized(comment.mediaPreviewUrl)

            val giphyId = sequenceOf(
                comment.mediaAttachmentKey?.removePrefix("giphy_")?.removePrefix("gif_"),
                comment.mediaAttachmentUrl,
                comment.mediaPreviewUrl
            ).mapNotNull {
                com.instalogger.app.engine.gateway.providers.ProviderHttpHelper.extractGiphyId(it)
            }.firstOrNull()

            if (!giphyId.isNullOrBlank()) {
                out.add("https://media.giphy.com/media/$giphyId/giphy.gif")
                out.add("https://media.giphy.com/media/$giphyId/200.gif")
                out.add("https://i.giphy.com/media/$giphyId/giphy.gif")
            }
            return out.toList()
        }

        fun buildAnimatedImageRequest(
            context: Context,
            dedupKey: String,
            remoteUrl: String,
            variantIndex: Int = 0
        ): ImageRequest {
            val normalizedUrl = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper
                .normalizeCommentMediaUrl(remoteUrl)
                .ifBlank { remoteUrl }
            val sharedKey = diskCacheKeyFor(dedupKey, variantIndex)
            return ImageRequest.Builder(context)
                .data(normalizedUrl)
                .diskCacheKey(sharedKey)
                .memoryCacheKey(sharedKey)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .allowHardware(false)
                .crossfade(120)
                .build()
        }

        fun buildInlineImageRequest(
            context: Context,
            dedupKey: String,
            remoteUrl: String,
            previewUrl: String? = null,
            variantIndex: Int = 0
        ): ImageRequest {
            val rawEffective = remoteUrl.takeIf { it.isNotBlank() }
                ?: previewUrl?.takeIf { it.isNotBlank() }
                ?: ""
            val effectiveUrl = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper
                .normalizeCommentMediaUrl(rawEffective)
                .ifBlank { rawEffective }
            val sharedKey = diskCacheKeyFor(dedupKey, variantIndex)
            return ImageRequest.Builder(context)
                .data(effectiveUrl)
                .diskCacheKey(sharedKey)
                .memoryCacheKey(sharedKey)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .allowHardware(false)
                .crossfade(100)
                .build()
        }

        private fun safeFileToken(dedupKey: String): String {
            return dedupKey.replace(Regex("[^A-Za-z0-9_-]"), "_").take(48).ifBlank { "media" }
        }

        private fun detectFormatFromBytes(bytes: ByteArray, url: String, mediaType: String?): Pair<String, String> {
            if (bytes.size >= 6) {
                val hdr = String(bytes, 0, 6, Charsets.US_ASCII)
                if (hdr == "GIF87a" || hdr == "GIF89a") return "gif" to "image/gif"
            }
            if (bytes.size >= 12) {
                val riff = String(bytes, 0, 4, Charsets.US_ASCII)
                val webp = String(bytes, 8, 4, Charsets.US_ASCII)
                if (riff == "RIFF" && webp == "WEBP") return "webp" to "image/webp"
            }
            if (bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
            ) {
                return "png" to "image/png"
            }
            if (bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
            ) {
                return "jpg" to "image/jpeg"
            }
            val lowerUrl = url.lowercase(Locale.ROOT)
            return when {
                lowerUrl.contains(".webp") -> "webp" to "image/webp"
                lowerUrl.contains(".png") -> "png" to "image/png"
                lowerUrl.contains(".jpg") || lowerUrl.contains(".jpeg") -> "jpg" to "image/jpeg"
                mediaType.equals("sticker", ignoreCase = true) -> "webp" to "image/webp"
                else -> "gif" to "image/gif"
            }
        }
    }

    /**
     * Silently persists and enriches GIF/media metadata in the background.
     * NEVER downloads GIF binaries and NEVER surfaces any UI notifications/toasts.
     */
    fun hydrateMetadataSilently(comments: List<PostCommentEntity>) {
        val withMedia = comments.filter { !it.mediaAttachmentUrl.isNullOrBlank() }
        if (withMedia.isEmpty()) return

        silentScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val grouped = LinkedHashMap<String, MutableList<PostCommentEntity>>()
                for (c in withMedia) {
                    val key = resolveDedupKey(c) ?: continue
                    grouped.getOrPut(key) { mutableListOf() }.add(c)
                }
                if (grouped.isEmpty()) return@runCatching

                val dao = database.commentMediaAssetDao()
                val existingMap = dao.getByKeys(grouped.keys.toList()).associateBy { it.dedupKey }
                val toUpsert = ArrayList<CommentMediaAssetEntity>(grouped.size)
                val giphyToEnrich = ArrayList<CommentMediaAssetEntity>()

                for ((key, list) in grouped) {
                    val existing = existingMap[key]
                    val best = list.firstOrNull { !it.mediaTitle.isNullOrBlank() && it.mediaWidth > 0 }
                        ?: list.first()
                    val remoteUrl = best.mediaAttachmentUrl?.takeIf { it.isNotBlank() }
                        ?: existing?.remoteUrl
                        ?: continue
                    val entity = CommentMediaAssetEntity(
                        dedupKey = key,
                        mediaType = best.mediaAttachmentType?.takeIf { it.isNotBlank() }
                            ?: existing?.mediaType
                            ?: "gif",
                        remoteUrl = remoteUrl,
                        previewUrl = best.mediaPreviewUrl?.takeIf { it.isNotBlank() } ?: existing?.previewUrl,
                        title = best.mediaTitle?.takeIf { it.isNotBlank() } ?: existing?.title,
                        width = if (best.mediaWidth > 0) best.mediaWidth else (existing?.width ?: 0),
                        height = if (best.mediaHeight > 0) best.mediaHeight else (existing?.height ?: 0),
                        referenceCount = maxOf(existing?.referenceCount ?: 0, list.size),
                        firstSeenAt = existing?.firstSeenAt?.takeIf { it > 0L } ?: now,
                        lastSeenAt = now,
                        localSavedPath = existing?.localSavedPath
                    )
                    toUpsert.add(entity)
                    if (key.startsWith("giphy_") &&
                        (entity.title.isNullOrBlank() || entity.width <= 0) &&
                        hydratedOembedKeys.add(key)
                    ) {
                        giphyToEnrich.add(entity)
                    }
                }

                if (toUpsert.isNotEmpty()) {
                    dao.upsertAll(toUpsert)
                }

                // Lightweight optional oEmbed metadata enrichment (title/dimensions only, zero binary download)
                for (asset in giphyToEnrich.take(6)) {
                    runCatching {
                        val giphyId = asset.dedupKey.removePrefix("giphy_").trim()
                        if (giphyId.isBlank()) return@runCatching
                        val req = Request.Builder()
                            .url("https://giphy.com/services/oembed?url=https://giphy.com/gifs/$giphyId")
                            .header("User-Agent", DESKTOP_UA)
                            .header("Accept", "application/json")
                            .build()
                        oembedClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val body = resp.body?.string() ?: return@use
                            val obj = JsonParser.parseString(body).asJsonObject
                            val title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim()
                            val w = obj.get("width")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                            val h = obj.get("height")?.takeIf { !it.isJsonNull }?.asInt ?: 0
                            if (!title.isNullOrBlank() || w > 0 || h > 0) {
                                dao.upsertAll(
                                    listOf(
                                        asset.copy(
                                            title = title?.takeIf { it.isNotBlank() } ?: asset.title,
                                            width = if (w > 0) w else asset.width,
                                            height = if (h > 0) h else asset.height,
                                            lastSeenAt = System.currentTimeMillis()
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Reads media bytes from Coil's shared deduplicated DiskCache if already viewed,
     * otherwise fetches once from the cloud URL.
     */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun loadBytesFromSharedCacheOrCloud(
        dedupKey: String,
        remoteUrl: String
    ): ByteArray? = withContext(Dispatchers.IO) {
        // 1. Reuse already-cached bytes from Coil's single-copy disk cache (zero duplicate network hit)
        runCatching {
            val diskCache = Coil.imageLoader(context).diskCache
            diskCache?.openSnapshot(diskCacheKeyFor(dedupKey))?.use { snapshot ->
                val dataFile = snapshot.data.toFile()
                if (dataFile.exists() && dataFile.length() > 0L) {
                    return@withContext dataFile.readBytes()
                }
            }
        }

        // 2. Fallback: fetch once from cloud (strict HTTPS + allowed media host validation + 20 MB cap)
        val normalizedUrl = com.instalogger.app.engine.gateway.providers.ProviderHttpHelper
            .normalizeCommentMediaUrl(remoteUrl)
            .ifBlank { remoteUrl }
        if (!isAllowedCommentMediaUrl(normalizedUrl)) return@withContext null
        runCatching {
            val host = runCatching { java.net.URI(normalizedUrl).host?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")
            val reqBuilder = Request.Builder()
                .url(normalizedUrl)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "image/gif,image/webp,image/apng,image/*,*/*;q=0.8")
            if (host.contains("instagram.com") || host.contains("cdninstagram.com") ||
                host.contains("fbcdn.net") || host.contains("fbsbx.com")
            ) {
                reqBuilder.header("Referer", "https://www.instagram.com/")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val contentLength = resp.body?.contentLength() ?: -1L
                if (contentLength > MAX_COMMENT_MEDIA_BYTES) return@use null
                val stream = resp.body?.byteStream() ?: return@use null
                val baos = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                stream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_COMMENT_MEDIA_BYTES) return@use null
                        baos.write(buf, 0, n)
                    }
                }
                baos.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun isAllowedCommentMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = java.net.URI(url.trim())
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            if (scheme != "https") return false
            val allowedSuffixes = listOf(
                "instagram.com",
                "cdninstagram.com",
                "fbcdn.net",
                "fbsbx.com",
                "giphy.com",
                "tenor.com"
            )
            if (allowedSuffixes.none { host == it || host.endsWith(".$it") }) return false
            val addrs = java.net.InetAddress.getAllByName(host)
            addrs.none { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }
        }.getOrDefault(false)
    }

    private val MAX_COMMENT_MEDIA_BYTES = 20L * 1024L * 1024L

    /**
     * Explicit on-demand save to device Downloads/InstaLogger/GIFs.
     * Only called when the user actively taps Download in the GIF viewer.
     */
    suspend fun saveMediaToDeviceOnDemand(
        dedupKey: String,
        remoteUrl: String,
        mediaType: String? = "gif"
    ): SavedCommentMediaResult = withContext(Dispatchers.IO) {
        val bytes = loadBytesFromSharedCacheOrCloud(dedupKey, remoteUrl)
            ?: return@withContext SavedCommentMediaResult(
                success = false,
                errorMessage = "Unable to load media from cloud"
            )

        val (ext, mimeType) = detectFormatFromBytes(bytes, remoteUrl, mediaType)
        val fileName = "InstaLogger_${safeFileToken(dedupKey)}.$ext"

        val savedPath: String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/InstaLogger/GIFs")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return@runCatching null
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Downloads/InstaLogger/GIFs/$fileName"
            }.getOrNull()
        } else {
            runCatching {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "InstaLogger/GIFs"
                )
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                outFile.writeBytes(bytes)
                outFile.absolutePath
            }.getOrNull()
        }

        if (savedPath == null) {
            return@withContext SavedCommentMediaResult(
                success = false,
                errorMessage = "Failed to save file"
            )
        }

        // Also prepare shareable temp copy
        val shareUri = runCatching {
            val tmpDir = File(context.cacheDir, "playback_tmp").apply { mkdirs() }
            val tmpFile = File(tmpDir, fileName)
            tmpFile.writeBytes(bytes)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tmpFile)
        }.getOrNull()

        runCatching {
            database.commentMediaAssetDao().markLocalSavedPath(dedupKey, savedPath)
        }

        SavedCommentMediaResult(
            success = true,
            savedDisplayPath = savedPath,
            shareUri = shareUri,
            mimeType = mimeType
        )
    }

    /**
     * Prepares a temporary FileProvider URI for sharing a comment GIF without permanently saving it.
     */
    suspend fun prepareShareUri(
        dedupKey: String,
        remoteUrl: String,
        mediaType: String? = "gif"
    ): Pair<Uri, String>? = withContext(Dispatchers.IO) {
        val bytes = loadBytesFromSharedCacheOrCloud(dedupKey, remoteUrl) ?: return@withContext null
        val (ext, mimeType) = detectFormatFromBytes(bytes, remoteUrl, mediaType)
        val fileName = "cgif_${safeFileToken(dedupKey)}.$ext"
        runCatching {
            val tmpDir = File(context.cacheDir, "playback_tmp").apply { mkdirs() }
            val tmpFile = File(tmpDir, fileName)
            tmpFile.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tmpFile)
            uri to mimeType
        }.getOrNull()
    }
}
