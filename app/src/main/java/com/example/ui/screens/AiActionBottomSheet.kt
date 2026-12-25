package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AiLanguage
import com.example.model.AiLengthChange
import com.example.model.AiTone
import com.example.model.AiWritingAction

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiActionBottomSheet(
    hasComposerText: Boolean,
    hasIncomingMessage: Boolean,
    onSelectAction: (AiWritingAction) -> Unit,
    onDismiss: () -> Unit,
    isNewChat: Boolean = false
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var expandTone by remember { mutableStateOf(true) }
    var expandLength by remember { mutableStateOf(true) }
    var expandTranslate by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.room_ai_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = if (isNewChat) {
                    stringResource(R.string.new_chat_ai_sheet_subtitle)
                } else {
                    stringResource(R.string.room_ai_sheet_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(2.dp))

            if (isNewChat) {
                // Buat dari poin (Chat Baru)
                AiOptionCard(
                    icon = Icons.Filled.AutoAwesome,
                    title = "Buat dari poin",
                    subtitle = "Ubah catatan/poin singkat di kolom ketik menjadi pesan siap kirim",
                    enabled = hasComposerText,
                    testTag = "ai_action_from_points",
                    onClick = { onSelectAction(AiWritingAction.GenerateFromPoints) }
                )
            } else {
                // 1. Buat balasan (Ruang Chat)
                AiOptionCard(
                    icon = Icons.Filled.Reply,
                    title = "Buat balasan",
                    subtitle = if (hasComposerText) {
                        "Gunakan pesan terakhir dan poin di kolom ketik"
                    } else {
                        "Susun draf balasan sopan dari pesan terakhir"
                    },
                    enabled = hasIncomingMessage,
                    testTag = "ai_action_generate_reply",
                    onClick = { onSelectAction(AiWritingAction.GenerateReply) }
                )

                // Opsi tambahan bila ada poin di kolom ketik
                if (hasComposerText) {
                    AiOptionCard(
                        icon = Icons.Filled.AutoAwesome,
                        title = "Buat dari poin",
                        subtitle = "Ubah catatan/poin singkat menjadi pesan siap kirim",
                        enabled = true,
                        testTag = "ai_action_from_points",
                        onClick = { onSelectAction(AiWritingAction.GenerateFromPoints) }
                    )
                }
            }

            // 2. Rapikan
            AiOptionCard(
                icon = Icons.Filled.CheckCircleOutline,
                title = "Rapikan",
                subtitle = "Perbaiki ejaan, tanda baca, dan susunan kalimat",
                enabled = hasComposerText,
                testTag = "ai_action_proofread",
                onClick = { onSelectAction(AiWritingAction.Proofread) }
            )

            // 3. Sempurnakan
            AiOptionCard(
                icon = Icons.Filled.AutoAwesome,
                title = "Sempurnakan",
                subtitle = "Buat kalimat lebih jelas dan enak dibaca",
                enabled = hasComposerText,
                testTag = "ai_action_improve",
                onClick = { onSelectAction(AiWritingAction.Improve) }
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(vertical = 2.dp)
            )

            // 4. Ubah nada
            ExpandableOptionHeader(
                icon = Icons.Filled.Tune,
                title = "Ubah nada",
                expanded = expandTone,
                enabled = hasComposerText,
                onToggle = { expandTone = !expandTone }
            )
            if (expandTone) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AiTone.entries.forEach { tone ->
                        FilterChip(
                            selected = false,
                            enabled = hasComposerText,
                            onClick = { onSelectAction(AiWritingAction.ChangeTone(tone)) },
                            label = { Text(tone.label) },
                            modifier = Modifier.testTag("ai_tone_${tone.name.lowercase()}")
                        )
                    }
                }
            }

            // 5. Ubah panjang
            ExpandableOptionHeader(
                icon = Icons.Filled.ShortText,
                title = "Ubah panjang",
                expanded = expandLength,
                enabled = hasComposerText,
                onToggle = { expandLength = !expandLength }
            )
            if (expandLength) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AiLengthChange.entries.forEach { length ->
                        FilterChip(
                            selected = false,
                            enabled = hasComposerText,
                            onClick = { onSelectAction(AiWritingAction.ChangeLength(length)) },
                            label = { Text(length.label) },
                            modifier = Modifier.testTag("ai_length_${length.name.lowercase()}")
                        )
                    }
                }
            }

            // 6. Terjemahkan
            ExpandableOptionHeader(
                icon = Icons.Filled.Translate,
                title = "Terjemahkan",
                expanded = expandTranslate,
                enabled = hasComposerText,
                onToggle = { expandTranslate = !expandTranslate }
            )
            if (expandTranslate) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AiLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = false,
                            enabled = hasComposerText,
                            onClick = { onSelectAction(AiWritingAction.Translate(lang)) },
                            label = { Text(lang.label) },
                            modifier = Modifier.testTag("ai_lang_${lang.name.lowercase()}")
                        )
                    }
                }
            }

            if (!hasComposerText) {
                Text(
                    text = "Tip: Ketik draf singkat di kolom ketik untuk mengaktifkan Rapikan, Sempurnakan, Ubah nada, Ubah panjang, dan Terjemahkan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun AiOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
        },
        border = BorderStroke(
            1.dp,
            if (enabled) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                },
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                    }
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    }
                )
            }
        }
    }
}

@Composable
private fun ExpandableOptionHeader(
    icon: ImageVector,
    title: String,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
            },
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
