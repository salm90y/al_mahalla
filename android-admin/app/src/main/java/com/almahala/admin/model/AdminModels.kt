package com.almahala.admin.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AdminRoomPermissions(
    val youtube: Boolean = true,
    val movies: Boolean = false,
    val tv: Boolean = false,
    val m3u: Boolean = false
)

data class AdminUser(
    val id: String,
    val username: String,
    val displayName: String,
    val email: String,
    val phone: String,
    val avatarUrl: String,
    val status: String,
    val role: String, // "member" | "moderator" | "admin"
    val isBanned: Boolean,
    val banReason: String,
    val authProvider: String,
    val emailVerified: Boolean,
    val createdAt: Long,
    val lastSeen: Long,
    val hiddenFromSearch: Boolean = false,
    val roomPermissions: AdminRoomPermissions = AdminRoomPermissions()
) {
    val isOnline: Boolean
        get() = status.equals("online", ignoreCase = true) ||
            (lastSeen > 0L && System.currentTimeMillis() - lastSeen < 3 * 60 * 1000L)

    val isSuperManager: Boolean
        get() = email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
            username.equals("ahmed", ignoreCase = true) ||
            id == "u_ahmed_1986"

    val roleArabic: String
        get() = when (role.lowercase()) {
            "admin", "أدمن", "مدير" -> "أدمن"
            "moderator", "مشرف" -> "مشرف"
            else -> "عضو"
        }
}

data class AdminStats(
    val usersTotal: Int = 0,
    val usersOnline: Int = 0,
    val usersBanned: Int = 0,
    val usersAdmins: Int = 0,
    val usersModerators: Int = 0,
    val usersMembers: Int = 0,
    val totalMessages: Int = 0,
    val totalConversations: Int = 0,
    val totalFriendships: Int = 0,
    val activeCalls: Int = 0,
    val totalTvChannels: Int = 0,
    val totalBroadcasts: Int = 0,
    val activeRoomsTotal: Int = 0,
    val activeYtRooms: Int = 0,
    val activeMovieRooms: Int = 0,
    val activeTvRooms: Int = 0,
    val totalRoomViewers: Int = 0,
    val r2TotalFiles: Int = 0,
    val r2TotalBytes: Long = 0L,
    val r2AvatarsCount: Int = 0,
    val r2AvatarsBytes: Long = 0L,
    val r2ChatMediaCount: Int = 0,
    val r2ChatMediaBytes: Long = 0L,
    val r2OtherCount: Int = 0,
    val r2OtherBytes: Long = 0L,
    val d1Healthy: Boolean = true,
    val d1Error: String = "",
    val d1Source: String = "d1",
    val r2Healthy: Boolean = true,
    val kvHealthy: Boolean = true,
    val serverTime: Long = 0L
)

data class AdminBroadcast(
    val id: String,
    val title: String,
    val content: String,
    val author: String,
    val priority: String,
    val targetType: String,
    val createdAt: Long
)

data class R2MediaFile(
    val key: String,
    val size: Long,
    val uploaded: Long,
    val category: String,
    val url: String
)

data class LiveRoomItem(
    val id: String,
    val title: String,
    val host: String,
    val type: String,
    val typeLabel: String,
    val viewers: Int,
    val createdAt: Long,
    val isPrivate: Boolean
)

data class AdminCallActivity(
    val roomId: String,
    val callerId: String,
    val callerName: String,
    val receiverId: String,
    val isVideo: Boolean,
    val status: String,
    val duration: String,
    val createdAt: Long
)

data class AdminMediaContentItem(
    val id: String,
    val kind: String, // "image" | "video" | "voice" | "file"
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val receiverId: String,
    val receiverName: String,
    val url: String,
    val r2Key: String,
    val fileName: String,
    val fileSize: Long,
    val durationSec: Int,
    val caption: String,
    val createdAt: Long
)

