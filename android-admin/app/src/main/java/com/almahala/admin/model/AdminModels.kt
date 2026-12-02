package com.almahala.admin.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    val lastSeen: Long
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

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 بايت"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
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
