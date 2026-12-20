package com.unknown.fnfchartgenerator

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class ChartReview(val chart: JSONObject, val summary: String, val issues: List<String>, val lessons: List<String>)

class ChartApi(private val baseUrl: String, private val resolver: ContentResolver) {
    private fun connection(path: String) = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20000
        readTimeout = 190000
        requestMethod = "POST"
        doOutput = true
    }

    private fun readAudio(uri: Uri): Pair<ByteArray, String> {
        val output = ByteArrayOutputStream()
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(16384)
            var total = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 18 * 1024 * 1024) { "Audio exceeds the 18 MiB upload limit." }
                output.write(buffer, 0, n)
            }
        } ?: error("Could not open the selected audio file.")
        return output.toByteArray() to (resolver.getType(uri) ?: "audio/mpeg")
    }

    fun generate(songName: String, bpm: Int, speed: Double, player: Uri, opponent: Uri?, memory: JSONArray): JSONObject {
        val boundary = "----ChartGenerator" + UUID.randomUUID().toString()
        val playerData = readAudio(player)
        val opponentData = opponent?.let { readAudio(it) }
        val conn = connection("/api/chart/generate")
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
        conn.setRequestProperty("Accept", "application/json")
        conn.outputStream.use { out ->
            fun field(name: String, value: String) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").toByteArray())
            }
            fun file(name: String, data: Pair<ByteArray, String>, filename: String) {
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"\r\nContent-Type: " + data.second + "\r\n\r\n").toByteArray())
                out.write(data.first)
                out.write("\r\n".toByteArray())
            }
            field("songName", songName)
            field("bpm", bpm.toString())
            field("speed", speed.toString())
            field("memory", memory.toString())
            file("playerAudio", playerData, "player-audio")
            if (opponentData != null) file("opponentAudio", opponentData, "opponent-audio")
            out.write(("--" + boundary + "--\r\n").toByteArray())
        }
        return response(conn)
    }

    fun review(chart: JSONObject, songName: String, bpm: Int, memory: JSONArray): ChartReview {
        val conn = connection("/api/chart/review")
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("Accept", "application/json")
        conn.outputStream.use {
            it.write(JSONObject().put("chart", chart).put("songName", songName).put("bpm", bpm).put("memory", memory).toString().toByteArray(Charsets.UTF_8))
        }
        val result = response(conn)
        return ChartReview(result.getJSONObject("correctedChart"), result.optString("summary"), result.optJSONArray("issues").strings(), result.optJSONArray("lessons").strings())
    }

    private fun response(conn: HttpURLConnection): JSONObject {
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        val json = runCatching { JSONObject(body) }.getOrElse { error("Backend returned invalid JSON (HTTP " + code + ").") }
        if (code !in 200..299) error(json.optString("error", "Backend request failed (HTTP " + code + ")."))
        return json
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf { value -> value.isNotBlank() } }
}
