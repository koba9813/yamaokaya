package win.haya.doko

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** バックアップ書き出し・読み込みの進行状態。 */
internal sealed interface BackupUiState {
    data object Hidden : BackupUiState
    data object Working : BackupUiState

    data class ExportDone(
        val fileName: String,
        val manifest: BackupManifest,
        /** 共有用コピーの URI。作成できなかった場合は null。 */
        val shareUri: Uri?
    ) : BackupUiState

    data class ConfirmImport(val source: Uri, val manifest: BackupManifest) : BackupUiState
    data object ImportDone : BackupUiState
    data class Error(val message: String) : BackupUiState
}

/**
 * 設定画面の「データの引き継ぎ」セクション。
 *
 * テーマ・フォント・通知などの設定を 1 つの ZIP ファイルへ書き出し／読み込みする。
 * サーバーは使わず、保存先は端末の保存先選択（SAF）で指定する。
 */
@Composable
internal fun BackupSection(
    currentSettings: AppSettings,
    onSettingsImported: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var state by remember { mutableStateOf<BackupUiState>(BackupUiState.Hidden) }
    var running by remember { mutableStateOf(false) }
    // 保存ダイアログに渡したファイル名を保持し、共有コピーにも同じ名前を使う
    var pendingExportFileName by remember { mutableStateOf("") }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            running = true
            state = BackupUiState.Working
            try {
                val fileName = pendingExportFileName.ifEmpty { BackupManager.suggestedFileName() }
                val manifest = BackupManager.export(context, uri, currentSettings)
                // 共有用コピーは失敗しても書き出し自体は成功として扱う
                val shareUri = runCatching {
                    BackupManager.prepareShareCopy(context, uri, fileName)
                }.getOrNull()
                state = BackupUiState.ExportDone(fileName, manifest, shareUri)
            } catch (e: CancellationException) {
                state = BackupUiState.Hidden
            } catch (e: Exception) {
                state = BackupUiState.Error(e.message ?: "バックアップの書き出しに失敗しました")
            } finally {
                running = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            running = true
            state = BackupUiState.Working
            try {
                state = BackupUiState.ConfirmImport(uri, BackupManager.readManifest(context, uri))
            } catch (e: CancellationException) {
                state = BackupUiState.Hidden
            } catch (e: Exception) {
                state = BackupUiState.Error(e.message ?: "バックアップファイルを読み込めませんでした")
            } finally {
                running = false
            }
        }
    }

    val startImport: (Uri) -> Unit = { uri ->
        coroutineScope.launch {
            running = true
            state = BackupUiState.Working
            try {
                val result = BackupManager.import(context, uri)
                val imported = result.importedSettings
                if (imported == null) {
                    state = BackupUiState.Error("バックアップに設定が含まれていません")
                } else {
                    onSettingsImported(imported)
                    state = BackupUiState.ImportDone
                }
            } catch (e: CancellationException) {
                state = BackupUiState.Hidden
            } catch (e: Exception) {
                state = BackupUiState.Error(e.message ?: "バックアップの読み込みに失敗しました")
            } finally {
                running = false
            }
        }
    }

    SectionTitle(title = "データの引き継ぎ")
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "現在の設定",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "テーマ: ${currentSettings.themeMode.displayName} / フォント: ${currentSettings.fontMode.displayName}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "テーマ・フォント・通知などの設定を 1 つのファイルに書き出せます。" +
                    "書き出したファイルは共有機能や SD カード、クラウドで別の端末へ移せます（サーバーは使いません）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        pendingExportFileName = BackupManager.suggestedFileName()
                        exportLauncher.launch(pendingExportFileName)
                    },
                    enabled = !running
                ) {
                    Icon(
                        imageVector = Icons.Filled.FileUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("書き出す")
                }
                OutlinedButton(
                    onClick = {
                        importLauncher.launch(arrayOf(BACKUP_MIME_TYPE, "application/octet-stream"))
                    },
                    enabled = !running
                ) {
                    Icon(
                        imageVector = Icons.Filled.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("読み込む")
                }
            }
        }
    }

    when (val current = state) {
        is BackupUiState.Working -> {
            AlertDialog(
                onDismissRequest = { },
                title = { Text("処理中") },
                text = {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Text("バックアップを処理しています…")
                    }
                },
                confirmButton = { }
            )
        }

        is BackupUiState.ExportDone -> {
            AlertDialog(
                onDismissRequest = { state = BackupUiState.Hidden },
                title = { Text("バックアップを書き出しました") },
                text = {
                    Column {
                        Text(
                            text = current.fileName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "設定を書き出しました。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (current.shareUri != null) {
                                "「共有」で他の端末へ送れます。"
                            } else {
                                "このファイルを SD カードやクラウド、メッセージアプリなどで別の端末へ移せます。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    val shareUri = current.shareUri
                    if (shareUri != null) {
                        Button(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = BACKUP_MIME_TYPE
                                    putExtra(Intent.EXTRA_STREAM, shareUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val launched = runCatching {
                                    context.startActivity(
                                        Intent.createChooser(intent, "バックアップを共有")
                                    )
                                }.isSuccess
                                if (!launched) {
                                    Toast.makeText(
                                        context,
                                        "共有できるアプリが見つかりませんでした",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                state = BackupUiState.Hidden
                            }
                        ) {
                            Text("共有")
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { state = BackupUiState.Hidden }) {
                        Text("閉じる")
                    }
                }
            )
        }

        is BackupUiState.ConfirmImport -> {
            AlertDialog(
                onDismissRequest = {
                    state = BackupUiState.Hidden
                },
                title = { Text("設定を読み込みますか？") },
                text = {
                    Column {
                        Text(
                            text = "作成日時: ${BackupManager.formatExportedAt(current.manifest)}" +
                                if (current.manifest.appVersion.isNotEmpty()) {
                                    "（${current.manifest.appVersion}）"
                                } else {
                                    ""
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "今のテーマ・フォント・通知設定は、バックアップの内容に置き換わります。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { startImport(current.source) }) {
                        Text("読み込む")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                                    state = BackupUiState.Hidden
                        }
                    ) {
                        Text("キャンセル")
                    }
                }
            )
        }

        BackupUiState.ImportDone -> {
            AlertDialog(
                onDismissRequest = { state = BackupUiState.Hidden },
                title = { Text("設定を読み込みました") },
                text = { Text("バックアップの設定を適用しました。") },
                confirmButton = {
                    TextButton(onClick = { state = BackupUiState.Hidden }) {
                        Text("OK")
                    }
                }
            )
        }

        is BackupUiState.Error -> {
            AlertDialog(
                onDismissRequest = { state = BackupUiState.Hidden },
                title = { Text("エラー") },
                text = { Text(current.message) },
                confirmButton = {
                    TextButton(onClick = { state = BackupUiState.Hidden }) {
                        Text("OK")
                    }
                }
            )
        }

        BackupUiState.Hidden -> { }
    }
}
