package com.pradyot.ancient.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.imageLoader
import com.pradyot.ancient.BuildConfigInfo
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.core.SteamID
import com.pradyot.ancient.data.Api
import com.pradyot.ancient.data.AppSettings
import com.pradyot.ancient.data.DiskCache
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.data.VoicePlayer
import com.pradyot.ancient.data.userMessage
import kotlinx.coroutines.launch

/** First-run screen: backend address, token and your Friend ID. */
@Composable
fun SetupScreen() {
    var server by remember { mutableStateOf(AppSettings.serverURL) }
    var token by remember { mutableStateOf(AppSettings.token) }
    var friendID by remember { mutableStateOf(if (AppSettings.accountID > 0) "${AppSettings.accountID}" else "") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Ancient", fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("Your Dota 2 profile, matches, heroes and replays.", color = Palette.secondary)
            ConnectionFields(server, { server = it }, token, { token = it }, friendID, { friendID = it })
            error?.let { Text(it, color = Palette.loss) }
            Button(
                onClick = {
                    error = null
                    val id = SteamID.accountID(friendID)
                    if (id == null) {
                        error = "That doesn't look like a Friend ID. It's the number on your Dota profile card."
                        return@Button
                    }
                    checking = true
                    scope.launch {
                        val old = AppSettings.serverURL to AppSettings.token
                        AppSettings.setConnection(server.trim(), token.trim())
                        try {
                            Api.health()
                            Api.player(id)
                            AppSettings.setAccount(id)
                        } catch (e: Exception) {
                            AppSettings.setConnection(old.first, old.second)
                            error = e.userMessage()
                        }
                        checking = false
                    }
                },
                enabled = !checking && server.isNotBlank() && token.isNotBlank() && friendID.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text("Connect")
            }
            Text(
                "In Dota, turn on Settings → Social → Expose Public Match Data, or OpenDota can't see your matches.",
                fontSize = 13.sp, color = Palette.secondary,
            )
        }
    }
}

@Composable
fun ConnectionFields(
    server: String, onServer: (String) -> Unit,
    token: String, onToken: (String) -> Unit,
    friendID: String, onFriendID: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Server", fontSize = 13.sp, color = Palette.secondary)
        OutlinedTextField(
            server, onServer, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("https://your-server") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        OutlinedTextField(
            token, onToken, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        Text("Your account", fontSize = 13.sp, color = Palette.secondary)
        OutlinedTextField(
            friendID, onFriendID, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Friend ID") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    var server by remember { mutableStateOf(AppSettings.serverURL) }
    var token by remember { mutableStateOf(AppSettings.token) }
    var friendID by remember { mutableStateOf("${AppSettings.accountID}") }
    var message by remember { mutableStateOf<String?>(null) }
    var cacheSize by remember { mutableLongStateOf(0L) }
    var imageCacheSize by remember { mutableLongStateOf(0L) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refreshSizes() {
        cacheSize = DiskCache.size()
        imageCacheSize = context.imageLoader.diskCache?.size ?: 0
    }
    LaunchedEffect(Unit) { refreshSizes() }

    Column(Modifier.fillMaxSize()) {
        ScreenTop("Settings", null)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionFields(server, { server = it }, token, { token = it }, friendID, { friendID = it })
            OutlinedButton(onClick = {
                val id = SteamID.accountID(friendID)
                if (id == null) {
                    message = "Invalid Friend ID"
                    return@OutlinedButton
                }
                AppSettings.setConnection(server.trim(), token.trim())
                AppSettings.setAccount(id)
                scope.launch {
                    message = try {
                        Api.health(); Api.player(id); "Connected."
                    } catch (e: Exception) {
                        e.userMessage()
                    }
                }
            }) { Text("Save and test connection") }
            message?.let { Text(it, fontSize = 14.sp, color = Palette.secondary) }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("Storage", fontSize = 13.sp, color = Palette.secondary)
            Labeled("Saved replays", Format.bytes(ReplayStore.totalSize))
            Labeled("Saved voice lines", Format.bytes(VoicePlayer.storageSize))
            Labeled("Data cache", Format.bytes(cacheSize))
            Labeled("Image cache", Format.bytes(imageCacheSize))
            TextButton(onClick = {
                context.imageLoader.diskCache?.clear()
                context.imageLoader.memoryCache?.clear()
                DiskCache.clear()
                refreshSizes()
                scope.launch { GameData.load(force = true) }
            }) { Text("Clear image and data cache") }
            TextButton(onClick = {
                if (confirmDelete) { ReplayStore.deleteAll(); confirmDelete = false } else confirmDelete = true
            }) {
                Text(if (confirmDelete) "Tap again to delete all saved replays" else "Delete all saved replays", color = Palette.loss)
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("About", fontSize = 13.sp, color = Palette.secondary)
            Labeled("Version", BuildConfigInfo.versionName(context))
            Text(
                "Data from OpenDota. Voice lines from the Dota 2 wiki. Dota 2 is a trademark of Valve.",
                fontSize = 12.sp, color = Palette.secondary,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun Labeled(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Text(value, color = Palette.secondary)
    }
}
