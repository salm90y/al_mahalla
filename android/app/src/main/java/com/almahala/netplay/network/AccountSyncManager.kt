package com.almahala.netplay.network

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.almahala.netplay.UserManager
import com.almahala.netplay.model.FriendItem
import com.almahala.netplay.ui.compose.ChatMediaCache
import com.almahala.netplay.ui.compose.resolveMediaUrlString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.abs

object AccountSyncManager {
    private const val TAG = "AccountSyncManager"
    private const val PREFS_NAME = "almahala_account_sync_prefs"
    private const val KEY_SYNC_PREFIX = "initial_sync_done_v1_"

    var showSyncBanner by mutableStateOf(false)
    var isSyncing by mutableStateOf(false)
    var totalItems by mutableIntStateOf(0)
    var completedItems by mutableIntStateOf(0)
    var progressPercent by mutableIntStateOf(0)
    var statusMessage by mutableStateOf("جاري مزامنة الرسائل والملفات...")

    private val syncInFlight = AtomicBoolean(false)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun syncKey(userId: String): String {
        return "$KEY_SYNC_PREFIX${userId.trim().lowercase()}"
    }

    fun isInitialSyncCompleted(context: Context, userId: String): Boolean {
        if (userId.isBlank() || userId == "user_me") return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(syncKey(userId), false)
    }

    private fun markInitialSyncCompleted(context: Context, userId: String) {
        if (userId.isBlank() || userId == "user_me") return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(syncKey(userId), true)
            .apply()
    }

