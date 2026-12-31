package io.github.soichi11208.zinna.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.soichi11208.zinna.keyboard.FlickGuideStyle
import io.github.soichi11208.zinna.keyboard.InputMode
import io.github.soichi11208.zinna.keyboard.KeyboardPlacement
import io.github.soichi11208.zinna.keyboard.PlaneLayout
import io.github.soichi11208.zinna.keyboard.SpaceSlideMode
import io.github.soichi11208.zinna.keyboard.SpareSpaceMode
import io.github.soichi11208.zinna.keyboard.SymbolPlaneLayout
import io.github.soichi11208.zinna.ime.ZinnaImeService
import io.github.soichi11208.zinna.keyboard.KeyboardLayout
import io.github.soichi11208.zinna.keyboard.LayoutRepository
import io.github.soichi11208.zinna.keyboard.stripBackgroundColor
import io.github.soichi11208.zinna.keyboard.KeyAction
import io.github.soichi11208.zinna.keyboard.previewLayoutForSettings
import io.github.soichi11208.zinna.keyboard.spaceSlideLanguageName
import io.github.soichi11208.zinna.mozc.MozcEngine
import io.github.soichi11208.zinna.mozc.ProfileBackup
import io.github.soichi11208.zinna.mozc.UserDictionary
import io.github.soichi11208.zinna.theme.CustomTheme
import io.github.soichi11208.zinna.theme.KeyboardTheme
import io.github.soichi11208.zinna.theme.MaterialYouTheme
import io.github.soichi11208.zinna.theme.ThemeColorSlot
import io.github.soichi11208.zinna.theme.ZinnaTheme
import io.github.soichi11208.zinna.theme.suggestPaletteColors
import io.github.soichi11208.zinna.theme.formatThemeColorCode
import io.github.soichi11208.zinna.theme.parseThemeColorCode
import io.github.soichi11208.zinna.R
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/**
 * Setup and status screen.
 *
 * Deliberately thin for now: enabling the IME and confirming the native engine actually loaded are
 * the two things a user needs on first run, and the second one is the difference between "the
 * keyboard is broken" and "libmozc.so is missing for this ABI".
 */
class SettingsActivity : ComponentActivity() {

