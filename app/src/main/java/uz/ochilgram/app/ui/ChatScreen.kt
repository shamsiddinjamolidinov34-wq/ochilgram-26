package uz.ochilgram.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import java.io.File
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.Mic
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import uz.ochilgram.app.audio.SoundFeedbackManager
import uz.ochilgram.app.audio.VoicePlayerAndRecorder
import uz.ochilgram.app.settings.AccessibilitySettings
import uz.ochilgram.app.settings.ProgressInterval
import uz.ochilgram.app.settings.TypingAnnounceMode
import org.drinkless.tdlib.TdApi
import uz.ochilgram.app.tdlib.ChatEvent
import uz.ochilgram.app.tdlib.ChatMessageItem
import uz.ochilgram.app.tdlib.ChatSummary
import uz.ochilgram.app.tdlib.TelegramManager

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    chat: ChatSummary,
    allChats: List<ChatSummary>,
    messages: List<ChatMessageItem>,
    settings: AccessibilitySettings,
    telegram: TelegramManager,
    soundManager: SoundFeedbackManager,
    voiceHelper: VoicePlayerAndRecorder,
    onBack: () -> Unit,
    onOpenCommentsChat: (Long) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val listState = rememberLazyListState()

    var messageInput by remember { mutableStateOf("") }
    var replyToId by remember { mutableLongStateOf(0L) }
    var selectedMenuMessage by remember { mutableStateOf<ChatMessageItem?>(null) }
    var forwardTargetMessage by remember { mutableStateOf<Pair<ChatMessageItem, Boolean>?>(null) }
    var showMoreActions by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var showChatDetails by remember { mutableStateOf(false) }
    val chatDetails by telegram.chatDetails.collectAsState()
    var sharedMediaTitle by remember { mutableStateOf<String?>(null) }
    var sharedMediaItems by remember { mutableStateOf<List<ChatMessageItem>>(emptyList()) }
    var videoChatStatusText by remember { mutableStateOf<String?>(null) }
    var showInviteDialog by remember { mutableStateOf(false) }
    var inviteContacts by remember { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }

    var activeDownloadFileId by remember { mutableStateOf<Int?>(null) }
    var pendingAutoPlayMessageId by remember { mutableStateOf<Long?>(null) }
    var downloadStartTime by remember { mutableLongStateOf(0L) }

    val fileStates by telegram.fileStates.collectAsState()
    val playingMessageId by voiceHelper.playingMessageId.collectAsState()
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val isRecording by voiceHelper.isRecording.collectAsState()
    var isVideoMode by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableLongStateOf(0L) }

    var lastRecordEndMs by remember { mutableLongStateOf(0L) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            view.announceForAccessibility("Mikrofon ruxsati berildi. Endi yozish uchun 1 soniya bosib turing")
        }
    }

    val firstUnreadIndex = remember(messages, chat.lastReadInboxMessageId) {
        if (chat.unreadCount > 0 && chat.lastReadInboxMessageId > 0L) {
            messages.indexOfFirst { it.id > chat.lastReadInboxMessageId && !it.isOutgoing }
        } else -1
    }
    var didScrollToUnread by remember(chat.id) { mutableStateOf(false) }
    val unreadFocusRequester = remember { FocusRequester() }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val copied = copyUriToCacheFile(context, uri)
            if (copied != null) {
                telegram.sendDocumentMessage(chat.id, copied.absolutePath)
                view.announceForAccessibility("Fayl yuborilmoqda: ${copied.name}")
            } else {
                view.announceForAccessibility("Faylni o‘qib bo‘lmadi")
            }
        }
    }

    LaunchedEffect(messages.size, firstUnreadIndex) {
        if (messages.isNotEmpty() && !didScrollToUnread) {
            if (chat.unreadCount > 0 && firstUnreadIndex >= 0) {
                didScrollToUnread = true
                listState.scrollToItem(firstUnreadIndex + 1)
                delay(250L)
                runCatching { unreadFocusRequester.requestFocus() }
                view.announceForAccessibility("O‘qilmagan xabarlar: ${chat.unreadCount} ta")
            } else if (messages.size >= 5 || chat.unreadCount == 0) {
                didScrollToUnread = true
                listState.scrollToItem(messages.lastIndex + 1)
            }
        }
    }

    // Listen to chat events (typing announcements + send/receive sounds)
    LaunchedEffect(chat.id, settings) {
        telegram.events.collect { event ->
            when (event) {
                is ChatEvent.IncomingMessage -> {
                    if (event.chatId == chat.id) soundManager.playReceive(settings.chatSoundLevel)
                }
                is ChatEvent.OutgoingSent -> {
                    if (event.chatId == chat.id) soundManager.playSend(settings.chatSoundLevel)
                }
                is ChatEvent.ActionAnnouncement -> {
                    if (event.chatId == chat.id && settings.blindModeEnabled) {
                        val allowed = when (settings.typingAnnounceMode) {
                            TypingAnnounceMode.OFF -> false
                            TypingAnnounceMode.PRIVATE_ONLY -> chat.isPrivate
                            TypingAnnounceMode.ALL_CHATS -> true
                        }
                        if (allowed) {
                            view.announceForAccessibility(event.text)
                        }
                    }
                }
            }
        }
    }

    // Timed progress announcements (0.5s / 1s / 2s)
    LaunchedEffect(activeDownloadFileId, settings.progressInterval) {
        val fid = activeDownloadFileId ?: return@LaunchedEffect
        val intervalMs = settings.progressInterval.millis
        if (intervalMs <= 0L) return@LaunchedEffect
        while (activeDownloadFileId == fid) {
            delay(intervalMs)
            val st = fileStates[fid] ?: continue
            if (st.isCompleted) break
            view.announceForAccessibility("${st.percent}%")
        }
    }

    // Detect completion & auto-play if voice/audio
    LaunchedEffect(fileStates, activeDownloadFileId) {
        val fid = activeDownloadFileId ?: return@LaunchedEffect
        val st = fileStates[fid] ?: return@LaunchedEffect
        if (st.isCompleted) {
            activeDownloadFileId = null
            val elapsed = System.currentTimeMillis() - downloadStartTime
            val intervalMs = settings.progressInterval.millis
            if (intervalMs <= 0L || elapsed < intervalMs) {
                view.announceForAccessibility("Yuklandi")
            } else {
                view.announceForAccessibility("100%, yuklandi")
            }
            soundManager.playDone(settings.chatSoundLevel)

            val targetId = pendingAutoPlayMessageId
            pendingAutoPlayMessageId = null
            if (targetId != null) {
                val path = st.localPath ?: messages.firstOrNull { it.id == targetId }?.localFilePath
                if (!path.isNullOrBlank()) {
                    voiceHelper.togglePlay(targetId, path)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val headerDesc = buildString {
                        append(chat.title)
                        if (chat.subtitleText.isNotBlank()) {
                            append(", ")
                            append(chat.subtitleText)
                        }
                        append(". Tafsilotlarni ochish uchun ikki marta bosing")
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                telegram.loadChatDetails(chat.id, chat)
                                showChatDetails = true
                            }
                            .semantics(mergeDescendants = true) {
                                contentDescription = headerDesc
                            }
                    ) {
                        Text(chat.title, maxLines = 1)
                        if (chat.subtitleText.isNotBlank()) {
                            Text(
                                text = chat.subtitleText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Orqaga")
                    }
                },
                actions = {
                    IconButton(onClick = { showMoreActions = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Boshqa amallar"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    OutlinedButton(
                        onClick = { telegram.loadOlderMessages(chat.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Text("Oldingi xabarlarni yuklash")
                    }
                }
                items(messages.size, key = { idx -> messages[idx].id }) { idx ->
                    val msg = messages[idx]
                    if (idx == firstUnreadIndex) {
                        Text(
                            text = "O‘qilmagan xabarlar (${chat.unreadCount})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(unreadFocusRequester)
                                .focusable()
                                .padding(vertical = 6.dp)
                        )
                    }
                    val hideSender = chat.isChannel || (chat.isBot && !msg.isOutgoing)
                    val desc = buildAccessibleMessageDescription(msg, settings, playingMessageId == msg.id, hideSender)
                    val onPrimaryClick = {
                        if (msg.fileId != null) {
                            if (msg.isDownloaded && msg.localFilePath != null) {
                                voiceHelper.togglePlay(msg.id, msg.localFilePath)
                            } else {
                                downloadStartTime = System.currentTimeMillis()
                                activeDownloadFileId = msg.fileId
                                pendingAutoPlayMessageId = msg.id
                                telegram.downloadFile(msg.fileId)
                            }
                        } else if (settings.blindModeEnabled && settings.singleTapMenuForText) {
                            selectedMenuMessage = msg
                        }
                    }

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (msg.isOutgoing)
                                MaterialTheme.colorScheme.primaryContainer
                            else
                                MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = onPrimaryClick,
                                onLongClick = { selectedMenuMessage = msg }
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = desc
                                customActions = buildCustomActions(
                                    msg = msg,
                                    onReply = { replyToId = msg.id },
                                    onCopy = { copyToClipboard(context, msg.text) },
                                    onForwardNormal = { forwardTargetMessage = msg to false },
                                    onForwardNoAuthor = { forwardTargetMessage = msg to true },
                                    onOpenComments = {
                                        telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                                    },
                                    onDelete = { telegram.deleteMessage(msg.chatId, msg.id) }
                                )
                            }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (hideSender) Arrangement.End else Arrangement.SpaceBetween
                            ) {
                                if (!hideSender) {
                                    Text(msg.senderName, style = MaterialTheme.typography.labelLarge)
                                }
                                val statusMark = if (msg.isOutgoing) {
                                    if (msg.isRead) " • O‘qildi ✓✓" else " • O‘qilmagan ✓"
                                } else ""
                                Text("${msg.timeText}$statusMark", style = MaterialTheme.typography.labelSmall)
                            }
                            if (!msg.mediaTypeLabel.isNullOrBlank()) {
                                val status = when {
                                    playingMessageId == msg.id -> "Ijro etilmoqda"
                                    msg.isDownloaded -> "Yuklangan"
                                    msg.downloadProgress in 1..99 -> "Yuklanmoqda: ${msg.downloadProgress}%"
                                    else -> "Yuklab olish uchun bosing"
                                }
                                Text(
                                    text = "${msg.mediaTypeLabel} — $status",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (msg.text.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(msg.text, style = MaterialTheme.typography.bodyLarge)
                            }
                            if (!settings.blindModeEnabled || settings.showQuickForwardButton) {
                                TextButton(onClick = { forwardTargetMessage = msg to false }) {
                                    Text("Ulashish")
                                }
                            }
                            if ((!settings.blindModeEnabled || settings.showChannelCommentsButton) && msg.canGetComments) {
                                TextButton(onClick = {
                                    telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                                }) {
                                    Text("Izohlar (${msg.commentCount})")
                                }
                            }
                        }
                    }
                }
            }

                val isAtBottom = !listState.canScrollForward
                if (messages.isNotEmpty() && !isAtBottom) {
                    androidx.compose.material3.SmallFloatingActionButton(
                        onClick = {
                            coroutineScope.launch {
                                listState.scrollToItem(messages.lastIndex)
                                view.announceForAccessibility("Oxirgi xabarga o‘tildi")
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 16.dp, bottom = if (playingMessageId != null) 68.dp else 16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = "Oxirgi xabarga o‘tish"
                        )
                    }
                }

                if (playingMessageId != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { voiceHelper.seekRelative(-10_000) }) { Text("-10s") }
                        OutlinedButton(onClick = { voiceHelper.seekRelative(10_000) }) { Text("+10s") }
                        OutlinedButton(onClick = {
                            val sp = voiceHelper.cycleSpeed()
                            view.announceForAccessibility("Tezlik ${sp}x")
                        }) { Text("Tezlik ${voiceHelper.playbackSpeed.value}x") }
                        OutlinedButton(onClick = { voiceHelper.stopPlaying() }) { Text("To‘xtatish") }
                    }
                }
            }

            if (replyToId != 0L) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Xabarga javob yozilmoqda", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { replyToId = 0L }) { Text("Bekor qilish") }
                }
            }

            if (!chat.canSendMessages) {
                Text(
                    text = if (chat.isChannel) "Kanal — faqat o‘qish uchun" else "Xabar yozish cheklangan",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                )
            } else Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!settings.blindModeEnabled || settings.showEmojiButton) {
                    IconButton(onClick = { /* Emodzi paneli keyingi bosqichda */ }) {
                        Icon(Icons.Default.Mood, contentDescription = "Emodzi")
                    }
                }
                if (!settings.blindModeEnabled || settings.showAttachButton) {
                    IconButton(onClick = { filePickerLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Fayl biriktirish")
                    }
                }
                OutlinedTextField(
                    value = messageInput,
                    onValueChange = { messageInput = it },
                    placeholder = { Text("Xabar yozing...") },
                    modifier = Modifier.weight(1f),
                    maxLines = 4
                )
                if (messageInput.isNotBlank()) {
                    IconButton(onClick = {
                        telegram.sendTextMessage(chat.id, messageInput, replyToId)
                        messageInput = ""
                        replyToId = 0L
                    }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Yuborish")
                    }
                } else {
                    val modeLabel = if (isVideoMode) {
                        "Videoxabar yozish. Yozish uchun 1 soniya bosib turing, qo‘yib yuborganda ketadi. Ovozli rejimga o‘tish uchun ikki marta bosing"
                    } else {
                        "Ovozli xabar yozish. Yozish uchun 1 soniya bosib turing, qo‘yib yuborganda ketadi. Videoxabar rejimiga o‘tish uchun ikki marta bosing"
                    }
                    OutlinedButton(
                        onClick = {
                            val now = System.currentTimeMillis()
                            if (!isRecording && (now - lastRecordEndMs > 700L)) {
                                isVideoMode = !isVideoMode
                                view.announceForAccessibility(
                                    if (isVideoMode) "Videoxabar rejimiga o‘tildi" else "Ovozli xabar rejimiga o‘tildi"
                                )
                            }
                        },
                        modifier = Modifier
                            .pointerInput(chat.id, isVideoMode) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    val earlyUp = withTimeoutOrNull(1000L) {
                                        waitForUpOrCancellation()
                                    }
                                    if (earlyUp == null) {
                                        val hasPerm = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!hasPerm) {
                                            lastRecordEndMs = System.currentTimeMillis()
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else {
                                            val started = if (isVideoMode) voiceHelper.startVideoRecording() else voiceHelper.startRecording()
                                            if (started) {
                                                recordStartMs = System.currentTimeMillis()
                                                soundManager.playRecordStart(settings.chatSoundLevel)
                                                view.announceForAccessibility(
                                                    if (isVideoMode) "Videoxabar yozish boshlandi" else "Ovozli xabar yozish boshlandi"
                                                )
                                                waitForUpOrCancellation()
                                                lastRecordEndMs = System.currentTimeMillis()
                                                val file = voiceHelper.stopRecording()
                                                val secs = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
                                                soundManager.playRecordStop(settings.chatSoundLevel)
                                                if (file != null) {
                                                    if (isVideoMode) {
                                                        telegram.sendVideoNoteMessage(chat.id, file.absolutePath, secs)
                                                        view.announceForAccessibility("Videoxabar yuborildi")
                                                    } else {
                                                        telegram.sendVoiceMessage(chat.id, file.absolutePath, secs)
                                                        view.announceForAccessibility("Ovozli xabar yuborildi")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            .semantics {
                                contentDescription = modeLabel
                                customActions = listOf(
                                    CustomAccessibilityAction("Ovozli va videoxabar rejimini almashtirish") {
                                        if (!isRecording) {
                                            isVideoMode = !isVideoMode
                                            view.announceForAccessibility(
                                                if (isVideoMode) "Videoxabar rejimiga o‘tildi" else "Ovozli xabar rejimiga o‘tildi"
                                            )
                                        }
                                        true
                                    }
                                )
                            }
                    ) {
                        Icon(
                            imageVector = when {
                                isRecording -> Icons.Default.Stop
                                isVideoMode -> Icons.Default.Videocam
                                else -> Icons.Default.Mic
                            },
                            contentDescription = null
                        )
                    }
                }
            }
        }
    }

    selectedMenuMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { selectedMenuMessage = null },
            title = { Text("Xabar amallari") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            replyToId = msg.id
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Javob berish") }

                    if (msg.text.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                copyToClipboard(context, msg.text)
                                selectedMenuMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Nusxa olish") }
                    }

                    OutlinedButton(
                        onClick = {
                            forwardTargetMessage = msg to false
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Yo‘naltirish") }

                    OutlinedButton(
                        onClick = {
                            forwardTargetMessage = msg to true
                            selectedMenuMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Muallifsiz yo‘naltirish (Без автора)") }

                    if (msg.canGetComments) {
                        OutlinedButton(
                            onClick = {
                                selectedMenuMessage = null
                                telegram.openCommentsThread(msg.chatId, msg.id, onOpenCommentsChat)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Izohlarni ko‘rish (${msg.commentCount})") }
                    }

                    if (msg.canBeDeleted) {
                        OutlinedButton(
                            onClick = {
                                telegram.deleteMessage(msg.chatId, msg.id)
                                selectedMenuMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("O‘chirish") }
                    }

                    if (msg.links.isNotEmpty()) {
                        msg.links.forEach { url ->
                            Button(
                                onClick = {
                                    selectedMenuMessage = null
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Havolani ochish: $url")
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Havola yo‘q")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMenuMessage = null }) { Text("Yopish") }
            }
        )
    }

    forwardTargetMessage?.let { (msg, withoutAuthor) ->
        AlertDialog(
            onDismissRequest = { forwardTargetMessage = null },
            title = { Text(if (withoutAuthor) "Muallifsiz qayerga yuborilsin?" else "Qayerga yo‘naltirilsin?") },
            text = {
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(allChats, key = { it.id }) { target ->
                        TextButton(
                            onClick = {
                                telegram.forwardMessage(msg.chatId, msg.id, target.id, withoutAuthor)
                                forwardTargetMessage = null
                                view.announceForAccessibility("${target.title} chatiga yuborildi")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(target.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { forwardTargetMessage = null }) { Text("Bekor qilish") }
            }
        )
    }

    if (showMoreActions) {
        AlertDialog(
            onDismissRequest = { showMoreActions = false },
            title = { Text("Boshqa amallar") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            telegram.loadOlderMessages(chat.id)
                            coroutineScope.launch {
                                if (messages.isNotEmpty()) listState.scrollToItem(0)
                                view.announceForAccessibility("Birinchi xabarga o‘tildi")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Birinchi xabarga o‘tish") }

                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            coroutineScope.launch {
                                if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
                                view.announceForAccessibility("Oxirgi xabarga o‘tildi")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Oxirgi xabarga o‘tish") }

                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            showSearchDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Xabarlardan qidirish") }

                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            telegram.toggleMuteChat(chat.id, chat.isMuted)
                            view.announceForAccessibility(
                                if (chat.isMuted) "Bildirishnomalar yoqildi" else "Bildirishnomalar o‘chirildi"
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (chat.isMuted) "Bildirishnomalarni yoqish" else "Bildirishnomalarni o‘chirish")
                    }

                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            confirmAction = "clear"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Tarixni tozalash") }

                    OutlinedButton(
                        onClick = {
                            showMoreActions = false
                            confirmAction = "delete"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (chat.isChannel || chat.isGroup) "Guruh/kanaldan chiqish" else "Chatni o‘chirish")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoreActions = false }) { Text("Yopish") }
            }
        )
    }

    if (showSearchDialog) {
        AlertDialog(
            onDismissRequest = { showSearchDialog = false },
            title = { Text("Xabarlardan qidirish") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Qidirilayotgan so‘z") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            telegram.searchMessagesInChat(chat.id, searchQuery) { hits ->
                                searchResults = hits
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Qidirish") }

                    LazyColumn(modifier = Modifier.height(220.dp)) {
                        items(searchResults.size) { i ->
                            Text(
                                text = searchResults[i],
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSearchDialog = false }) { Text("Yopish") }
            }
        )
    }

    confirmAction?.let { action ->
        val isClear = action == "clear"
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(if (isClear) "Tarixni tozalash" else "Chatni o‘chirish / Chiqish") },
            text = {
                Text(
                    if (isClear) "Haqiqatan ham ushbu chat tarixini tozalamoqchimisiz?"
                    else "Haqiqatan ham bu amalni bajarmoqchimisiz?"
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmAction = null
                    if (isClear) {
                        telegram.clearChatHistory(chat.id)
                        view.announceForAccessibility("Tarix tozalandi")
                    } else {
                        telegram.deleteOrLeaveChat(chat.id, chat.isChannel || chat.isGroup) {
                            onBack()
                        }
                    }
                }) { Text("Ha, tasdiqlayman") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("Bekor qilish") }
            }
        )
    }

    if (showChatDetails && chatDetails != null) {
        val d = chatDetails!!
        AlertDialog(
            onDismissRequest = {
                showChatDetails = false
                telegram.clearChatDetails()
            },
            title = { Text(d.title) },
            text = {
                LazyColumn(
                    modifier = Modifier.height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        if (d.subtitle.isNotBlank()) Text(d.subtitle, style = MaterialTheme.typography.titleSmall)
                        if (d.phone.isNotBlank()) Text("Telefon: ${d.phone}")
                        if (d.username.isNotBlank()) Text("Username: ${d.username}")
                        if (d.bio.isNotBlank()) Text("Ma’lumot: ${d.bio}")
                        if (d.inviteLink.isNotBlank()) {
                            OutlinedButton(
                                onClick = { copyToClipboard(context, d.inviteLink) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Havolani nusxalash: ${d.inviteLink}") }
                        }
                        if (d.canAddMembers) {
                            Button(
                                onClick = {
                                    telegram.loadContactsForInvite { list ->
                                        inviteContacts = list
                                        showInviteDialog = true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("A’zolar qo‘shish") }
                        }
                        if (d.hasActiveVideoChat && d.groupCallId != 0) {
                            Button(
                                onClick = {
                                    telegram.loadGroupCallDetails(d.groupCallId) { info ->
                                        videoChatStatusText = info
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Videochat: Mavjud (kirish)") }
                        } else {
                            OutlinedButton(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Videochat: Mavjud emas") }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Umumiy media va havolalar (ochish uchun bosing):", style = MaterialTheme.typography.titleSmall)
                    }
                    val mediaButtons: List<Triple<String, TdApi.SearchMessagesFilter, String>> = listOf(
                        Triple("Rasmlar (${d.photoCount})", TdApi.SearchMessagesFilterPhoto(), "Rasmlar"),
                        Triple("Videolar (${d.videoCount})", TdApi.SearchMessagesFilterVideo(), "Videolar"),
                        Triple("Fayllar (${d.fileCount})", TdApi.SearchMessagesFilterDocument(), "Fayllar"),
                        Triple("Musiqalar (${d.audioCount})", TdApi.SearchMessagesFilterAudio(), "Musiqalar"),
                        Triple("Havolalar (${d.linkCount})", TdApi.SearchMessagesFilterUrl(), "Havolalar"),
                        Triple("Ovozli xabarlar (${d.voiceCount})", TdApi.SearchMessagesFilterVoiceNote(), "Ovozli xabarlar")
                    )
                    items(mediaButtons.size) { idx ->
                        val itemTuple = mediaButtons[idx]
                        val label = itemTuple.first
                        val filter = itemTuple.second
                        val title = itemTuple.third
                        OutlinedButton(
                            onClick = {
                                telegram.searchSharedMedia(d.chatId, filter) { items ->
                                    sharedMediaItems = items
                                    sharedMediaTitle = title
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(label) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showChatDetails = false
                    telegram.clearChatDetails()
                }) { Text("Yopish") }
            }
        )
    }

    sharedMediaTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { sharedMediaTitle = null },
            title = { Text(title) },
            text = {
                if (sharedMediaItems.isEmpty()) {
                    Text("Hech narsa topilmadi")
                } else {
                    LazyColumn(
                        modifier = Modifier.height(340.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sharedMediaItems.size) { idx ->
                            val item = sharedMediaItems[idx]
                            OutlinedButton(
                                onClick = {
                                    if (item.links.isNotEmpty()) {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.links.first())))
                                        }
                                    } else if (item.fileId != null) {
                                        if (item.isDownloaded && item.localFilePath != null) {
                                            voiceHelper.togglePlay(item.id, item.localFilePath)
                                        } else {
                                            downloadStartTime = System.currentTimeMillis()
                                            activeDownloadFileId = item.fileId
                                            pendingAutoPlayMessageId = item.id
                                            telegram.downloadFile(item.fileId)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val summary = listOfNotNull(
                                    item.mediaTypeLabel,
                                    item.text.takeIf { it.isNotBlank() },
                                    item.links.firstOrNull(),
                                    item.timeText
                                ).joinToString(" — ")
                                Text(summary.ifBlank { "Xabar (${item.timeText})" })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sharedMediaTitle = null }) { Text("Yopish") }
            }
        )
    }

    videoChatStatusText?.let { info ->
        AlertDialog(
            onDismissRequest = { videoChatStatusText = null },
            title = { Text("Videochat") },
            text = { Text(info) },
            confirmButton = {
                TextButton(onClick = { videoChatStatusText = null }) { Text("Yopish") }
            }
        )
    }

    if (showInviteDialog) {
        AlertDialog(
            onDismissRequest = { showInviteDialog = false },
            title = { Text("A’zo qo‘shish (kontaktlar)") },
            text = {
                if (inviteContacts.isEmpty()) {
                    Text("Kontaktlar topilmadi")
                } else {
                    LazyColumn(modifier = Modifier.height(300.dp)) {
                        items(inviteContacts.size) { i ->
                            val (uid, name) = inviteContacts[i]
                            TextButton(
                                onClick = {
                                    telegram.addMemberToChat(chat.id, uid) { msg ->
                                        view.announceForAccessibility(msg)
                                    }
                                    showInviteDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(name) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInviteDialog = false }) { Text("Yopish") }
            }
        )
    }
}

private fun buildAccessibleMessageDescription(
    msg: ChatMessageItem,
    settings: AccessibilitySettings,
    isPlaying: Boolean,
    hideSender: Boolean = false
): String {
    val parts = mutableListOf<String>()
    val bodyParts = mutableListOf<String>()
    if (!msg.mediaTypeLabel.isNullOrBlank()) {
        val status = if (isPlaying) "ijro etilmoqda" else if (msg.isDownloaded) "yuklangan" else "yuklab olish uchun bosing"
        bodyParts.add("${msg.mediaTypeLabel}, $status")
    }
    if (msg.text.isNotBlank()) bodyParts.add(msg.text)
    val body = bodyParts.joinToString(". ")

    val showSender = settings.readSender && !hideSender
    if (settings.readOrderSenderFirst) {
        if (showSender) parts.add(msg.senderName)
        if (body.isNotBlank()) parts.add(body)
    } else {
        if (body.isNotBlank()) parts.add(body)
        if (showSender) parts.add(msg.senderName)
    }
    if (settings.readTime) parts.add(msg.timeText)
    if (msg.isOutgoing) {
        parts.add(if (msg.isRead) "O‘qilgan" else "O‘qilmagan")
    }
    if (settings.readReactions && !(settings.blindModeEnabled && settings.hideReactions) && !msg.reactionSummary.isNullOrBlank()) {
        parts.add("Reaksiyalar: ${msg.reactionSummary}")
    }
    return parts.joinToString(". ")
}

private fun buildCustomActions(
    msg: ChatMessageItem,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onForwardNormal: () -> Unit,
    onForwardNoAuthor: () -> Unit,
    onOpenComments: () -> Unit,
    onDelete: () -> Unit
): List<CustomAccessibilityAction> {
    val list = mutableListOf(
        CustomAccessibilityAction("Javob berish") { onReply(); true },
        CustomAccessibilityAction("Yo‘naltirish") { onForwardNormal(); true },
        CustomAccessibilityAction("Muallifsiz yo‘naltirish") { onForwardNoAuthor(); true }
    )
    if (msg.text.isNotBlank()) {
        list.add(CustomAccessibilityAction("Nusxa olish") { onCopy(); true })
    }
    if (msg.canGetComments) {
        list.add(CustomAccessibilityAction("Izohlarni ko‘rish (${msg.commentCount})") { onOpenComments(); true })
    }
    if (msg.canBeDeleted) {
        list.add(CustomAccessibilityAction("O‘chirish") { onDelete(); true })
    }
    return list
}

fun copyUriToCacheFile(context: Context, uri: Uri): File? {
    return runCatching {
        var name = "fayl_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                val n = cursor.getString(idx)
                if (!n.isNullOrBlank()) name = n
            }
        }
        val outFile = File(context.cacheDir, name)
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        outFile
    }.getOrNull()
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Ochilgram", text))
}
