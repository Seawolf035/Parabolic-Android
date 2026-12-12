// SPDX-License-Identifier: GPL-3.0-only
package com.seawolf035.parabolic

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.View
import android.widget.*
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var url: EditText
    private lateinit var format: Spinner
    private lateinit var quality: Spinner
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var download: Button
    private lateinit var update: Button
    private lateinit var inspect: Button
    private val formats = arrayOf("MP4 video", "WebM video", "MP3 audio", "M4A audio", "Opus audio", "FLAC audio", "WAV audio")
    private val heights = arrayOf("Best available", "2160p", "1440p", "1080p", "720p", "480p", "360p")
    private var initialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            val p = (24 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        fun text(value: String, size: Float = 16f) = TextView(this).apply { text = value; textSize = size }
        fun button(label: String, action: () -> Unit) = Button(this).apply { text = label; setOnClickListener { action() } }
        fun spinner(values: Array<String>) = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, values)
        }
        root.addView(text("Parabolic", 32f))
        root.addView(text("Unofficial Android port • 0.1.0 alpha"))
        root.addView(text("Download video or audio"))
        url = EditText(this).apply {
            hint = "Paste media URL"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(savedInstanceState?.getString("url") ?: extractUrl(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()))
        }
        root.addView(url)
        root.addView(text("Format"))
        format = spinner(formats)
        root.addView(format)
        root.addView(text("Maximum video resolution (audio ignores this)"))
        quality = spinner(heights)
        root.addView(quality)
        inspect = button("Check media") { inspectMedia() }
        download = button("Download") { startDownload() }
        update = button("Update yt-dlp (nightly)") { updateEngine() }
        root.addView(inspect)
        root.addView(download)
        root.addView(update)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        root.addView(progress)
        status = text("Ready. Update yt-dlp if a site stops working. Files save to Downloads/Parabolic. Keep the app open until finished.")
        status.setTextIsSelectable(true)
        root.addView(status)
        root.addView(text("Only download media you own or have permission to save.", 13f))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("url", url.text.toString())
        super.onSaveInstanceState(outState)
    }

    private fun extractUrl(value: String): String =
        Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(value)?.value ?: value.trim()

    private fun validUrl(): String? {
        val value = extractUrl(url.text.toString())
        val parsed = runCatching { URI(value) }.getOrNull()
        if (parsed == null || parsed.scheme?.lowercase() !in listOf("http", "https") || parsed.host.isNullOrBlank()) {
            status.text = "Enter a valid HTTP or HTTPS URL."
            return null
        }
        return value
    }

    private fun initEngine() {
        if (!initialized) {
            YoutubeDL.getInstance().init(applicationContext)
            FFmpeg.getInstance().init(applicationContext)
            initialized = true
        }
    }

    private fun busy(message: String, task: () -> String) {
        listOf(download, inspect, update).forEach { it.isEnabled = false }
        progress.progress = 0
        progress.isIndeterminate = true
        status.text = message
        executor.execute {
            val result = try { initEngine(); task() } catch (e: Exception) {
                "Error: " + (e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                if (!isDestroyed) {
                    progress.isIndeterminate = false
                    status.text = result
                    listOf(download, inspect, update).forEach { it.isEnabled = true }
                }
            }
        }
    }

    private fun inspectMedia() {
        val link = validUrl() ?: return
        busy("Checking media…") {
            val request = YoutubeDLRequest(link).addOption("--no-playlist")
            val info = YoutubeDL.getInstance().getInfo(request)
            "Media: ${info.title ?: "Unknown title"}"
        }
    }

    private fun updateEngine() {
        busy("Updating engine…") {
            val result = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
            "Engine update: $result"
        }
    }

    private fun startDownload() {
        val link = validUrl() ?: return
        val type = format.selectedItemPosition
        val cap = heights[quality.selectedItemPosition].removeSuffix("p").toIntOrNull()
        busy("Preparing download…") {
            val dir = File(cacheDir, "jobs/" + UUID.randomUUID())
            check(dir.mkdirs()) { "Could not create download directory" }
            try {
                val request = YoutubeDLRequest(link)
                    .addOption("--no-playlist")
                    .addOption("--no-mtime")
                    .addOption("--newline")
                    .addOption("--restrict-filenames")
                    .addOption("-o", File(dir, "%(title).160B [%(id)s].%(ext)s").absolutePath)
                if (type < 2) {
                    val filter = cap?.let { "[height<=$it]" } ?: ""
                    val ext = if (type == 0) "mp4" else "webm"
                    val audio = if (type == 0) "m4a" else "webm"
                    request.addOption("-f", "bv$filter[ext=$ext]+ba[ext=$audio]/b$filter[ext=$ext]/bv$filter+ba/b$filter")
                    request.addOption("--merge-output-format", ext)
                    request.addOption("--recode-video", ext)
                } else {
                    val ext = arrayOf("mp3", "m4a", "opus", "flac", "wav")[type - 2]
                    request.addOption("-f", "bestaudio/best")
                    request.addOption("-x")
                    request.addOption("--audio-format", ext)
                    request.addOption("--audio-quality", "0")
                    if (ext != "wav") request.addOption("--embed-metadata")
                }
                YoutubeDL.getInstance().execute(request, UUID.randomUUID().toString()) { percent, eta, line ->
                    runOnUiThread {
                        if (!isDestroyed) {
                            progress.isIndeterminate = percent < 0
                            if (percent >= 0) progress.progress = percent.toInt().coerceIn(0, 100)
                            status.text = if (percent >= 0) "${percent.toInt()}% • ETA ${eta}s\n$line" else line
                        }
                    }
                }
                val expected = arrayOf("mp4", "webm", "mp3", "m4a", "opus", "flac", "wav")[type]
                val media = dir.listFiles().orEmpty().filter { it.isFile && it.extension.equals(expected, true) && it.length() > 0 }
                check(media.isNotEmpty()) { "No completed $expected file was produced." }
                val names = media.map { publish(it) }
                "Saved to Downloads/Parabolic:\n" + names.joinToString("\n")
            } finally { dir.deleteRecursively() }
        }
    }

    private fun publish(file: File): String {
        val mime = when (file.extension.lowercase()) {
            "mp4" -> "video/mp4"; "webm" -> "video/webm"; "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"; "opus" -> "audio/ogg"; "flac" -> "audio/flac"; "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, file.name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Parabolic")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = applicationContext.contentResolver
        val destination = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(destination)).use { out -> file.inputStream().use { it.copyTo(out) } }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            check(resolver.update(destination, done, null, null) == 1)
            return resolver.query(destination, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else file.name
            } ?: file.name
        } catch (e: Exception) {
            resolver.delete(destination, null, null)
            throw e
        }
    }
}