    companion object {
        /** SettingsCategory name to open at, e.g. from the voice bar. */
        const val EXTRA_CATEGORY = "category"

        /**
         * Open 外観 with the active custom theme already in the
         * editor (the toolbar theme shortcut). With a preset active
         * there is nothing to edit yet, so the theme list shows.
         */
        const val EXTRA_EDIT_ACTIVE_THEME = "edit_active_theme"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ZinnaTheme {
                Scaffold(
                    // Fixed at the bottom of every category: show/hide the
                    // real IME for a live preview, and switch keyboards
                    // without leaving for the system settings app.
                    bottomBar = { PreviewBar() },
                ) { padding ->
                    SettingsScreen(
                        Modifier.padding(padding),
                        intent?.getStringExtra(EXTRA_CATEGORY),
                        intent?.getBooleanExtra(EXTRA_EDIT_ACTIVE_THEME, false) == true,
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        // The preview must not outlive the settings screen that asked for it.
        ZinnaImeService.requestPreviewHide()
        super.onDestroy()
    }
}

/** Label of the currently selected IME, or its id when the label is unknown. */
private fun currentImeLabel(context: Context): String {
    val id = Settings.Secure.getString(
        context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
    ) ?: return "未選択"
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    val info = imm.inputMethodList.firstOrNull { it.id == id } ?: return id
    return info.loadLabel(context.packageManager).toString()
}

/**
 * Bottom bar on every settings screen: live-preview toggle plus keyboard switch.
 *
 * The preview shows the real IME (requestShowSelf) over this screen, so a
 * slider move is visible on the actual keyboard as it happens — Samsung
 * style, not a picture of one. It only works while this IME is the selected
 * one; otherwise the bar says so and offers the picker. Leaving the screen
 * hides the IME again (see onDestroy and the dispose effect below).
 */
@Composable
private fun PreviewBar() {
    val context = LocalContext.current
    var previewShown by remember { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }
    var imeLabel by remember { mutableStateOf(currentImeLabel(context)) }

    // Returning from the picker (or anywhere) refreshes which IME is current.
    val lifecycleOwner = context as? ComponentActivity
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                imeLabel = currentImeLabel(context)
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
            ZinnaImeService.requestPreviewHide()
        }
    }

    Card(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "現在のキーボード: $imeLabel",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = {
                        if (previewShown) {
                            ZinnaImeService.requestPreviewHide()
                            previewShown = false
                        } else if (ZinnaImeService.requestPreviewShow()) {
                            previewShown = true
                            previewFailed = false
                        } else {
                            previewFailed = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (previewShown) "キーボードを隠す" else "キーボードを表示")
                }
                OutlinedButton(
                    onClick = {
                        val imm = context.getSystemService(
                            Context.INPUT_METHOD_SERVICE
                        ) as InputMethodManager
                        imm.showInputMethodPicker()
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("キーボード切替") }
            }
            if (previewFailed) {
                Text(
                    "プレビューにはこのキーボードが選択されている必要があります。" +
                        "「キーボード切替」から選んでください",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * Category-menu settings, Gboard/Samsung style: a top list of categories, each opening
 * its own screen. Plain state switching rather than a navigation library — the tree is
 * two levels deep and every card already manages its own state.
 */
private enum class SettingsCategory(val title: String, val subtitle: String) {
    INPUT("入力方式・日本語入力", "配列プレビュー、トグル／フリック、スペースキー、学習、配置"),
    COMMON("共通", "入力音、長押し、候補バー、入力欄表示"),
    QWERTY("QWERTY", "数字行、長押し記号、自動大文字化"),
    VOICE("音声入力", "認識サービス、マイク許可、語尾の？対策"),
    APPEARANCE("外観", "テーマ、アニメーション、文字サイズ"),
    CLIPBOARD("クリップボード", "貼り付けポップアップ、スクリーンショット"),
    DICTIONARY("辞書・学習", "ユーザー辞書、テキストショートカット"),
    BACKUP("バックアップ", "プロフィールの書き出し／読み込み"),
    INFO("情報", "エンジン、配列、テーマ、キーボードの有効化"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    modifier: Modifier = Modifier,
    initialCategory: String? = null,
    editActiveTheme: Boolean = false,
) {
    val context = LocalContext.current
    val repository = remember { LayoutRepository(context) }
    val engineStatus = remember { describeEngine(context) }
    val layouts = remember { repository.availableLayoutIds() }
    val themes = remember { repository.availableThemeIds() }
    var category by remember {
        mutableStateOf(
            SettingsCategory.entries.firstOrNull { it.name == initialCategory }
                // 日本語入力 merged into 入力方式・日本語入力; old deep links still land.
                ?: if (initialCategory == "JAPANESE") SettingsCategory.INPUT else null
        )
    }

    BackHandler(enabled = category != null) { category = null }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val current = category
        if (current == null) {
            Text("zinna-IME 設定", style = MaterialTheme.typography.headlineMedium)
            for (entry in SettingsCategory.entries) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { category = entry },
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(entry.title, style = MaterialTheme.typography.titleMedium)
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            TestInputField()
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { category = null }) { Text("← 戻る") }
                Text(
                    "  " + current.title,
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            when (current) {
                SettingsCategory.INPUT -> {
                    InputJapaneseCard()
                    TestInputField()
                }
                SettingsCategory.COMMON -> CommonCard()
                SettingsCategory.QWERTY -> QwertyCard()
                SettingsCategory.VOICE -> VoiceCard()
                SettingsCategory.APPEARANCE -> AppearanceCard(editActiveTheme)
                SettingsCategory.CLIPBOARD -> ClipboardCard()
                SettingsCategory.DICTIONARY -> {
                    UserDictionaryCard()
                    TextShortcutsCard()
                    InfoCard(
                        title = "変換の学習",
                        body = "学習の有効／無効と学習データの削除は「入力方式・日本語入力」にあります",
                    )
                }
                SettingsCategory.BACKUP -> BackupCard()
                SettingsCategory.INFO -> {
                    InfoCard(title = "変換エンジン", body = engineStatus)
                    InfoCard(title = "追加辞書", body = describeDictionaries(context))
                    InfoCard(
                        title = "配列",
                        body = layouts.joinToString(", ").ifEmpty { "(なし)" },
                    )
                    InfoCard(
                        title = "テーマ",
                        body = themes.joinToString(", ").ifEmpty { "(なし)" },
                    )
                    Button(
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("キーボードを有効化") }
                    Button(
                        onClick = {
                            val imm = context.getSystemService(
                                Context.INPUT_METHOD_SERVICE
                            ) as InputMethodManager
                            imm.showInputMethodPicker()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("キーボードを選択") }
                }
            }
        }
    }
}

@Composable
private fun ClipboardCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var popup by remember { mutableStateOf(settings.clipboardPopup) }
    var photoGranted by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val requestPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { photoGranted = it }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("クリップボード", style = MaterialTheme.typography.titleMedium)
            Text(
                "履歴は候補バーの☰メニューやツールバーの「クリップボード」から、" +
                    "キーボード面いっぱいのパネルで開きます。履歴はメモリ上だけに保持され、" +
                    "アプリを終了すると消えます",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow(
                title = "直近コピーのポップアップ",
                body = "コピーした直後にツールバーの先頭へ貼り付けチップを出し、" +
                    "ワンタップで貼れるようにします",
                checked = popup,
                onCheckedChange = { popup = it; settings.clipboardPopup = it },
            )
            HorizontalDivider()
            Text("スクリーンショット", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Questのスクリーンショットはクリップボードではなくファイルに保存されるため、" +
                    "履歴パネルに出すには写真へのアクセス許可が必要です",
                style = MaterialTheme.typography.bodySmall,
            )
            if (photoGranted) {
                Text("写真へのアクセスは許可されています", style = MaterialTheme.typography.bodyMedium)
            } else {
                Button(
                    onClick = {
                        requestPhoto.launch(Manifest.permission.READ_MEDIA_IMAGES)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("写真へのアクセスを許可する") }
            }
        }
    }
}

@Composable
private fun UserDictionaryCard() {
    val context = LocalContext.current
    // Recomputed on every composition rather than remembered: returning from the editor
    // recomposes this screen, and a cached count would show the pre-edit number.
    val count = UserDictionary(context).entries().size

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ユーザー辞書", style = MaterialTheme.typography.titleMedium)
            Text(
                if (count == 0) "登録された単語はありません" else "$count 語を登録済み",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = {
                    context.startActivity(Intent(context, UserDictionaryActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("単語を編集") }
        }
    }
}

/**
 * Text shortcuts: a short reading that offers a canned phrase as a candidate.
 *
 * Separate from the user dictionary above — that feeds mozc conversion, this
 * is expanded by the IME itself, so the phrase may contain newlines and
 * punctuation and never teaches the converter anything. Editing is inline
 * here rather than its own Activity: the list is short and the dialog is the
 * whole editor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextShortcutsCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var shortcuts by remember { mutableStateOf(settings.textShortcuts) }
    var editing by remember { mutableStateOf<ShortcutEditTarget?>(null) }

    fun save(updated: List<TextShortcut>) {
        shortcuts = updated
        settings.textShortcuts = updated
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("テキストショートカット", style = MaterialTheme.typography.titleMedium)
            Text(
                "短い読みを入力すると、候補の先頭に定型文が出ます。タップすると" +
                    "読みの代わりに定型文がそのまま入ります。読みはかな・英字どちらでも" +
                    "構いません（英字は大文字小文字を区別しません）",
                style = MaterialTheme.typography.bodySmall,
            )
            if (shortcuts.isEmpty()) {
                Text("登録されたショートカットはありません", style = MaterialTheme.typography.bodyMedium)
            }
            for (shortcut in shortcuts) {
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { editing = ShortcutEditTarget(shortcut) },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(shortcut.reading, style = MaterialTheme.typography.titleSmall)
                        Text(shortcut.expansion, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Button(
                onClick = { editing = ShortcutEditTarget(null) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("ショートカットを追加") }
        }
    }

    editing?.let { target ->
        ShortcutDialog(
            initial = target.shortcut,
            onDismiss = { editing = null },
            onSave = { updated ->
                save(upsertTextShortcut(shortcuts, updated, replacing = target.shortcut))
                editing = null
            },
            onDelete = target.shortcut?.let { doomed ->
                {
                    save(shortcuts - doomed)
                    editing = null
                }
            },
        )
    }
}

/** null [shortcut] means "adding", otherwise the row being edited. */
private data class ShortcutEditTarget(val shortcut: TextShortcut?)

@Composable
private fun ShortcutDialog(
    initial: TextShortcut?,
    onDismiss: () -> Unit,
    onSave: (TextShortcut) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var reading by remember { mutableStateOf(initial?.reading.orEmpty()) }
    var expansion by remember { mutableStateOf(initial?.expansion.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "ショートカットを追加" else "ショートカットを編集") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = reading,
                    onValueChange = { reading = it },
                    label = { Text("読み") },
                    placeholder = { Text("例: あり / addr") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = expansion,
                    onValueChange = { expansion = it },
                    label = { Text("定型文") },
                    placeholder = { Text("展開される文。改行も入れられます") },
                    singleLine = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 80.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(TextShortcut(reading.trim(), expansion.trim())) },
                enabled = reading.isNotBlank() && expansion.isNotBlank(),
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("削除") }
                }
                TextButton(onClick = onDismiss) { Text("キャンセル") }
            }
        },
    )
}

/**
 * Export and import of everything the user cannot recreate. See [ProfileBackup].
 *
 * The passphrase is asked for before the file picker opens, so a mistyped one is caught while the
 * user still remembers what they meant to type rather than after a file has been written.
 */
@Composable
private fun BackupCard() {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<Pending?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var restorePending by remember { mutableStateOf(ProfileBackup.hasStagedRestore(context)) }

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME)
    ) { uri ->
        val phrase = passphrase.toCharArray()
        passphrase = ""
        if (uri == null) return@rememberLauncherForActivityResult
        val archive = ProfileBackup.export(context, phrase, BACKUP_EXTRAS)
        message = if (archive == null) {
            "書き出せませんでした。キーボードを一度使ってから試してください"
        } else {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(archive) }
                    ?: error("no stream")
                "書き出しました"
            }.getOrElse { "保存できませんでした: ${it.message}" }
        }
    }

    val load = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val phrase = passphrase.toCharArray()
        passphrase = ""
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        message = if (bytes == null) {
            "ファイルを読めませんでした"
        } else {
            when (val result = ProfileBackup.stageRestore(context, bytes, phrase)) {
                ProfileBackup.Result.Ok -> {
                    restorePending = true
                    "読み込みました。反映するにはアプリを終了して開き直してください"
                }
                ProfileBackup.Result.NotABackup -> "このファイルはバックアップではありません"
                ProfileBackup.Result.WrongPassphrase ->
                    "パスフレーズが違うか、ファイルが壊れています"
                is ProfileBackup.Result.TooNew ->
                    "新しいバージョンのアプリで作られたバックアップです (形式 ${result.format})"
                is ProfileBackup.Result.Failed -> result.message
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("バックアップ", style = MaterialTheme.typography.titleMedium)
            Text(
                "ユーザー辞書・変換の学習内容・キーボードの設定を1つのファイルにまとめます。" +
                    "打った内容そのものを含むので、パスフレーズで暗号化します。忘れると復元できません",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { pending = Pending.EXPORT },
                    modifier = Modifier.weight(1f),
                ) { Text("書き出す") }
                OutlinedButton(
                    onClick = { pending = Pending.IMPORT },
                    modifier = Modifier.weight(1f),
                ) { Text("読み込む") }
            }
            if (restorePending) {
                Text(
                    "復元待ちです。学習内容はキーボードが動いている間ずっと書き戻されるので、" +
                        "一度終了させないと上書きされてしまいます",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        // Ends this process, keyboard included. Android starts the input method
                        // again the next time a text field is focused, and that start is what
                        // unpacks the restore.
                        onClick = { exitProcess(0) },
                        modifier = Modifier.weight(1f),
                    ) { Text("終了して反映") }
                    OutlinedButton(
                        onClick = {
                            ProfileBackup.discardStagedRestore(context)
                            restorePending = false
                            message = "復元を取り消しました"
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("取り消す") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }

    pending?.let { what ->
        // Twice for an export, because a typo in a passphrase nobody has typed before is only
        // discovered when the backup is needed — by which time it is too late to matter.
        var confirmation by remember(what) { mutableStateOf("") }
        val exporting = what == Pending.EXPORT
        val ready = passphrase.length >= MIN_PASSPHRASE &&
            (!exporting || confirmation == passphrase)

        AlertDialog(
            onDismissRequest = { pending = null; passphrase = "" },
            title = { Text(if (exporting) "バックアップを書き出す" else "バックアップを読み込む") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("パスフレーズ") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (exporting) {
                        OutlinedTextField(
                            value = confirmation,
                            onValueChange = { confirmation = it },
                            label = { Text("もう一度") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "$MIN_PASSPHRASE 文字以上。このパスフレーズなしでは誰も — 私たちも — " +
                                "中身を読めません",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = ready,
                    onClick = {
                        pending = null
                        message = null
                        if (exporting) save.launch(ProfileBackup.suggestedFileName())
                        else load.launch(arrayOf("*/*"))
                    },
                ) { Text("続ける") }
            },
            dismissButton = {
                OutlinedButton(onClick = { pending = null; passphrase = "" }) { Text("やめる") }
            },
        )
    }
}

private enum class Pending { EXPORT, IMPORT }

private const val BACKUP_MIME = "application/octet-stream"

/**
 * Everything outside mozc's own profile that the user chose rather than typed: the settings, the
 * background image they picked, and any layout or theme they dropped in by hand.
 */
private val BACKUP_EXTRAS = ProfileBackup.Extras(
    preferences = listOf(ImeSettings.NAME),
    directories = listOf(
        ImeSettings.BACKGROUND_DIR,
        LayoutRepository.LAYOUTS_DIR,
        LayoutRepository.THEMES_DIR,
    ),
)

/** Short enough not to be a chore, long enough that PBKDF2 has something to work with. */
private const val MIN_PASSPHRASE = 8

/**
 * Input method and Japanese input in one category, Gboard style: the kana
 * plane is picked from layout previews at the top, then the toggle/flick
 * choice, then the settings list. Sub-settings that cannot act on the
 * current planes/mode are hidden rather than greyed out — toggle settings
 * need a 12-key plane in toggle/both mode, flick settings a 12-key plane
 * in flick/both mode. The flick guide is the exception: the symbol/number
 * plane is flick-shaped whatever the kana/ascii planes are, so it stays
 * visible in flick/both mode even with QWERTY on both planes.
 * QWERTY-only settings keep their own category.
 */
@Composable
private fun InputJapaneseCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    val repository = remember { LayoutRepository(context) }
    val twelveKeyLayout = remember {
        repository.loadLayout(PlaneLayout.TWELVE_KEY.kanaLayoutId)
    }
    val qwertyLayout = remember {
        repository.loadLayout(PlaneLayout.QWERTY.kanaLayoutId)
    }
    val asciiTwelveKeyLayout = remember {
        repository.loadLayout(PlaneLayout.TWELVE_KEY.asciiLayoutId)
    }
    val asciiQwertyLayout = remember {
        repository.loadLayout(PlaneLayout.QWERTY.asciiLayoutId)
    }

    var kanaPlane by remember { mutableStateOf(settings.kanaPlaneLayout) }
    var asciiPlane by remember { mutableStateOf(settings.asciiPlaneLayout) }
    var inputMode by remember { mutableStateOf(settings.inputMode) }
    var toggleConfirmDelayMs by remember {
        mutableStateOf(settings.toggleConfirmDelayMs.toFloat())
    }
    var guide by remember { mutableStateOf(settings.flickGuideStyle) }
    var symbolAllDirections by remember { mutableStateOf(settings.showAllDirectionsOnSymbolPlane) }
    var flickThreshold by remember { mutableStateOf(settings.flickThresholdDp) }
    var spaceBehavior by remember { mutableStateOf(settings.spaceKeyBehavior) }
    var halfWidthSpace by remember { mutableStateOf(settings.halfWidthSpaceAlways) }
    var threeState by remember { mutableStateOf(settings.threeStateKeyboard) }
    var spaceSlide by remember { mutableStateOf(settings.spaceSlideMode) }
    var symbolPlane by remember { mutableStateOf(settings.symbolPlaneLayout) }
    var placement by remember { mutableStateOf(settings.keyboardPlacement) }
    var spareMode by remember { mutableStateOf(settings.spareSpaceMode) }
    var learning by remember { mutableStateOf(settings.learningEnabled) }
    // Settings owned by other cards, read when this card opens so the
    // previews below show the keyboard as it will actually appear.
    val previewNumberRow = remember { settings.qwertyNumberRow }
    val previewCommaPeriod = remember { settings.showCommaPeriodKeys }
    var confirmClearLearning by remember { mutableStateOf(false) }

    val hasTwelveKeyPlane =
        kanaPlane == PlaneLayout.TWELVE_KEY || asciiPlane == PlaneLayout.TWELVE_KEY
    val showToggleSettings = hasTwelveKeyPlane && inputMode.usesToggle
    val showFlickSettings = hasTwelveKeyPlane && inputMode.usesFlick
    val showFlickGuide = inputMode.usesFlick

    // Both planes' previews run through the same settings transforms
    // as the real keyboard (number row, comma/period, language-slide
    // switch keys, three-state label), so what is tapped here is what
    // opens. Recomputed on every recomposition, so flipping the
    // slide/three-state switches further down updates them live.
    fun previewOf(layout: KeyboardLayout?): KeyboardLayout? = layout?.let {
        previewLayoutForSettings(
            layout = it,
            qwertyNumberRow = previewNumberRow,
            showCommaPeriodKeys = previewCommaPeriod,
            spaceSlideMode = spaceSlide,
            threeStateKeyboard = threeState,
        )
    }
    val kanaTwelvePreview = previewOf(twelveKeyLayout)
    val kanaQwertyPreview = previewOf(qwertyLayout)
    val asciiTwelvePreview = previewOf(asciiTwelveKeyLayout)
    val asciiQwertyPreview = previewOf(asciiQwertyLayout)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("入力方式・日本語入力", style = MaterialTheme.typography.titleMedium)

            Text("かな面のレイアウト", style = MaterialTheme.typography.bodyLarge)
            if (kanaTwelvePreview != null && kanaQwertyPreview != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MiniLayout(
                        title = "12キー",
                        layout = kanaTwelvePreview,
                        spaceSlideMode = spaceSlide,
                        selected = kanaPlane == PlaneLayout.TWELVE_KEY,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            kanaPlane = PlaneLayout.TWELVE_KEY
                            settings.kanaPlaneLayout = PlaneLayout.TWELVE_KEY
                        },
                    )
                    MiniLayout(
                        title = "QWERTY",
                        layout = kanaQwertyPreview,
                        spaceSlideMode = spaceSlide,
                        selected = kanaPlane == PlaneLayout.QWERTY,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            kanaPlane = PlaneLayout.QWERTY
                            settings.kanaPlaneLayout = PlaneLayout.QWERTY
                        },
                    )
                }
                Text(
                    "プレビューを押すとかな面が切り替わります。枠で囲まれている方が使用中です",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                // Layout data missing: keep the plane switchable without previews.
                ChoiceButtons(
                    options = listOf(
                        PlaneLayout.TWELVE_KEY to "12キー（トグル／フリック）",
                        PlaneLayout.QWERTY to "QWERTY（ローマ字）",
                    ),
                    selected = kanaPlane,
                    onSelect = { kanaPlane = it; settings.kanaPlaneLayout = it },
                )
            }

            Text("英数面のレイアウト", style = MaterialTheme.typography.bodyLarge)
            if (asciiTwelvePreview != null && asciiQwertyPreview != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MiniLayout(
                        title = "12キー",
                        layout = asciiTwelvePreview,
                        selected = asciiPlane == PlaneLayout.TWELVE_KEY,
                        modifier = Modifier.weight(1f),
                        spaceSlideMode = spaceSlide,
                        onClick = {
                            asciiPlane = PlaneLayout.TWELVE_KEY
                            settings.asciiPlaneLayout = PlaneLayout.TWELVE_KEY
                        },
                    )
                    MiniLayout(
                        title = "QWERTY",
                        layout = asciiQwertyPreview,
                        selected = asciiPlane == PlaneLayout.QWERTY,
                        modifier = Modifier.weight(1f),
                        spaceSlideMode = spaceSlide,
                        onClick = {
                            asciiPlane = PlaneLayout.QWERTY
                            settings.asciiPlaneLayout = PlaneLayout.QWERTY
                        },
                    )
                }
                Text(
                    "プレビューを押すと英数面が切り替わります。枠で囲まれている方が使用中です。" +
                        "キーボード上のキーで面を切り替えたときも、この選択に従います",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                CompactChoiceRow(
                    options = listOf(
                        PlaneLayout.TWELVE_KEY to "12キー",
                        PlaneLayout.QWERTY to "QWERTY",
                    ),
                    selected = asciiPlane,
                    onSelect = { asciiPlane = it; settings.asciiPlaneLayout = it },
                )
                Text(
                    "キーボード上のキーで面を切り替えたときも、この選択に従います",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            HorizontalDivider()

            Text("トグル／フリック", style = MaterialTheme.typography.bodyLarge)
            Text(
                "トグルは同じキーを続けて押して「あ→い→う→え→お」と切り替える携帯入力。" +
                    "フリックは方向に振って選ぶ入力。両方ではどちらも使えます。" +
                    "12キー面と記号面に効きます。" +
                    "同じ文字を続けたいときはカーソルキーで区切ってください",
                style = MaterialTheme.typography.bodySmall,
            )
            CompactChoiceRow(
                options = listOf(
                    InputMode.TOGGLE to "トグル",
                    InputMode.FLICK to "フリック",
                    InputMode.BOTH to "両方",
                ),
                selected = inputMode,
                onSelect = { inputMode = it; settings.inputMode = it },
            )

            if (showToggleSettings) {
                Text(
                    "トグル自動確定  " +
                        if (toggleConfirmDelayMs <= 0f) "しない"
                        else "%.1f秒".format(toggleConfirmDelayMs / 1000f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "最後のキー入力からこの時間が経つと文字が確定し、次に同じキーを押すと" +
                        "新しい文字になります。0秒にすると自動では確定しません",
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = toggleConfirmDelayMs,
                    onValueChange = { toggleConfirmDelayMs = it },
                    onValueChangeFinished = {
                        settings.toggleConfirmDelayMs = toggleConfirmDelayMs.toInt()
                    },
                    valueRange = ImeSettings.MIN_TOGGLE_CONFIRM_DELAY_MS.toFloat()..
                        ImeSettings.MAX_TOGGLE_CONFIRM_DELAY_MS.toFloat(),
                    steps = 19,
                )
            }

            if (showFlickSettings) {
                Text(
                    "フリック感度  ${flickThreshold.toInt()}dp",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "方向判定になる移動量。小さいほど敏感で、少し振っただけで方向が決まります",
                    style = MaterialTheme.typography.bodySmall,
                )
                Slider(
                    value = flickThreshold,
                    onValueChange = { flickThreshold = it },
                    onValueChangeFinished = { settings.flickThresholdDp = flickThreshold },
                    valueRange = ImeSettings.MIN_FLICK_THRESHOLD_DP..
                        ImeSettings.MAX_FLICK_THRESHOLD_DP,
                )
            }

            if (showFlickGuide) {
                Text("フリック中の表示", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "キーを押している間に何を出すか。フリック配列のときだけ効きます",
                    style = MaterialTheme.typography.bodySmall,
                )
                for ((option, label) in listOf(
                    FlickGuideStyle.PREVIEW to "離したら入る文字だけ",
                    FlickGuideStyle.DIRECTIONS to "4方向すべて",
                )) {
                    val onSelect = {
                        guide = option
                        settings.flickGuideStyle = option
                    }
                    if (guide == option) {
                        Button(onClick = onSelect, modifier = Modifier.fillMaxWidth()) {
                            Text(label)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onSelect,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label) }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("記号面は常に4方向", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "記号はどの方向に何があるか覚えにくいので、上の選択に関わらず記号面だけ" +
                                "4方向すべてを出します",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Switch(
                        checked = symbolAllDirections,
                        onCheckedChange = {
                            symbolAllDirections = it
                            settings.showAllDirectionsOnSymbolPlane = it
                        },
                    )
                }
            }

            HorizontalDivider()

            Text("スペースキーの動作", style = MaterialTheme.typography.bodyLarge)
            ChoiceButtons(
                options = listOf(
                    SpaceKeyBehavior.CONVERT to "変換",
                    SpaceKeyBehavior.SPACE to "空白を入力",
                ),
                selected = spaceBehavior,
                onSelect = { spaceBehavior = it; settings.spaceKeyBehavior = it },
            )

            SwitchRow(
                title = "半角スペース固定",
                body = "スペースキーで入る空白を、かな面でも常に半角にします。" +
                    "変換中のスペースは今まで通り変換に使われます",
                checked = halfWidthSpace,
                onCheckedChange = {
                    halfWidthSpace = it
                    settings.halfWidthSpaceAlways = it
                },
            )

            SwitchRow(
                title = "三状態キーボード",
                body = "かな／英数／数字の3状態にし、「数字」「?123」で記号面ではなく" +
                    "数字専用面を開きます。記号は数字面からもう1タップで開けます",
                checked = threeState,
                onCheckedChange = {
                    threeState = it
                    settings.threeStateKeyboard = it
                },
            )

            Text("スペースバーのスライド", style = MaterialTheme.typography.bodyLarge)
            Text(
                "スペースキー（12キー面の␣、かなQWERTYの空白も）を左右にスライドしたときの動作。" +
                    "言語切り替えはSamsung式で、スペースキーに言語名と矢印が出て、" +
                    "スライドでかな⇔英数を切り替えます。英数／かなキーはなくなり" +
                    "（12キー面では空白キーになります）、数字・記号キーだけが残ります" +
                    "（記号・数字面ではスライド切り替えしません）。" +
                    "カーソル移動はGboard式で、スライドした分だけカーソルが動き、切り替えキーは残ります。" +
                    "タップの変換／空白はどちらでも今まで通りです",
                style = MaterialTheme.typography.bodySmall,
            )
            CompactChoiceRow(
                options = listOf(
                    SpaceSlideMode.LANGUAGE to "言語切り替え",
                    SpaceSlideMode.CURSOR to "カーソル移動",
                ),
                selected = spaceSlide,
                onSelect = { spaceSlide = it; settings.spaceSlideMode = it },
            )

            Text("記号面のレイアウト", style = MaterialTheme.typography.bodyLarge)
            Text(
                "記号面（数字面も含む）の配列を、かな面・英数面とは独立に選べます。" +
                    "追従は開いた面の配列に合わせる今までの動作です",
                style = MaterialTheme.typography.bodySmall,
            )
            CompactChoiceRow(
                options = listOf(
                    SymbolPlaneLayout.FOLLOW to "追従",
                    SymbolPlaneLayout.QWERTY to "常にQWERTY",
                    SymbolPlaneLayout.TWELVE_KEY to "常に12キー",
                ),
                selected = symbolPlane,
                onSelect = { symbolPlane = it; settings.symbolPlaneLayout = it },
            )

            HorizontalDivider()

            Text("配置", style = MaterialTheme.typography.bodyLarge)
            Text(
                "キーボードを左・右に寄せると、空いた側にカーソルパッドや候補を" +
                    "表示できます。「いっぱい」は画面幅いっぱいに広がります",
                style = MaterialTheme.typography.bodySmall,
            )
            ChoiceButtons(
                options = listOf(
                    KeyboardPlacement.LEFT to "左寄せ",
                    KeyboardPlacement.RIGHT to "右寄せ",
                    KeyboardPlacement.FULL to "いっぱい",
                ),
                selected = placement,
                onSelect = { placement = it; settings.keyboardPlacement = it },
            )

            if (placement != KeyboardPlacement.FULL) {
                Text("余りスペース", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "左・右に寄せたときに横へ余る列の使い道",
                    style = MaterialTheme.typography.bodySmall,
                )
                ChoiceButtons(
                    options = listOf(
                        SpareSpaceMode.NONE to "なし",
                        SpareSpaceMode.CURSOR_PAD to "カーソルパッド",
                        SpareSpaceMode.CANDIDATES to "候補の展開表示",
                    ),
                    selected = spareMode,
                    onSelect = { spareMode = it; settings.spareSpaceMode = it },
                )
            }

            HorizontalDivider()

            SwitchRow(
                title = "変換の学習",
                body = "よく使う変換を覚えて候補の順位に反映します。切ると学習も履歴からの予測も止まります",
                checked = learning,
                onCheckedChange = { learning = it; settings.learningEnabled = it },
            )
            OutlinedButton(
                onClick = { confirmClearLearning = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("学習データを削除") }
        }
    }

    if (confirmClearLearning) {
        AlertDialog(
            onDismissRequest = { confirmClearLearning = false },
            title = { Text("学習データを削除") },
            text = {
                Text(
                    "変換の学習内容を消します。ユーザー辞書は消えません。" +
                        "エンジンが動いている間は書き戻されてしまうので、" +
                        "削除はアプリを終了して次に開いたときに反映されます"
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmClearLearning = false
                    java.io.File(context.filesDir, MozcEngine.CLEAR_LEARNING_FLAG)
                        .writeText("1")
                    exitProcess(0)
                }) { Text("終了して削除") }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmClearLearning = false }) {
                    Text("やめる")
                }
            },
        )
    }
}

/** Mutually exclusive choices side by side, for short labels. */
@Composable
private fun <T> CompactChoiceRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((option, label) in options) {
            if (selected == option) {
                Button(
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f),
                ) { Text(label) }
            } else {
                OutlinedButton(
                    onClick = { onSelect(option) },
                    modifier = Modifier.weight(1f),
                ) { Text(label) }
            }
        }
    }
}

