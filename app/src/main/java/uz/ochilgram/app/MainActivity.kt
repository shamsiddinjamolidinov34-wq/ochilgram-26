package uz.ochilgram.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import android.os.Bundle
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uz.ochilgram.app.ui.copyUriToCacheFile
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import uz.ochilgram.app.audio.SoundFeedbackManager
import uz.ochilgram.app.audio.VoicePlayerAndRecorder
import uz.ochilgram.app.settings.AccessibilityPrefs
import uz.ochilgram.app.tdlib.AuthState
import uz.ochilgram.app.tdlib.ChatCategory
import uz.ochilgram.app.tdlib.ChatSummary
import uz.ochilgram.app.tdlib.TelegramManager
import uz.ochilgram.app.ui.AccessibilitySettingsScreen
import uz.ochilgram.app.ui.ChatListScreen
import uz.ochilgram.app.ui.ChatScreen
import uz.ochilgram.app.ui.LoginScreen
import uz.ochilgram.app.ui.TelegramSettingsScreen

class MainActivity : ComponentActivity() {
    private lateinit var telegram: TelegramManager
    private lateinit var prefs: AccessibilityPrefs
    private lateinit var soundManager: SoundFeedbackManager
    private lateinit var voiceHelper: VoicePlayerAndRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        telegram = TelegramManager(applicationContext)
        prefs = AccessibilityPrefs(applicationContext)
        soundManager = SoundFeedbackManager(applicationContext)
        voiceHelper = VoicePlayerAndRecorder(applicationContext)

        telegram.start()

        val sharedUris = extractSharedUris(intent)

        setContent {
            MaterialTheme {
                val authState by telegram.authState.collectAsState()
                val authError by telegram.authError.collectAsState()
                val chats by telegram.chats.collectAsState()
                val messages by telegram.messages.collectAsState()
                val settings by prefs.state.collectAsState()

                var currentChat by remember { mutableStateOf<ChatSummary?>(null) }
                var selectedCategory by remember { mutableStateOf(ChatCategory.ALL) }
                var pendingShareUris by remember { mutableStateOf(sharedUris) }
                var showSettings by remember { mutableStateOf(false) }
                var showAccessibilitySettings by remember { mutableStateOf(false) }
                val meInfo by telegram.meInfo.collectAsState()
                val storageBytes by telegram.storageBytes.collectAsState()
                val accounts by telegram.accounts.collectAsState()
                val activeSlot by telegram.activeSlot.collectAsState()

                BackHandler(enabled = showAccessibilitySettings || showSettings || currentChat != null) {
                    when {
                        showAccessibilitySettings -> showAccessibilitySettings = false
                        showSettings -> showSettings = false
                        currentChat != null -> {
                            voiceHelper.stopPlaying()
                            telegram.closeChat()
                            currentChat = null
                        }
                    }
                }

                if (authState != AuthState.Ready) {
                    LoginScreen(
                        authState = authState,
                        error = authError,
                        onSendPhone = { telegram.sendPhoneNumber(it) },
                        onSendCode = { telegram.sendCode(it) },
                        onSendPassword = { telegram.sendPassword(it) }
                    )
                } else if (showAccessibilitySettings) {
                    AccessibilitySettingsScreen(
                        settings = settings,
                        onUpdate = { prefs.update(it) },
                        onBack = { showAccessibilitySettings = false }
                    )
                } else if (showSettings) {
                    TelegramSettingsScreen(
                        me = meInfo,
                        storageBytes = storageBytes,
                        accounts = accounts,
                        activeSlot = activeSlot,
                        onUpdateName = { f, l -> telegram.updateProfileName(f, l) },
                        onClearCache = { telegram.clearCache() },
                        onSwitchAccount = { telegram.switchAccount(it) },
                        onAddAccount = { telegram.addNewAccount() },
                        onOpenAccessibility = { showAccessibilitySettings = true },
                        onLogOut = { telegram.logOutCurrentAccount() },
                        onBack = { showSettings = false }
                    )
                } else if (currentChat != null) {
                    val chat = currentChat!!
                    LaunchedEffect(chat.id) {
                        telegram.openChat(chat.id)
                    }
                    ChatScreen(
                        chat = chat,
                        allChats = chats,
                        messages = messages,
                        settings = settings,
                        telegram = telegram,
                        soundManager = soundManager,
                        voiceHelper = voiceHelper,
                        onBack = {
                            voiceHelper.stopPlaying()
                            telegram.closeChat()
                            currentChat = null
                        },
                        onOpenCommentsChat = { commentChatId ->
                            val found = chats.firstOrNull { it.id == commentChatId }
                                ?: ChatSummary(commentChatId, "Izohlar", "", 0, 0, isPrivate = false, isGroup = true, isChannel = false, isBot = false, canSendMessages = true, lastReadInboxMessageId = 0L, lastMessageId = 0L, subtitleText = "Izohlar", isMuted = false)
                            currentChat = found
                        }
                    )
                } else {
                    ChatListScreen(
                        chats = chats,
                        selectedCategory = selectedCategory,
                        onSelectCategory = { selectedCategory = it },
                        settings = settings,
                        onUpdateSettings = { prefs.update(it) },
                        onMarkCategoryRead = { telegram.markChatsAsRead(it) },
                        onOpenChat = { currentChat = it },
                        onOpenSettings = { showSettings = true }
                    )
                    if (pendingShareUris.isNotEmpty()) {
                        AlertDialog(
                            onDismissRequest = { pendingShareUris = emptyList() },
                            title = { Text("Faylni qaysi chatga yuborilsin?") },
                            text = {
                                LazyColumn(modifier = Modifier.height(320.dp)) {
                                    items(chats.size) { idx ->
                                        val target = chats[idx]
                                        TextButton(
                                            onClick = {
                                                pendingShareUris.forEach { uri ->
                                                    copyUriToCacheFile(applicationContext, uri)?.let { f ->
                                                        telegram.sendDocumentMessage(target.id, f.absolutePath)
                                                    }
                                                }
                                                pendingShareUris = emptyList()
                                                currentChat = target
                                            }
                                        ) {
                                            Text(target.title)
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { pendingShareUris = emptyList() }) {
                                    Text("Bekor qilish")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val u: Uri? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                listOfNotNull(u)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list: List<Uri> = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: emptyList()
                list
            }
            else -> emptyList()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceHelper.stopPlaying()
    }
}
