package com.instalogger.app.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.instalogger.app.util.VaultStorageManager
import java.io.File
import java.net.URI
import java.security.MessageDigest

/**
 * Pure cryptographic and perceptual hashing helpers for profile avatar deduplication
 * and profile state change detection.
 */
internal object AvatarHashUtils {
    const val AVATAR_DHASH_THRESHOLD = 6

    fun extractAvatarAssetKey(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            URI(url).path?.trim().orEmpty()
        } catch (_: Exception) {
            url.substringBefore("?")
        }
    }

    fun readPlaintextBytes(context: Context, file: File): ByteArray? {
        if (!file.exists() || file.length() == 0L) return null
        return try {
            val vault = VaultStorageManager.getInstance(context)
            if (vault.isVaultFile(file)) {
                vault.readEncryptedFile(file)
            } else {
                file.readBytes()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun computeFileSha256(context: Context, file: File): String? {
        val bytes = readPlaintextBytes(context, file) ?: return null
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(bytes).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    /** Computes a 64-bit perceptual difference hash (dHash) over a 9x8 grayscale thumbnail. */
    fun computePerceptualDHash(context: Context, file: File): Long? {
        val bytes = readPlaintextBytes(context, file) ?: return null
        return try {
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scaled = Bitmap.createScaledBitmap(decoded, 9, 8, true)
            if (scaled !== decoded) decoded.recycle()
            var hash = 0L
            var bit = 0
            for (y in 0 until 8) {
                for (x in 0 until 8) {
                    val left = luminance(scaled.getPixel(x, y))
                    val right = luminance(scaled.getPixel(x + 1, y))
                    if (left > right) {
                        hash = hash or (1L shl bit)
                    }
                    bit++
                }
            }
            scaled.recycle()
            hash
        } catch (_: Exception) {
            null
        }
    }

    fun luminance(pixel: Int): Int {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (299 * r + 587 * g + 114 * b) / 1000
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    fun isVisuallyDuplicateAvatar(context: Context, candidateDHash: Long, existingFile: File): Boolean {
        val existingDHash = computePerceptualDHash(context, existingFile) ?: return false
        return hammingDistance(candidateDHash, existingDHash) <= AVATAR_DHASH_THRESHOLD
    }

    fun computeProfileStateHash(
        username: String,
        fullName: String,
        biography: String,
        isPrivate: Boolean,
        followersCount: Long,
        followingCount: Long,
        mediaCount: Long,
        avatarHash: String?
    ): String {
        val raw = "${username.lowercase()}|${fullName.trim()}|${biography.trim()}|$isPrivate|$followersCount|$followingCount|$mediaCount|${avatarHash ?: ""}"
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