/** A vertical stack of mutually exclusive choices, selected one filled. */
@Composable
private fun <T> ChoiceButtons(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    for ((option, label) in options) {
        if (selected == option) {
            Button(onClick = { onSelect(option) }, modifier = Modifier.fillMaxWidth()) {
                Text(label)
            }
        } else {
            OutlinedButton(
                onClick = { onSelect(option) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(label) }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    body: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}


/**
 * Gboard-style layout thumbnail drawn from the plane's real layout data,
 * already run through the current settings transforms. Tapping it
 * selects that plane; the selected one is outlined and labelled 使用中.
 * In language-slide mode the space key wears its language face, as on
 * the real keyboard. Handwriting / GODAN / 五十音 are deliberately
 * absent: this keyboard does not have those planes.
 */
@Composable
private fun MiniLayout(
    title: String,
    layout: KeyboardLayout,
    selected: Boolean,
    modifier: Modifier = Modifier,
    spaceSlideMode: SpaceSlideMode = SpaceSlideMode.CURSOR,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.clickable { onClick() },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (selected) "$title（使用中）" else title,
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    RoundedCornerShape(12.dp),
                )
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (row in layout.rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (row.padStart > 0f) {
                        Box(Modifier.weight(row.padStart))
                    }
                    for (key in row.keys) {
                        Box(
                            modifier = Modifier
                                .weight(key.weight)
                                .height(22.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (spaceSlideMode == SpaceSlideMode.LANGUAGE &&
                                    (key.center.action is KeyAction.Space ||
                                        key.center.action is KeyAction.Convert)
                                ) {
                                    "< ${spaceSlideLanguageName(layout.id)} >"
                                } else {
                                    key.faceLabel
                                },
                                fontSize = 9.sp,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    if (row.padEnd > 0f) {
                        Box(Modifier.weight(row.padEnd))
                    }
                }
            }
        }
    }
}

/**
 * Settings that belong to no single plane: key feedback, timing, and the
 * strip/preview heights. These used to sit in the QWERTY and Japanese
 * cards, which read as if the click sound only existed on qwerty.
 */
@Composable
private fun CommonCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var longPressMs by remember { mutableStateOf(settings.longPressMs.toFloat()) }
    var repeatInterval by remember { mutableStateOf(settings.repeatIntervalMs.toFloat()) }
    var keySound by remember { mutableStateOf(settings.keySoundEnabled) }
    var keySoundVolume by remember { mutableStateOf(settings.keySoundVolume) }
    var inputPreview by remember { mutableStateOf(settings.showInputPreview) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("共通", style = MaterialTheme.typography.titleMedium)

            SwitchRow(
                title = "キーボード上部の入力欄",
                body = "キーボード最上部に入力中の文字列を表示します。アプリ画面が" +
                    "キーボードで隠れていても確認できます。高さはキー側から取るので" +
                    "キーボード全体は大きくなりません",
                checked = inputPreview,
                onCheckedChange = {
                    inputPreview = it
                    settings.showInputPreview = it
                },
            )

            Text(
                "長押し時間  ${longPressMs.toInt()}ms",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "英数キー長押しで設定を開く判定や、削除キーのリピート開始までの時間",
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = longPressMs,
                onValueChange = { longPressMs = it },
                onValueChangeFinished = { settings.longPressMs = longPressMs.toInt() },
                valueRange = ImeSettings.MIN_LONG_PRESS_MS.toFloat()..
                    ImeSettings.MAX_LONG_PRESS_MS.toFloat(),
                steps = 15,
            )

            Text(
                "削除キーのリピート速度  ${repeatInterval.toInt()}ms間隔",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "長押しで繰り返す間隔。小さいほど速く消えます。カーソルキーも同じ間隔です",
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = repeatInterval,
                onValueChange = { repeatInterval = it },
                onValueChangeFinished = { settings.repeatIntervalMs = repeatInterval.toInt() },
                valueRange = ImeSettings.MIN_REPEAT_INTERVAL_MS.toFloat()..
                    ImeSettings.MAX_REPEAT_INTERVAL_MS.toFloat(),
                steps = 16,
            )

            HorizontalDivider()

            SwitchRow(
                title = "キー入力音",
                body = "キーを押したときにクリック音を鳴らします",
                checked = keySound,
                onCheckedChange = { keySound = it; settings.keySoundEnabled = it },
            )
            if (keySound) {
                Text(
                    "入力音の音量  ${(keySoundVolume * 100).toInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = keySoundVolume,
                    onValueChange = { keySoundVolume = it },
                    onValueChangeFinished = { settings.keySoundVolume = keySoundVolume },
                    valueRange = 0f..1f,
                )
            }
            // No vibration-strength slider: the Quest has no body
            // vibrator for it to drive, so the setting was inert.
            // The stored value and the internal haptic calls stay,
            // harmless, in case a future device can feel them.
        }
    }
}

