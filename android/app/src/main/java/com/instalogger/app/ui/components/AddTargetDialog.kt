package com.instalogger.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.instalogger.app.R
import com.instalogger.app.engine.InstagramEngine
import com.instalogger.app.ui.theme.ShapeTokens
import com.instalogger.app.ui.theme.StatusRed

@Composable
fun AddTargetDialog(
    isVerifying: Boolean = false,
    errorMessage: String? = null,
    onClearError: () -> Unit = {},
    onDismiss: () -> Unit,
    onConfirm: (username: String, turbo: Boolean) -> Unit
) {
    var username by remember { mutableStateOf("") }
    var turbo by remember { mutableStateOf(false) }

    val cleaned = username.trim().trimStart('@')
    val syntaxInvalid = cleaned.isNotEmpty() && !InstagramEngine.isValidInstagramUsername(cleaned)

    val dialogShape = ShapeTokens.LargeShape

    AlertDialog(
        onDismissRequest = { if (!isVerifying) onDismiss() },
        title = {
            Text(
                text = stringResource(R.string.dialog_add_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = username,
                    onValueChange = {
                        username = it
                        if (errorMessage != null) onClearError()
                    },
                    enabled = !isVerifying,
                    isError = syntaxInvalid || !errorMessage.isNullOrBlank(),
                    label = { Text(stringResource(R.string.dialog_username_label)) },
                    placeholder = { Text(stringResource(R.string.dialog_username_hint)) },
                    singleLine = true,
                    supportingText = if (syntaxInvalid) {
                        { Text(stringResource(R.string.error_invalid_username)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = ShapeTokens.MediumShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )

                AnimatedVisibility(visible = !errorMessage.isNullOrBlank()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = ShapeTokens.MediumShape,
                        color = StatusRed.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.42f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = StatusRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusRed,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                val turboPodShape = ShapeTokens.MediumShape
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(turboPodShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(ShapeTokens.BorderSubtle, MaterialTheme.colorScheme.outlineVariant, turboPodShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.dialog_turbo_label),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.dialog_turbo_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Switch(
                        checked = turbo,
                        enabled = !isVerifying,
                        onCheckedChange = { turbo = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (cleaned.isNotBlank() && !syntaxInvalid && !isVerifying) {
                        onConfirm(cleaned, turbo)
                    }
                },
                enabled = cleaned.isNotBlank() && !syntaxInvalid && !isVerifying,
                shape = ShapeTokens.SmallShape
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.dialog_verifying_profile))
                } else {
                    Text(stringResource(R.string.dialog_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isVerifying,
                shape = ShapeTokens.SmallShape
            ) {
                Text(stringResource(R.string.dialog_cancel))
            }
        },
        shape = dialogShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
    )
}
