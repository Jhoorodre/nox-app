package eu.kanade.tachiyomi.ui.browse.external

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.player.AniyomiMPVView
import `is`.xyz.mpv.MPV
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale

/**
 * Lightweight internal libmpv player activity for external ecosystem streams
 * (Stremio, Nuvio JS, CloudStream) without delegating to external apps.
 */
class ExternalStreamPlayerActivity : ComponentActivity() {

    private lateinit var mpv: MPV
    private lateinit var playerView: AniyomiMPVView

    private var streamTitle by mutableStateOf("Reprodução")
    private var isPaused by mutableStateOf(false)
    private var positionSec by mutableDoubleStateOf(0.0)
    private var durationSec by mutableDoubleStateOf(0.0)
    private var errorText by mutableStateOf<String?>(null)
    private var startedAtMs: Long = 0L
    private var firstFrameLogged = false
    private var loadIssued = false
    private var userPaused = false
    @Volatile
    private var isDestroying = false
    private val closeOnce = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val streamUrl = intent.getStringExtra(EXTRA_URL).orEmpty().trim()
        streamTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Streaming" }
        val headersJson = intent.getStringExtra(EXTRA_HEADERS_JSON).orEmpty()
        val subsJson = intent.getStringExtra(EXTRA_SUBTITLES_JSON).orEmpty()
        startedAtMs = SystemClock.elapsedRealtime()

        if (streamUrl.isBlank()) {
            errorText = "URL de streaming vazia."
        }

        val cachePath = applicationContext.cacheDir.path
        val mpvDir = File(filesDir, "mpv").apply { mkdirs() }
        mpv = MPV(applicationContext) {
            it.setOptionString("config", "no")
            it.setOptionString("config-dir", mpvDir.absolutePath)
            it.setOptionString("gpu-shader-cache-dir", cachePath)
            it.setOptionString("icc-cache-dir", cachePath)
            it.setOptionString("keep-open", "yes")
            it.setOptionString("cache-pause-initial", "no")
            it.setOptionString("cache-pause-wait", "0.25")
        }
        playerView = AniyomiMPVView(this, null)
        runCatching {
            playerView.init(mpv)
            mpv.setOptionString("vo", "gpu")
            mpv.setOptionString("pause", "no")
            mpv.setPropertyBoolean("pause", false)
            applyStreamHeaders(headersJson)
        }.onFailure { err ->
            errorText = "Falha iniciando player interno: ${err.message}"
            Log.e(TAG, "NOX_EXT_STREAM_PLAYBACK error=${err.message}", err)
        }

        fun issueLoad() {
            if (loadIssued || streamUrl.isBlank()) return
            loadIssued = true
            runCatching {
                mpv.setPropertyBoolean("pause", false)
                mpv.command("loadfile", streamUrl, "replace", "0", "pause=no")
                applySubtitles(subsJson)
                Log.i(TAG, "NOX_EXT_STREAM_PLAYBACK load_issued url='$streamUrl'")
            }.onFailure { err ->
                errorText = "Falha carregando stream: ${err.message}"
                Log.e(TAG, "NOX_EXT_STREAM_PLAYBACK load_error=${err.message}", err)
            }
        }

