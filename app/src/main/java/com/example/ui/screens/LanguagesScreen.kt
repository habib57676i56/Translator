package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.translation.LanguageCatalog
import com.example.translation.SupportedLanguage

@Composable
fun LanguagesScreen(
    downloadedPackCodes: Set<String>,
    downloadingPacks: Set<String>,
    onDownloadPack: (SupportedLanguage) -> Unit,
    onDeletePack: (SupportedLanguage) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "حزم اللغات الأوفلاين (${downloadedPackCodes.size} مثبّتة)",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "نزّل اللغات التي تحتاجها للترجمة بدون إنترنت وبخصوصية كاملة على جهازك، واحذفها في أي وقت لتوفير المساحة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onRefresh, modifier = Modifier.testTag("refresh_packs_button")) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                    }
                }
            }

            items(LanguageCatalog.languages, key = { it.code }) { lang ->
                val mlCode = lang.mlKitCode
                val isDownloaded = mlCode != null && mlCode in downloadedPackCodes
                val isDownloading = mlCode != null && mlCode in downloadingPacks

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isDownloaded) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                !lang.supportsOfflinePack -> Icons.Default.Public
                                isDownloaded -> Icons.Default.OfflinePin
                                else -> Icons.Default.CloudDone
                            },
                            contentDescription = null,
                            tint = when {
                                isDownloaded -> MaterialTheme.colorScheme.primary
                                !lang.supportsOfflinePack -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${lang.nameAr} • ${lang.nativeName}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when {
                                    !lang.supportsOfflinePack -> "يعمل عبر المحرك المجاني مفتوح المصدر (أونلاين)"
                                    isDownloaded -> "حزمة أوفلاين جاهزة على الجهاز"
                                    isDownloading -> "جاري تنزيل حزمة اللغة..."
                                    else -> "قابل للتنزيل للعمل بدون إنترنت (~30 MB)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        when {
                            !lang.supportsOfflinePack -> {
                                Text(
                                    text = "أونلاين",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            isDownloading -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp
                                )
                            }
                            isDownloaded -> {
                                TextButton(
                                    onClick = { onDeletePack(lang) },
                                    modifier = Modifier.testTag("delete_pack_${lang.code}")
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "حذف الحزمة",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("حذف", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            else -> {
                                FilledTonalButton(
                                    onClick = { onDownloadPack(lang) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("download_pack_${lang.code}")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("تنزيل")
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}