data class AdminMessageItem(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val receiverId: String,
    val receiverName: String,
    val type: String,
    val content: String,
    val rawContent: String,
    val mediaUrl: String = "",
    val fileName: String = "",
    val locationLat: Double = 0.0,
    val locationLng: Double = 0.0,
    val createdAt: Long
)

data class AdminCallRecordItem(
    val roomId: String,
    val callerId: String,
    val callerName: String,
    val receiverId: String,
    val receiverName: String,
    val isVideo: Boolean,
    val status: String,
    val duration: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class AdminCategorizedContent(
    val filterUserId: String? = null,
    val images: List<AdminMediaContentItem> = emptyList(),
    val videos: List<AdminMediaContentItem> = emptyList(),
    val voices: List<AdminMediaContentItem> = emptyList(),
    val messages: List<AdminMessageItem> = emptyList(),
    val files: List<AdminMediaContentItem> = emptyList(),
    val voiceCalls: List<AdminCallRecordItem> = emptyList(),
    val videoCalls: List<AdminCallRecordItem> = emptyList()
)

data class AppUpdateRelease(
    val id: String,
    val versionCode: Int,
    val versionName: String,
    val releaseNotes: String,
    val apkKey: String,
    val apkUrl: String,
    val fileSize: Long,
    val fileName: String,
    val publishedBy: String,
    val createdAt: Long
)

data class ZegoDiagnosticEntry(
    val id: String,
    val userId: String,
    val userName: String,
    val roomId: String,
    val roomType: String,
    val deviceModel: String,
    val androidVersion: String,
    val permissionsStatus: String,
    val zegoConfigStatus: String,
    val loginResult: String,
    val loginErrorCode: Int,
    val publishStatus: String,
    val publishErrorCode: Int,
    val playStatus: String,
    val playErrorCode: Int,
    val videoResolution: String,
    val audioRoute: String,
    val timestamp: Long
)

data class ZegoDiagnosticsSummary(
    val activeRoomsCount: Int = 0,
    val totalLogs: Int = 0,
    val successRate: Double = 100.0,
    val errorCount: Int = 0,
    val topErrorCode: Int = 0,
    val d1Healthy: Boolean = true,
    val serverTime: Long = 0L
)

data class ZegoDiagnosticsBundle(
    val summary: ZegoDiagnosticsSummary = ZegoDiagnosticsSummary(),
    val logs: List<ZegoDiagnosticEntry> = emptyList()
)

data class AdminZegoConfig(
    val appId: Long = 1477087305L,
    val appSign: String = "",
    val hasAppSign: Boolean = false,
    val hasServerSecret: Boolean = false,
    val serverSecretMasked: String = "",
    val preferToken: Boolean = false,
    val authMode: String = "appsign",
    val source: String = "default",
    val updatedAt: Long = 0L
)

data class AdminAgoraConfig(
    val appId: String = "f48f8efb4fdb44aca888db963279468f",
    val hasCertificate: Boolean = false,
    val certificateMasked: String = "",
    val requiresToken: Boolean = false,
    val source: String = "default",
    val updatedAt: Long = 0L
)

data class AdminMovieSite(
    val id: String = "",
    val name: String = "",
    val url: String = "",
    val isEnabled: Boolean = true,
    val sortOrder: Int = 0,
    val updatedAt: Long = 0L
)

data class AdminRoomMediaItem(
    val id: String = "",
    val targetRoom: String = "movies", // "movies" | "tv" | "m3u_private"
    val title: String = "",
    val fileType: String = "m3u",    // "m3u" | "ts" | "m3u8" | "mp4"
    val sourceType: String = "url",  // "url" | "file" | "text"
    val streamUrl: String = "",
    val r2Key: String = "",
    val itemsCount: Int = 0,
    val invitedUserIds: List<String> = emptyList(),
    val linkedRoomId: String = "",
    val fileSize: Long = 0L,
    val createdBy: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class AdminBrowserProxyItem(
    val id: String = "",
    val label: String = "",
    val type: String = "socks5", // "socks5" | "http" | "https" | "vps" | "vless"
    val host: String = "",
    val port: Int = 1080,
    val username: String = "",
    val password: String = "",
    val vpsUrl: String = "",
    // V2Ray / VLESS fields
    val uuid: String = "",
    val network: String = "",
    val security: String = "",
    val sni: String = "",
    val wsHost: String = "",
    val wsPath: String = "",
    val encryption: String = "none",
    val flow: String = "",
    val fingerprint: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val alpn: String = "",
    val rawUri: String = "",
    val isEnabled: Boolean = true,
    val isActive: Boolean = false,
    val lastLatencyMs: Int = 0,
    val lastCheckOk: Boolean? = null,
    val lastCheckedAt: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class AdminPs1GameItem(
    val id: String,
    val title: String,
    val description: String = "",
    val coverKey: String = "",
    val coverUrl: String = "",
    val romKey: String = "",
    val romUrl: String = "",
    val fileName: String = "",
    val fileSize: Long = 0L,
    val category: String = "كلاسيك",
    val platform: String = "ps1",
    val publishedBy: String = "",
    val createdAt: Long = 0L
)

data class AdminEmulatorItem(
    val id: String,
    val name: String,
    val shortName: String = "",
    val coreFileName: String = "",
    val coreKey: String = "",
    val coreUrl: String = "",
    val coreFileSize: Long = 0L,
    val biosKey: String = "",
    val biosUrl: String = "",
    val biosFileName: String = "",
    val biosFileSize: Long = 0L,
    val extensions: String = "",
    val accentColor: String = "#2563EB",
    val requiresBios: Boolean = false,
    val enabled: Boolean = true,
    val isBuiltin: Boolean = false,
    val updatedAt: Long = 0L
)

data class AdminPs1EmulatorConfig(
    val biosKey: String = "",
    val biosUrl: String = "",
    val biosFileName: String = "",
    val biosFileSize: Long = 0L,
    val coreKey: String = "",
    val coreUrl: String = "",
    val coreFileName: String = "",
    val coreFileSize: Long = 0L,
    val autoSyncBios: Boolean = true,
    val audioEnabled: Boolean = true,
    val defaultVolume: Float = 1.0f,
    val frameSkip: Int = 0,
    val hapticsDefault: Boolean = true,
    val updatedBy: String = "",
    val updatedAt: Long = 0L
)

data class AdminR2StorageStats(
    val usedBytes: Long = 0L,
    val freeLimitBytes: Long = 10L * 1024L * 1024L * 1024L,
    val remainingBytes: Long = 10L * 1024L * 1024L * 1024L,
    val usedPercent: Float = 0f,
    val objectCount: Int = 0,
    val gamesBytes: Long = 0L,
    val gamesCount: Int = 0,
    val assetsBytes: Long = 0L,
    val assetsCount: Int = 0,
    val otherBytes: Long = 0L,
    val otherCount: Int = 0,
    val truncated: Boolean = false,
    val updatedAt: Long = 0L
)

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 بايت"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatDurationSeconds(seconds: Int): String {
    if (seconds <= 0) return "00:00"
    val mins = seconds / 60
    val secs = seconds % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

fun normalizeArabicCallStatus(status: String): String {
    return when (status.lowercase().trim()) {
        "connected", "active" -> "مكالمة متصلة"
        "ended", "completed" -> "منتهية"
        "declined", "rejected" -> "مرفوضة"
        "ringing" -> "جاري الرنين"
        "calling" -> "جاري الاتصال"
        "missed" -> "فائتة"
        else -> status.ifBlank { "غير محددة" }
    }
}

fun formatTimestampArabic(ts: Long): String {
    if (ts <= 0L) return "غير محدد"
    return try {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("ar"))
        sdf.format(Date(ts))
    } catch (_: Exception) {
        "غير محدد"
    }
}
