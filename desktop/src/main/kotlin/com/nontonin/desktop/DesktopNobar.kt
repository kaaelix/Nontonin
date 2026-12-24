package com.nontonin.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Send
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nontonin.app.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.prefs.Preferences
import kotlin.random.Random

data class DesktopNobarLaunch(
    val code: String,
    val name: String,
    val clientId: String,
    val isHost: Boolean
)

data class DesktopFloatingEmoji(
    val id: Long,
    val emoji: String,
    val xFraction: Float
)

object DesktopNobarPrefs {
    private val prefs: Preferences = Preferences.userRoot().node("nontonin/nobar")

    fun savedName(): String = prefs.get("nickname", "").trim()
    fun saveName(name: String) {
        val clean = name.trim().take(24)
        if (clean.isNotEmpty()) prefs.put("nickname", clean)
    }

    fun clientId(): String {
        val existing = prefs.get("client_id", "").trim()
        if (existing.length >= 8) return existing
        val created = NobarClient.randomClientId()
        prefs.put("client_id", created)
        return created
    }

    fun copyCode(code: String) {
        try {
            val sel = StringSelection(code)
            Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, sel)
        } catch (_: Throwable) {}
    }

    fun copyJoinLink(code: String) {
        try {
            val sel = StringSelection(NobarClient.joinUrl(code))
            Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, sel)
        } catch (_: Throwable) {}
    }
}

/**
 * Clean Netflix-dark Nobar Hub: Buat Grup dulu (tanpa pilih film) atau Gabung Grup (kode/link).
 */