/** Fine-grained QWERTY behaviour, Gboard-style. */
@Composable
private fun QwertyCard() {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }
    var autoCapitalize by remember { mutableStateOf(settings.autoCapitalize) }
    var numberRow by remember { mutableStateOf(settings.qwertyNumberRow) }
    var doubleSpacePeriod by remember { mutableStateOf(settings.doubleSpacePeriod) }
    var longPressHints by remember { mutableStateOf(settings.showQwertyLongPressHints) }
    var commaPeriodKeys by remember { mutableStateOf(settings.showCommaPeriodKeys) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("QWERTY", style = MaterialTheme.typography.titleMedium)
            Text(
                "Shiftは1回で次だけ大文字、素早く2回押すとCaps固定、もう1回で解除です",
                style = MaterialTheme.typography.bodySmall,
            )

            SwitchRow(
                title = "数字行",
                body = "QWERTY面の最上段に1〜0の行を追加します。かな・英数どちらのQWERTYにも効きます",
                checked = numberRow,
                onCheckedChange = { numberRow = it; settings.qwertyNumberRow = it },
            )

            SwitchRow(
                title = "カンマ／ピリオドキー",
                body = "QWERTY面の下段に , .（かなQWERTYでは 、 。）のキーを表示します。" +
                    "OFFにするとスペースキーが広がります",
                checked = commaPeriodKeys,
                onCheckedChange = {
                    commaPeriodKeys = it
                    settings.showCommaPeriodKeys = it
                },
            )

            SwitchRow(
                title = "自動大文字化",
                body = "英数QWERTYで文頭の文字を自動で大文字にします",
                checked = autoCapitalize,
                onCheckedChange = { autoCapitalize = it; settings.autoCapitalize = it },
            )

            SwitchRow(
                title = "長押し記号の副文字",
                body = "QWERTY（かな・英数）の文字キー右上に、長押しで入る数字・記号を" +
                    "小さく表示します。OFFでも長押し入力自体は使えます",
                checked = longPressHints,
                onCheckedChange = {
                    longPressHints = it
                    settings.showQwertyLongPressHints = it
                },
            )

            SwitchRow(
                title = "ダブルスペースでピリオド",
                body = "英数面（QWERTY／12キー）で単語の直後にスペースを2回押すと" +
                    "「. 」に置き換え、句読点（. , ! ? など）の後には自動でスペースを入れます。" +
                    "かな面では効きません",
                checked = doubleSpacePeriod,
                onCheckedChange = {
                    doubleSpacePeriod = it
                    settings.doubleSpacePeriod = it
                },
            )

        }
    }
}

/**
 * Microphone permission for voice input. The IME service cannot request permissions, so
 * this screen is where the grant happens; the mic button on the keyboard sends the user
 * here when it is missing.
 */
@Composable
private fun VoiceCard() {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val request = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted = it }
    val settings = remember { ImeSettings(context) }
    var stripQuestion by remember { mutableStateOf(settings.stripVoiceQuestionMark) }
    var provider by remember { mutableStateOf(settings.voiceProvider) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("音声入力", style = MaterialTheme.typography.titleMedium)
            Text(
                "候補バーの右端のマイクボタンで、端末の音声認識を使って入力できます。" +
                    "認識は端末の音声認識サービスが行います",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("音声認識サービス", style = MaterialTheme.typography.bodyLarge)
            Text(
                "既定はQuest標準の認識サービスです。Hatchは別の認識サービスを" +
                    "直接指定します。うまく認識できないときは既定に戻してください",
                style = MaterialTheme.typography.bodySmall,
            )
            ChoiceButtons(
                options = listOf(
                    VoiceProvider.DEFAULT to "既定（Meta ASR）",
                    VoiceProvider.HATCH to "Hatch",
                ),
                selected = provider,
                onSelect = { provider = it; settings.voiceProvider = it },
            )
            HorizontalDivider()
            SwitchRow(
                title = "音声結果の末尾の？を落とす",
                body = "Questの音声認識は語尾に？を誤って付けることが多いため、末尾の？を落とします。" +
                    "本当に疑問形のときも？が付かなくなります",
                checked = stripQuestion,
                onCheckedChange = { stripQuestion = it; settings.stripVoiceQuestionMark = it },
            )
            if (granted) {
                Text("マイクは許可されています", style = MaterialTheme.typography.bodyMedium)
            } else {
                Button(
                    onClick = { request.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("マイクを許可する") }
            }
        }
    }
}

/**
 * Appearance controls that belong to this device rather than to a shareable theme file.
 *
 * The keyboard picks changes up the next time it opens — it lives in another process and only
 * re-reads settings when its input view starts.
 */
