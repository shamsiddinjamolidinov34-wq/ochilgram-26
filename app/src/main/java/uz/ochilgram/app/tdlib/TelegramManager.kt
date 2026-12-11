package uz.ochilgram.app.tdlib

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import uz.ochilgram.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

sealed class AuthState {
    data object Loading : AuthState()
    data object WaitPhone : AuthState()
    data object WaitCode : AuthState()
    data class WaitPassword(val hint: String) : AuthState()
    data object Ready : AuthState()
}

enum class ChatCategory(val label: String) {
    ALL("Barchasi"),
    PRIVATE("Chatlar"),
    GROUPS("Guruhlar"),
    CHANNELS("Kanallar"),
    BOTS("Botlar"),
    UNREAD("O‘qilmaganlar")
}

data class ChatSummary(
    val id: Long,
    val title: String,
    val lastMessageText: String,
    val unreadCount: Int,
    val order: Long,
    val isPrivate: Boolean,
    val isGroup: Boolean,
    val isChannel: Boolean,
    val isBot: Boolean,
    val canSendMessages: Boolean,
    val lastReadInboxMessageId: Long,
    val lastMessageId: Long,
    val subtitleText: String,
    val isMuted: Boolean
)

data class ChatMessageItem(
    val id: Long,
    val chatId: Long,
    val senderName: String,
    val isOutgoing: Boolean,
    val isRead: Boolean,
    val timeText: String,
    val text: String,
    val mediaTypeLabel: String?,
    val fileId: Int?,
    val localFilePath: String?,
    val isDownloaded: Boolean,
    val downloadProgress: Int,
    val reactionSummary: String?,
    val commentCount: Int,
    val canGetComments: Boolean,
    val canBeDeleted: Boolean,
    val links: List<String>
)

data class FileDownloadState(
    val fileId: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val isCompleted: Boolean,
    val localPath: String?
) {
    val percent: Int
        get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
}

data class ChatDetailsInfo(
    val chatId: Long,
    val title: String,
    val subtitle: String,
    val phone: String,
    val username: String,
    val bio: String,
    val inviteLink: String,
    val hasActiveVideoChat: Boolean,
    val groupCallId: Int,
    val canAddMembers: Boolean,
    val photoCount: Int,
    val videoCount: Int,
    val fileCount: Int,
    val audioCount: Int,
    val linkCount: Int,
    val voiceCount: Int
)

sealed class ChatEvent {
    data class ActionAnnouncement(val chatId: Long, val text: String) : ChatEvent()
    data class IncomingMessage(val chatId: Long) : ChatEvent()
    data class OutgoingSent(val chatId: Long) : ChatEvent()
}