@Composable
fun DesktopNobarHubModal(
    initialTab: Int = 0,
    onClose: () -> Unit,
    onGroupReady: (DesktopNobarLaunch, NobarRoomInfo?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clientId = remember { DesktopNobarPrefs.clientId() }
    var tab by remember { mutableStateOf(initialTab) }
    var hostName by remember { mutableStateOf(DesktopNobarPrefs.savedName().ifBlank { "Host" }) }
    var guestName by remember { mutableStateOf(DesktopNobarPrefs.savedName().ifBlank { "Tamu" }) }
    var codeInput by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(NobarClient.MODE_HOST) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<NobarRoomInfo?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable { onClose() }
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xF7161619))
                .border(1.dp, Color(0xFF2E2E34), RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Nobar", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = Color(0xFF9C9CA5))
                }
            }
            Text("Buat grup dulu, lalu pilih film bersama.", color = Color(0xFF9C9CA5), fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))

            // Segmented tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF101012))
                    .border(1.dp, Color(0xFF2A2A30), RoundedCornerShape(8.dp))
                    .padding(3.dp)
            ) {
                listOf(0 to "Buat Grup", 1 to "Gabung Grup").forEach { (idx, label) ->
                    val active = tab == idx
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) Color.White else Color.Transparent)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { tab = idx; errorMsg = null }
                            .padding(vertical = 8.dp)
                    ) {
                        Text(label, color = if (active) Color.Black else Color(0xFFB3B3BC), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            if (tab == 0) {
                Text("NAMA", color = Color(0xFF8A8A94), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = hostName,
                    onValueChange = { hostName = it.take(24) },
                    singleLine = true,
                    colors = nobarFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Text("KONTROL PEMUTARAN", color = Color(0xFF8A8A94), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(NobarClient.MODE_HOST to "Host saja", NobarClient.MODE_ALL to "Semua anggota").forEach { (key, label) ->
                        val active = mode == key
                        Button(
                            onClick = { mode = key },
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = if (active) Color(0xFF2A2A30) else Color(0xFF121215),
                                contentColor = if (active) Color.White else Color(0xFF9C9CA5)
                            ),
                            border = BorderStroke(1.dp, if (active) Color.White else Color(0xFF2E2E34)),
                            shape = RoundedCornerShape(6.dp),
                            elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                            modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                errorMsg?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(err, color = Color(0xFFF87171), fontSize = 12.sp)
                }

                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (loading) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                    }
                    Button(
                        onClick = onClose,
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF25252A), contentColor = Color.White),
                        shape = RoundedCornerShape(6.dp),
                        elevation = ButtonDefaults.elevation(0.dp, 0.dp)
                    ) { Text("Tutup") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !loading,
                        onClick = {
                            val nick = hostName.trim().ifBlank { "Host" }
                            DesktopNobarPrefs.saveName(nick)
                            loading = true
                            errorMsg = null
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    NobarClient.createRoom(nick, mode, media = null, positionMs = 0L, hostId = clientId)
                                }
                                loading = false
                                res.onSuccess { c ->
                                    onGroupReady(DesktopNobarLaunch(c.code, nick, clientId, true), null)
                                }.onFailure { errorMsg = it.message ?: "Gagal membuat grup" }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                        shape = RoundedCornerShape(6.dp),
                        elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) { Text("Buat Grup", fontWeight = FontWeight.Bold) }
                }
            } else {
                Text("KODE ATAU LINK UNDANGAN", color = Color(0xFF8A8A94), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = {
                        codeInput = it
                        val norm = NobarClient.normalizeCode(it)
                        if (preview?.code != norm) preview = null
                    },
                    placeholder = { Text("9WFMWR atau tempel link", color = Color(0xFF5F5F68)) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                    colors = nobarFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Text("NAMA", color = Color(0xFF8A8A94), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = guestName,
                    onValueChange = { guestName = it.take(24) },
                    singleLine = true,
                    colors = nobarFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )

                preview?.let { info ->
                    Spacer(Modifier.height(12.dp))
                    val hasMedia = info.media.link.isNotBlank() || info.media.serverUrls.isNotEmpty()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF101012))
                            .border(1.dp, Color(0xFF2F2F36), RoundedCornerShape(8.dp))
                            .padding(12.dp)
                    ) {
                        Text(if (hasMedia) info.media.title else "Menunggu host memilih film", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val modeTxt = if (info.controlMode == NobarClient.MODE_ALL) "Semua kontrol" else "Host saja"
                        Text("Host: ${info.hostName}  ·  ${info.memberCount} anggota  ·  $modeTxt", color = Color(0xFF9C9CA5), fontSize = 12.sp)
                    }
                }

                errorMsg?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(err, color = Color(0xFFF87171), fontSize = 12.sp)
                }

                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (loading) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                    }
                    Button(
                        onClick = onClose,
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF25252A), contentColor = Color.White),
                        shape = RoundedCornerShape(6.dp),
                        elevation = ButtonDefaults.elevation(0.dp, 0.dp)
                    ) { Text("Tutup") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !loading,
                        onClick = {
                            val nick = guestName.trim().ifBlank { "Tamu" }
                            DesktopNobarPrefs.saveName(nick)
                            val code = NobarClient.normalizeCode(codeInput)
                            val existing = preview
                            if (existing != null && existing.code == code) {
                                onGroupReady(DesktopNobarLaunch(existing.code, nick, clientId, existing.hostId == clientId), existing)
                                return@Button
                            }
                            if (code.length != 6) {
                                errorMsg = "Masukkan kode 6 karakter atau link undangan valid"
                                return@Button
                            }
                            loading = true
                            errorMsg = null
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { NobarClient.fetchRoomInfo(code) }
                                loading = false
                                res.onSuccess { preview = it }.onFailure { errorMsg = it.message ?: "Grup tidak ditemukan" }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                        shape = RoundedCornerShape(6.dp),
                        elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) { Text(if (preview != null) "Masuk Grup" else "Lanjut", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
fun DesktopNobarLobbyModal(
    code: String,
    connected: Boolean,
    isHost: Boolean,
    controlMode: String,
    myClientId: String,
    currentMediaTitle: String,
    members: List<NobarMember>,
    chat: List<NobarChatMessage>,
    onClose: () -> Unit,
    onCopyLink: () -> Unit,
    onCopyCode: () -> Unit,
    onToggleMode: () -> Unit,
    onSendChat: (String) -> Unit,
    onLeave: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(chat.size) {
        if (chat.isNotEmpty()) listState.scrollToItem(chat.lastIndex)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable { onClose() }
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xF7161619))
                .border(1.dp, Color(0xFF2E2E34), RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("GRUP NOBAR", color = Color(0xFF9C9CA5), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                    Text(code, color = Color.White, fontSize = 26.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                }
                Button(
                    onClick = onCopyLink,
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF27272C), contentColor = Color.White),
                    shape = RoundedCornerShape(6.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Salin Link", fontSize = 12.sp)
                }
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = onCopyCode, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF27272C)).pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin Kode", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            val stateTxt = when {
                !connected -> "Menghubungkan..."
                currentMediaTitle.isNotBlank() -> "Sedang dipilih: $currentMediaTitle"
                isHost -> "Silakan pilih film dari beranda."
                else -> "Menunggu host memilih film."
            }
            Text(stateTxt, color = Color(0xFFB3B3BC), fontSize = 12.5.sp)
            Spacer(Modifier.height(8.dp))
            val modeLabel = if (controlMode == NobarClient.MODE_ALL) "Semua anggota" else "Host saja"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF101012))
                    .border(1.dp, Color(0xFF2F2F36), RoundedCornerShape(6.dp))
                    .clickable(enabled = isHost) { onToggleMode() }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(if (isHost) "Kontrol: $modeLabel  (klik untuk ubah)" else "Kontrol: $modeLabel", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(10.dp))
            val names = members.joinToString(", ") { if (it.isHost) "${it.name} (Host)" else it.name }
            Text("Anggota (${members.size}): ${names.ifBlank { "-" }}", color = Color(0xFF9C9CA5), fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Divider(color = Color(0xFF2A2A30))
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().height(150.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(chat, key = { it.id }) { m ->
                    Text("${m.fromName}: ${m.text}", color = if (m.fromId == myClientId) Color.White else Color(0xFFCFCFD6), fontSize = 12.5.sp)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(240) },
                    placeholder = { Text("Tulis pesan...", fontSize = 12.5.sp, color = Color(0xFF5F5F68)) },
                    singleLine = true,
                    colors = nobarFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { if (draft.isNotBlank()) { onSendChat(draft); draft = "" } },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF27272C), contentColor = Color.White),
                    shape = RoundedCornerShape(6.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) { Text("Kirim", fontSize = 12.5.sp) }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onLeave,
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF25252A), contentColor = Color(0xFFF87171)),
                    shape = RoundedCornerShape(6.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) { Text("Keluar Grup") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onClose,
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                    shape = RoundedCornerShape(6.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) { Text(if (isHost) "Pilih Film" else "Tutup", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun DesktopNobarLobbyBar(
    code: String,
    connected: Boolean,
    memberCount: Int,
    mediaTitle: String,
    isHost: Boolean,
    onOpenLobby: () -> Unit,
    onCopyLink: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xF2161619))
            .border(1.dp, Color(0xFF2E2E34), RoundedCornerShape(10.dp))
            .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
    ) {
        val status = when {
            !connected -> "Menghubungkan..."
            mediaTitle.isNotBlank() -> mediaTitle
            isHost -> "Pilih film untuk mulai"
            else -> "Menunggu host"
        }
        Text(
            text = "Grup $code  ·  $memberCount orang  ·  $status",
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = onOpenLobby,
            colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            elevation = ButtonDefaults.elevation(0.dp, 0.dp),
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
        ) { Text("Grup", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Button(
            onClick = onCopyLink,
            colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF27272C), contentColor = Color.White),
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            elevation = ButtonDefaults.elevation(0.dp, 0.dp),
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
        ) { Text("Salin Link", fontSize = 12.sp) }
        Button(
            onClick = onLeave,
            colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF25252A), contentColor = Color(0xFFF87171)),
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            elevation = ButtonDefaults.elevation(0.dp, 0.dp),
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
        ) { Text("Keluar", fontSize = 12.sp) }
    }
}

