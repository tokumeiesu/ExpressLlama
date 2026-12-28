package io.github.tokumeiesu.expressllama.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tokumeiesu.expressllama.core.model.ModelAsset
import io.github.tokumeiesu.expressllama.core.runtime.RuntimeTelemetry
import io.github.tokumeiesu.expressllama.core.runtime.ServerState
import io.github.tokumeiesu.expressllama.data.db.ConversationEntity
import io.github.tokumeiesu.expressllama.ui.MainViewModel
import io.github.tokumeiesu.expressllama.ui.UiChatMessage
import io.github.tokumeiesu.expressllama.ui.components.MarkdownText
import io.github.tokumeiesu.expressllama.ui.formatBytes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import io.github.tokumeiesu.expressllama.core.model.EngineCapabilities
import io.github.tokumeiesu.expressllama.core.runtime.ServerProps
import io.github.tokumeiesu.expressllama.ui.PendingFileAttachment
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    models: List<ModelAsset>,
    activeModelId: String?,
    serverState: ServerState,
    serverProps: ServerProps?,
    activeReasoningEffort: String?,
    telemetry: RuntimeTelemetry,
    engineCapabilities: EngineCapabilities,
    messages: List<UiChatMessage>,
    pendingAttachment: String?,
    pendingFileAttachments: List<PendingFileAttachment>,
    showMenuButton: Boolean,
    onOpenSidebar: () -> Unit,
    viewModel: MainViewModel,
    onNavigateExplore: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showErrorSheet by remember { mutableStateOf(false) }
    var showEffortMenu by remember { mutableStateOf(false) }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val activeModel = models.firstOrNull { it.id == activeModelId }
    val isGenerating = messages.any { it.isStreaming }
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val scope = rememberCoroutineScope()

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.attachImage(uri)
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.attachDocument(uri)
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length, imeBottomPx > 0) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Minimal Gemini-inspired top bar: sidebar button + model selector + new chat.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showMenuButton) {
                FilledIconButton(
                    onClick = onOpenSidebar,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(Icons.Rounded.Menu, contentDescription = "サイドバーを開く")
                }
            }
            Surface(
                onClick = { showModelPicker = true },
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = activeModel?.displayName ?: "モデルを選択",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            FilledIconButton(
                onClick = { viewModel.newChat() },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Icon(Icons.Rounded.EditNote, contentDescription = "新しいチャット")
            }
        }

        // Live auto-selected accelerator badge.
        when (serverState) {
            is ServerState.Running -> {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssistChip(
                        onClick = { showModelPicker = true },
                        leadingIcon = { Icon(Icons.Rounded.Bolt, null, Modifier.size(16.dp)) },
                        label = { Text(serverState.config.badgeLabel) },
                    )
                    telemetry.tokensPerSecond?.let { tps ->
                        val accept = telemetry.draftAcceptancePercent?.let { " · 採用 ${it.toInt()}%" }.orEmpty()
                        Text(
                            text = "${"%.1f".format(tps)} tok/s$accept",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }

            is ServerState.Starting -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LoadingIndicator(modifier = Modifier.size(28.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "読み込み中 · ${serverState.badgeLabel}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = serverState.reason,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            is ServerState.Failed -> {
                val fail = serverState
                Surface(
                    onClick = { showErrorSheet = true },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = fail.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        fail.conciseError?.takeIf { it.isNotBlank() }?.let { errLine ->
                            Text(
                                text = errLine,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.88f),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "タップして詳細ログ・コピーを表示",
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            ServerState.Stopped -> Unit
        }

        if (messages.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 28.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (models.isEmpty()) "はじめましょう" else "何でも聞いてください",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (models.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "左上のメニュー →「モデル検索」から Hugging Face のモデルと対応ファイル（${engineCapabilities.displaySummary()}）を取得できます。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(18.dp))
                        Surface(
                            onClick = onNavigateExplore,
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Text(
                                text = "モデルを探す",
                                color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    ChatBubble(msg)
                }
            }
        }

        // Attachment preview chips above the input pill.
        AnimatedVisibility(visible = pendingAttachment != null || pendingFileAttachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pendingAttachment != null) {
                    AssistChip(
                        onClick = { viewModel.clearAttachment() },
                        label = { Text("画像を添付中") },
                        leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) },
                    )
                }
                pendingFileAttachments.forEach { file ->
                    AssistChip(
                        onClick = { viewModel.removeFileAttachment(file.id) },
                        label = {
                            Text(
                                "${file.fileName} (${formatBytes(file.sizeBytes)})",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) },
                    )
                }
            }
        }

        val effortLevels = serverProps?.selectableEffortLevels.orEmpty()
        val showEffortControl = activeModel != null && effortLevels.isNotEmpty()
        val currentEffortLabel = activeReasoningEffort?.takeIf { it in effortLevels } ?: "auto"

        // Floating pill input bar (keeps single-row look when no effort selector applies;
        // switches to a crisp composer layout with + and reasoning-effort pill like screenshot 2).
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (showEffortControl) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("ExpressLlama に相談…") },
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = { showAttachSheet = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = "ファイルを追加")
                        }
                        Box {
                            Surface(
                                onClick = { showEffortMenu = true },
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Lightbulb,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = if (currentEffortLabel == "auto") "思考: 自動" else currentEffortLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Icon(
                                        Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "思考強度を選択",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showEffortMenu,
                                onDismissRequest = { showEffortMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("auto（モデル既定）") },
                                    trailingIcon = if (activeReasoningEffort == null) {
                                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                                    } else null,
                                    onClick = {
                                        activeModel?.let { viewModel.setModelReasoningEffort(it.id, null) }
                                        showEffortMenu = false
                                    },
                                )
                                effortLevels.forEach { level ->
                                    val selected = activeReasoningEffort == level
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = level,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            activeModel?.let { viewModel.setModelReasoningEffort(it.id, level) }
                                            showEffortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        FilledIconButton(
                            onClick = {
                                if (isGenerating) {
                                    viewModel.stopGeneration()
                                } else {
                                    val text = input
                                    input = ""
                                    viewModel.sendMessage(text)
                                    scope.launch {
                                        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
                                    }
                                }
                            },
                            shape = if (isGenerating) RoundedCornerShape(16.dp) else CircleShape,
                            modifier = Modifier.size(44.dp),
                        ) {
                            AnimatedContent(targetState = isGenerating, label = "sendStopEffort") { generating ->
                                Icon(
                                    imageVector = if (generating) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = if (generating) "停止" else "送信",
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    IconButton(onClick = { showAttachSheet = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "ファイルを追加")
                    }
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("ExpressLlama に相談…") },
                        maxLines = 5,
                        modifier = Modifier.weight(1f),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    FilledIconButton(
                        onClick = {
                            if (isGenerating) {
                                viewModel.stopGeneration()
                            } else {
                                val text = input
                                input = ""
                                viewModel.sendMessage(text)
                                scope.launch {
                                    if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
                                }
                            }
                        },
                        shape = if (isGenerating) RoundedCornerShape(16.dp) else CircleShape,
                        modifier = Modifier.size(46.dp),
                    ) {
                        AnimatedContent(targetState = isGenerating, label = "sendStop") { generating ->
                            Icon(
                                imageVector = if (generating) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                                contentDescription = if (generating) "停止" else "送信",
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("ファイルを追加", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showAttachSheet = false
                            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("画像を追加", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (activeModel?.hasMmproj == true) {
                                    "mmproj 連携済み — 画像を読み取って回答します"
                                } else {
                                    "Vision 応答には mmproj 同梱モデルが必要です"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showAttachSheet = false
                            documentPicker.launch(arrayOf("*/*"))
                        },
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AttachFile, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("テキスト・コード・GGUF を追加", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "テキスト/コードは会話へ添付（最大 256 KB）、.gguf はモデル/LoRA フォルダへ取り込みます",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        ModalBottomSheet(
            onDismissRequest = { showModelPicker = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
            ) {
                Text("モデルを選択", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                if (models.isEmpty()) {
                    Text(
                        "保存済みモデルがまだありません。「モデル検索」からダウンロードできます。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    models.forEach { model ->
                        val preview = viewModel.previewConfigFor(model)
                        ElevatedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable {
                                    viewModel.loadModel(model)
                                    showModelPicker = false
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append(formatBytes(model.totalSizeBytes))
                                            if (model.lazyDiskBytes > 0L) append(" (UFS遅延 ${formatBytes(model.lazyDiskBytes)})")
                                            if (preview != null) append(" · 自動: ${preview.badgeLabel}")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showErrorSheet && serverState is ServerState.Failed) {
        ModalBottomSheet(
            onDismissRequest = { showErrorSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("起動エラーの詳細", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${serverState.message} (${serverState.failureKind.name})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                serverState.conciseError?.takeIf { it.isNotBlank() }?.let { errLine ->
                    Text(errLine, style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(viewModel.buildDiagnosticReport()))
                        viewModel.notify("診断レポート（ログ含む）をコピーしました")
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("診断レポートとログをコピー")
                }
                serverState.config?.let { cfg ->
                    val redacted = cfg.cliArgs.toMutableList().apply {
                        val k = indexOf("--api-key")
                        if (k >= 0 && k + 1 < size) this[k + 1] = "[REDACTED]"
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "backend=${cfg.backend} device=${cfg.deviceArg ?: "CPU"} fit=${cfg.fitAuto} load=${cfg.loadMode} lazy=${cfg.lazyMode}\n${redacted.joinToString(" ")}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                if (serverState.lastLogs.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = serverState.lastLogs.joinToString("\n"),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(msg: UiChatMessage) {
    var showReasoning by remember { mutableStateOf(false) }
    val contentColor = if (msg.isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = if (msg.isUser) {
                RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp)
            } else {
                RoundedCornerShape(24.dp, 24.dp, 24.dp, 6.dp)
            },
            color = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.widthIn(max = 330.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (!msg.isUser && (msg.reasoning.isNotBlank() || msg.isThinkingInProgress)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showReasoning = !showReasoning }
                            .padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (msg.isThinkingInProgress) {
                            LoadingIndicator(modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = when {
                                msg.isThinkingInProgress -> "思考中…"
                                showReasoning -> "思考を隠す"
                                else -> "思考を表示"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            if (showReasoning) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            null,
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    AnimatedVisibility(visible = showReasoning && msg.reasoning.isNotBlank()) {
                        Text(
                            text = msg.reasoning,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                if (msg.isStreaming && msg.text.isEmpty() && !msg.isThinkingInProgress) {
                    LoadingIndicator(modifier = Modifier.size(28.dp))
                } else if (msg.isUser) {
                    Text(
                        text = msg.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = contentColor,
                    )
                } else if (msg.text.isNotEmpty()) {
                    MarkdownText(
                        markdown = msg.text,
                        textColor = contentColor,
                    )
                }
                if (!msg.isUser && msg.tokensPerSecond != null && !msg.isStreaming) {
                    Spacer(Modifier.height(4.dp))
                    val accept = msg.draftAcceptancePercent?.let { " · 採用 ${it.toInt()}%" }.orEmpty()
                    Text(
                        text = "${"%.1f".format(msg.tokensPerSecond)} tok/s$accept",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