    fun startSyncIfNeeded(context: Context, force: Boolean = false) {
        val appCtx = context.applicationContext
        val myId = CloudflareClient.getCurrentUserId(appCtx)
        val token = CloudflareClient.getAuthToken(appCtx)
        if (myId.isBlank() || myId == "user_me" || token.isNullOrBlank()) return

        if (!force && isInitialSyncCompleted(appCtx, myId)) {
            // Already synced and persisted permanently on device storage -> silent light refresh only
            scope.launch {
                try {
                    val friends = fetchFriendsSuspend(appCtx)
                    val convs = fetchConversationsSuspend(appCtx)
                    friends.forEach { f ->
                        if (f.avatarUrl.isNotBlank()) {
                            CloudflareClient.ensureAvatarCachedLocally(appCtx, f.avatarUrl, f.id, f.username)
                        }
                    }
                    convs.forEach { c ->
                        if (c.otherAvatar.isNotBlank()) {
                            CloudflareClient.ensureAvatarCachedLocally(appCtx, c.otherAvatar, c.otherUserId, c.otherUsername)
                        }
                    }
                } catch (_: Exception) {}
            }
            return
        }

        if (!syncInFlight.compareAndSet(false, true)) return

        scope.launch {
            try {
                updateProgress(
                    show = true,
                    syncing = true,
                    completed = 0,
                    total = 3,
                    status = "جاري تجهيز بيانات الحساب والأصدقاء..."
                )

                // 1. Fetch Friends & Conversations concurrently
                val friendsDeferred = async { fetchFriendsSuspend(appCtx) }
                val convsDeferred = async { fetchConversationsSuspend(appCtx) }
                val friends = friendsDeferred.await()
                val convs = convsDeferred.await()

                updateProgress(
                    show = true,
                    syncing = true,
                    completed = 1,
                    total = 3,
                    status = "جاري جمع قائمة المحادثات السابقة..."
                )

                // Build unique list of target user IDs across conversations and friends
                val targetIds = linkedSetOf<String>()
                convs.forEach { c ->
                    if (c.otherUserId.isNotBlank()) targetIds.add(c.otherUserId)
                }
                friends.forEach { f ->
                    if (f.id.isNotBlank()) targetIds.add(f.id)
                }

                // Collect unique avatar URLs
                data class AvatarTask(val url: String, val userId: String?, val username: String?)
                val avatarTasksMap = linkedMapOf<String, AvatarTask>()
                val myUser = UserManager.getCurrentUser(appCtx)
                if (myUser != null && myUser.avatar.isNotBlank()) {
                    val norm = CloudflareClient.normalizeAvatarUrl(appCtx, myUser.avatar)
                    if (norm.startsWith("http")) {
                        avatarTasksMap[norm] = AvatarTask(norm, myUser.id, myUser.username)
                    }
                }
                friends.forEach { f ->
                    val norm = CloudflareClient.normalizeAvatarUrl(appCtx, f.avatarUrl)
                    if (norm.startsWith("http") && !CloudflareClient.hasAvatarCachedLocally(appCtx, norm)) {
                        avatarTasksMap[norm] = AvatarTask(norm, f.id, f.username)
                    }
                }
                convs.forEach { c ->
                    val norm = CloudflareClient.normalizeAvatarUrl(appCtx, c.otherAvatar)
                    if (norm.startsWith("http") && !CloudflareClient.hasAvatarCachedLocally(appCtx, norm)) {
                        avatarTasksMap[norm] = AvatarTask(norm, c.otherUserId, c.otherUsername)
                    }
                }

                val convCount = targetIds.size
                val initialAvatarCount = avatarTasksMap.size
                val estimatedSteps = (convCount + initialAvatarCount).coerceAtLeast(1)
                val doneCounter = AtomicInteger(0)
                val totalCounter = AtomicInteger(estimatedSteps)

                updateProgress(
                    show = true,
                    syncing = true,
                    completed = 0,
                    total = totalCounter.get(),
                    status = if (convCount > 0) "جاري تحميل الرسائل السابقة ($convCount محادثة)..." else "جاري تحميل الملفات..."
                )

                // 2. Fetch all previous messages for all conversations in parallel (Semaphore 4)
                val chatSemaphore = Semaphore(4)
                val allMessages = mutableListOf<CloudflareClient.ChatMessageItem>()
                val msgLists = targetIds.map { tid ->
                    async {
                        chatSemaphore.withPermit {
                            val msgs = fetchMessagesSuspend(appCtx, tid)
                            val done = doneCounter.incrementAndGet()
                            updateProgress(
                                show = true,
                                syncing = true,
                                completed = done,
                                total = totalCounter.get(),
                                status = "جاري حفظ المحادثات والرسائل ($done / ${totalCounter.get()})..."
                            )
                            msgs
                        }
                    }
                }.awaitAll()
                msgLists.forEach { allMessages.addAll(it) }

                // 3. Collect all media & attachment items not yet saved on device
                data class MediaTask(val msgId: String, val rawUrl: String, val resolvedUrl: String)
                val mediaDir = File(appCtx.filesDir, "chat_media").apply { mkdirs() }
                val mediaTasksMap = linkedMapOf<String, MediaTask>()
                allMessages.forEach { msg ->
                    val isMediaType = msg.type == "image" || msg.type == "audio" || msg.type == "video" || msg.type == "file"
                    val raw = msg.mediaUrl.trim()
                    if (isMediaType && raw.isNotBlank() && !raw.startsWith("/") && !raw.startsWith("file://") && !raw.startsWith("content://") && !raw.startsWith("data:image")) {
                        val resolved = resolveMediaUrlString(appCtx, raw)
                        if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                            val existingPath = ChatMediaCache.get(appCtx, msg.id)
                                ?: ChatMediaCache.get(appCtx, raw)
                                ?: ChatMediaCache.get(appCtx, resolved)
                            val exists = !existingPath.isNullOrBlank() && File(existingPath).let { it.exists() && it.length() > 0L }
                            if (!exists) {
                                val safeHash = abs(resolved.hashCode()).toString()
                                val simpleName = resolved.substringAfterLast("/").substringBefore("?").ifBlank { "file" }
                                val targetFile = File(mediaDir, "cache_${safeHash}_$simpleName")
                                if (targetFile.exists() && targetFile.length() > 0L) {
                                    ChatMediaCache.register(appCtx, raw, targetFile.absolutePath)
                                    ChatMediaCache.register(appCtx, resolved, targetFile.absolutePath)
                                    ChatMediaCache.register(appCtx, msg.id, targetFile.absolutePath)
                                } else {
                                    mediaTasksMap[resolved] = MediaTask(msg.id, raw, resolved)
                                }
                            }
                        }
                    }
                }

                val newTotal = (convCount + avatarTasksMap.size + mediaTasksMap.size).coerceAtLeast(1)
                totalCounter.set(newTotal)
                updateProgress(
                    show = true,
                    syncing = true,
                    completed = doneCounter.get(),
                    total = newTotal,
                    status = if (mediaTasksMap.isNotEmpty() || avatarTasksMap.isNotEmpty()) {
                        "جاري تنزيل وحفظ الصور والملفات على الجهاز..."
                    } else {
                        "تم فحص جميع المحادثات والملفات..."
                    }
                )

                // 4. Download avatars & media files in parallel (Semaphore 5)
                val downloadSemaphore = Semaphore(5)
                val avatarJobs = avatarTasksMap.values.map { task ->
                    async {
                        downloadSemaphore.withPermit {
                            CloudflareClient.downloadAndCacheAvatarBlocking(appCtx, task.url, task.userId, task.username)
                            val done = doneCounter.incrementAndGet()
                            updateProgress(
                                show = true,
                                syncing = true,
                                completed = done,
                                total = newTotal,
                                status = "جاري حفظ الصور الشخصية والملفات ($done / $newTotal)..."
                            )
                        }
                    }
                }
                val mediaJobs = mediaTasksMap.values.map { task ->
                    async {
                        downloadSemaphore.withPermit {
                            try {
                                val bytes = CloudflareClient.downloadBytes(task.resolvedUrl)
                                if (bytes != null && bytes.isNotEmpty()) {
                                    val safeHash = abs(task.resolvedUrl.hashCode()).toString()
                                    val simpleName = task.resolvedUrl.substringAfterLast("/").substringBefore("?").ifBlank { "file" }
                                    val localFile = File(mediaDir, "cache_${safeHash}_$simpleName")
                                    val tempFile = File(mediaDir, "temp_${safeHash}_$simpleName")
                                    tempFile.writeBytes(bytes)
                                    tempFile.renameTo(localFile)
                                    ChatMediaCache.register(appCtx, task.rawUrl, localFile.absolutePath)
                                    ChatMediaCache.register(appCtx, task.resolvedUrl, localFile.absolutePath)
                                    ChatMediaCache.register(appCtx, task.msgId, localFile.absolutePath)
                                }
                            } catch (_: Exception) {}
                            val done = doneCounter.incrementAndGet()
                            updateProgress(
                                show = true,
                                syncing = true,
                                completed = done,
                                total = newTotal,
                                status = "جاري تنزيل وحفظ الملفات ($done / $newTotal)..."
                            )
                        }
                    }
                }
                (avatarJobs + mediaJobs).awaitAll()

                markInitialSyncCompleted(appCtx, myId)
                updateProgress(
                    show = true,
                    syncing = false,
                    completed = newTotal,
                    total = newTotal,
                    status = "تم تحميل وحفظ جميع الرسائل والملفات على الجهاز بنجاح"
                )
                delay(1600)
                withContext(Dispatchers.Main) {
                    showSyncBanner = false
                }
            } catch (e: Exception) {
                Log.w(TAG, "Account sync error: ${e.message}")
                withContext(Dispatchers.Main) {
                    isSyncing = false
                    showSyncBanner = false
                }
            } finally {
                syncInFlight.set(false)
            }
        }
    }

    private suspend fun updateProgress(
        show: Boolean,
        syncing: Boolean,
        completed: Int,
        total: Int,
        status: String
    ) {
        val safeTotal = total.coerceAtLeast(1)
        val safeCompleted = completed.coerceIn(0, safeTotal)
        val pct = ((safeCompleted * 100f) / safeTotal).toInt().coerceIn(0, 100)
        withContext(Dispatchers.Main) {
            showSyncBanner = show
            isSyncing = syncing
            totalItems = safeTotal
            completedItems = safeCompleted
            progressPercent = pct
            statusMessage = status
        }
    }

    private suspend fun fetchFriendsSuspend(context: Context): List<FriendItem> =
        suspendCancellableCoroutine { cont ->
            CloudflareClient.getFriendsList(context) { list ->
                if (cont.isActive) cont.resume(list)
            }
        }

    private suspend fun fetchConversationsSuspend(context: Context): List<CloudflareClient.StoredConversation> =
        suspendCancellableCoroutine { cont ->
            CloudflareClient.fetchConversations(context) { list ->
                if (cont.isActive) cont.resume(list)
            }
        }

    private suspend fun fetchMessagesSuspend(context: Context, targetUserId: String): List<CloudflareClient.ChatMessageItem> =
        suspendCancellableCoroutine { cont ->
            CloudflareClient.fetchCloudflareMessages(context, targetUserId) { list ->
                if (cont.isActive) cont.resume(list)
            }
        }
}
