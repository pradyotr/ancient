package com.pradyot.ancient.viewer

import android.app.Activity
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pradyot.ancient.core.Format
import com.pradyot.ancient.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The record button in the viewer's top bar. While recording it shows the elapsed time and ends the clip. */
@Composable
fun ClipButton(recorder: ClipRecorder, fileName: () -> String) {
    val view = LocalView.current
    val context = LocalContext.current
    when (recorder.state) {
        ClipRecorder.State.IDLE -> Box(
            Modifier.size(38.dp).clip(CircleShape).background(Color(0xB81C1C22)).clickable {
                val window = (view.context as? Activity)?.window ?: return@clickable
                recorder.start(window, ClipRecorder.clipsDir(context), fileName())
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.FiberManualRecord, "Clip", tint = Color(0xFFFF5252)) }

        ClipRecorder.State.FINISHING -> Box(
            Modifier.size(38.dp).clip(CircleShape).background(Color(0xB81C1C22)),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp) }

        ClipRecorder.State.RECORDING -> {
            var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
            LaunchedEffect(recorder.startedAt) {
                while (true) {
                    now = android.os.SystemClock.elapsedRealtime()
                    delay(500)
                }
            }
            Row(
                Modifier.height(38.dp).clip(RoundedCornerShape(50)).background(Color(0xD9E53935))
                    .clickable { recorder.stop() }.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Stop, null, Modifier.size(16.dp), tint = Color.White)
                Text(Format.clock((now - recorder.startedAt) / 1000.0), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("End clip", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    }
}

/** Plays a finished clip and offers to save or share it. The file is deleted when this closes. */
@Composable
fun ClipDialog(file: File, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f), shape = RoundedCornerShape(16.dp), color = Color(0xFF1C1C22)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Clip", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(file.path)
                            setOnPreparedListener { it.isLooping = true; start() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(10.dp)),
                    onRelease = { it.stopPlayback() },
                )
                message?.let { Text(it, color = Palette.secondary, fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            saving = true
                            scope.launch {
                                val err = withContext(Dispatchers.IO) { ClipRecorder.saveToMovies(context, file) }
                                saving = false
                                saved = err == null
                                message = err ?: "Saved to Movies/Ancient."
                            }
                        },
                        enabled = !saving && !saved,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Download, null, Modifier.size(18.dp))
                        Text(if (saved) "  Saved" else "  Save")
                    }
                    OutlinedButton(onClick = { ClipRecorder.share(context, file) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                        Text("  Share")
                    }
                }
                TextButton(onClick = close, modifier = Modifier.align(Alignment.End)) { Text("Close") }
            }
        }
    }
}

/** Shows a recorder error. */
@Composable
fun ClipErrorDialog(message: String, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(onClick = close) { Text("OK") } },
        title = { Text("Clip") },
        text = { Text(message) },
    )
}
