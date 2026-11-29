package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.chat.AppInfo
import com.aegis.chat.data.Post
import com.aegis.chat.i18n.LocalStrings

// ---------------------------------------------------------------------------
// Me tab: real account, locally saved avatar, and the server-wide 动态 feed
// (`GET/POST/PATCH/DELETE /posts`). No seeded content: an empty feed is empty.
// ---------------------------------------------------------------------------

@Composable
fun MeTab(
    state: HomeUiState,
    actions: HomeActions,
    loadImage: ImageLoader? = null,
) {
    var postsTab by remember { mutableStateOf(0) }
    var viewedImage by remember { mutableStateOf<ImageBitmap?>(null) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val s = LocalStrings.current
    // 服务端头像优先（别人看到的是同一张）；本地文件只作离线兜底。
    val ownAvatar = LocalOwnAvatar.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            UserAvatar(
                path = state.avatarPath,
                text = state.nickname.take(1),
                color = MaterialTheme.colorScheme.primary,
                size = 96.dp,
                corner = 48.dp,
                onClick = actions.onPickPhoto,
                avatarId = ownAvatar.avatarId,
                avatarUrl = ownAvatar.avatarUrl,
                load = loadImage,
            )
            // Small camera badge: tapping the avatar opens the system photo picker.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(30.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .clickable(onClick = actions.onPickPhoto),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PhotoCamera,
                    contentDescription = s.profileSetPhoto,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(state.nickname, style = MaterialTheme.typography.headlineSmall)
        Text(
            if (state.serverName.isNotBlank()) s.profileLoggedInServer(state.serverName) else s.profileLoggedIn,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.bio.isNotBlank()) {
            Text(
                state.bio,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        // 数字 ID（注册顺序分配）：只在这一张资料卡里出现，别的列表一律不显示。
        // 旧服务器没有 uid → state.uid 为 null → 整块不渲染（不显示占位）。
        val myUid = state.uid
        if (myUid != null) {
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    "ID $myUid",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(myUid.toString()))
                        Toast.makeText(context, s.profileIdCopied, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = s.friendCopyId,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                s.profileIdFixed,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Column {
                SettingRow(Icons.Filled.Edit, s.scrEditProfile, s.profileEditSub, onClick = actions.onEditProfile)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow(Icons.Filled.Devices, s.scrDevices, s.profileDevicesSub, onClick = actions.onOpenDevices)
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = postsTab == 0,
                onClick = { postsTab = 0 },
                label = { Text(s.scrPosts) },
            )
            FilterChip(
                selected = postsTab == 1,
                onClick = { postsTab = 1 },
                label = { Text(s.homeArchivedLabel) },
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = actions.onRefreshPosts) {
                Icon(Icons.Filled.Refresh, contentDescription = s.postsRefresh)
            }
        }

        Button(
            onClick = actions.onPublishPost,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .height(48.dp),
        ) {
            Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text(s.postsPublishWithImage)
        }
        Spacer(Modifier.height(8.dp))

        val shownPosts = if (postsTab == 0) {
            state.posts.filterNot { it.archived }
        } else {
            state.posts.filter { it.archived }
        }

        when {
            state.postsLoading && state.posts.isEmpty() -> {
                Spacer(Modifier.height(12.dp))
                SkeletonPostCards(count = 2)
            }

            state.postsError != null && state.posts.isEmpty() -> {
                Spacer(Modifier.height(16.dp))
                Text(
                    s.postsLoadFailed(state.postsError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = actions.onRefreshPosts) { Text(s.commonRetry) }
            }

            shownPosts.isEmpty() -> {
                Spacer(Modifier.height(12.dp))
                Icon(
                    Icons.Filled.EmojiEmotions,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (postsTab == 0) s.postsEmpty else s.postsEmptyArchived,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (postsTab == 0) {
                        s.postsEmptyHint
                    } else {
                        s.postsEmptyArchivedHint
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
                )
            }

            else -> shownPosts.forEach { post ->
                val mine = post.isMine(state.userId, state.nickname)
                PostCard(
                    post = post,
                    canManage = mine,
                    loadImage = loadImage,
                    onArchive = { actions.onArchivePost(post.id) },
                    onRestore = { actions.onRestorePost(post.id) },
                    onDelete = { actions.onDeletePost(post.id) },
                    onOpenImage = { viewedImage = it },
                )
            }
        }

        Spacer(Modifier.height(32.dp))
        Text(
            s.setVersionChatUi(AppInfo.versionName),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
    }

    viewedImage?.let { FullScreenImageDialog(image = it, onDismiss = { viewedImage = null }) }
}

/**
 * One real post: author, text, one picture (server attachment or the test-only
 * colour placeholder) and, for the author only, archive/restore/delete.
 */
@Composable
fun PostCard(
    post: Post,
    canManage: Boolean,
    loadImage: ImageLoader?,
    onArchive: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onOpenImage: (ImageBitmap) -> Unit = {},
) {
    val s = LocalStrings.current
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 动态作者头像：和通讯录/会话/气泡同一个数据源（好友目录 → 远程 → 本地 → 首字母）。
                DirectoryAvatar(
                    userId = post.authorId,
                    nickname = post.authorName,
                    initial = (post.authorName.ifBlank { "?" }).take(1),
                    color = MaterialTheme.colorScheme.primary,
                    size = 36.dp,
                    corner = 12.dp,
                    load = loadImage,
                )
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        post.authorName.ifBlank { s.profileServerMembers },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        post.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canManage) {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = s.postsActionTitle)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (!post.archived) {
                                DropdownMenuItem(
                                    text = { Text(s.scrArchived) },
                                    leadingIcon = { Icon(Icons.Filled.Archive, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onArchive()
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(s.postsRestore) },
                                    leadingIcon = { Icon(Icons.Filled.Unarchive, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onRestore()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(s.commonDelete) },
                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                onClick = {
                                    menu = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }
            val attachmentId = post.attachmentId
            val imageColor = post.imageColor
            if (attachmentId != null) {
                Spacer(Modifier.height(10.dp))
                RemoteImage(
                    attachmentId = attachmentId,
                    load = loadImage,
                    onOpen = onOpenImage,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (imageColor != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .background(imageColor, RoundedCornerShape(12.dp)),
                )
            }
            if (post.text.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(post.text, style = MaterialTheme.typography.bodyLarge)
            }
            if (post.archived) {
                Spacer(Modifier.height(8.dp))
                Text(
                    s.homeArchivedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun EditProfileScreen(
    nickname: String,
    bio: String,
    avatarPath: String? = null,
    avatarId: String? = null,
    avatarUrl: String? = null,
    loadImage: ImageLoader? = null,
    onBack: () -> Unit,
    onPickPhoto: () -> Unit = {},
    onSave: (String, String) -> Unit,
) {
    var name by remember(nickname) { mutableStateOf(nickname) }
    var about by remember(bio) { mutableStateOf(bio) }
    val context = LocalContext.current
    val s = LocalStrings.current

    Scaffold(topBar = { AppTopBar(s.profileEditInfo, onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                UserAvatar(
                    path = avatarPath,
                    text = name.take(1),
                    color = MaterialTheme.colorScheme.primary,
                    size = 96.dp,
                    corner = 48.dp,
                    onClick = onPickPhoto,
                    avatarId = avatarId,
                    avatarUrl = avatarUrl,
                    load = loadImage,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(30.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .clickable(onClick = onPickPhoto),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription = s.profileSetPhoto,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            OutlinedButton(onClick = onPickPhoto) { Text(s.profileSetPhotoFromGallery) }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(s.profileYourName, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 32) name = it },
                        label = { Text(s.commonNickname) },
                        supportingText = { Text(s.profileNicknameSaveHint) },
                        singleLine = true,
                        isError = name.isBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(s.profileBio, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        value = about,
                        onValueChange = { if (it.length <= 70) about = it },
                        placeholder = { Text(s.profileBioHint) },
                        supportingText = { Text(s.profileBioCount(about.length, 70)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    Text(
                        s.profilePersonalInfo,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(16.dp),
                    )
                    // 只读：昵称在上面那个输入框里改，这一行原来写着「可在这里修改」
                    // 却点不动，用户以为坏了。现在只展示（不可点），并在下面写清哪样真的不能改。
                    ReadOnlyInfoRow(
                        icon = Icons.Filled.Person,
                        title = s.profileUsername,
                        subtitle = s.profileUsernameReadOnly(name),
                    )
                    Text(
                        text = s.profileIdUnchangeable,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    )
                }
            }
            Button(
                onClick = { onSave(name.trim(), about.trim()) },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) { Text(s.commonSave) }
        }
    }
}

/**
 * 和 [SettingRow] 长得一样、但**不可点**的信息行。
 *
 * 「个人信息 → 用户名」用它：那一行本来就改不了任何东西（昵称在页面顶部的输入框里
 * 改），做成可点的行只会让人点进去发现没反应。图标/文字/间距与 SettingRow 对齐，
 * 不加 ▶ 箭头，也不加涟漪。
 */
@Composable
private fun ReadOnlyInfoRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Shared simple notice dialog (real explanations, never a placeholder). */
@Composable
fun InfoDialog(title: String, text: String, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.commonGotIt) } },
    )
}

/** Colour used for a not-yet-loaded avatar letter. */
val avatarPlaceholderColor: Color = Color(0xFF4B607C)