@Composable
fun DesktopNobarPlayerPanel(
    code: String,
    connected: Boolean,
    isHost: Boolean,
    controlMode: String,
    myClientId: String,
    members: List<NobarMember>,
    chat: List<NobarChatMessage>,
    drawerOpen: Boolean,
    unreadCount: Int = 0,
    floatingEmojis: List<DesktopFloatingEmoji>,
    onToggleDrawer: () -> Unit,
    onCopyCode: () -> Unit,
    onToggleMode: () -> Unit,
    onSendChat: (String) -> Unit,
    onSendReaction: (String) -> Unit,
    onLeave: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(chat.size, drawerOpen) {
        if (drawerOpen && chat.isNotEmpty()) {
            listState.scrollToItem(chat.lastIndex)
        }
    }

    Box(Modifier.fillMaxSize()) {
        floatingEmojis.forEach { fe ->
            key(fe.id) { FloatingEmojiItem(fe) }
        }

        if (!drawerOpen) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 66.dp, end = 24.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0xE6141416))
                    .border(1.dp, Color(0xFF3A3A40), RoundedCornerShape(99.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onToggleDrawer() }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "Chat", tint = Color.White, modifier = Modifier.size(14.dp))
                val unreadTxt = if (unreadCount > 0) " · +$unreadCount" else ""
                val connTxt = if (!connected) " (memuat)" else ""
                Text(
                    text = "Chat · $code · ${members.size.coerceAtLeast(if (connected) 1 else 0)}$unreadTxt$connTxt",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (drawerOpen) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = 104.dp, bottom = 92.dp, end = 16.dp)
                    .width(310.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xF8141416))
                    .border(1.dp, Color(0xFF2E2E34), RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("GRUP $code", color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Button(
                        onClick = { DesktopNobarPrefs.copyJoinLink(code) },
                        colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF27272C), contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        shape = RoundedCornerShape(5.dp),
                        elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                        modifier = Modifier.height(26.dp).pointerHoverIcon(PointerIcon.Hand)
                    ) { Text("Link", fontSize = 11.sp) }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onCopyCode, modifier = Modifier.size(26.dp).pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin", tint = Color(0xFFB3B3BC), modifier = Modifier.size(14.dp))
                    }
                    IconButton(onClick = onToggleDrawer, modifier = Modifier.size(26.dp).pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = Color(0xFFB3B3BC), modifier = Modifier.size(15.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                val modeTxt = if (controlMode == NobarClient.MODE_ALL) "Semua anggota" else "Host saja"
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF101012))
                        .border(1.dp, Color(0xFF2F2F36), RoundedCornerShape(6.dp))
                        .clickable(enabled = isHost) { onToggleMode() }
                        .padding(vertical = 6.dp)
                ) {
                    Text(if (isHost) "Kontrol: $modeTxt (ubah)" else "Kontrol: $modeTxt", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(4.dp))
                val lockTxt = when {
                    isHost -> "Kamu host — kontrol penuh"
                    controlMode == NobarClient.MODE_ALL -> "Semua anggota dapat mengontrol pemutaran"
                    else -> "Kontrol mengikuti host"
                }
                Text(lockTxt, color = Color(0xFF9C9CA5), fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(6.dp))
                val names = members.joinToString(", ") { m ->
                    val role = if (m.isHost) " (Host)" else ""
                    val buf = if (m.buffering) " (buffer)" else ""
                    "${m.name}$role$buf"
                }
                Text("Anggota (${members.size}): $names", color = Color(0xFF9C9CA5), fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Divider(color = Color(0xFF2A2A30))
                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(chat, key = { it.id }) { m ->
                        Text(
                            text = "${m.fromName}: ${m.text}",
                            color = if (m.fromId == myClientId) Color.White else Color(0xFFCFCFD6),
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    NobarClient.EMOJIS.forEach { em ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF1F1F24))
                                .border(1.dp, Color(0xFF2E2E34), RoundedCornerShape(6.dp))
                                .clickable { onSendReaction(em) }
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(vertical = 4.dp)
                        ) {
                            Text(text = em, color = Color.White, fontSize = 15.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.take(240) },
                        placeholder = { Text("Tulis pesan...", fontSize = 12.sp, color = Color(0xFF5F5F68)) },
                        singleLine = true,
                        colors = nobarFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onSendChat(draft)
                                draft = ""
                            }
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White)
                            .pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Icon(Icons.Rounded.Send, contentDescription = "Kirim", tint = Color.Black, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Keluar Grup",
                    color = Color(0xFFF87171),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clickable { onLeave() }
                        .pointerHoverIcon(PointerIcon.Hand)
                        .padding(vertical = 4.dp, horizontal = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun nobarFieldColors() = TextFieldDefaults.outlinedTextFieldColors(
    textColor = Color.White,
    backgroundColor = Color(0xFF101012),
    focusedBorderColor = Color.White,
    unfocusedBorderColor = Color(0xFF2F2F36),
    cursorColor = Color.White
)

@Composable
private fun FloatingEmojiItem(item: DesktopFloatingEmoji) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(item.id) {
        progress.animateTo(1f, animationSpec = tween(2200))
    }
    val p = progress.value
    val alpha = when {
        p < 0.15f -> p / 0.15f
        p > 0.78f -> (1f - p) / 0.22f
        else -> 1f
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val xOff = maxWidth * item.xFraction
        val yOff = maxHeight * (0.72f - 0.50f * p)
        Text(
            text = item.emoji,
            color = Color.White,
            fontSize = 32.sp,
            modifier = Modifier
                .offset(x = xOff, y = yOff)
                .alpha(alpha.coerceIn(0f, 1f))
        )
    }
}

fun randomEmojiX(): Float = 0.62f + Random.nextFloat() * 0.26f
