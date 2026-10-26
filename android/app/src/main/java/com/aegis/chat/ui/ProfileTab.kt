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
import androidx.compose.material.icons.filled.AlternateEmail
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.chat.AppInfo
import com.aegis.chat.data.Post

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
                    contentDescription = "设置照片",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(state.nickname, style = MaterialTheme.typography.headlineSmall)
        Text(
            if (state.serverName.isNotBlank()) "已登录 · ${state.serverName}" else "已登录",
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
        Spacer(Modifier.height(16.dp))
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Column {
                SettingRow(Icons.Filled.Edit, "编辑资料", "头像、简介", onClick = actions.onEditProfile)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow(Icons.Filled.Devices, "设备管理", "查看登录设备 · 撤销登录", onClick = actions.onOpenDevices)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SettingRow(
                    icon = Icons.Filled.AlternateEmail,
                    title = "匿名 ID",
                    subtitle = state.userId.ifBlank { "登录后显示" },
                    onClick = {
                        if (state.userId.isNotBlank()) {
                            clipboard.setText(AnnotatedString(state.userId))
                            Toast.makeText(context, "匿名 ID 已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    trailing = {
                        IconButton(
                            onClick = {
                                if (state.userId.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(state.userId))
                                    Toast.makeText(context, "匿名 ID 已复制", Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = state.userId.isNotBlank(),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "复制", modifier = Modifier.size(18.dp))
                        }
                    },
                )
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
                label = { Text("服务器动态") },
            )
            FilterChip(
                selected = postsTab == 1,
                onClick = { postsTab = 1 },
                label = { Text("已归档") },
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = actions.onRefreshPosts) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新动态")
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
            Text("发布动态（文字 / 图片）")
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
                    "加载动态失败：${state.postsError}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = actions.onRefreshPosts) { Text("重试") }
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
                    if (postsTab == 0) "还没有动态" else "没有已归档的动态",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (postsTab == 0) {
                        "发布第一条文字或图片动态，全服务器成员都能看到。"
                    } else {
                        "自己发布的动态可以归档，归档后显示在这里，随时可以恢复或删除。"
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
            "Chat UI ${AppInfo.versionName} · 自托管客户端",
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
                AvatarCircle(
                    text = (post.authorName.ifBlank { "?" }).take(1),
                    color = MaterialTheme.colorScheme.primary,
                    size = 36.dp,
                )
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        post.authorName.ifBlank { "服务器成员" },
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
                            Icon(Icons.Filled.MoreVert, contentDescription = "动态操作")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (!post.archived) {
                                DropdownMenuItem(
                                    text = { Text("归档") },
                                    leadingIcon = { Icon(Icons.Filled.Archive, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onArchive()
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("恢复") },
                                    leadingIcon = { Icon(Icons.Filled.Unarchive, contentDescription = null) },
                                    onClick = {
                                        menu = false
                                        onRestore()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("删除") },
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
            if (attachmentId != null) {
                Spacer(Modifier.height(10.dp))
                RemoteImage(
                    attachmentId = attachmentId,
                    load = loadImage,
                    onOpen = onOpenImage,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (post.imageColor != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .background(post.imageColor, RoundedCornerShape(12.dp)),
                )
            }
            if (post.text.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(post.text, style = MaterialTheme.typography.bodyLarge)
            }
            if (post.archived) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "已归档",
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
    onBack: () -> Unit,
    onPickPhoto: () -> Unit = {},
    onSave: (String, String) -> Unit,
) {
    var name by remember(nickname) { mutableStateOf(nickname) }
    var about by remember(bio) { mutableStateOf(bio) }
    val context = LocalContext.current

    Scaffold(topBar = { AppTopBar("编辑信息", onBack = onBack) }) { padding ->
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
                        contentDescription = "设置照片",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            OutlinedButton(onClick = onPickPhoto) { Text("设置照片（系统相册）") }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("你的姓名", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 32) name = it },
                        label = { Text("昵称") },
                        supportingText = { Text("保存后会在服务器上更新，其他成员看到新昵称") },
                        singleLine = true,
                        isError = name.isBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("个人简介", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        value = about,
                        onValueChange = { if (it.length <= 70) about = it },
                        placeholder = { Text("关于您自己的文字介绍") },
                        supportingText = { Text("${about.length}/70 · 只保存在本机") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    Text(
                        "个人信息",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(16.dp),
                    )
                    SettingRow(
                        Icons.Filled.Person,
                        "用户名",
                        "$name · 登录昵称，可在这里修改",
                        onClick = {
                            Toast.makeText(context, "用户名就是登录昵称：$name", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
            Button(
                onClick = { onSave(name.trim(), about.trim()) },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) { Text("保存") }
        }
    }
}

/** Shared simple notice dialog (real explanations, never a placeholder). */
@Composable
fun InfoDialog(title: String, text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
    )
}

/** Colour used for a not-yet-loaded avatar letter. */
val avatarPlaceholderColor: Color = Color(0xFF4B607C)