class TelegramManager(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.IO)
    private var client: Client? = null

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _chats = MutableStateFlow<List<ChatSummary>>(emptyList())
    val chats: StateFlow<List<ChatSummary>> = _chats.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessageItem>>(emptyList())
    val messages: StateFlow<List<ChatMessageItem>> = _messages.asStateFlow()

    private val _fileStates = MutableStateFlow<Map<Int, FileDownloadState>>(emptyMap())
    val fileStates: StateFlow<Map<Int, FileDownloadState>> = _fileStates.asStateFlow()

    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<ChatEvent> = _events.asSharedFlow()

    data class AccountInfo(val slotId: String, val label: String)
    private val accPrefs = context.getSharedPreferences("ochilgram_accounts", Context.MODE_PRIVATE)
    private val _accounts = MutableStateFlow<List<AccountInfo>>(loadAccounts())
    val accounts: StateFlow<List<AccountInfo>> = _accounts.asStateFlow()
    private val _activeSlot = MutableStateFlow(accPrefs.getString("active_slot", "account_1") ?: "account_1")
    val activeSlot: StateFlow<String> = _activeSlot.asStateFlow()
    private val _meInfo = MutableStateFlow<TdApi.User?>(null)
    val meInfo: StateFlow<TdApi.User?> = _meInfo.asStateFlow()
    private val _storageBytes = MutableStateFlow(0L)
    val storageBytes: StateFlow<Long> = _storageBytes.asStateFlow()
    private val _chatDetails = MutableStateFlow<ChatDetailsInfo?>(null)
    val chatDetails: StateFlow<ChatDetailsInfo?> = _chatDetails.asStateFlow()

    private fun loadAccounts(): List<AccountInfo> {
        val raw = accPrefs.getString("slots", "account_1:Asosiy hisob") ?: "account_1:Asosiy hisob"
        return raw.split("|").mapNotNull { entry ->
            val parts = entry.split(":", limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank()) AccountInfo(parts[0], parts[1]) else null
        }.ifEmpty { listOf(AccountInfo("account_1", "Asosiy hisob")) }
    }

    private fun saveAccounts(list: List<AccountInfo>) {
        _accounts.value = list
        accPrefs.edit().putString("slots", list.joinToString("|") { "${it.slotId}:${it.label}" }).apply()
    }

    private val usersCache = ConcurrentHashMap<Long, TdApi.User>()
    private val basicGroupsCache = ConcurrentHashMap<Long, TdApi.BasicGroup>()
    private val supergroupsCache = ConcurrentHashMap<Long, TdApi.Supergroup>()
    private val chatsCache = ConcurrentHashMap<Long, TdApi.Chat>()
    private val rawMessages = ConcurrentHashMap<Long, MutableList<TdApi.Message>>()
    private val actionCooldowns = ConcurrentHashMap<String, Long>()

    @Volatile
    var activeChatId: Long? = null
        private set

    fun start() {
        if (client != null) return
        scope.launch {
            try {
                runCatching { System.loadLibrary("cryptox") }
                runCatching { System.loadLibrary("sslx") }
                runCatching { System.loadLibrary("tdjni") }
                Client.execute(TdApi.SetLogVerbosityLevel(1))
                client = Client.create(
                    { obj -> handleUpdate(obj) },
                    null,
                    null
                )
            } catch (t: Throwable) {
                _authError.value = "Ishga tushirish xatosi: ${t.javaClass.simpleName}: ${t.message}"
            }
        }
    }

    private fun handleUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuth(obj.authorizationState)
            is TdApi.UpdateUser -> {
                usersCache[obj.user.id] = obj.user
                refreshChatList()
            }
            is TdApi.UpdateUserStatus -> {
                usersCache[obj.userId]?.let {
                    it.status = obj.status
                    refreshChatList()
                }
            }
            is TdApi.UpdateBasicGroup -> {
                basicGroupsCache[obj.basicGroup.id] = obj.basicGroup
                refreshChatList()
            }
            is TdApi.UpdateSupergroup -> {
                supergroupsCache[obj.supergroup.id] = obj.supergroup
                refreshChatList()
            }
            is TdApi.UpdateNewChat -> {
                chatsCache[obj.chat.id] = obj.chat
                prefetchChatMeta(obj.chat)
                refreshChatList()
            }
            is TdApi.UpdateChatTitle -> {
                chatsCache[obj.chatId]?.let { it.title = obj.title }
                refreshChatList()
            }
            is TdApi.UpdateChatPermissions -> {
                chatsCache[obj.chatId]?.let { it.permissions = obj.permissions }
                refreshChatList()
            }
            is TdApi.UpdateChatLastMessage -> {
                chatsCache[obj.chatId]?.let {
                    it.lastMessage = obj.lastMessage
                    for (pos in obj.positions) {
                        if (pos.list is TdApi.ChatListMain) {
                            it.positions = arrayOf(pos)
                        }
                    }
                }
                refreshChatList()
            }
            is TdApi.UpdateChatPosition -> {
                if (obj.position.list is TdApi.ChatListMain) {
                    chatsCache[obj.chatId]?.let { it.positions = arrayOf(obj.position) }
                    refreshChatList()
                }
            }
            is TdApi.UpdateChatReadInbox -> {
                chatsCache[obj.chatId]?.let {
                    it.unreadCount = obj.unreadCount
                    it.lastReadInboxMessageId = obj.lastReadInboxMessageId
                }
                refreshChatList()
            }
            is TdApi.UpdateChatReadOutbox -> {
                chatsCache[obj.chatId]?.let {
                    it.lastReadOutboxMessageId = obj.lastReadOutboxMessageId
                }
                if (activeChatId == obj.chatId) {
                    refreshActiveMessages(obj.chatId)
                }
            }
            is TdApi.UpdateChatNotificationSettings -> {
                chatsCache[obj.chatId]?.let {
                    it.notificationSettings = obj.notificationSettings
                }
                refreshChatList()
            }
            is TdApi.UpdateNewMessage -> {
                val msg = obj.message
                val list = rawMessages.getOrPut(msg.chatId) { mutableListOf() }
                synchronized(list) {
                    if (list.none { it.id == msg.id }) {
                        list.add(msg)
                        list.sortBy { it.date }
                    }
                }
                if (activeChatId == msg.chatId) {
                    refreshActiveMessages(msg.chatId)
                    markMessagesRead(msg.chatId, longArrayOf(msg.id))
                    if (!msg.isOutgoing) {
                        _events.tryEmit(ChatEvent.IncomingMessage(msg.chatId))
                    }
                }
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                val msg = obj.message
                val list = rawMessages.getOrPut(msg.chatId) { mutableListOf() }
                synchronized(list) {
                    list.removeAll { it.id == obj.oldMessageId }
                    list.add(msg)
                    list.sortBy { it.date }
                }
                if (activeChatId == msg.chatId) {
                    refreshActiveMessages(msg.chatId)
                    _events.tryEmit(ChatEvent.OutgoingSent(msg.chatId))
                }
            }
            is TdApi.UpdateDeleteMessages -> {
                if (obj.isPermanent || obj.fromCache.not()) {
                    rawMessages[obj.chatId]?.let { list ->
                        synchronized(list) {
                            list.removeAll { it.id in obj.messageIds }
                        }
                    }
                    if (activeChatId == obj.chatId) {
                        refreshActiveMessages(obj.chatId)
                    }
                }
            }
            is TdApi.UpdateFile -> {
                val f = obj.file
                val state = FileDownloadState(
                    fileId = f.id,
                    downloadedBytes = f.local.downloadedSize,
                    totalBytes = f.expectedSize.takeIf { it > 0 } ?: f.size,
                    isCompleted = f.local.isDownloadingCompleted,
                    localPath = f.local.path?.takeIf { it.isNotBlank() }
                )
                val updated = _fileStates.value.toMutableMap()
                updated[f.id] = state
                _fileStates.value = updated
                activeChatId?.let { refreshActiveMessages(it) }
            }
            is TdApi.UpdateChatAction -> handleChatAction(obj)
        }
    }

    private fun prefetchChatMeta(chat: TdApi.Chat) {
        when (val t = chat.type) {
            is TdApi.ChatTypePrivate -> {
                if (!usersCache.containsKey(t.userId)) {
                    client?.send(TdApi.GetUser(t.userId), null)
                }
            }
            is TdApi.ChatTypeBasicGroup -> {
                if (!basicGroupsCache.containsKey(t.basicGroupId)) {
                    client?.send(TdApi.GetBasicGroup(t.basicGroupId), null)
                }
            }
            is TdApi.ChatTypeSupergroup -> {
                if (!supergroupsCache.containsKey(t.supergroupId)) {
                    client?.send(TdApi.GetSupergroup(t.supergroupId), null)
                }
            }
        }
    }

    private fun handleChatAction(obj: TdApi.UpdateChatAction) {
        if (obj.chatId != activeChatId) return
        val actionLabel = when (obj.action) {
            is TdApi.ChatActionTyping -> "yozyapti"
            is TdApi.ChatActionRecordingVoiceNote -> "ovozli xabar yozmoqda"
            is TdApi.ChatActionUploadingVoiceNote -> "ovozli xabar yubormoqda"
            is TdApi.ChatActionRecordingVideoNote -> "videoxabar yozmoqda"
            is TdApi.ChatActionUploadingVideoNote -> "videoxabar yubormoqda"
            is TdApi.ChatActionUploadingVideo -> "video yubormoqda"
            is TdApi.ChatActionUploadingDocument -> "fayl yubormoqda"
            is TdApi.ChatActionUploadingPhoto -> "rasm yubormoqda"
            is TdApi.ChatActionChoosingSticker -> "stiker tanlamoqda"
            else -> return
        }
        val senderId = when (val s = obj.senderId) {
            is TdApi.MessageSenderUser -> s.userId
            is TdApi.MessageSenderChat -> s.chatId
            else -> 0L
        }
        val senderName = resolveSenderName(obj.senderId)
        val key = "${obj.chatId}_${senderId}_${obj.action.javaClass.simpleName}"
        val now = System.currentTimeMillis()
        val last = actionCooldowns[key] ?: 0L
        if (now - last < 15_000L) return
        actionCooldowns[key] = now
        _events.tryEmit(ChatEvent.ActionAnnouncement(obj.chatId, "$senderName $actionLabel"))
    }

    private fun handleAuth(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val baseDir = File(context.filesDir, "tdlib/${_activeSlot.value}")
                val params = TdApi.SetTdlibParameters().apply {
                    databaseDirectory = File(baseDir, "db").absolutePath
                    filesDirectory = File(baseDir, "files").absolutePath
                    useMessageDatabase = true
                    useChatInfoDatabase = true
                    useFileDatabase = true
                    useSecretChats = false
                    apiId = BuildConfig.API_ID
                    apiHash = BuildConfig.API_HASH
                    systemLanguageCode = "uz"
                    deviceModel = Build.MODEL
                    systemVersion = Build.VERSION.RELEASE
                    applicationVersion = BuildConfig.VERSION_NAME
                }
                client?.send(params, null)
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> _authState.value = AuthState.WaitPhone
            is TdApi.AuthorizationStateWaitCode -> _authState.value = AuthState.WaitCode
            is TdApi.AuthorizationStateWaitPassword -> _authState.value = AuthState.WaitPassword(state.passwordHint)
            is TdApi.AuthorizationStateReady -> {
                _authError.value = null
                _authState.value = AuthState.Ready
                loadChats()
                refreshMe()
            }
            is TdApi.AuthorizationStateClosed -> {
                client = null
                usersCache.clear()
                chatsCache.clear()
                rawMessages.clear()
                _chats.value = emptyList()
                _messages.value = emptyList()
                _meInfo.value = null
                _authState.value = AuthState.Loading
                start()
            }
        }
    }

    fun sendPhoneNumber(phone: String) {
        _authError.value = null
        client?.send(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null)) { res ->
            if (res is TdApi.Error) _authError.value = res.message
        }
    }

    fun sendCode(code: String) {
        _authError.value = null
        client?.send(TdApi.CheckAuthenticationCode(code.trim())) { res ->
            if (res is TdApi.Error) _authError.value = res.message
        }
    }

    fun sendPassword(password: String) {
        _authError.value = null
        client?.send(TdApi.CheckAuthenticationPassword(password)) { res ->
            if (res is TdApi.Error) _authError.value = res.message
        }
    }

    fun refreshMe() {
        client?.send(TdApi.GetMe()) { res ->
            if (res is TdApi.User) {
                _meInfo.value = res
                val name = listOf(res.firstName, res.lastName).filter { it.isNotBlank() }.joinToString(" ")
                    .ifBlank { res.phoneNumber }
                val updated = _accounts.value.map {
                    if (it.slotId == _activeSlot.value) it.copy(label = name) else it
                }
                saveAccounts(updated)
            }
        }
        client?.send(TdApi.GetStorageStatisticsFast()) { res ->
            if (res is TdApi.StorageStatisticsFast) {
                _storageBytes.value = res.filesSize
            }
        }
    }

    fun updateProfileName(firstName: String, lastName: String) {
        client?.send(TdApi.SetName(firstName.trim(), lastName.trim())) {
            refreshMe()
        }
    }

    fun clearCache() {
        val opt = TdApi.OptimizeStorage().apply {
            size = 0
            ttl = 0
            count = 0
            immunityDelay = 0
        }
        client?.send(opt) { refreshMe() }
    }

    fun logOutCurrentAccount() {
        client?.send(TdApi.LogOut(), null)
    }

    fun switchAccount(slotId: String) {
        if (slotId == _activeSlot.value) return
        _activeSlot.value = slotId
        accPrefs.edit().putString("active_slot", slotId).apply()
        client?.send(TdApi.Close(), null)
    }

    fun addNewAccount(): Boolean {
        val list = _accounts.value
        if (list.size >= 10) return false
        val nextNum = (list.mapNotNull { it.slotId.removePrefix("account_").toIntOrNull() }.maxOrNull() ?: 1) + 1
        val newSlot = "account_$nextNum"
        saveAccounts(list + AccountInfo(newSlot, "Yangi hisob #$nextNum"))
        switchAccount(newSlot)
        return true
    }

    fun loadChats(limit: Int = 100) {
        client?.send(TdApi.LoadChats(TdApi.ChatListMain(), limit), null)
    }

    fun openChat(chatId: Long) {
        activeChatId = chatId
        client?.send(TdApi.OpenChat(chatId), null)
        refreshActiveMessages(chatId)
        fetchHistory(chatId, fromMessageId = 0L, autoContinue = true)
    }

    fun closeChat() {
        activeChatId?.let { client?.send(TdApi.CloseChat(it), null) }
        activeChatId = null
        _messages.value = emptyList()
    }

    fun loadOlderMessages(chatId: Long) {
        val oldestId = rawMessages[chatId]?.let { synchronized(it) { it.minOfOrNull { m -> m.id } } } ?: 0L
        fetchHistory(chatId, fromMessageId = oldestId, autoContinue = false)
    }

    fun fetchHistory(chatId: Long, fromMessageId: Long = 0L, autoContinue: Boolean = false) {
        client?.send(TdApi.GetChatHistory(chatId, fromMessageId, 0, 50, false)) { res ->
            if (res is TdApi.Messages) {
                val list = rawMessages.getOrPut(chatId) { mutableListOf() }
                var totalSize = 0
                var oldestId = 0L
                synchronized(list) {
                    res.messages.forEach { m ->
                        if (list.none { it.id == m.id }) list.add(m)
                    }
                    list.sortBy { it.date }
                    totalSize = list.size
                    oldestId = list.minOfOrNull { it.id } ?: 0L
                }
                if (activeChatId == chatId) {
                    refreshActiveMessages(chatId)
                    val ids = res.messages.map { it.id }.toLongArray()
                    if (ids.isNotEmpty()) markMessagesRead(chatId, ids)
                }
                if (autoContinue && res.messages.isNotEmpty() && totalSize < 30 && oldestId != 0L) {
                    fetchHistory(chatId, fromMessageId = oldestId, autoContinue = false)
                }
            }
        }
    }

    private fun markMessagesRead(chatId: Long, messageIds: LongArray) {
        if (messageIds.isEmpty()) return
        client?.send(TdApi.ViewMessages(chatId, messageIds, null, false), null)
    }

    fun sendTextMessage(chatId: Long, text: String, replyToMessageId: Long = 0L) {
        if (text.isBlank()) return
        val content = TdApi.InputMessageText().apply {
            this.text = TdApi.FormattedText(text.trim(), null)
        }
        val replyTo = if (replyToMessageId != 0L) {
            TdApi.InputMessageReplyToMessage().apply {
                messageId = replyToMessageId
            }
        } else null
        client?.send(TdApi.SendMessage(chatId, null, replyTo, null, null, content)) { res ->
            if (res is TdApi.Ok || res is TdApi.Message) {
                _events.tryEmit(ChatEvent.OutgoingSent(chatId))
            }
        }
    }

    fun sendDocumentMessage(chatId: Long, filePath: String) {
        val inputFile = TdApi.InputFileLocal(filePath)
        val content = TdApi.InputMessageDocument().apply {
            document = inputFile
        }
        client?.send(TdApi.SendMessage(chatId, null, null, null, null, content)) { res ->
            if (res is TdApi.Ok || res is TdApi.Message) {
                _events.tryEmit(ChatEvent.OutgoingSent(chatId))
            }
        }
    }

    fun sendVoiceMessage(chatId: Long, filePath: String, durationSeconds: Int) {
        val inputFile = TdApi.InputFileLocal(filePath)
        val content = TdApi.InputMessageVoiceNote().apply {
            voiceNote = inputFile
            duration = durationSeconds
        }
        client?.send(TdApi.SendMessage(chatId, null, null, null, null, content), null)
    }

    fun sendVideoNoteMessage(chatId: Long, filePath: String, durationSeconds: Int) {
        val inputFile = TdApi.InputFileLocal(filePath)
        val content = TdApi.InputMessageVideoNote().apply {
            videoNote = inputFile
            duration = durationSeconds
            length = 360
        }
        client?.send(TdApi.SendMessage(chatId, null, null, null, null, content), null)
    }

    fun markChatsAsRead(targetChats: List<ChatSummary>) {
        targetChats.filter { it.unreadCount > 0 && it.lastMessageId != 0L }.forEach { ch ->
            client?.send(TdApi.ViewMessages(ch.id, longArrayOf(ch.lastMessageId), null, true), null)
        }
    }

    fun forwardMessage(fromChatId: Long, messageId: Long, toChatId: Long, withoutAuthor: Boolean) {
        client?.send(
            TdApi.ForwardMessages(
                toChatId,
                null,
                fromChatId,
                longArrayOf(messageId),
                null,
                withoutAuthor,
                false
            ),
            null
        )
    }

    fun deleteMessage(chatId: Long, messageId: Long) {
        client?.send(TdApi.DeleteMessages(chatId, longArrayOf(messageId), true), null)
    }

    fun toggleMuteChat(chatId: Long, currentlyMuted: Boolean) {
        val current = chatsCache[chatId]?.notificationSettings ?: TdApi.ChatNotificationSettings()
        val updated = TdApi.ChatNotificationSettings().apply {
            useDefaultMuteFor = false
            muteFor = if (currentlyMuted) 0 else 2_000_000_000
            useDefaultSound = current.useDefaultSound
            soundId = current.soundId
            useDefaultShowPreview = current.useDefaultShowPreview
            showPreview = current.showPreview
            useDefaultDisablePinnedMessageNotifications = current.useDefaultDisablePinnedMessageNotifications
            disablePinnedMessageNotifications = current.disablePinnedMessageNotifications
            useDefaultDisableMentionNotifications = current.useDefaultDisableMentionNotifications
            disableMentionNotifications = current.disableMentionNotifications
        }
        client?.send(TdApi.SetChatNotificationSettings(chatId, updated), null)
    }

    fun clearChatHistory(chatId: Long) {
        client?.send(TdApi.DeleteChatHistory(chatId, false, false)) {
            rawMessages[chatId]?.clear()
            if (activeChatId == chatId) refreshActiveMessages(chatId)
        }
    }

    fun deleteOrLeaveChat(chatId: Long, isGroupOrChannel: Boolean, onDone: () -> Unit) {
        if (isGroupOrChannel) {
            client?.send(TdApi.LeaveChat(chatId)) {
                scope.launch(Dispatchers.Main) { onDone() }
            }
        } else {
            client?.send(TdApi.DeleteChatHistory(chatId, true, false)) {
                scope.launch(Dispatchers.Main) { onDone() }
            }
        }
    }

    fun loadChatDetails(chatId: Long, summary: ChatSummary) {
        val chat = chatsCache[chatId]
        val callId = chat?.videoChat?.groupCallId ?: 0
        val hasVideoChat = callId != 0
        val chatType = chat?.type
        val canInvite: Boolean = if (chatType is TdApi.ChatTypeBasicGroup) {
            chat.permissions.canInviteUsers
        } else if (chatType is TdApi.ChatTypeSupergroup) {
            val st = supergroupsCache[chatType.supergroupId]?.status
            if (st is TdApi.ChatMemberStatusCreator) {
                true
            } else if (st is TdApi.ChatMemberStatusAdministrator) {
                st.rights.canInviteUsers
            } else {
                !chatType.isChannel && chat.permissions.canInviteUsers
            }
        } else {
            false
        }
        var details = ChatDetailsInfo(
            chatId = chatId,
            title = summary.title,
            subtitle = summary.subtitleText,
            phone = "",
            username = "",
            bio = "",
            inviteLink = "",
            hasActiveVideoChat = hasVideoChat,
            groupCallId = callId,
            canAddMembers = canInvite,
            photoCount = 0,
            videoCount = 0,
            fileCount = 0,
            audioCount = 0,
            linkCount = 0,
            voiceCount = 0
        )

        when (val type = chat?.type) {
            is TdApi.ChatTypePrivate -> {
                val u = usersCache[type.userId]
                details = details.copy(
                    phone = u?.phoneNumber?.takeIf { it.isNotBlank() }?.let { "+$it" } ?: "",
                    username = u?.usernames?.editableUsername?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: ""
                )
                _chatDetails.value = details
                client?.send(TdApi.GetUserFullInfo(type.userId)) { res ->
                    if (res is TdApi.UserFullInfo) {
                        _chatDetails.value = (_chatDetails.value ?: details).copy(
                            bio = res.bio?.text ?: ""
                        )
                    }
                }
            }
            is TdApi.ChatTypeBasicGroup -> {
                _chatDetails.value = details
                client?.send(TdApi.GetBasicGroupFullInfo(type.basicGroupId)) { res ->
                    if (res is TdApi.BasicGroupFullInfo) {
                        _chatDetails.value = (_chatDetails.value ?: details).copy(
                            bio = res.description ?: "",
                            inviteLink = res.inviteLink?.inviteLink ?: ""
                        )
                    }
                }
            }
            is TdApi.ChatTypeSupergroup -> {
                val sg = supergroupsCache[type.supergroupId]
                details = details.copy(
                    username = sg?.usernames?.editableUsername?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: ""
                )
                _chatDetails.value = details
                client?.send(TdApi.GetSupergroupFullInfo(type.supergroupId)) { res ->
                    if (res is TdApi.SupergroupFullInfo) {
                        _chatDetails.value = (_chatDetails.value ?: details).copy(
                            bio = res.description ?: "",
                            inviteLink = res.inviteLink?.inviteLink ?: ""
                        )
                    }
                }
            }
            else -> _chatDetails.value = details
        }

        fun fetchCount(filter: TdApi.SearchMessagesFilter, applyCount: (ChatDetailsInfo, Int) -> ChatDetailsInfo) {
            val req = TdApi.GetChatMessageCount().apply {
                this.chatId = chatId
                this.filter = filter
                this.returnLocal = false
            }
            client?.send(req) { res ->
                if (res is TdApi.Count) {
                    _chatDetails.value = (_chatDetails.value ?: details).let { applyCount(it, res.count) }
                }
            }
        }

        fetchCount(TdApi.SearchMessagesFilterPhoto()) { d, c -> d.copy(photoCount = c) }
        fetchCount(TdApi.SearchMessagesFilterVideo()) { d, c -> d.copy(videoCount = c) }
        fetchCount(TdApi.SearchMessagesFilterDocument()) { d, c -> d.copy(fileCount = c) }
        fetchCount(TdApi.SearchMessagesFilterAudio()) { d, c -> d.copy(audioCount = c) }
        fetchCount(TdApi.SearchMessagesFilterUrl()) { d, c -> d.copy(linkCount = c) }
        fetchCount(TdApi.SearchMessagesFilterVoiceNote()) { d, c -> d.copy(voiceCount = c) }
    }

    fun clearChatDetails() {
        _chatDetails.value = null
    }

    fun searchSharedMedia(chatId: Long, filter: TdApi.SearchMessagesFilter, onResult: (List<ChatMessageItem>) -> Unit) {
        val req = TdApi.SearchChatMessages().apply {
            this.chatId = chatId
            this.query = ""
            this.limit = 40
            this.filter = filter
        }
        client?.send(req) { res ->
            if (res is TdApi.FoundChatMessages) {
                val sdf = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                val items = res.messages.map { m ->
                    val (mediaLabel, fileObj) = extractMedia(m.content)
                    val fileId = fileObj?.id
                    val fileState = fileId?.let { _fileStates.value[it] }
                    val isDownloaded = fileState?.isCompleted ?: (fileObj?.local?.isDownloadingCompleted == true)
                    val progress = fileState?.percent ?: if (isDownloaded) 100 else 0
                    val localPath = fileState?.localPath?.takeIf { it.isNotBlank() }
                        ?: fileObj?.local?.path?.takeIf { it.isNotBlank() }
                    ChatMessageItem(
                        id = m.id,
                        chatId = m.chatId,
                        senderName = if (m.isOutgoing) "Siz" else resolveSenderName(m.senderId),
                        isOutgoing = m.isOutgoing,
                        isRead = false,
                        timeText = sdf.format(Date(m.date * 1000L)),
                        text = extractText(m.content),
                        mediaTypeLabel = mediaLabel,
                        fileId = fileId,
                        localFilePath = localPath,
                        isDownloaded = isDownloaded,
                        downloadProgress = progress,
                        reactionSummary = null,
                        commentCount = 0,
                        canGetComments = false,
                        canBeDeleted = false,
                        links = extractLinks(m)
                    )
                }
                scope.launch(Dispatchers.Main) { onResult(items) }
            }
        }
    }

    fun loadGroupCallDetails(groupCallId: Int, onResult: (String) -> Unit) {
        client?.send(TdApi.GetGroupCall(groupCallId)) { res ->
            if (res is TdApi.GroupCall) {
                client?.send(TdApi.LoadGroupCallParticipants(groupCallId, 30), null)
                val title = res.title?.ifBlank { "Videochat" } ?: "Videochat"
                val info = "$title — Ishtirokchilar soni: ${res.participantCount}. (Eslatma: jonli ovozli WebRTC qo‘ng‘iroqqa ulanish keyingi versiyada qo‘shiladi)"
                scope.launch(Dispatchers.Main) { onResult(info) }
            }
        }
    }

    fun loadContactsForInvite(onResult: (List<Pair<Long, String>>) -> Unit) {
        client?.send(TdApi.GetContacts()) { res ->
            if (res is TdApi.Users) {
                val list = mutableListOf<Pair<Long, String>>()
                val ids = res.userIds ?: LongArray(0)
                for (uid in ids) {
                    val u = usersCache[uid]
                    if (u != null) {
                        val name = listOf(u.firstName, u.lastName).filter { it.isNotBlank() }.joinToString(" ")
                        list.add(Pair(uid, name.ifBlank { "Foydalanuvchi $uid" }))
                    } else {
                        client?.send(TdApi.GetUser(uid), null)
                    }
                }
                scope.launch(Dispatchers.Main) { onResult(list) }
            }
        }
    }

    fun addMemberToChat(chatId: Long, userId: Long, onDone: (String) -> Unit) {
        val req = TdApi.AddChatMember().apply {
            this.chatId = chatId
            this.userId = userId
            this.forwardLimit = 50
        }
        client?.send(req) { res ->
            val msg = if (res is TdApi.Error) "Xatolik: ${res.message}" else "A’zo muvaffaqiyatli qo‘shildi"
            scope.launch(Dispatchers.Main) { onDone(msg) }
        }
    }

    fun searchMessagesInChat(chatId: Long, query: String, onResult: (List<String>) -> Unit) {
        if (query.isBlank()) return
        client?.send(TdApi.SearchChatMessages(chatId, null, query.trim(), null, 0, 0, 20, null)) { res ->
            if (res is TdApi.FoundChatMessages) {
                val hits = res.messages.mapNotNull { m ->
                    val txt = extractText(m.content).ifBlank { describeContentShort(m.content) }
                    if (txt.isNotBlank()) txt else null
                }
                scope.launch(Dispatchers.Main) { onResult(hits) }
            }
        }
    }

    fun downloadFile(fileId: Int) {
        client?.send(TdApi.DownloadFile(fileId, 32, 0, 0, false), null)
    }

    fun openCommentsThread(chatId: Long, messageId: Long, onReady: (Long) -> Unit) {
        client?.send(TdApi.GetMessageThread(chatId, messageId)) { res ->
            if (res is TdApi.MessageThreadInfo) {
                scope.launch(Dispatchers.Main) {
                    onReady(res.chatId)
                }
            }
        }
    }

    private fun refreshChatList() {
        val items = chatsCache.values.mapNotNull { chat ->
            val pos = chat.positions.firstOrNull { it.list is TdApi.ChatListMain }
            val order = pos?.order ?: 0L
            if (order == 0L && chat.lastMessage == null) return@mapNotNull null

            val type = chat.type
            val isPrivate = type is TdApi.ChatTypePrivate
            val isBot = if (type is TdApi.ChatTypePrivate) {
                usersCache[type.userId]?.type is TdApi.UserTypeBot
            } else false
            val isChannel = (type as? TdApi.ChatTypeSupergroup)?.isChannel == true
            val isGroup = (type is TdApi.ChatTypeBasicGroup) || (type is TdApi.ChatTypeSupergroup && !type.isChannel)

            val canSend: Boolean = if (type is TdApi.ChatTypePrivate || type is TdApi.ChatTypeSecret) {
                true
            } else if (type is TdApi.ChatTypeBasicGroup) {
                chat.permissions.canSendBasicMessages
            } else if (type is TdApi.ChatTypeSupergroup) {
                val sg = supergroupsCache[type.supergroupId]
                if (type.isChannel) {
                    val st = sg?.status
                    if (st is TdApi.ChatMemberStatusCreator) {
                        true
                    } else if (st is TdApi.ChatMemberStatusAdministrator) {
                        st.rights.canPostMessages
                    } else {
                        false
                    }
                } else {
                    chat.permissions.canSendBasicMessages
                }
            } else {
                false
            }

            val subtitle = when (type) {
                is TdApi.ChatTypePrivate -> {
                    val u = usersCache[type.userId]
                    if (u?.type is TdApi.UserTypeBot) "Bot"
                    else formatUserStatus(u?.status)
                }
                is TdApi.ChatTypeBasicGroup -> {
                    val bg = basicGroupsCache[type.basicGroupId]
                    if (bg != null) "${bg.memberCount} ta a’zo" else "Guruh"
                }
                is TdApi.ChatTypeSupergroup -> {
                    val sg = supergroupsCache[type.supergroupId]
                    if (sg != null) {
                        if (type.isChannel) "${sg.memberCount} ta obunachi" else "${sg.memberCount} ta a’zo"
                    } else {
                        if (type.isChannel) "Kanal" else "Guruh"
                    }
                }
                else -> ""
            }

            ChatSummary(
                id = chat.id,
                title = chat.title.ifBlank { "Nomsiz chat" },
                lastMessageText = chat.lastMessage?.let { describeContentShort(it.content) } ?: "",
                unreadCount = chat.unreadCount,
                order = order,
                isPrivate = isPrivate && !isBot,
                isGroup = isGroup,
                isChannel = isChannel,
                isBot = isBot,
                canSendMessages = canSend,
                lastReadInboxMessageId = chat.lastReadInboxMessageId,
                lastMessageId = chat.lastMessage?.id ?: 0L,
                subtitleText = subtitle,
                isMuted = chat.notificationSettings.muteFor > 0
            )
        }.sortedByDescending { it.order }
        _chats.value = items
    }

    private fun refreshActiveMessages(chatId: Long) {
        val list = rawMessages[chatId]?.let { synchronized(it) { it.toList() } } ?: return
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        _messages.value = list.map { m ->
            val (mediaLabel, fileObj) = extractMedia(m.content)
            val fileId = fileObj?.id
            val fileState = fileId?.let { _fileStates.value[it] }
            val isDownloaded = fileState?.isCompleted ?: (fileObj?.local?.isDownloadingCompleted == true)
            val progress = fileState?.percent ?: if (isDownloaded) 100 else 0
            val localPath = fileState?.localPath?.takeIf { it.isNotBlank() }
                ?: fileObj?.local?.path?.takeIf { it.isNotBlank() }

            val replyCount = (m.interactionInfo?.replyInfo?.replyCount) ?: 0
            val canComments = m.isChannelPost && m.interactionInfo?.replyInfo != null
            val reactions = m.interactionInfo?.reactions?.reactions?.joinToString(", ") { r ->
                val emoji = (r.type as? TdApi.ReactionTypeEmoji)?.emoji ?: "reaksiya"
                "$emoji ${r.totalCount}"
            }

            ChatMessageItem(
                id = m.id,
                chatId = m.chatId,
                senderName = if (m.isOutgoing) "Siz" else resolveSenderName(m.senderId),
                isOutgoing = m.isOutgoing,
                isRead = m.isOutgoing && m.id <= (chatsCache[chatId]?.lastReadOutboxMessageId ?: 0L),
                timeText = sdf.format(Date(m.date * 1000L)),
                text = extractText(m.content),
                mediaTypeLabel = mediaLabel,
                fileId = fileId,
                localFilePath = localPath,
                isDownloaded = isDownloaded,
                downloadProgress = progress,
                reactionSummary = reactions?.takeIf { it.isNotBlank() },
                commentCount = replyCount,
                canGetComments = canComments,
                canBeDeleted = true,
                links = extractLinks(m)
            )
        }
    }

    private fun resolveSenderName(sender: TdApi.MessageSender): String {
        return when (sender) {
            is TdApi.MessageSenderUser -> {
                val u = usersCache[sender.userId]
                if (u != null) listOf(u.firstName, u.lastName).filter { it.isNotBlank() }.joinToString(" ")
                else {
                    client?.send(TdApi.GetUser(sender.userId), null)
                    "Foydalanuvchi"
                }
            }
            is TdApi.MessageSenderChat -> chatsCache[sender.chatId]?.title ?: "Kanal"
            else -> "Noma’lum"
        }
    }

    private fun formatUserStatus(status: TdApi.UserStatus?): String {
        return when (status) {
            is TdApi.UserStatusOnline -> "Onlayn"
            is TdApi.UserStatusRecently -> "Yaqinda kirgan"
            is TdApi.UserStatusLastWeek -> "O‘tgan haftada kirgan"
            is TdApi.UserStatusLastMonth -> "O‘tgan oyda kirgan"
            is TdApi.UserStatusOffline -> {
                val sdf = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
                "Oxirgi marta: ${sdf.format(Date(status.wasOnline * 1000L))}"
            }
            else -> ""
        }
    }

    private fun extractLinks(msg: TdApi.Message): List<String> {
        val result = linkedSetOf<String>()
        val content = msg.content

        if (content is TdApi.MessageText) {
            val previewUrl = content.linkPreview?.url
            if (!previewUrl.isNullOrBlank()) result.add(previewUrl)
        }

        val markup = msg.replyMarkup
        if (markup is TdApi.ReplyMarkupInlineKeyboard) {
            markup.rows?.forEach { row ->
                row?.forEach { btn ->
                    val btnType = btn.type
                    if (btnType is TdApi.InlineKeyboardButtonTypeUrl && btnType.url.isNotBlank()) {
                        result.add(btnType.url)
                    }
                }
            }
        }

        val ft = when (content) {
            is TdApi.MessageText -> content.text
            is TdApi.MessagePhoto -> content.caption
            is TdApi.MessageVideo -> content.caption
            is TdApi.MessageAnimation -> content.caption
            is TdApi.MessageVoiceNote -> content.caption
            is TdApi.MessageAudio -> content.caption
            is TdApi.MessageDocument -> content.caption
            else -> null
        }

        if (ft != null) {
            ft.entities?.forEach { entity ->
                when (val t = entity.type) {
                    is TdApi.TextEntityTypeUrl -> {
                        val start = entity.offset.coerceIn(0, ft.text.length)
                        val end = (entity.offset + entity.length).coerceIn(start, ft.text.length)
                        val raw = ft.text.substring(start, end)
                        if (raw.isNotBlank()) {
                            val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                            result.add(url)
                        }
                    }
                    is TdApi.TextEntityTypeTextUrl -> {
                        if (t.url.isNotBlank()) result.add(t.url)
                    }
                    is TdApi.TextEntityTypeMention -> {
                        val start = entity.offset.coerceIn(0, ft.text.length)
                        val end = (entity.offset + entity.length).coerceIn(start, ft.text.length)
                        val raw = ft.text.substring(start, end)
                        if (raw.startsWith("@") && raw.length > 1) {
                            result.add("https://t.me/${raw.drop(1)}")
                        }
                    }
                }
            }

            val matcher = android.util.Patterns.WEB_URL.matcher(ft.text)
            while (matcher.find()) {
                val raw = matcher.group() ?: continue
                if (raw.isNotBlank()) {
                    val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                    result.add(url)
                }
            }
        }
        return result.toList()
    }

    private fun extractText(content: TdApi.MessageContent): String {
        return when (content) {
            is TdApi.MessageText -> content.text.text
            is TdApi.MessagePhoto -> content.caption.text
            is TdApi.MessageVideo -> content.caption.text
            is TdApi.MessageAnimation -> content.caption.text
            is TdApi.MessageVoiceNote -> content.caption.text
            is TdApi.MessageAudio -> listOf(content.audio.performer, content.audio.title, content.caption.text)
                .filter { it.isNotBlank() }.joinToString(" — ")
            is TdApi.MessageDocument -> listOf(content.document.fileName, content.caption.text)
                .filter { it.isNotBlank() }.joinToString(" — ")
            is TdApi.MessagePoll -> "So‘rovnoma: ${content.poll.question.text}"
            else -> ""
        }
    }

    private fun extractMedia(content: TdApi.MessageContent): Pair<String?, TdApi.File?> {
        return when (content) {
            is TdApi.MessageVoiceNote -> "Ovozli xabar (${content.voiceNote.duration} soniya)" to content.voiceNote.voice
            is TdApi.MessageAudio -> "Audio (${content.audio.duration} soniya)" to content.audio.audio
            is TdApi.MessageVideo -> "Video (${content.video.duration} soniya)" to content.video.video
            is TdApi.MessageAnimation -> "GIF animatsiya" to content.animation.animation
            is TdApi.MessagePhoto -> "Rasm" to content.photo.sizes.lastOrNull()?.photo
            is TdApi.MessageDocument -> "Fayl" to content.document.document
            is TdApi.MessageSticker -> "Stiker ${content.sticker.emoji}" to null
            else -> null to null
        }
    }

    private fun describeContentShort(content: TdApi.MessageContent): String {
        return when (content) {
            is TdApi.MessageText -> content.text.text
            is TdApi.MessageVoiceNote -> "Ovozli xabar"
            is TdApi.MessageAudio -> "Audio: ${content.audio.title}"
            is TdApi.MessageVideo -> "Video"
            is TdApi.MessageAnimation -> "GIF"
            is TdApi.MessagePhoto -> "Rasm"
            is TdApi.MessageDocument -> "Fayl: ${content.document.fileName}"
            is TdApi.MessageSticker -> "Stiker ${content.sticker.emoji}"
            is TdApi.MessagePoll -> "So‘rovnoma"
            else -> "Xabar"
        }
    }
}
