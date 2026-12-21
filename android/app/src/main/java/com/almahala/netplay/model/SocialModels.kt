package com.almahala.netplay.model
import android.widget.*
import com.almahala.netplay.network.CloudflareClient

data class FriendItem(
    val id: String,
    val friendshipId: String = "",
    val username: String = "",
    val avatarUrl: String = "",
    val status: String = "offline", // online, offline, in_game
    val lastSeen: Long = 0L,
    val isBlocked: Boolean = false,
    val blockedBy: String = "",
    val muteUntil: Long = 0L,
    val muteType: String = "none",
    val createdAt: Long = 0L,
    val displayName: String = "",
    val preventChatScreenshot: Boolean = false,
    val preventRoomScreenshot: Boolean = false,
    val phone: String = "",
    val countryCode: String = "",
    val countryName: String = "",
    val countryFlag: String = ""
) {
    val name: String get() = displayName.ifBlank { username }
    val isOnline: Boolean get() = CloudflareClient.isUserStrictlyOnline(status, lastSeen)
}

data class FriendRequestItem(
    val id: String,
    val fromUserId: String = "",
    val toUserId: String = "",
    val username: String = "",
    val avatarUrl: String = "",
    val status: String = "pending",
    val createdAt: Long = 0L
) {
    val name: String get() = username
    val fromUsername: String get() = username
}

typealias RequestItem = FriendRequestItem

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val receiverId: String,
    val type: String = "text", // text, image, video, file, location, voice, call_log
    val content: String = "",
    val mediaUrl: String = "",
    val duration: Int = 0, // seconds
    val fileName: String = "",
    val fileSize: Long = 0L,
    val locationLat: Double = 0.0,
    val locationLng: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis(),
    var msgStatus: String = "sent",
    val isRead: Boolean = false,
    val isDelivered: Boolean = true,
    val isMe: Boolean = false,
    val replyToId: String = "",
    val replyToSender: String = "",
    val replyToText: String = "",
    val replyToType: String = "",
    val isEdited: Boolean = false
)

data class ConversationItem(
    val id: String,
    val otherUserId: String,
    val otherUsername: String,
    val otherAvatar: String,
    val otherStatus: String,
    val lastMessageText: String,
    val lastMessageAt: Long,
    val unreadCount: Int = 0,
    val otherLastSeen: Long = 0L,
    val otherPreventChatScreenshot: Boolean = false,
    val otherPreventRoomScreenshot: Boolean = false
) {
    val isOnline: Boolean get() = CloudflareClient.isUserStrictlyOnline(otherStatus, otherLastSeen)
}

data class AdminBroadcastItem(
    val id: String,
    val title: String,
    val content: String,
    val author: String = "الإدارة",
    val priority: String = "high", // high, normal, urgent
    val createdAt: Long = System.currentTimeMillis()
)
