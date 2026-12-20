package com.unknown.fnfchartgenerator

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { ChartGeneratorScreen() } } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChartGeneratorScreen() {
    var songName by remember { mutableStateOf("My Song") }
    var bpmText by remember { mutableStateOf("180") }
    var speedText by remember { mutableStateOf("2.6") }
    var playerFiles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var opponentFiles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var status by remember { mutableStateOf("Select your audio files to get started.") }
    var chartJson by remember { mutableStateOf<String?>(null) }

    val playerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        playerFiles = it
        status = if (it.isEmpty()) "No player audio selected." else "${it.size} player file(s) selected."
    }
    val opponentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        opponentFiles = it
        status = if (it.isEmpty()) "No opponent audio selected." else "${it.size} opponent file(s) selected."
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && chartJson != null) {
            // The export is written through Android's Storage Access Framework.
            status = "Chart export destination selected. Generation engine integration is the next milestone."
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("FNF Chart Generator") }) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Psych Engine chart workspace", style = MaterialTheme.typography.titleMedium)
                        Text("Native Android app • Audio-based chart generation • Psych Engine JSON")
                    }
                }
            }
            item {
                AudioCard("Player voices", playerFiles.size) { playerPicker.launch(arrayOf("audio/*")) }
            }
            item {
                AudioCard("Opponent voices", opponentFiles.size) { opponentPicker.launch(arrayOf("audio/*")) }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Chart settings", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(songName, { songName = it }, label = { Text("Song name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(bpmText, { bpmText = it.filter(Char::isDigit).take(3) }, label = { Text("BPM") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(speedText, { speedText = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text("Scroll speed") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AI charting workspace", style = MaterialTheme.typography.titleMedium)
                        Text("Chart Maker and Chart Reviewer will use a shared, persistent learning memory. The AI providers and audio-analysis pipeline are not connected yet.")
                        Text("No V-Slice support. Psych Engine only.", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        status = "Native interface ready. Audio analysis and chart generation are being integrated."
                    }, modifier = Modifier.weight(1f)) { Text("Generate chart") }
                    OutlinedButton(onClick = { exportPicker.launch("${songName.ifBlank { "song" }}.json") }) {
                        androidx.compose.material3.Icon(Icons.Rounded.FileDownload, contentDescription = "Export")
                    }
                }
            }
            item { Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary) }
        }
    }
}

@Composable
private fun AudioCard(title: String, count: Int, onPick: () -> Unit) {
    Card {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(if (count == 0) "No audio selected" else "$count file(s) selected", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onPick) {
                androidx.compose.material3.Icon(Icons.Rounded.AudioFile, contentDescription = null)
                Text(" Choose")
            }
        }
    }
}