        playerView.holder.addCallback(object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                lifecycleScope.launch {
                    delay(150)
                    issueLoad()
                }
            }
            override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                runCatching { mpv.setPropertyString("vo", "null") }
            }
        })

        lifecycleScope.launch {
            var tickCount = 0
            while (isActive && !isDestroying) {
                delay(250)
                val pos = runCatching { mpv.getPropertyDouble("time-pos") ?: 0.0 }.getOrDefault(0.0)
                val dur = runCatching { mpv.getPropertyDouble("duration") ?: 0.0 }.getOrDefault(0.0)
                val paused = runCatching { mpv.getPropertyBoolean("pause") ?: false }.getOrDefault(false)
                val w = runCatching { mpv.getPropertyInt("video-params/w") ?: 0 }.getOrDefault(0)
                if (!userPaused && loadIssued && dur > 0.0 && paused) {
                    runCatching { mpv.setPropertyBoolean("pause", false) }
                }
                positionSec = pos
                durationSec = dur
                isPaused = paused
                if (!firstFrameLogged && w > 0 && pos > 0.05) {
                    firstFrameLogged = true
                    val elapsed = SystemClock.elapsedRealtime() - startedAtMs
                    Log.i(TAG, "NOX_EXT_STREAM_PLAYBACK first_frame_ms=$elapsed width=$w duration=$dur pos=$pos url=$streamUrl")
                }
                tickCount += 1
                if (tickCount % 60 == 0) {
                    Log.i(TAG, "NOX_EXT_STREAM_PLAYBACK tick pos=%.2f dur=%.2f w=%d paused=%s".format(Locale.US, pos, dur, w, paused))
                }
            }
        }

        setContent {
            LaunchedEffect(Unit) {
                Log.i(TAG, "NOX_EXT_STREAM_PLAYBACK opened title='$streamTitle' url='$streamUrl'")
                delay(800)
                issueLoad()
            }
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                ) {
                    AndroidView(
                        factory = { playerView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar", tint = Color.White)
                            }
                            Text(
                                text = streamTitle,
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(10.dp),
                        ) {
                            errorText?.let { err ->
                                Surface(
                                    color = Color(0xFFB3261E),
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                ) {
                                    Text(err, color = Color.White, modifier = Modifier.padding(8.dp))
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(formatTime(positionSec), color = Color.White, style = MaterialTheme.typography.labelSmall)
                                Text(formatTime(durationSec), color = Color.White, style = MaterialTheme.typography.labelSmall)
                            }
                            if (durationSec > 1.0) {
                                Slider(
                                    value = positionSec.coerceIn(0.0, durationSec).toFloat(),
                                    onValueChange = { target ->
                                        runCatching { mpv.command("seek", target.toString(), "absolute") }
                                    },
                                    valueRange = 0f..durationSec.toFloat(),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(onClick = { runCatching { mpv.command("seek", "-10", "relative") } }) {
                                    Icon(Icons.Filled.Replay10, contentDescription = "Voltar 10s", tint = Color.White)
                                }
                                IconButton(
                                    onClick = {
                                        val next = !isPaused
                                        userPaused = next
                                        runCatching { mpv.setPropertyBoolean("pause", next) }
                                        isPaused = next
                                    },
                                ) {
                                    Icon(
                                        if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                        contentDescription = if (isPaused) "Reproduzir" else "Pausar",
                                        tint = Color.White,
                                    )
                                }
                                IconButton(onClick = { runCatching { mpv.command("seek", "10", "relative") } }) {
                                    Icon(Icons.Filled.Forward10, contentDescription = "Avançar 10s", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun applyStreamHeaders(headersJson: String) {
        if (headersJson.isBlank()) return
        val obj: JsonObject = runCatching { Json.parseToJsonElement(headersJson).jsonObject }.getOrNull() ?: return
        val extra = mutableListOf<String>()
        obj.forEach { (k, v) ->
            val valStr = v.jsonPrimitive.contentOrNull?.trim().orEmpty()
            if (valStr.isBlank()) return@forEach
            when (k.lowercase(Locale.ROOT)) {
                "user-agent" -> runCatching { mpv.setOptionString("user-agent", valStr) }
                "referer", "referrer" -> runCatching { mpv.setOptionString("referrer", valStr) }
                else -> extra.add("$k: $valStr")
            }
        }
        if (extra.isNotEmpty()) {
            runCatching { mpv.setOptionString("http-header-fields", extra.joinToString(",")) }
        }
    }

    private fun applySubtitles(subsJson: String) {
        if (subsJson.isBlank()) return
        val arr = runCatching { Json.parseToJsonElement(subsJson).jsonArray }.getOrNull() ?: return
        arr.forEachIndexed { idx, el ->
            val u = el.jsonPrimitive.contentOrNull?.trim().orEmpty()
            if (u.startsWith("http://") || u.startsWith("https://")) {
                runCatching { mpv.command("sub-add", u, if (idx == 0) "select" else "auto") }
            }
        }
    }

    private fun formatTime(sec: Double): String {
        val total = sec.toInt().coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun releasePlayerAsync() {
        if (!closeOnce.compareAndSet(false, true)) return
        isDestroying = true
        playerView.isExiting = true
        Thread({
            runCatching { mpv.setPropertyBoolean("pause", true) }
            runCatching { mpv.command("stop") }
            runCatching { mpv.setPropertyString("vo", "null") }
            runCatching { mpv.close() }
        }, "nox-ext-mpv-close").apply { isDaemon = true }.start()
    }

    override fun onStop() {
        if (isFinishing) {
            releasePlayerAsync()
        }
        super.onStop()
    }

    override fun onDestroy() {
        releasePlayerAsync()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ExternalStreamPlayer"
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_HEADERS_JSON = "extra_headers_json"
        private const val EXTRA_SUBTITLES_JSON = "extra_subtitles_json"

        fun newIntent(
            context: Context,
            url: String,
            title: String,
            headers: Map<String, String> = emptyMap(),
            subtitles: List<String> = emptyList(),
        ): Intent = Intent(context, ExternalStreamPlayerActivity::class.java).apply {
            putExtra(EXTRA_URL, url)
            putExtra(EXTRA_TITLE, title)
            if (headers.isNotEmpty()) putExtra(EXTRA_HEADERS_JSON, Json.encodeToString(headers))
            if (subtitles.isNotEmpty()) putExtra(EXTRA_SUBTITLES_JSON, Json.encodeToString(subtitles))
        }
    }
}
