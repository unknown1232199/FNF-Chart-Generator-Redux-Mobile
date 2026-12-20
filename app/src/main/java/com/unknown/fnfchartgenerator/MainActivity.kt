package com.unknown.fnfchartgenerator

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val memory = remember { LearningMemory(context.applicationContext) }
    val api = remember { ChartApi(BuildConfig.API_BASE_URL, context.contentResolver) }
    var songName by remember { mutableStateOf("My Song") }
    var bpmText by remember { mutableStateOf("180") }
    var speedText by remember { mutableStateOf("2.6") }
    var playerFiles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var opponentFiles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var status by remember { mutableStateOf("Select audio files to generate a Psych Engine chart.") }
    var chart by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lessonsCount by remember { mutableIntStateOf(memory.count()) }

    val playerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        playerFiles = it
        status = if (it.isEmpty()) "No player audio selected." else it.size.toString() + " player file(s) selected."
    }
    val opponentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        opponentFiles = it
        status = if (it.isEmpty()) "No opponent audio selected." else it.size.toString() + " opponent file(s) selected."
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && chart != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(chart!!.toString(2).toByteArray(Charsets.UTF_8)) }
                    ?: error("Could not open export destination.")
            }.onSuccess { status = "Psych Engine JSON exported." }.onFailure { status = "Export failed: " + it.message }
        }
    }

    fun launchTask(label: String, task: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = label
        activity.lifecycleScope.launch {
            try { task() } catch (e: Exception) { status = e.message ?: "Unexpected error. Check the backend deployment." }
            finally { busy = false }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("FNF Chart Generator") }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Psych Engine chart workspace", style = MaterialTheme.typography.titleMedium)
                        Text("Native Android • AI audio charting • Psych Engine JSON only")
                    }
                }
            }
            item { AudioCard("Player audio (required)", playerFiles.size) { playerPicker.launch(arrayOf("audio/*")) } }
            item { AudioCard("Opponent audio (optional)", opponentFiles.size) { opponentPicker.launch(arrayOf("audio/*")) } }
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
                        Text("Chart Maker", style = MaterialTheme.typography.titleMedium)
                        Text("Gemini analyzes the selected audio and creates Psych Engine sections. An opponent track can be included.")
                        Button(enabled = !busy && playerFiles.isNotEmpty() && (bpmText.toIntOrNull() ?: 0) in 30..400 && (speedText.toDoubleOrNull() ?: 0.0) > 0,
                            onClick = {
                                val bpm = bpmText.toInt(); val speed = speedText.toDouble()
                                launchTask("Sending audio to Gemini and generating chart…") {
                                    val response = withContext(Dispatchers.IO) { api.generate(songName, bpm, speed, playerFiles.first(), opponentFiles.firstOrNull(), memory.recentLessons()) }
                                    chart = response.getJSONObject("chart")
                                    val lessons = response.optJSONArray("lessons")
                                    val items = if (lessons == null) emptyList() else (0 until lessons.length()).map { lessons.getString(it) }
                                    withContext(Dispatchers.IO) { memory.addLessons("maker", items) }
                                    lessonsCount = withContext(Dispatchers.IO) { memory.count() }
                                    status = "Chart generated. Run Chart Reviewer before exporting."
                                }
                            }) { Text("Generate chart") }
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Chart Reviewer", style = MaterialTheme.typography.titleMedium)
                        Text("OpenAI checks the Psych Engine JSON and returns corrections, issues and reusable lessons. It shares the local SQLite memory with Chart Maker.")
                        OutlinedButton(enabled = !busy && chart != null, onClick = {
                            val current = chart!!
                            val bpm = bpmText.toIntOrNull() ?: 0
                            launchTask("Reviewing chart with OpenAI…") {
                                val result = withContext(Dispatchers.IO) { api.review(current, songName, bpm, memory.recentLessons()) }
                                chart = result.chart
                                withContext(Dispatchers.IO) { memory.addLessons("reviewer", result.lessons) }
                                lessonsCount = withContext(Dispatchers.IO) { memory.count() }
                                status = result.summary + if (result.issues.isEmpty()) "\nNo structural issues reported." else "\n" + result.issues.take(5).joinToString("\n")
                            }
                        }) { Text("Review and correct chart") }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(enabled = !busy && chart != null, modifier = Modifier.weight(1f),
                        onClick = { exportPicker.launch((songName.ifBlank { "song" }) + "-psych.json") }) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = "Export")
                        Text(" Export JSON")
                    }
                    if (busy) CircularProgressIndicator()
                }
            }
            item {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Shared learning memory", style = MaterialTheme.typography.titleMedium)
                        Text(lessonsCount.toString() + " lessons • local SQLite • available offline")
                        Text("Both AI roles use this memory. Audio files are not stored in the learning database.")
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
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(if (count == 0) "No audio selected" else "$count file(s) selected", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onPick) {
                Icon(Icons.Rounded.AudioFile, contentDescription = null)
                Text(" Choose")
            }
        }
    }
}
