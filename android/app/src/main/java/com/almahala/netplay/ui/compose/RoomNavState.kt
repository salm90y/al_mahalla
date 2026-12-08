package com.almahala.netplay.ui.compose

/**
 * RoomNavState: Safe in-memory navigation state holder for video and stream rooms.
 * Prevents Jetpack Compose Navigation crashes caused by URL encoding, slashes (%2F),
 * hashes (#), and empty path segments in deep link URIs.
 */
object RoomNavState {
    var activeRoomId: String = ""
    var activeStreamUrl: String = ""
    var activeVideoId: String = ""
    var activeRoomTitle: String = ""
    var activeRoomCode: String = ""
    var isStealthMode: Boolean = false
    var activeM3uContent: String = ""
    var activeM3uInvitedIds: List<String> = emptyList()

    fun setRoom(
        roomId: String,
        streamUrl: String = "",
        videoId: String = "",
        roomTitle: String = "",
        roomCode: String = "",
        isStealth: Boolean = false,
        m3uContent: String = "",
        m3uInvitedIds: List<String> = emptyList()
    ) {
        activeRoomId = roomId.trim()
        activeStreamUrl = streamUrl.trim()
        activeVideoId = videoId.trim()
        activeRoomTitle = roomTitle.trim()
        activeRoomCode = roomCode.trim()
        isStealthMode = isStealth
        activeM3uContent = m3uContent
        activeM3uInvitedIds = m3uInvitedIds
    }

    fun clear() {
        activeRoomId = ""
        activeStreamUrl = ""
        activeVideoId = ""
        activeRoomTitle = ""
        activeRoomCode = ""
        isStealthMode = false
        activeM3uContent = ""
        activeM3uInvitedIds = emptyList()
    }
}