@Composable
private fun AppearanceCard(editActiveTheme: Boolean = false) {
    val context = LocalContext.current
    val settings = remember { ImeSettings(context) }

    var pureBlack by remember { mutableStateOf(settings.pureBlack) }
    var opacity by remember { mutableStateOf(settings.backgroundOpacity) }
    var keyOpacity by remember { mutableStateOf(settings.keyOpacity) }
    var stripOpacity by remember { mutableStateOf(settings.candidateStripOpacity) }
    var keyAnimation by remember { mutableStateOf(settings.keyAnimationEnabled) }
    var hasImage by remember { mutableStateOf(settings.backgroundImage != null) }
    var fontScale by remember { mutableStateOf(settings.keyLabelFontScale) }
    var emojiScale by remember { mutableStateOf(settings.emojiSizeScale) }
    var imageVersion by remember { mutableStateOf(0) }

    // Custom themes: migration turns the current look into an active
    // custom theme on first open, so nothing changes visually.
    val themeRepository = remember { LayoutRepository(context) }
    val legacyBaseTheme = remember {
        themeRepository.loadTheme(MaterialYouTheme.ID) ?: KeyboardTheme.Dark
    }
    remember { settings.ensureCustomThemeMigrated(legacyBaseTheme) }
    var themesVersion by remember { mutableStateOf(0) }
    var activeThemeId by remember { mutableStateOf(settings.activeThemeId) }
    // The toolbar theme shortcut lands here with the active custom
    // theme already open in the editor. Migration above has run by
    // now, so an upgraded install's マイテーマ is found too.
    var editingThemeId by remember {
        mutableStateOf<String?>(
            if (editActiveTheme) settings.activeCustomTheme()?.id else null,
        )
    }
    var deleteTarget by remember { mutableStateOf<CustomTheme?>(null) }
    // Theme Park-style list: tapping a card opens its sheet.
    var sheetThemeId by remember { mutableStateOf<String?>(null) }

    fun refreshAfterThemeChange() {
        themesVersion++
        activeThemeId = settings.activeThemeId
        pureBlack = settings.pureBlack
        opacity = settings.backgroundOpacity
        keyOpacity = settings.keyOpacity
        stripOpacity = settings.candidateStripOpacity
        hasImage = settings.backgroundImage != null
        imageVersion++
    }

    // Bumped whenever the stored image changes so the preview below
    // re-decodes; hasImage alone does not change on a replace.
    // (Declared with the theme state above.)
    var cropBitmap by remember { mutableStateOf<Bitmap?>(null) }
    // Original picked bytes, kept so "トリミングせず全体を設定" can save
    // them untouched. Null when re-cropping the already stored image.
    var cropOriginalBytes by remember { mutableStateOf<ByteArray?>(null) }
    var cropError by remember { mutableStateOf<String?>(null) }

    fun startCrop(bytes: ByteArray, keepOriginal: Boolean) {
        val bitmap = decodeBackgroundBitmap(bytes)
        if (bitmap == null) {
            cropError = "画像を読み込めませんでした。別の画像を選んでください"
            return
        }
        cropError = null
        cropOriginalBytes = if (keepOriginal) bytes else null
        cropBitmap = bitmap
    }

    fun finishCrop(bytes: ByteArray) {
        settings.setBackgroundImage(bytes)
        hasImage = true
        imageVersion++
        cropBitmap = null
        cropOriginalBytes = null
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Read it out now rather than holding the URI: the IME runs in a process that never got
        // this grant, and the picked file can be deleted or its volume unmounted later.
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (bytes == null) {
            cropError = "画像を読み込めませんでした。別の画像を選んでください"
        } else {
            // Not saved yet: the crop editor decides what lands in settings.
            startCrop(bytes, keepOriginal = true)
        }
    }

    val currentBitmap = remember(hasImage, imageVersion) {
        if (!hasImage) {
            null
        } else {
            runCatching { settings.backgroundImage?.readBytes() }.getOrNull()
                ?.let { decodeBackgroundBitmap(it, maxPixels = 500_000) }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("外観", style = MaterialTheme.typography.titleMedium)

            Text("テーマ", style = MaterialTheme.typography.bodyLarge)
            Text(
                "壁紙・色・不透明度をまとめて保存して切り替えます。" +
                    "作成・編集中はプレビューで見た目を確認できます",
                style = MaterialTheme.typography.bodySmall,
            )
            // Theme Park-style list: every theme is a card whose
            // preview shows its wallpaper and colours as they are,
            // the active one carries a big check, and tapping a card
            // opens a bottom sheet with the actions. Presets first
            // (light and dark only), then the custom themes.
            val customThemes = remember(themesVersion) { settings.customThemes() }
            // Card wallpapers, decoded small and once per list change.
            val cardBitmaps = remember(themesVersion) {
                customThemes.associate { custom ->
                    custom.id to runCatching {
                        settings.customThemeBackground(custom.id)?.readBytes()
                    }.getOrNull()
                        ?.let { decodeBackgroundBitmap(it, maxPixels = 200_000) }
                }
            }
            val themeEntries = buildList {
                add(
                    ThemeListEntry(
                        id = ImeSettings.PRESET_LIGHT_ID,
                        name = "ライト（プリセット）",
                        theme = KeyboardTheme.Light,
                        backgroundBitmap = null,
                        keyOpacity = ImeSettings.DEFAULT_KEY_OPACITY,
                        stripOpacity = ImeSettings.DEFAULT_CANDIDATE_STRIP_OPACITY,
                        backgroundOpacity = ImeSettings.DEFAULT_BACKGROUND_OPACITY,
                        pureBlack = false,
                        isPreset = true,
                    )
                )
                add(
                    ThemeListEntry(
                        id = ImeSettings.PRESET_DARK_ID,
                        name = "ダーク（プリセット）",
                        theme = KeyboardTheme.Dark,
                        backgroundBitmap = null,
                        keyOpacity = ImeSettings.DEFAULT_KEY_OPACITY,
                        stripOpacity = ImeSettings.DEFAULT_CANDIDATE_STRIP_OPACITY,
                        backgroundOpacity = ImeSettings.DEFAULT_BACKGROUND_OPACITY,
                        pureBlack = true,
                        isPreset = true,
                    )
                )
                for (custom in customThemes) {
                    add(
                        ThemeListEntry(
                            id = custom.id,
                            name = custom.name,
                            theme = custom.theme,
                            backgroundBitmap = cardBitmaps[custom.id],
                            keyOpacity = custom.keyOpacity,
                            stripOpacity = custom.candidateStripOpacity,
                            backgroundOpacity = custom.backgroundOpacity,
                            pureBlack = custom.pureBlack,
                            isPreset = false,
                        )
                    )
                }
            }
            for (rowEntries in themeEntries.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (entry in rowEntries) {
                        ThemeCard(
                            entry = entry,
                            active = activeThemeId == entry.id,
                            onClick = { sheetThemeId = entry.id },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowEntries.size == 1) {
                        Box(Modifier.weight(1f))
                    }
                }
            }
            Button(
                onClick = {
                    val created = settings.createCustomThemeFromCurrent(
                        "カスタムテーマ${customThemes.size + 1}",
                        legacyBaseTheme,
                    )
                    settings.applyCustomTheme(created)
                    editingThemeId = created.id
                    refreshAfterThemeChange()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(28.dp),
            ) { Text("＋ 新規作成", style = MaterialTheme.typography.titleMedium) }

            // The tapped card's sheet: name, preview, actions along
            // the bottom, Theme Park style.
            themeEntries.firstOrNull { it.id == sheetThemeId }?.let { entry ->
                val custom = customThemes.firstOrNull { it.id == entry.id }
                ThemeSheet(
                    entry = entry,
                    active = activeThemeId == entry.id,
                    onDismiss = { sheetThemeId = null },
                    onApply = {
                        if (entry.isPreset) {
                            settings.applyPresetTheme(entry.id)
                            editingThemeId = null
                        } else if (custom != null) {
                            settings.applyCustomTheme(custom)
                        }
                        sheetThemeId = null
                        refreshAfterThemeChange()
                    },
                    onEdit = if (custom != null) {
                        {
                            // Editing applies first, so the editor's
                            // preview and controls edit this theme.
                            settings.applyCustomTheme(custom)
                            editingThemeId = custom.id
                            sheetThemeId = null
                            refreshAfterThemeChange()
                        }
                    } else {
                        null
                    },
                    onDuplicate = {
                        if (entry.isPreset) {
                            val created =
                                settings.createCustomThemeFromPreset(entry.id)
                            settings.applyCustomTheme(created)
                            editingThemeId = created.id
                        } else if (custom != null) {
                            settings.duplicateCustomTheme(custom)
                        }
                        sheetThemeId = null
                        refreshAfterThemeChange()
                    },
                    onDelete = if (custom != null) {
                        {
                            sheetThemeId = null
                            deleteTarget = custom
                        }
                    } else {
                        null
                    },
                )
            }

            val editingTheme = customThemes.firstOrNull { it.id == editingThemeId }
            if (editingTheme != null) {
                ThemeEditor(
                    settings = settings,
                    theme = editingTheme,
                    backgroundBitmap = currentBitmap,
                    hasImage = hasImage,
                    cropBitmap = cropBitmap,
                    cropOriginalBytes = cropOriginalBytes,
                    cropError = cropError,
                    keyOpacity = keyOpacity,
                    stripOpacity = stripOpacity,
                    backgroundOpacity = opacity,
                    pureBlack = pureBlack,
                    onKeyOpacity = { keyOpacity = it },
                    onKeyOpacityFinished = { settings.keyOpacity = keyOpacity },
                    onStripOpacity = { stripOpacity = it },
                    onStripOpacityFinished = {
                        settings.candidateStripOpacity = stripOpacity
                    },
                    onBackgroundOpacity = { opacity = it },
                    onBackgroundOpacityFinished = {
                        settings.backgroundOpacity = opacity
                    },
                    onPureBlack = {
                        pureBlack = it
                        settings.pureBlack = it
                    },
                    onPickImage = { pickImage.launch(arrayOf("image/*")) },
                    onCropCurrent = {
                        val bytes = runCatching {
                            settings.backgroundImage?.readBytes()
                        }.getOrNull()
                        if (bytes == null) {
                            cropError = "現在の画像を読み込めませんでした"
                        } else {
                            startCrop(bytes, keepOriginal = false)
                        }
                    },
                    onClearImage = {
                        settings.clearBackgroundImage()
                        hasImage = false
                        imageVersion++
                    },
                    onFinishCrop = { bytes -> finishCrop(bytes) },
                    onCancelCrop = {
                        cropBitmap = null
                        cropOriginalBytes = null
                    },
                    onChanged = { themesVersion++ },
                    onClose = { editingThemeId = null },
                )
            }

            deleteTarget?.let { target ->
                AlertDialog(
                    onDismissRequest = { deleteTarget = null },
                    title = { Text("テーマを削除") },
                    text = { Text("「${target.name}」を削除しますか？") },
                    confirmButton = {
                        TextButton(onClick = {
                            settings.deleteCustomTheme(target.id)
                            if (editingThemeId == target.id) editingThemeId = null
                            deleteTarget = null
                            refreshAfterThemeChange()
                        }) { Text("削除") }
                    },
                    dismissButton = {
                        TextButton(onClick = { deleteTarget = null }) {
                            Text("キャンセル")
                        }
                    },
                )
            }

            HorizontalDivider()

            // Pure black, the wallpaper and the opacities live in
            // the theme record and are edited only inside the theme
            // editor above; the controls that used to duplicate them
            // here were removed so there is one place to change them.
            // What stays below is not theme-managed: animation and
            // the label/emoji sizes.

            SwitchRow(
                title = "キーアニメーション",
                body = "カーソルを合わせた時とタップした時にキーが反応します",
                checked = keyAnimation,
                onCheckedChange = {
                    keyAnimation = it
                    settings.keyAnimationEnabled = it
                },
            )

            HorizontalDivider()

            Text(
                "キーの文字サイズ  ${(fontScale * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "キーラベル（フリックのガイド含む）の大きさです",
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = fontScale,
                onValueChange = { fontScale = it },
                onValueChangeFinished = { settings.keyLabelFontScale = fontScale },
                valueRange = ImeSettings.MIN_KEY_LABEL_FONT_SCALE..
                    ImeSettings.MAX_KEY_LABEL_FONT_SCALE,
            )

            Text(
                "絵文字サイズ  ${(emojiScale * 100).toInt()}%",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "絵文字パネルの表示サイズです。大きくすると1行の個数が減ります",
                style = MaterialTheme.typography.bodySmall,
            )
            Slider(
                value = emojiScale,
                onValueChange = { emojiScale = it },
                onValueChangeFinished = { settings.emojiSizeScale = emojiScale },
                valueRange = ImeSettings.MIN_EMOJI_SIZE_SCALE..
                    ImeSettings.MAX_EMOJI_SIZE_SCALE,
            )
        }
    }
}


/**
 * Theme Park-style editor for one custom theme, as a full-screen
 * dialog: header (name, light/dark, wallpaper, save), the preview
 * pinned under it where scrolling can never take it away, and
 * 色／壁紙／不透明度 tabs below. Colours are edited by pressing the
 * dotted marker on the preview element itself — the marker's centre
 * is filled with that element's current colour — which opens the
 * picker as a bottom popup. The old slot list remains in the colour
 * tab as a second way into the same popup.
 *
 * The theme being edited is always the active one (the list applies
 * it before opening this), and wallpaper/opacity edits write through
 * into the same record via the live settings, as before. Colour
 * edits are pending until the popup's OK: cancel leaves the theme
 * exactly as it was. The name is edited in place from the title.
 */

/** One row of the Theme Park-style theme list: a preset or a custom theme. */
private data class ThemeListEntry(
    val id: String,
    val name: String,
    val theme: KeyboardTheme,
    val backgroundBitmap: Bitmap?,
    val keyOpacity: Float,
    val stripOpacity: Float,
    val backgroundOpacity: Float,
    val pureBlack: Boolean,
    val isPreset: Boolean,
)

/**
 * A theme as a preview card, Theme Park style: the wallpaper and
 * colours show as they are, the name sits under the preview, and the
 * active theme carries a big check over the preview. Tapping opens
 * the theme's sheet; nothing applies from the card itself.
 */
@Composable
private fun ThemeCard(
    entry: ThemeListEntry,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            ThemePreview(
                theme = entry.theme,
                backgroundBitmap = entry.backgroundBitmap,
                keyOpacity = entry.keyOpacity,
                stripOpacity = entry.stripOpacity,
                backgroundOpacity = entry.backgroundOpacity,
                pureBlack = entry.pureBlack,
                compact = true,
            )
            if (active) {
                // Scrim plus check, so the mark reads over any wallpaper.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CompoundIcon(
                        iconRes = R.drawable.ic_check,
                        contentDescription = "使用中",
                        sizeDp = 56,
                        tintColor = Color.White,
                    )
                }
            }
        }
        Text(
            entry.name + if (active) "  使用中" else "",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The tapped card's bottom sheet, Theme Park style: theme name, the
 * preview at full size, and the actions along the bottom. Presets
 * apply or duplicate into an editable custom theme; custom themes
 * apply (再適用 when already active), edit, duplicate or delete.
 */
@Composable
private fun ThemeSheet(
    entry: ThemeListEntry,
    active: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onEdit: (() -> Unit)?,
    onDuplicate: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        entry.name + if (active) "  使用中" else "",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    ThemePreview(
                        theme = entry.theme,
                        backgroundBitmap = entry.backgroundBitmap,
                        keyOpacity = entry.keyOpacity,
                        stripOpacity = entry.stripOpacity,
                        backgroundOpacity = entry.backgroundOpacity,
                        pureBlack = entry.pureBlack,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onApply,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (active) "再適用" else "適用") }
                        if (onEdit != null) {
                            OutlinedButton(
                                onClick = onEdit,
                                modifier = Modifier.weight(1f),
                            ) { Text("編集") }
                        }
                        OutlinedButton(
                            onClick = onDuplicate,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (entry.isPreset) "複製して編集" else "複製")
                        }
                        if (onDelete != null) {
                            OutlinedButton(
                                onClick = onDelete,
                                modifier = Modifier.weight(1f),
                            ) { Text("削除") }
                        }
                    }
                }
            }
        }
    }
}

