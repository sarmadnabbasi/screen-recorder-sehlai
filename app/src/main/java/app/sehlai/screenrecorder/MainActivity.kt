package app.sehlai.screenrecorder

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SceneScreen() } }
    }
}

private val labels = mapOf(
    AudioSource.NONE to "No audio",
    AudioSource.MIC to "Microphone",
    AudioSource.DEVICE to "Device audio",
    AudioSource.MIC_AND_DEVICE to "Mic + device",
)

@Composable
fun SceneScreen() {
    val ctx = LocalContext.current
    val store = remember { SceneStore(ctx) }
    var scenes by remember { mutableStateOf(store.load()) }
    var selected by remember { mutableStateOf(scenes.first().id) }
    var pendingAudio by remember { mutableStateOf(AudioSource.NONE) }

    fun update(new: List<Scene>) { scenes = new; store.save(new) }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        r.data?.let { if (r.resultCode == android.app.Activity.RESULT_OK) RecordingService.start(ctx, r.resultCode, it, pendingAudio) }
    }
    fun requestProjection() {
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { requestProjection() } // proceed; Recorder fails safely without mic permission

    fun record() {
        val scene = scenes.first { it.id == selected }
        pendingAudio = scene.audio
        val need = buildList {
            if (scene.audio != AudioSource.NONE) add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) requestProjection() else permLauncher.launch(need.toTypedArray())
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Scenes", style = MaterialTheme.typography.headlineMedium)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(scenes, key = { it.id }) { s ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = s.id == selected, onClick = { selected = s.id })
                            Text(s.name, Modifier.weight(1f))
                            if (scenes.size > 1) TextButton(onClick = {
                                update(scenes.filter { it.id != s.id })
                                if (selected == s.id) selected = scenes.first { it.id != s.id }.id
                            }) { Text("Delete") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AudioSource.values().forEach { a ->
                                FilterChip(
                                    selected = s.audio == a,
                                    onClick = { update(scenes.map { if (it.id == s.id) it.copy(audio = a) else it }) },
                                    label = { Text(labels.getValue(a), style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = {
            val id = (scenes.maxOf { it.id }) + 1
            update(scenes + Scene(id, "Scene $id"))
        }, Modifier.fillMaxWidth()) { Text("New scene") }
        Button(onClick = { record() }, Modifier.fillMaxWidth()) { Text("Start recording") }
        var log by remember { mutableStateOf(DebugLog.read()) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Debug log", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { log = DebugLog.read() }) { Text("Refresh") }
            TextButton(onClick = { DebugLog.clear(); log = "" }) { Text("Clear") }
        }
        SelectionContainer(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            Text(log.ifEmpty { "(empty)" }, style = MaterialTheme.typography.bodySmall)
        }
        Text("Stop from the notification. Videos save to Movies/ScreenRecorderSehlAI.",
            style = MaterialTheme.typography.bodySmall)
    }
}
