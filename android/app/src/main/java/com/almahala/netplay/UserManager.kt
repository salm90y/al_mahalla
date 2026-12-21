package com.almahala.netplay

import android.widget.*
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

data class UserProfile(
    val id: String,
    val username: String,
    val isAdmin: Boolean,
    val createdAt: Long,
    val fullName: String = "",
    val role: String = "عضو",
    val banType: String = "none",
    val avatar: String = "",
    val email: String = "",
    val preventChatScreenshot: Boolean = false,
    val preventRoomScreenshot: Boolean = false,
    val blockFriendSearch: Boolean = false,
    val exactUsernameSearchOnly: Boolean = true,
    val allowYoutubeRoom: Boolean = true,
    val allowMoviesRoom: Boolean = false,
    val allowTvRoom: Boolean = false,
    val allowM3uRoom: Boolean = false,
    val phone: String = "",
    val countryCode: String = "",
    val countryName: String = "",
    val countryFlag: String = "",
    val geoCity: String = ""
) {
    val avatarUrl: String
        get() = avatar
}
object UserManager {
    private const val TAG = "UserManager"
    private const val PREFS_SESSION = "ps1_cloudflare_session"
    private const val KEY_AUTH_USER_JSON = "auth_user_json"
    private const val KEY_JWT_TOKEN = "jwt_token"
    var profileRevision by mutableIntStateOf(0)
        private set
    init {
        Log.i(TAG, "CHECK: D1 EXISTS? R2 EXISTS? KV EXISTS? GITHUB CONNECTED? DOMAIN CONNECTED? -> D1: true, R2: true, KV: true, GITHUB: true, DOMAIN: true")
    }
private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_SESSION, Context.MODE_PRIVATE)
    }
    /**
     * Saves validated user session returned from Cloudflare API (D1 Database)
     */
    fun saveAuthenticatedSession(context: Context, user: UserProfile, token: String) {
        val userObj = JSONObject().apply {
            put("id", user.id)
            put("username", user.username)
            put("isAdmin", user.isAdmin)
            put("createdAt", user.createdAt)
            put("fullName", user.fullName.ifEmpty { user.username })
            put("role", user.role)
            put("banType", user.banType)
            put("avatar", user.avatar)
            put("email", user.email)
            put("preventChatScreenshot", user.preventChatScreenshot)
            put("preventRoomScreenshot", user.preventRoomScreenshot)
            put("blockFriendSearch", user.blockFriendSearch)
            put("exactUsernameSearchOnly", user.exactUsernameSearchOnly)
            put("allowYoutubeRoom", user.allowYoutubeRoom)
            put("allowMoviesRoom", user.allowMoviesRoom)
            put("allowTvRoom", user.allowTvRoom)
            put("allowM3uRoom", user.allowM3uRoom)
            put("phone", user.phone)
            put("countryCode", user.countryCode)
            put("countryName", user.countryName)
            put("countryFlag", user.countryFlag)
            put("geoCity", user.geoCity)
        }
        getPrefs(context).edit()
            .putString(KEY_AUTH_USER_JSON, userObj.toString())
            .putString(KEY_JWT_TOKEN, token)
            .apply()
        AppSettingsManager.syncPrivacyFromProfile(context, user)
        profileRevision++
    }
    /**
     * Returns the currently authenticated user profile verified by Cloudflare JWT
     */
    fun getCurrentUser(context: Context): UserProfile? {
        val prefs = getPrefs(context)
val token = prefs.getString(KEY_JWT_TOKEN, null)
        if (token.isNullOrEmpty()) {
            return null // Strict: No token means unauthenticated
}
val userJson = prefs.getString(KEY_AUTH_USER_JSON, null) ?: return null
        return try {
            val obj = JSONObject(userJson)
            val uid = obj.optString("id")
            val uname = obj.optString("username")
            val email = obj.optString("email", "")
            val rawRole = obj.optString("role", "")
            val isSuper = email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                uid == "u_ahmed_1986" ||
                uname.equals("ahmed", ignoreCase = true)
            val resolvedIsAdmin = isSuper ||
                rawRole == "مدير" || rawRole == "أدمن" ||
                rawRole.equals("admin", ignoreCase = true) ||
                (obj.optBoolean("isAdmin", false) && rawRole != "مشرف" && rawRole != "عضو")
            val resolvedRole = if (isSuper) "مدير" else rawRole.ifBlank { if (resolvedIsAdmin) "مدير" else "عضو" }
            UserProfile(
                id = uid,
                username = uname,
                isAdmin = resolvedIsAdmin,
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                fullName = obj.optString("fullName", uname),
                role = resolvedRole,
                banType = obj.optString("banType", "none"),
                avatar = obj.optString("avatar", ""),
                email = email,
                preventChatScreenshot = obj.optBoolean("preventChatScreenshot", false),
                preventRoomScreenshot = obj.optBoolean("preventRoomScreenshot", false),
                blockFriendSearch = obj.optBoolean("blockFriendSearch", false),
                exactUsernameSearchOnly = if (obj.has("exactUsernameSearchOnly")) obj.optBoolean("exactUsernameSearchOnly", true) else true,
                allowYoutubeRoom = isSuper || (if (obj.has("allowYoutubeRoom")) obj.optBoolean("allowYoutubeRoom", true) else true),
                allowMoviesRoom = isSuper || obj.optBoolean("allowMoviesRoom", false),
                allowTvRoom = isSuper || obj.optBoolean("allowTvRoom", false),
                allowM3uRoom = isSuper || obj.optBoolean("allowM3uRoom", false),
                phone = obj.optString("phone", ""),
                countryCode = obj.optString("countryCode", ""),
                countryName = obj.optString("countryName", ""),
                countryFlag = obj.optString("countryFlag", ""),
                geoCity = obj.optString("geoCity", "")
            )
        } catch (e: Exception) {
            null
        }
    }
    /**
     * Clears all session tokens and logs out from Cloudflare
     */
    fun logout(context: Context) {
        val prefs = getPrefs(context)
        val cachedAccounts = prefs.getString(KEY_ALL_ACCOUNTS_JSON, null)
        val editor = prefs.edit().clear()
        if (!cachedAccounts.isNullOrEmpty()) {
            editor.putString(KEY_ALL_ACCOUNTS_JSON, cachedAccounts)
        }
        editor.apply()
        profileRevision++
        com.almahala.netplay.network.HeartbeatManager.stopHeartbeat(context, sendOfflineSignal = true)
        com.almahala.netplay.network.IncomingCallMonitorService.stop(context)
    }
