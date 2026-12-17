package com.robinworld.runtracker.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

data class DataBackupCallbacks(
    val onExportBackupClick: () -> Unit = {},
    val onRestoreBackupClick: () -> Unit = {},
    val onConfirmRestore: () -> Unit = {},
    val onDismissRestoreConfirm: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
    val onDismissError: () -> Unit = {},
)

@Composable
fun DataBackupRoute(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DataBackupViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportFullBackup { context.contentResolver.openOutputStream(uri) }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
        }
    }

    DataBackupScreen(
        uiState = uiState,
        showRestoreConfirmDialog = pendingRestoreUri != null,
        callbacks = DataBackupCallbacks(
            onExportBackupClick = {
                exportBackupLauncher.launch(viewModel.suggestedBackupFilename())
            },
            onRestoreBackupClick = {
                openBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            },
            onConfirmRestore = {
                val uri = pendingRestoreUri
                pendingRestoreUri = null
                if (uri != null) {
                    viewModel.restoreFullBackup { context.contentResolver.openInputStream(uri) }
                }
            },
            onDismissRestoreConfirm = { pendingRestoreUri = null },
            onDismissStatus = viewModel::clearStatus,
            onDismissError = viewModel::clearError,
        ),
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataBackupScreen(
    uiState: DataBackupUiState,
    showRestoreConfirmDialog: Boolean = false,
    callbacks: DataBackupCallbacks,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            callbacks.onDismissStatus()
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            callbacks.onDismissError()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_data_backup"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Data & Backup") },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("data_backup_back_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("data_backup_summary_card"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Local Library Summary",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        SummaryStatCell(
                            label = "Runs",
                            value = uiState.summary.runCount.toString(),
                            testTag = "data_backup_runs_count",
                            modifier = Modifier.weight(1f),
                        )
                        SummaryStatCell(
                            label = "Trackpoints",
                            value = uiState.summary.trackPointCount.toString(),
                            testTag = "data_backup_points_count",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        SummaryStatCell(
                            label = "Shoes",
                            value = uiState.summary.shoeCount.toString(),
                            testTag = "data_backup_shoes_count",
                            modifier = Modifier.weight(1f),
                        )
                        SummaryStatCell(
                            label = "Personal Records",
                            value = uiState.summary.personalRecordCount.toString(),
                            testTag = "data_backup_prs_count",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Full Archive Backup (ZIP)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Export all runs, GPS trackpoints, splits, shoes, personal records, and settings into a portable ZIP archive.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = callbacks.onExportBackupClick,
                        enabled = !uiState.isWorking,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("data_backup_export_btn"),
                    ) {
                        if (uiState.activeAction == BackupAction.EXPORT_ZIP) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Exporting...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Export Full Backup (ZIP)")
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Restore From Archive (ZIP)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Restore a previously exported RunTracker ZIP backup. Existing data stays intact if validation fails.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = callbacks.onRestoreBackupClick,
                        enabled = !uiState.isWorking,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("data_backup_restore_btn"),
                    ) {
                        if (uiState.activeAction == BackupAction.RESTORE_ZIP) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Restoring...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Restore Backup (ZIP)")
                        }
                    }
                }
            }
        }
    }

    if (showRestoreConfirmDialog) {
        AlertDialog(
            onDismissRequest = callbacks.onDismissRestoreConfirm,
            modifier = Modifier.testTag("data_backup_restore_confirm_dialog"),
            title = { Text("Restore Full Backup?") },
            text = {
                Text(
                    text = "This will replace all current local runs, shoes, PRs, and settings. Invalid backups are rejected before any existing data is modified.",
                )
            },
            confirmButton = {
                Button(
                    onClick = callbacks.onConfirmRestore,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("data_backup_restore_confirm_btn"),
                ) {
                    Text("Replace & Restore")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = callbacks.onDismissRestoreConfirm,
                    modifier = Modifier.testTag("data_backup_restore_cancel_btn"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SummaryStatCell(
    label: String,
    value: String,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag(testTag),
        )
    }
}
