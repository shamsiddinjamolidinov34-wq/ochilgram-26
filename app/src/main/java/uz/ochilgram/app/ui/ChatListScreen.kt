package uz.ochilgram.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import uz.ochilgram.app.settings.AccessibilitySettings
import uz.ochilgram.app.tdlib.ChatCategory
import uz.ochilgram.app.tdlib.ChatSummary

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatListScreen(
    chats: List<ChatSummary>,
    selectedCategory: ChatCategory,
    onSelectCategory: (ChatCategory) -> Unit,
    settings: AccessibilitySettings,
    onUpdateSettings: ((AccessibilitySettings) -> AccessibilitySettings) -> Unit,
    onMarkCategoryRead: (List<ChatSummary>) -> Unit,
    onOpenChat: (ChatSummary) -> Unit,
    onOpenSettings: () -> Unit
) {
    var showCategoryDialog by remember { mutableStateOf(false) }
    var categoryMenuTarget by remember { mutableStateOf<ChatCategory?>(null) }

    val orderedCategories = remember(settings.categoryOrder, settings.hiddenCategories) {
        val all = ChatCategory.entries.associateBy { it.name }
        val ordered = settings.categoryOrder.mapNotNull { all[it] } +
            ChatCategory.entries.filter { it.name !in settings.categoryOrder }
        ordered.filter { it == ChatCategory.ALL || it.name !in settings.hiddenCategories }
    }

    fun chatsFor(cat: ChatCategory): List<ChatSummary> = when (cat) {
        ChatCategory.ALL -> chats
        ChatCategory.PRIVATE -> chats.filter { it.isPrivate }
        ChatCategory.GROUPS -> chats.filter { it.isGroup }
        ChatCategory.CHANNELS -> chats.filter { it.isChannel }
        ChatCategory.BOTS -> chats.filter { it.isBot }
        ChatCategory.UNREAD -> chats.filter { it.unreadCount > 0 }
    }

    val filteredChats = remember(chats, selectedCategory) { chatsFor(selectedCategory) }
    val currentUnreadChatsCount = remember(filteredChats) { filteredChats.count { it.unreadCount > 0 } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ochilgram") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Maxsus qulayliklar sozlamalari"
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
            OutlinedButton(
                onClick = { showCategoryDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .combinedClickable(
                        onClick = { showCategoryDialog = true },
                        onLongClick = { categoryMenuTarget = selectedCategory }
                    )
                    .semantics {
                        contentDescription = "Toifani tanlang: hozir ${selectedCategory.label} bo‘limida turibdi, ${filteredChats.size} ta suhbat, $currentUnreadChatsCount ta o‘qilmagan chat. Toifani tanlash uchun ikki marta bosing"
                    }
            ) {
                Icon(Icons.Default.FilterList, contentDescription = null)
                Text(
                    text = "  ${selectedCategory.label}: ${filteredChats.size} ta (${currentUnreadChatsCount} o‘qilmagan)",
                    style = MaterialTheme.typography.titleSmall
                )
            }

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(filteredChats, key = { it.id }) { chat ->
                    val unreadDesc = if (chat.unreadCount > 0) ", ${chat.unreadCount} ta o‘qilmagan xabar" else ""
                    val fullDesc = "${chat.title}$unreadDesc. Oxirgi xabar: ${chat.lastMessageText}"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(chat) }
                            .semantics(mergeDescendants = true) {
                                contentDescription = fullDesc
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = chat.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (chat.lastMessageText.isNotBlank()) {
                                Text(
                                    text = chat.lastMessageText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (chat.unreadCount > 0) {
                            Text(
                                text = chat.unreadCount.toString(),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showCategoryDialog) {
        AlertDialog(
            onDismissRequest = { showCategoryDialog = false },
            title = { Text("Toifani tanlang (bosib tursangiz amallar chiqadi)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    orderedCategories.forEach { cat ->
                        val list = chatsFor(cat)
                        val unreadChats = list.count { it.unreadCount > 0 }
                        val isSelected = cat == selectedCategory
                        val label = "${cat.label} (${list.size} ta, $unreadChats o‘qilmagan)" +
                            if (isSelected) " — tanlangan" else ""
                        OutlinedButton(
                            onClick = {
                                onSelectCategory(cat)
                                showCategoryDialog = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        onSelectCategory(cat)
                                        showCategoryDialog = false
                                    },
                                    onLongClick = {
                                        showCategoryDialog = false
                                        categoryMenuTarget = cat
                                    }
                                )
                        ) {
                            Text(label)
                        }
                    }
                    if (settings.hiddenCategories.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                onUpdateSettings { it.copy(hiddenCategories = emptySet()) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("O‘chirilgan toifalarni tiklash")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCategoryDialog = false }) {
                    Text("Yopish")
                }
            }
        )
    }

    categoryMenuTarget?.let { cat ->
        AlertDialog(
            onDismissRequest = { categoryMenuTarget = null },
            title = { Text("${cat.label} toifasi amallari") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onMarkCategoryRead(chatsFor(cat))
                            categoryMenuTarget = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Barchasini o‘qilgandek belgilash")
                    }
                    OutlinedButton(
                        onClick = {
                            onUpdateSettings { st ->
                                val list = st.categoryOrder.toMutableList()
                                val idx = list.indexOf(cat.name)
                                if (idx > 0) {
                                    list.removeAt(idx)
                                    list.add(idx - 1, cat.name)
                                }
                                st.copy(categoryOrder = list)
                            }
                            categoryMenuTarget = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Tepaga siljitish (Qayta tartiblash)")
                    }
                    OutlinedButton(
                        onClick = {
                            onUpdateSettings { st ->
                                val list = st.categoryOrder.toMutableList()
                                val idx = list.indexOf(cat.name)
                                if (idx >= 0 && idx < list.lastIndex) {
                                    list.removeAt(idx)
                                    list.add(idx + 1, cat.name)
                                }
                                st.copy(categoryOrder = list)
                            }
                            categoryMenuTarget = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Pastga siljitish (Qayta tartiblash)")
                    }
                    if (cat != ChatCategory.ALL) {
                        OutlinedButton(
                            onClick = {
                                onUpdateSettings { st ->
                                    st.copy(hiddenCategories = st.hiddenCategories + cat.name)
                                }
                                if (selectedCategory == cat) onSelectCategory(ChatCategory.ALL)
                                categoryMenuTarget = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Toifani o‘chirish")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { categoryMenuTarget = null }) {
                    Text("Yopish")
                }
            }
        )
    }
}
