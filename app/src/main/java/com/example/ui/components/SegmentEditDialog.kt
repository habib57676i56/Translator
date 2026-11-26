package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.DubSegment
import com.example.data.SpeakerGender

@Composable
fun SegmentEditDialog(
    segment: DubSegment,
    onDismiss: () -> Unit,
    onSave: (DubSegment) -> Unit
) {
    var translated by remember(segment) { mutableStateOf(segment.translatedText) }
    var speakerName by remember(segment) { mutableStateOf(segment.speakerName) }
    var gender by remember(segment) { mutableStateOf(segment.speakerGender) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل المقطع #${segment.id}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (segment.originalText.isNotBlank()) {
                    Text(
                        text = "النص الأصلي: ${segment.originalText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = translated,
                    onValueChange = { translated = it },
                    label = { Text("نص الدبلجة والترجمة") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().testTag("edit_segment_input")
                )
                OutlinedTextField(
                    value = speakerName,
                    onValueChange = { speakerName = it },
                    label = { Text("اسم المتحدث") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SpeakerGender.entries.forEach { g ->
                        FilterChip(
                            selected = gender == g,
                            onClick = { gender = g },
                            label = { Text(g.labelAr) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        segment.copy(
                            translatedText = translated.trim(),
                            speakerName = speakerName.trim().ifBlank { "الراوي" },
                            speakerGender = gender
                        )
                    )
                },
                modifier = Modifier.testTag("save_segment_button")
            ) {
                Text("حفظ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}

@Composable
fun ScriptInputDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var scriptText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("لصق أو كتابة نص الدبلجة") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "اكتب أو الصق الجمل (كل جملة في سطر). إذا كان النص بلغة أجنبية سيقوم التطبيق بترجمته تلقائياً مجاناً ثم دبلجته بصوت احترافي على الفيديو!",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = scriptText,
                    onValueChange = { scriptText = it },
                    label = { Text("نص الفيديو أو الترجمة") },
                    placeholder = { Text("اكتب أو الصق الجمل هنا...") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth().testTag("script_paste_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(scriptText) },
                enabled = scriptText.isNotBlank(),
                modifier = Modifier.testTag("script_dub_confirm_button")
            ) {
                Text("ترجمة ودبلجة الآن")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}
