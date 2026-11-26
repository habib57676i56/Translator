package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.data.formatTimeMs

@Composable
fun SegmentEditDialog(
    segment: DubSegment,
    onDismiss: () -> Unit,
    onPreview: (DubSegment) -> Unit,
    onSave: (DubSegment) -> Unit
) {
    var translatedText by remember(segment) { mutableStateOf(segment.translatedText) }
    var speakerGender by remember(segment) { mutableStateOf(segment.speakerGender) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "تعديل المقطع (${formatTimeMs(segment.startMs)} - ${formatTimeMs(segment.endMs)})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (segment.originalText.isNotBlank()) {
                    Text(
                        text = "النص الأصلي: ${segment.originalText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = translatedText,
                    onValueChange = { translatedText = it },
                    label = { Text("نص الدبلجة والترجمة") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_segment_text_field")
                )

                Text(
                    text = "نبرة صوت المتحدث",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = speakerGender == "male",
                        onClick = { speakerGender = "male" },
                        label = { Text("صوت رجالي") }
                    )
                    FilterChip(
                        selected = speakerGender == "female",
                        onClick = { speakerGender = "female" },
                        label = { Text("صوت نسائي") }
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                OutlinedButton(
                    onClick = {
                        onPreview(
                            segment.copy(
                                translatedText = translatedText,
                                speakerGender = speakerGender
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("معاينة النطق الآن")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        segment.copy(
                            translatedText = translatedText.trim(),
                            speakerGender = speakerGender
                        )
                    )
                },
                modifier = Modifier.testTag("save_segment_edit_button")
            ) {
                Text("حفظ التعديل")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}
