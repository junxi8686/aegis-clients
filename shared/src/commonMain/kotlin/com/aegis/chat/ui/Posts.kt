// ── SHARED (phase 3 / S3-b) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/Posts.kt verbatim
// (159 lines, 2 top-level declarations: `PostComposerSheet`, `MAX_POST_TEXT`).
//
// Nothing Android-specific was in it. `ModalBottomSheet` +
// `rememberModalBottomSheetState(skipPartiallyExpanded = …)`, `OutlinedTextField`,
// `Image(ImageBitmap)` and the `navigationBarsPadding()` / `imePadding()` insets
// modifiers are all **common** Compose Multiplatform API — checked against the CMP
// 1.12.2 sources: `foundation-layout/commonMain/.../WindowInsetsPadding.kt` declares
// `expect fun Modifier.imePadding()` / `navigationBarsPadding()` with skiko actuals.
// The three icons (PhotoLibrary / PhotoCamera / Public) come from
// `material-icons-extended`, already on the shared commonMain classpath.
//
// Package unchanged (`com.aegis.chat.ui`) → `MainActivity`'s
// `import com.aegis.chat.ui.PostComposerSheet` and its one call site (发布动态
// composer) keep compiling untouched.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings

/**
 * "发布动态" composer: text plus **one** picture that can come from the system
 * photo picker or the system camera. The picture is uploaded to `/uploads`
 * first and then referenced by `POST /posts` — so a published post can be
 * loaded again by any member of the server.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostComposerSheet(
    text: String,
    onTextChange: (String) -> Unit,
    image: ImageBitmap?,
    busy: Boolean = false,
    error: String? = null,
    onPickGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onRemoveImage: () -> Unit,
    onPublish: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(s.postsPublish, style = MaterialTheme.typography.headlineSmall)
            Text(
                s.postsBody,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= MAX_POST_TEXT) onTextChange(it) },
                placeholder = { Text(s.postsHint) },
                minLines = 3,
                maxLines = 6,
                enabled = !busy,
                supportingText = { Text("${text.length}/$MAX_POST_TEXT") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (image != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = image,
                        contentDescription = s.postsImageToPublish,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                    )
                }
                TextButton(onClick = onRemoveImage, enabled = !busy) { Text(s.setRemoveImage) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickGallery, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(s.postsGallery)
                    }
                    OutlinedButton(onClick = onTakePhoto, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(s.postsCamera)
                    }
                }
            }
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(s.commonCancel) }
                Button(
                    onClick = onPublish,
                    enabled = !busy && (text.isNotBlank() || image != null),
                    modifier = Modifier.weight(1f),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(s.postsPublishing)
                    } else {
                        Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(s.postsPublishAction)
                    }
                }
            }
        }
    }
}

/** The server has no explicit post length rule, keep the UI honest and bounded. */
const val MAX_POST_TEXT = 2000
