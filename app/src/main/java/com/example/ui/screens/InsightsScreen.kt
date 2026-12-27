package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.QuestionInsightLogEntity
import com.example.model.EditedDraftStat
import com.example.model.InsightsSummary
import com.example.model.TopQuestionStat
import com.example.model.UnusedOptionStat
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class InsightsTab(val index: Int, val tag: String) {
    TOP_QUESTIONS(0, "insights_tab_top_questions"),
    UNCATEGORIZED(1, "insights_tab_uncategorized"),
    EDITED_DRAFTS(2, "insights_tab_edited_drafts"),
    UNUSED_OPTIONS(3, "insights_tab_unused_options")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InsightsScreen(
    devLogEnabled: Boolean,
    logs: List<QuestionInsightLogEntity>,
    summary: InsightsSummary,
    onBack: () -> Unit,
    onToggleDevLog: (Boolean) -> Unit,
    onBuildCsv: () -> String,
    onClearAllInsights: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    isImportingHistory: Boolean = false,
    onImportHistory: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val csvEmptyMessage = stringResource(R.string.insights_export_empty)
    val csvFailedMessage = stringResource(R.string.insights_export_failed)

    val createCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val csvContent = onBuildCsv()
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(csvContent.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Output stream null")
        }.onSuccess {
            onShowMessage(context.getString(R.string.insights_export_success, logs.size))
        }.onFailure {
            onShowMessage(csvFailedMessage)
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.insights_clear_confirm_title)) },
            text = { Text(stringResource(R.string.insights_clear_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearAllInsights()
                    },
                    modifier = Modifier.testTag("insights_confirm_clear_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_clear_all),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        // Top bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("insights_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.insights_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.insights_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .testTag("insights_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Toggle card + export/clear controls
            item {
                SectionCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleDevLog(!devLogEnabled) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.settings_dev_log_title),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = if (devLogEnabled) {
                                    stringResource(R.string.insights_toggle_on_note)
                                } else {
                                    stringResource(R.string.insights_toggle_off_note)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = devLogEnabled,
                            onCheckedChange = onToggleDevLog,
                            modifier = Modifier.testTag("insights_dev_log_switch")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

                    // Summary metrics strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        InsightStatChip(
                            label = stringResource(R.string.insights_stat_total),
                            value = summary.totalLogs.toString(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("insights_stat_total")
                        )
                        InsightStatChip(
                            label = stringResource(R.string.insights_stat_uncategorized),
                            value = summary.uncategorizedCount.toString(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("insights_stat_uncategorized")
                        )
                        InsightStatChip(
                            label = stringResource(R.string.insights_stat_edited),
                            value = summary.editedDraftCount.toString(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("insights_stat_edited")
                        )
                    }

                    // Impor riwayat chat lama tersimpan
                    OutlinedButton(
                        onClick = onImportHistory,
                        enabled = !isImportingHistory,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("insights_import_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isImportingHistory) {
                                stringResource(R.string.insights_importing_history)
                            } else {
                                stringResource(R.string.insights_import_history)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Export CSV & Clear All buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (logs.isEmpty()) {
                                    onShowMessage(csvEmptyMessage)
                                } else {
                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                    createCsvLauncher.launch("wawasan_pertanyaan_$stamp.csv")
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("insights_export_csv_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.insights_export_csv),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            enabled = logs.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("insights_clear_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = null,
                                tint = if (logs.isNotEmpty()) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.insights_clear_all),
                                color = if (logs.isNotEmpty()) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 4 category tabs
            item {
                val tabs = listOf(
                    InsightsTab.TOP_QUESTIONS to stringResource(R.string.insights_tab_top_questions),
                    InsightsTab.UNCATEGORIZED to stringResource(R.string.insights_tab_uncategorized),
                    InsightsTab.EDITED_DRAFTS to stringResource(R.string.insights_tab_edited_drafts),
                    InsightsTab.UNUSED_OPTIONS to stringResource(R.string.insights_tab_unused_options)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tabs.forEach { (tab, label) ->
                        val selected = selectedTabIndex == tab.index
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .heightIn(min = 48.dp)
                                .clickable { selectedTabIndex = tab.index }
                                .testTag(tab.tag)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Active tab content
            when (selectedTabIndex) {
                InsightsTab.TOP_QUESTIONS.index -> {
                    if (summary.topQuestions.isEmpty()) {
                        item {
                            InsightsEmptyCard(
                                icon = Icons.Filled.Insights,
                                text = stringResource(R.string.insights_empty_logs)
                            )
                        }
                    } else {
                        items(summary.topQuestions) { item ->
                            TopQuestionCard(item = item)
                        }
                    }
                }

                InsightsTab.UNCATEGORIZED.index -> {
                    if (summary.uncategorizedLogs.isEmpty()) {
                        item {
                            InsightsEmptyCard(
                                icon = Icons.Filled.HelpOutline,
                                text = if (logs.isEmpty()) {
                                    stringResource(R.string.insights_empty_logs)
                                } else {
                                    stringResource(R.string.insights_empty_uncategorized)
                                }
                            )
                        }
                    } else {
                        items(summary.uncategorizedLogs, key = { it.id }) { log ->
                            UncategorizedLogCard(log = log)
                        }
                    }
                }

                InsightsTab.EDITED_DRAFTS.index -> {
                    if (summary.mostEditedDrafts.isEmpty()) {
                        item {
                            InsightsEmptyCard(
                                icon = Icons.Filled.EditNote,
                                text = if (logs.isEmpty()) {
                                    stringResource(R.string.insights_empty_logs)
                                } else {
                                    stringResource(R.string.insights_empty_edited)
                                }
                            )
                        }
                    } else {
                        items(summary.mostEditedDrafts) { item ->
                            EditedDraftCard(item = item)
                        }
                    }
                }

                InsightsTab.UNUSED_OPTIONS.index -> {
                    if (summary.unusedOptions.isEmpty()) {
                        item {
                            InsightsEmptyCard(
                                icon = Icons.Filled.ListAlt,
                                text = stringResource(R.string.insights_empty_unused)
                            )
                        }
                    } else {
                        items(summary.unusedOptions) { item ->
                            UnusedOptionCard(item = item)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun InsightStatChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TopQuestionCard(item: TopQuestionStat) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = item.questionText,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            StatusPill(
                text = "${item.count}x",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        StatusPill(
            text = item.category,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
private fun UncategorizedLogCard(log: QuestionInsightLogEntity) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill(
                text = log.dateText,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StatusPill(
                text = listOfNotNull(
                    log.profileName.takeIf { it.isNotBlank() },
                    log.statusName.takeIf { it.isNotBlank() },
                    log.draftSource.takeIf { it.isNotBlank() && it == com.example.data.QuestionInsightRepository.DRAFT_SOURCE_HISTORY }
                ).joinToString(" · ").ifEmpty { "-" },
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
        Text(
            text = log.questionText.ifBlank { "(Tanpa teks pertanyaan)" },
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = if (log.finalText.isNotBlank()) {
                "Balasan akhir: ${log.finalText}"
            } else {
                "Belum ada balasan di riwayat"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EditedDraftCard(item: EditedDraftStat) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = listOfNotNull(
                    item.draftSource.takeIf { it.isNotBlank() },
                    item.profileName.takeIf { it.isNotBlank() },
                    item.statusName.takeIf { it.isNotBlank() }
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                text = "Diedit ${item.editCount}x",
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            )
        }
        Text(
            text = "Draf awal: ${item.initialDraft}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "Teks akhir terbaru: ${item.latestFinalText}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnusedOptionCard(item: UnusedOptionStat) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = buildString {
                    append(item.profileName)
                    if (!item.branchLabel.isNullOrBlank()) {
                        append(" · Jalur: ${item.branchLabel}")
                    }
                },
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary
            )
            StatusPill(
                text = "Langkah ${item.questionNumber}",
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = item.questionText,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item.unusedOptions.forEach { opt ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Text(
                        text = opt,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InsightsEmptyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String
) {
    SectionCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
