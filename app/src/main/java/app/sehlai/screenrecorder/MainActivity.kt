package app.sehlai.screenrecorder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SceneScreen() } }
    }
}

@Composable
fun SceneScreen() {
    var scenes by remember { mutableStateOf(listOf(Scene(1, "Default", AudioSource.MIC))) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Scenes", style = MaterialTheme.typography.headlineMedium)
        scenes.forEach { Text("${it.name} - audio: ${it.audio}") }
        Button(onClick = {
            scenes = scenes + Scene(scenes.size + 1L, "Scene ${scenes.size + 1}")
        }) { Text("New scene") }
    }
}
