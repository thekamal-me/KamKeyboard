package com.kam.keyboard.ext.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.kam.keyboard.ext.ai.AiConfig
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.R
import helium314.keyboard.settings.SearchSettingsScreen

@Composable
fun KamAiSettingsScreen(
    onClickBack: () -> Unit
) {
    val ctx = LocalContext.current
    var provider by remember { mutableStateOf(AiConfig.getProvider(ctx)) }
    var apiKey by remember { mutableStateOf(AiConfig.getApiKey(ctx)) }
    var modelName by remember { mutableStateOf(AiConfig.getModel(ctx)) }
    var baseUrl by remember { mutableStateOf(AiConfig.getOpenAiBaseUrl(ctx)) }
    var showKey by remember { mutableStateOf(false) }

    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.kam_ai_settings_title),
        settings = emptyList()
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "BYOK Provider (Bring Your Own Key)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Your personal API key is encrypted with Android Keystore (AES-256-GCM) and stays strictly on your device. When no key is saved or Incognito mode is active, AI is completely disabled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilterChip(
                                selected = provider == AiConfig.PROVIDER_GEMINI,
                                onClick = {
                                    provider = AiConfig.PROVIDER_GEMINI
                                    if (modelName.isBlank() || modelName == "gpt-4o-mini") {
                                        modelName = "gemini-2.5-flash"
                                    }
                                },
                                label = { Text("Google Gemini") }
                            )
                            FilterChip(
                                selected = provider == AiConfig.PROVIDER_OPENAI,
                                onClick = {
                                    provider = AiConfig.PROVIDER_OPENAI
                                    if (modelName.isBlank() || modelName.startsWith("gemini")) {
                                        modelName = "gpt-4o-mini"
                                    }
                                },
                                label = { Text("OpenAI / OpenRouter / Groq") }
                            )
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("Personal API Key") },
                            placeholder = {
                                Text(if (provider == AiConfig.PROVIDER_GEMINI) "Enter Gemini API key" else "Enter Bearer API key")
                            },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showKey = !showKey }) {
                                    Text(if (showKey) "Hide" else "Show")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it },
                            label = { Text("Model Name") },
                            placeholder = {
                                Text(if (provider == AiConfig.PROVIDER_GEMINI) "gemini-2.5-flash" else "gpt-4o-mini")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (provider == AiConfig.PROVIDER_OPENAI) {
                            OutlinedTextField(
                                value = baseUrl,
                                onValueChange = { baseUrl = it },
                                label = { Text("HTTPS Base URL") },
                                placeholder = { Text("https://api.openai.com/v1") },
                                supportingText = {
                                    Text("Supports OpenAI, https://openrouter.ai/api/v1, or https://api.groq.com/openai/v1")
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (provider == AiConfig.PROVIDER_OPENAI &&
                                        baseUrl.isNotBlank() &&
                                        !baseUrl.trim().startsWith("https://")
                                    ) {
                                        Toast.makeText(ctx, "Base URL must start with https://", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    AiConfig.setProvider(ctx, provider)
                                    AiConfig.setApiKey(ctx, apiKey)
                                    AiConfig.setModel(ctx, modelName)
                                    if (provider == AiConfig.PROVIDER_OPENAI) {
                                        AiConfig.setOpenAiBaseUrl(ctx, baseUrl)
                                    }
                                    runCatching { KeyboardSwitcher.getInstance().setThemeNeedsReload() }
                                    Toast.makeText(ctx, "AI Editor settings saved", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Settings")
                            }

                            if (apiKey.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        apiKey = ""
                                        AiConfig.setApiKey(ctx, "")
                                        runCatching { KeyboardSwitcher.getInstance().setThemeNeedsReload() }
                                        Toast.makeText(ctx, "API key cleared (AI disabled)", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("Clear Key")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