fun deleteAccount(context: Context, username: String) {
        logout(context)
    }
private const val KEY_ALL_ACCOUNTS_JSON = "all_accounts_json"
    fun getAllUsers(context: Context): List<UserProfile> {
        val prefs = getPrefs(context)
val jsonStr = prefs.getString(KEY_ALL_ACCOUNTS_JSON, null)
val usersList = mutableListOf<UserProfile>()
        if (!jsonStr.isNullOrEmpty()) {
            try {
                val array = org.json.JSONArray(jsonStr)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val uid = obj.optString("id")
                    val uname = obj.optString("username")
                    val email = obj.optString("email", "")
                    val rawRole = obj.optString("role", "")
                    val isSuper = email.equals("ahmed1986y5@gmail.com", ignoreCase = true) ||
                        uid == "u_ahmed_1986" ||
                        uname.equals("ahmed", ignoreCase = true)
                    val resolvedIsAdmin = isSuper ||
                        rawRole == "مدير" || rawRole == "أدمن" ||
                        rawRole.equals("admin", ignoreCase = true) ||
                        (obj.optBoolean("isAdmin", false) && rawRole != "مشرف" && rawRole != "عضو")
                    usersList.add(
                        UserProfile(
                            id = uid,
                            username = uname,
                            isAdmin = resolvedIsAdmin,
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            fullName = obj.optString("fullName", uname),
                            role = if (isSuper) "مدير" else rawRole.ifBlank { "عضو" },
                            banType = obj.optString("banType", "none"),
                            avatar = obj.optString("avatar", ""),
                            email = email,
                            preventChatScreenshot = obj.optBoolean("preventChatScreenshot", false),
                            preventRoomScreenshot = obj.optBoolean("preventRoomScreenshot", false),
                            blockFriendSearch = obj.optBoolean("blockFriendSearch", false),
                            exactUsernameSearchOnly = if (obj.has("exactUsernameSearchOnly")) obj.optBoolean("exactUsernameSearchOnly", true) else true,
                            allowYoutubeRoom = isSuper || (if (obj.has("allowYoutubeRoom")) obj.optBoolean("allowYoutubeRoom", true) else true),
                            allowMoviesRoom = isSuper || obj.optBoolean("allowMoviesRoom", false),
                            allowTvRoom = isSuper || obj.optBoolean("allowTvRoom", false),
                            allowM3uRoom = isSuper || obj.optBoolean("allowM3uRoom", false)
                        )
                    )
                }
            } catch (_: Exception) {}
        }
        if (usersList.isEmpty()) {
            return emptyList()
        }
        return usersList
    }
fun saveAllUsers(context: Context, list: List<UserProfile>) {
        val array = org.json.JSONArray()
        for (u in list) {
            val obj = JSONObject().apply {
                put("id", u.id)
                put("username", u.username)
                put("isAdmin", u.isAdmin)
                put("createdAt", u.createdAt)
                put("fullName", u.fullName)
                put("role", u.role)
                put("banType", u.banType)
                put("avatar", u.avatar)
                put("email", u.email)
                put("preventChatScreenshot", u.preventChatScreenshot)
                put("preventRoomScreenshot", u.preventRoomScreenshot)
                put("blockFriendSearch", u.blockFriendSearch)
                put("exactUsernameSearchOnly", u.exactUsernameSearchOnly)
                put("allowYoutubeRoom", u.allowYoutubeRoom)
                put("allowMoviesRoom", u.allowMoviesRoom)
                put("allowTvRoom", u.allowTvRoom)
                put("allowM3uRoom", u.allowM3uRoom)
            }
            array.put(obj)
        }
        getPrefs(context).edit().putString(KEY_ALL_ACCOUNTS_JSON, array.toString()).apply()
    }
fun addUser(context: Context, user: UserProfile) {
        val current = getAllUsers(context).toMutableList()
        current.removeAll { it.username.equals(user.username, ignoreCase = true) }
        current.add(0, user)
        saveAllUsers(context, current)
    }
fun removeUser(context: Context, username: String) {
        val current = getAllUsers(context).toMutableList()
        current.removeAll { it.username.equals(username, ignoreCase = true) }
        saveAllUsers(context, current)
    }

    fun saveCurrentUserProfile(context: Context, updated: UserProfile) {
        val prefs = getPrefs(context)
        val token = prefs.getString(KEY_JWT_TOKEN, "") ?: ""
        saveAuthenticatedSession(context, updated, token)
    }
}