private enum class ThemeEditorTab(val label: String) {
    COLOR("色"),
    WALLPAPER("壁紙"),
    OPACITY("不透明度"),
}

@Composable
private fun ThemeEditor(
    settings: ImeSettings,
    theme: CustomTheme,
    backgroundBitmap: Bitmap?,
    hasImage: Boolean,
    cropBitmap: Bitmap?,
    cropOriginalBytes: ByteArray?,
    cropError: String?,
    keyOpacity: Float,
    stripOpacity: Float,
    backgroundOpacity: Float,
    pureBlack: Boolean,
    onKeyOpacity: (Float) -> Unit,
    onKeyOpacityFinished: () -> Unit,
    onStripOpacity: (Float) -> Unit,
    onStripOpacityFinished: () -> Unit,
    onBackgroundOpacity: (Float) -> Unit,
    onBackgroundOpacityFinished: () -> Unit,
    onPureBlack: (Boolean) -> Unit,
    onPickImage: () -> Unit,
    onCropCurrent: () -> Unit,
    onClearImage: () -> Unit,
    onFinishCrop: (ByteArray) -> Unit,
    onCancelCrop: () -> Unit,
    onChanged: () -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember(theme.id) { mutableStateOf(ThemeEditorTab.COLOR) }
    var name by remember(theme.id) { mutableStateOf(theme.name) }
    var renaming by remember(theme.id) { mutableStateOf(false) }
    var confirmLightDark by remember(theme.id) { mutableStateOf(false) }

    // The colour popup's pending edit: which slot, the colour it
    // started from (for cancel), and the colour being tried. Nothing
    // is written until OK.
    var popupSlot by remember(theme.id) { mutableStateOf<ThemeColorSlot?>(null) }
    var pendingColor by remember(theme.id) { mutableStateOf(0) }

    fun openPopup(slot: ThemeColorSlot) {
        pendingColor = slot.get(theme.theme)
        popupSlot = slot
    }

    val previewTheme = popupSlot?.let { it.set(theme.theme, pendingColor) }
        ?: theme.theme

    val suggested = remember(backgroundBitmap) {
        val bitmap = backgroundBitmap ?: return@remember emptyList()
        val stepX = (bitmap.width / 64).coerceAtLeast(1)
        val stepY = (bitmap.height / 64).coerceAtLeast(1)
        val pixels = mutableListOf<Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                pixels += bitmap.getPixel(x, y)
                x += stepX
            }
            y += stepY
        }
        suggestPaletteColors(pixels.toIntArray())
    }

    fun commitName() {
        if (name.isNotBlank() && name != theme.name) {
            settings.renameCustomTheme(theme.id, name)
            onChanged()
        } else {
            name = theme.name
        }
        renaming = false
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header: title (tap to rename in place), light/dark,
                // wallpaper, save.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (renaming) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            label = { Text("テーマ名") },
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { commitName() }) {
                            Text("完了")
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { renaming = true }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                name,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                            )
                            CompoundIcon(
                                iconRes = R.drawable.ic_pencil,
                                contentDescription = "名前を変更",
                                sizeDp = 28,
                            )
                        }
                    }
                    CompoundIcon(
                        iconRes = R.drawable.ic_sun,
                        contentDescription = "ライト／ダーク切り替え",
                        sizeDp = 44,
                        onClick = { confirmLightDark = true },
                    )
                    CompoundIcon(
                        iconRes = R.drawable.ic_image,
                        contentDescription = "壁紙",
                        sizeDp = 44,
                        onClick = { tab = ThemeEditorTab.WALLPAPER },
                    )
                    Button(onClick = {
                        if (renaming) commitName()
                        onClose()
                    }) { Text("保存") }
                }

                // Pinned preview: outside the scrolling tab area, so
                // it stays put however far the controls scroll.
                ThemePreview(
                    theme = previewTheme,
                    backgroundBitmap = backgroundBitmap,
                    keyOpacity = keyOpacity,
                    stripOpacity = stripOpacity,
                    backgroundOpacity = backgroundOpacity,
                    pureBlack = pureBlack,
                    onMarkerClick = { openPopup(it) },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (entry in ThemeEditorTab.entries) {
                        if (tab == entry) {
                            Button(
                                onClick = { tab = entry },
                                modifier = Modifier.weight(1f),
                            ) { Text(entry.label) }
                        } else {
                            OutlinedButton(
                                onClick = { tab = entry },
                                modifier = Modifier.weight(1f),
                            ) { Text(entry.label) }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (tab) {
                        ThemeEditorTab.COLOR -> {
                            Text(
                                "プレビューの丸を押すと、その要素の色を変更できます",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            for (entry in ThemeColorSlot.entries) {
                                val color = entry.get(previewTheme)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { openPopup(entry) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(color))
                                            .border(
                                                1.dp,
                                                MaterialTheme.colorScheme.outlineVariant,
                                                RoundedCornerShape(8.dp),
                                            )
                                    )
                                    Text(
                                        entry.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        formatThemeColorCode(color),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            SwitchRow(
                                title = "ピュアブラック",
                                body = "有機EL向け。背景を完全な黒にして画素を消灯させます",
                                checked = pureBlack,
                                onCheckedChange = onPureBlack,
                            )
                        }
                        ThemeEditorTab.WALLPAPER -> {
                            if (hasImage && cropBitmap == null) {
                                backgroundBitmap?.let { bitmap ->
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = "現在の背景画像",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(BACKGROUND_CROP_ASPECT)
                                            .clip(RoundedCornerShape(12.dp)),
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onPickImage,
                                    modifier = Modifier.weight(1f),
                                ) { Text(if (hasImage) "変更" else "画像を選択") }
                                if (hasImage) {
                                    OutlinedButton(
                                        onClick = onCropCurrent,
                                        enabled = cropBitmap == null,
                                        modifier = Modifier.weight(1f),
                                    ) { Text("トリミング") }
                                }
                                OutlinedButton(
                                    onClick = onClearImage,
                                    enabled = hasImage && cropBitmap == null,
                                    modifier = Modifier.weight(1f),
                                ) { Text("解除") }
                            }
                            cropError?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                            cropBitmap?.let { bitmap ->
                                key(bitmap) {
                                    BackgroundCropEditor(
                                        bitmap = bitmap,
                                        onConfirm = onFinishCrop,
                                        onUseOriginal = cropOriginalBytes?.let { original ->
                                            { onFinishCrop(original) }
                                        },
                                        onCancel = onCancelCrop,
                                    )
                                }
                            }
                            if (hasImage) {
                                Text(
                                    "画像の濃さ  ${(backgroundOpacity * 100).toInt()}%",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Slider(
                                    value = backgroundOpacity,
                                    onValueChange = onBackgroundOpacity,
                                    onValueChangeFinished = onBackgroundOpacityFinished,
                                    valueRange = 0f..1f,
                                )
                            } else {
                                Text(
                                    "壁紙を設定すると、キー越しに画像が透けて見えます",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        ThemeEditorTab.OPACITY -> {
                            Text(
                                "キー不透明度  ${(keyOpacity * 100).toInt()}%",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                "下げると背景画像がキー越しに透けます",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Slider(
                                value = keyOpacity,
                                onValueChange = onKeyOpacity,
                                onValueChangeFinished = onKeyOpacityFinished,
                                valueRange = ImeSettings.MIN_KEY_OPACITY..
                                    ImeSettings.MAX_KEY_OPACITY,
                            )
                            Text(
                                "候補バーの不透明度  ${(stripOpacity * 100).toInt()}%",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                "候補・音声バーの背景だけをキーと別に変えます",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Slider(
                                value = stripOpacity,
                                onValueChange = onStripOpacity,
                                onValueChangeFinished = onStripOpacityFinished,
                                valueRange = ImeSettings.MIN_CANDIDATE_STRIP_OPACITY..
                                    ImeSettings.MAX_CANDIDATE_STRIP_OPACITY,
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmLightDark) {
        val toLight = isDarkColor(theme.theme.backgroundColor)
        AlertDialog(
            onDismissRequest = { confirmLightDark = false },
            title = { Text(if (toLight) "ライト配色に切り替え" else "ダーク配色に切り替え") },
            text = {
                Text(
                    "色を" + (if (toLight) "ライト" else "ダーク") +
                        "プリセットの配色に置き換えます。壁紙と不透明度はそのままです。" +
                        "現在の色は戻せません",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLightDark = false
                    val preset = if (toLight) KeyboardTheme.Light else KeyboardTheme.Dark
                    settings.updateCustomTheme(theme.id) { current ->
                        var recoloured = current.theme
                        for (slot in ThemeColorSlot.entries) {
                            recoloured = slot.set(recoloured, slot.get(preset))
                        }
                        current.copy(theme = recoloured, pureBlack = !toLight)
                    }
                    onPureBlack(!toLight)
                    onChanged()
                }) { Text("切り替える") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLightDark = false }) {
                    Text("キャンセル")
                }
            },
        )
    }

    popupSlot?.let { slot ->
        ThemeColorPopup(
            slot = slot,
            color = pendingColor,
            suggested = suggested,
            onColorChange = { pendingColor = it },
            onCancel = { popupSlot = null },
            onOk = {
                val chosen = pendingColor
                popupSlot = null
                settings.updateCustomTheme(theme.id) {
                    it.copy(theme = slot.set(it.theme, chosen))
                }
                onChanged()
            },
        )
    }
}

/** Rough luminance test, for the light/dark toggle direction. */
private fun isDarkColor(color: Int): Boolean {
    val red = (color shr 16) and 0xFF
    val green = (color shr 8) and 0xFF
    val blue = color and 0xFF
    return (red * 299 + green * 587 + blue * 114) / 1000 < 128
}

/**
 * An icon drawn the one way verified to render on Quest: a TextView
 * compound drawable. Foreground drawables and onDraw vectors came up
 * blank on device, so even in Compose settings the header icons go
 * through this route.
 */
@Composable
private fun CompoundIcon(
    iconRes: Int,
    contentDescription: String,
    sizeDp: Int,
    onClick: (() -> Unit)? = null,
    tintColor: Color? = null,
) {
    val tint = (tintColor ?: MaterialTheme.colorScheme.onSurface).toArgb()
    AndroidView(
        factory = { context ->
            android.widget.TextView(context).apply {
                setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawableTintList =
                    android.content.res.ColorStateList.valueOf(tint)
                this.contentDescription = contentDescription
                val pad = ((sizeDp - 24) / 2 * resources.displayMetrics.density)
                    .toInt().coerceAtLeast(0)
                setPadding(pad, pad, 0, 0)
            }
        },
        update = { view ->
            view.compoundDrawableTintList =
                android.content.res.ColorStateList.valueOf(tint)
        },
        modifier = Modifier
            .size(sizeDp.dp)
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onClick() }
                } else {
                    Modifier
                }
            ),
    )
}

/**
 * The colour picker popup, bottom-sheet style: element name, current
 * swatch, a colour-code field (paste a code and it applies at once;
 * no paste button — the field itself takes the paste), HSV sliders,
 * fixed swatches and wallpaper palette suggestions. Every change
 * updates the preview behind it immediately; OK commits, cancel
 * restores the colour the popup opened with.
 */
@Composable
private fun ThemeColorPopup(
    slot: ThemeColorSlot,
    color: Int,
    suggested: List<Int>,
    onColorChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onOk: () -> Unit,
) {
    var codeText by remember(slot) { mutableStateOf(formatThemeColorCode(color)) }
    var codeError by remember(slot) { mutableStateOf(false) }

    fun applyFromPicker(newColor: Int) {
        onColorChange(newColor)
        codeText = formatThemeColorCode(newColor)
        codeError = false
    }

    val hsv = FloatArray(3).also {
        android.graphics.Color.colorToHSV(color, it)
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(color))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(10.dp),
                                )
                        )
                        Text(
                            slot.label,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = codeText,
                        onValueChange = { text ->
                            codeText = text
                            val parsed = parseThemeColorCode(text)
                            if (parsed != null) {
                                onColorChange(parsed)
                                codeError = false
                            } else {
                                codeError = text.isNotBlank()
                            }
                        },
                        label = { Text("色コード（#RRGGBB / #AARRGGBB）") },
                        singleLine = true,
                        isError = codeError,
                        supportingText = if (codeError) {
                            { Text("色コードの形式が違います") }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("色相", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = hsv[0],
                        onValueChange = { hue ->
                            applyFromPicker(
                                withAlphaOf(
                                    color,
                                    android.graphics.Color.HSVToColor(
                                        floatArrayOf(hue, hsv[1], hsv[2])
                                    ),
                                )
                            )
                        },
                        valueRange = 0f..360f,
                    )
                    Text("彩度", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = hsv[1],
                        onValueChange = { saturation ->
                            applyFromPicker(
                                withAlphaOf(
                                    color,
                                    android.graphics.Color.HSVToColor(
                                        floatArrayOf(hsv[0], saturation, hsv[2])
                                    ),
                                )
                            )
                        },
                        valueRange = 0f..1f,
                    )
                    Text("明度", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = hsv[2],
                        onValueChange = { value ->
                            applyFromPicker(
                                withAlphaOf(
                                    color,
                                    android.graphics.Color.HSVToColor(
                                        floatArrayOf(hsv[0], hsv[1], value)
                                    ),
                                )
                            )
                        },
                        valueRange = 0f..1f,
                    )
                    Text("色見本", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (swatch in THEME_SWATCHES) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(swatch))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable { applyFromPicker(swatch) }
                            )
                        }
                    }
                    if (suggested.isNotEmpty()) {
                        Text(
                            "壁紙からの提案色",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (swatch in suggested) {
                                Box(
                                    Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(swatch))
                                        .border(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant,
                                            RoundedCornerShape(8.dp),
                                        )
                                        .clickable { applyFromPicker(swatch) }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                        ) { Text("キャンセル") }
                        Button(
                            onClick = onOk,
                            modifier = Modifier.weight(1f),
                        ) { Text("OK") }
                    }
                }
            }
        }
    }
}

/** [color] wearing [alphaSource]'s alpha, so HSV sliders keep a coded alpha. */
private fun withAlphaOf(alphaSource: Int, color: Int): Int =
    (alphaSource and 0xFF000000.toInt()) or (color and 0x00FFFFFF)

/**
 * Where each colour slot's marker sits on the preview, as fractions
 * of its width/height: background in a corner, candidate slots on
 * the strip, key slots on representative keys, guide slots on the
 * flick-guide sample chip.
 */
private val THEME_MARKER_POSITIONS: Map<ThemeColorSlot, Pair<Float, Float>> = mapOf(
    ThemeColorSlot.BACKGROUND to (0.05f to 0.10f),
    ThemeColorSlot.CANDIDATE_TEXT to (0.16f to 0.24f),
    ThemeColorSlot.CANDIDATE_BACKGROUND to (0.55f to 0.24f),
    ThemeColorSlot.FLICK_GUIDE to (0.87f to 0.12f),
    ThemeColorSlot.FLICK_GUIDE_LABEL to (0.80f to 0.24f),
    ThemeColorSlot.FLICK_GUIDE_SELECTED_LABEL to (0.93f to 0.24f),
    ThemeColorSlot.LABEL to (0.30f to 0.42f),
    ThemeColorSlot.KEY to (0.50f to 0.42f),
    ThemeColorSlot.MODIFIER_KEY to (0.90f to 0.42f),
    ThemeColorSlot.KEY_PRESSED to (0.90f to 0.88f),
)

/**
 * In-settings mock of the keyboard surface for theme creation and
 * editing: input line, candidate strip and the 12-key plane, drawn
 * with the theme's own colours, wallpaper and opacities.
 *
 * This replaces showing the real IME over the settings screen while
 * a theme is being made — the mock stays inside the editor, follows
 * uncommitted slider values, and never covers the controls being
 * adjusted. It is a look check, not a working keyboard.
 */
@Composable
private fun ThemePreview(
    theme: KeyboardTheme,
    backgroundBitmap: Bitmap?,
    keyOpacity: Float,
    stripOpacity: Float,
    backgroundOpacity: Float,
    pureBlack: Boolean,
    onMarkerClick: ((ThemeColorSlot) -> Unit)? = null,
    compact: Boolean = false,
) {
    val coloured = if (pureBlack) theme.asPureBlack() else theme
    val faced = coloured.withKeyOpacity(keyOpacity)
    val rows = listOf(
        listOf("↶", "あ", "か", "さ", "⌫"),
        listOf("◀", "た", "な", "は", "▶"),
        listOf("数字", "ま", "や", "ら", "␣"),
        listOf("英数", "゛小", "゜", "わ", "↵"),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(coloured.backgroundColor))
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(16.dp),
            ),
    ) {
        backgroundBitmap?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = backgroundOpacity.coerceIn(0f, 1f),
                modifier = Modifier.matchParentSize(),
            )
        }
        Column(
            modifier = Modifier.padding(if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        ) {
            if (!compact) Text(
                "テーマを作成中|",
                color = Color(coloured.labelColor),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Color(
                            stripBackgroundColor(
                                coloured.candidateBackgroundColor,
                                coloured.keyColor,
                                stripOpacity,
                            )
                        )
                    )
                    .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = if (compact) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                for (candidate in listOf("変換", "テーマ", "プレビュー")) {
                    Text(
                        candidate,
                        color = Color(coloured.candidateTextColor),
                        style = if (compact) {
                            MaterialTheme.typography.bodySmall
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        maxLines = 1,
                    )
                }
                Box(Modifier.weight(1f))
                // Flick-guide sample, so those colour slots are
                // visible in the preview too.
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(coloured.flickGuideColor))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "い",
                        color = Color(coloured.flickGuideLabelColor),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "あ",
                        color = Color(coloured.flickGuideSelectedLabelColor),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "う",
                        color = Color(coloured.flickGuideLabelColor),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            for (row in rows) {
                Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
                    for ((keyIndex, label) in row.withIndex()) {
                        val face = when {
                            coloured.flatKeys -> Color.Transparent
                            label == "↵" -> Color(faced.keyPressedColor)
                            keyIndex == 0 || keyIndex == row.lastIndex ->
                                Color(faced.modifierKeyColor)
                            else -> Color(faced.keyColor)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(if (compact) 24.dp else 44.dp)
                                .clip(
                                    RoundedCornerShape(
                                        (coloured.keyCornerRadiusDp / 1.5f).dp
                                    )
                                )
                                .background(face),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = Color(coloured.labelColor),
                                style = if (compact) {
                                    MaterialTheme.typography.bodySmall
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        if (onMarkerClick != null) {
            // Theme Park markers: a dotted circle on each element,
            // its centre filled with that element's current colour.
            // Pressing one opens the colour popup for that slot.
            BoxWithConstraints(modifier = Modifier.matchParentSize()) {
                for ((slot, position) in THEME_MARKER_POSITIONS) {
                    val markerColor = slot.get(theme)
                    val ringColor = if (isDarkColor(markerColor)) {
                        Color.White
                    } else {
                        Color.Black
                    }
                    Box(
                        modifier = Modifier
                            .offset(
                                x = maxWidth * position.first - 14.dp,
                                y = maxHeight * position.second - 14.dp,
                            )
                            .size(28.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .clickable { onMarkerClick(slot) },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val radius = size.minDimension / 2f - 2f
                            drawCircle(
                                color = Color(markerColor),
                                radius = radius,
                                center = center,
                            )
                            drawCircle(
                                color = ringColor,
                                radius = radius,
                                center = center,
                                style = Stroke(
                                    width = 2.5f,
                                    pathEffect = PathEffect.dashPathEffect(
                                        floatArrayOf(5f, 4f),
                                    ),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Fixed swatches for quick colour picks in the theme editor. */
private val THEME_SWATCHES = listOf(
    0xFF14101D, 0xFF2E2450, 0xFF7C5CFF, 0xFFECE7F5,
    0xFF000000, 0xFFFFFFFF, 0xFF4C7DF0, 0xFFFF6B9D,
).map { it.toInt() }

/** Keyboard panel is wide and short; crops are cut to roughly its shape. */
private const val BACKGROUND_CROP_ASPECT = 16f / 6f

/** Widest background worth storing; the panel is narrower than this. */
private const val MAX_BACKGROUND_WIDTH = 1920

private data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * The 16:6 crop window inside an image: the largest such rect, shrunk by
 * [zoom], centred plus [offsetX]/[offsetY] (-1..1, 0 = centre) of the
 * slack on each axis. Shared by the preview and the actual cut so what
 * is shown is exactly what gets saved.
 */
private fun backgroundCropRect(
    imageWidth: Int,
    imageHeight: Int,
    zoom: Float,
    offsetX: Float,
    offsetY: Float,
): CropRect {
    val baseWidth: Float
    val baseHeight: Float
    if (imageWidth.toFloat() / imageHeight > BACKGROUND_CROP_ASPECT) {
        baseHeight = imageHeight.toFloat()
        baseWidth = baseHeight * BACKGROUND_CROP_ASPECT
    } else {
        baseWidth = imageWidth.toFloat()
        baseHeight = baseWidth / BACKGROUND_CROP_ASPECT
    }
    val cropWidth = (baseWidth / zoom.coerceAtLeast(1f)).coerceAtLeast(1f)
    val cropHeight = (baseHeight / zoom.coerceAtLeast(1f)).coerceAtLeast(1f)
    val maxShiftX = (imageWidth - cropWidth) / 2f
    val maxShiftY = (imageHeight - cropHeight) / 2f
    val width = cropWidth.roundToInt().coerceIn(1, imageWidth)
    val height = cropHeight.roundToInt().coerceIn(1, imageHeight)
    val left = (imageWidth / 2f + offsetX.coerceIn(-1f, 1f) * maxShiftX - cropWidth / 2f)
        .roundToInt().coerceIn(0, imageWidth - width)
    val top = (imageHeight / 2f + offsetY.coerceIn(-1f, 1f) * maxShiftY - cropHeight / 2f)
        .roundToInt().coerceIn(0, imageHeight - height)
    return CropRect(left, top, width, height)
}

/** Cuts [rect] out of [bitmap] and encodes it as JPEG for storage. */
private fun cropBackgroundBitmap(bitmap: Bitmap, rect: CropRect): ByteArray {
    val cropped = Bitmap.createBitmap(bitmap, rect.left, rect.top, rect.width, rect.height)
    val scaled = if (cropped.width > MAX_BACKGROUND_WIDTH) {
        Bitmap.createScaledBitmap(
            cropped,
            MAX_BACKGROUND_WIDTH,
            (cropped.height * MAX_BACKGROUND_WIDTH.toFloat() / cropped.width)
                .roundToInt().coerceAtLeast(1),
            true,
        )
    } else {
        cropped
    }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
    return out.toByteArray()
}

/**
 * Decodes picked/stored image bytes at a bounded size, honouring EXIF
 * orientation so a portrait phone photo is not sideways in the editor
 * (the panel's own decode ignores EXIF, which is exactly why the crop
 * is baked into the saved pixels here).
 */
private fun decodeBackgroundBitmap(bytes: ByteArray, maxPixels: Int = 6_000_000): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while ((bounds.outWidth / (sample * 2)).toLong() *
        (bounds.outHeight / (sample * 2)) >= maxPixels
    ) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeByteArray(
        bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: return null
    return applyExifOrientation(bytes, decoded)
}

private fun applyExifOrientation(bytes: ByteArray, bitmap: Bitmap): Bitmap {
    val orientation = runCatching {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return bitmap
    }
    return runCatching {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }.getOrDefault(bitmap)
}

/**
 * Inline crop editor: 16:6 preview (drag to pan), zoom and position
 * sliders, confirm saves the cut-out via [onConfirm]. [onUseOriginal]
 * is only offered for a freshly picked image, not a re-crop.
 */
@Composable
private fun BackgroundCropEditor(
    bitmap: Bitmap,
    onConfirm: (ByteArray) -> Unit,
    onUseOriginal: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    // Explicit state objects: the drag gesture reads/writes them from a
    // pointerInput lambda that outlives individual recompositions.
    val zoomState = remember { mutableStateOf(1f) }
    val offsetXState = remember { mutableStateOf(0f) }
    val offsetYState = remember { mutableStateOf(0f) }
    val previewWidthState = remember { mutableStateOf(1) }
    var zoom by zoomState
    var offsetX by offsetXState
    var offsetY by offsetYState

    val rect = backgroundCropRect(bitmap.width, bitmap.height, zoom, offsetX, offsetY)
    val canShiftX = rect.width < bitmap.width
    val canShiftY = rect.height < bitmap.height

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("背景画像のトリミング", style = MaterialTheme.typography.bodyLarge)
        Text(
            "キーボードの横長（16:6）に切り抜きます。" +
                "プレビューをドラッグするか、スライダーで範囲を調整してください",
            style = MaterialTheme.typography.bodySmall,
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(BACKGROUND_CROP_ASPECT)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .onSizeChanged { previewWidthState.value = it.width.coerceAtLeast(1) }
                .pointerInput(bitmap) {
                    detectDragGestures { _, dragAmount ->
                        val current = backgroundCropRect(
                            bitmap.width, bitmap.height,
                            zoomState.value, offsetXState.value, offsetYState.value,
                        )
                        val maxShiftX = (bitmap.width - current.width) / 2f
                        val maxShiftY = (bitmap.height - current.height) / 2f
                        val previewWidth = previewWidthState.value.toFloat()
                        // Dragging the picture right moves the crop window
                        // left over it, like panning a photo.
                        if (maxShiftX > 0f) {
                            offsetXState.value = (
                                offsetXState.value -
                                    dragAmount.x / previewWidth * current.width / maxShiftX
                                ).coerceIn(-1f, 1f)
                        }
                        if (maxShiftY > 0f) {
                            val previewHeight = previewWidth / BACKGROUND_CROP_ASPECT
                            offsetYState.value = (
                                offsetYState.value -
                                    dragAmount.y / previewHeight * current.height / maxShiftY
                                ).coerceIn(-1f, 1f)
                        }
                    }
                },
        ) {
            drawImage(
                image = bitmap.asImageBitmap(),
                srcOffset = IntOffset(rect.left, rect.top),
                srcSize = IntSize(rect.width, rect.height),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )
        }

        Text(
            "拡大率  ${"%.1f".format(zoom)}倍",
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = zoom,
            onValueChange = { zoom = it },
            valueRange = 1f..3f,
        )
        Text("左右の位置", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = offsetX,
            onValueChange = { offsetX = it },
            valueRange = -1f..1f,
            enabled = canShiftX,
        )
        Text("上下の位置", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = offsetY,
            onValueChange = { offsetY = it },
            valueRange = -1f..1f,
            enabled = canShiftY,
        )
        if (!canShiftX && !canShiftY) {
            Text(
                "拡大すると位置を動かせるようになります",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Button(
            onClick = { onConfirm(cropBackgroundBitmap(bitmap, rect)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("この範囲で設定") }
        if (onUseOriginal != null) {
            OutlinedButton(
                onClick = onUseOriginal,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("トリミングせず全体を設定") }
        }
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("キャンセル") }
    }
}

/**
 * Somewhere to actually try the keyboard without leaving the app.
 *
 * A multi-line field on purpose: it is the only way to see what the Enter key does when the editor
 * has no action attached, which is exactly the case that is easy to get wrong.
 */
@Composable
private fun TestInputField() {
    var text by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("試し入力", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp),
                placeholder = { Text("ここで入力を試せます") },
                singleLine = false,
            )
        }
    }
}

@Composable
private fun InfoCard(title: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * The bundled dictionaries import in the background on first run, so this doubles as the way to
 * tell "not imported yet" from "imported and empty" without digging through logcat.
 */
private fun describeDictionaries(context: Context): String =
    // Baked into mozc.data at build time rather than imported at runtime, so there is no state to
    // report — either the engine loaded or it did not.
    if (MozcEngine.get(context) == null) "—"
    else "ニコニコ大百科×ピクシブ百科事典 / カタカナ語→英語 / Wikipedia 見出し"

private fun describeEngine(context: Context): String {
    val engine = MozcEngine.get(context)
        ?: return "読み込み失敗 — この ABI 用の libmozc.so がありません (scripts/build_mozc.sh を実行)"
    val version = engine.dataVersion.ifEmpty { "unknown" }
    return "オフライン動作中 / 辞書バージョン $version"
}
