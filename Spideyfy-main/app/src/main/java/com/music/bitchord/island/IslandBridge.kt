package com.music.bitchord.island

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.music.bitchord.data.lyrics.EmbeddedLyrics
import com.music.bitchord.data.lyrics.LyricsRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Menghubungkan pemutar musik (PlaybackService) ke Dynamic Island SpideyFy
 * ([IslandOverlay]) dan layar lirik di layar kunci ([LockLyricsActivity]).
 *
 * - [init] dipanggil sekali dari Application: memasang pelacak "app sedang
 *   terbuka atau tidak" (island hanya muncul saat app ditinggal).
 * - [attach] / [detach] dipanggil PlaybackService: mengirim judul, artis, sampul,
 *   posisi, dan lirik ke island, dan meneruskan tombol island (play, next,
 *   prev, geser progress) ke pemutar.
 */
object IslandBridge {
    private val main = Handler(Looper.getMainLooper())

    private var app: Application? = null
    private var overlay: IslandOverlay? = null
    private var startedActivities = 0

    private var player: Player? = null
    private var scope: CoroutineScope? = null
    private var playerListener: Player.Listener? = null
    private var settingsJobs: List<Job> = emptyList()
    private var lyricJob: Job? = null

    private var songId: String? = null
    private var times = DoubleArray(0)
    private var texts: Array<String> = emptyArray()
    private var lastIndex = Int.MIN_VALUE
    private var lastPushPos = 0.0
    private var lastPushAt = 0L

    // ---------------------------------------------------------------- izin

    fun hasOverlayPermission(context: Context): Boolean =
        Settings.canDrawOverlays(context)

    /** Membuka layar izin "Tampil di atas aplikasi lain" untuk SpideyFy. */
    fun requestOverlayPermission(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.packageName),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    // ---------------------------------------------------------------- awal

    fun init(application: Application) {
        if (app != null) return
        app = application
        IslandSettings.init(application)
        overlay = IslandOverlay.get(application)

        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (activity is LockLyricsActivity) return
                startedActivities++
                overlay?.setForeground(true)
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity is LockLyricsActivity) return
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) overlay?.setForeground(false)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    // ------------------------------------------------------ dari PlaybackService

    fun attach(context: Context, player: Player, scope: CoroutineScope) {
        val application = context.applicationContext as? Application ?: return
        if (app == null) init(application)
        val ov = overlay ?: return
        detach()

        this.player = player
        this.scope = scope

        // tombol di island / layar kunci -> pemutar
        ov.setListener { action ->
            val p = this.player ?: return@setListener
            when {
                action == "toggle" -> if (p.isPlaying) p.pause() else p.play()
                action == "next" -> p.seekToNext()
                action == "prev" -> p.seekToPrevious()
                action.startsWith("seek:") -> {
                    val f = action.substring(5).toFloatOrNull()
                    val d = p.duration
                    if (f != null && d != C.TIME_UNSET && d > 0) p.seekTo((f.coerceIn(0f, 1f) * d).toLong())
                }
            }
        }

        val l = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                onSongChanged()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                pushState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                pushState()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                pushState()
            }
        }
        playerListener = l
        player.addListener(l)

        settingsJobs = listOf(
            IslandSettings.enabled.onEach { applySettings() }.launchIn(scope),
            IslandSettings.lyrics.onEach { applySettings() }.launchIn(scope),
            IslandSettings.theme.onEach { applySettings() }.launchIn(scope),
            IslandSettings.lockLyrics.onEach { applySettings() }.launchIn(scope),
            IslandSettings.lockStyle.onEach { applySettings() }.launchIn(scope),
        )

        onSongChanged()
        main.removeCallbacks(poll)
        main.postDelayed(poll, POLL_MS)
    }

    fun detach() {
        main.removeCallbacks(poll)
        settingsJobs.forEach { it.cancel() }
        settingsJobs = emptyList()
        lyricJob?.cancel()
        lyricJob = null
        playerListener?.let { player?.removeListener(it) }
        playerListener = null
        player = null
        scope = null
        songId = null
        times = DoubleArray(0)
        texts = emptyArray()
        overlay?.update("", "", "", "", arrayOf("", "", "", "", ""), false, false, 0.0, 0.0)
    }

    // ---------------------------------------------------------------- isi

    private val poll = object : Runnable {
        override fun run() {
            tick()
            main.postDelayed(this, POLL_MS)
        }
    }

    private fun wanted(): Boolean = IslandSettings.enabled.value

    private fun applySettings() {
        val ov = overlay ?: return
        val on = IslandSettings.enabled.value
        ov.setTheme(IslandSettings.theme.value)
        ov.setLockStyle(IslandSettings.lockStyle.value)
        ov.setLockLyrics(on && IslandSettings.lockLyrics.value)
        ov.setLyricsAllowed(IslandSettings.lyrics.value)
        ov.setEnabled(on)
        // Dinyalakan saat lagu sudah berjalan: ambil lirik sekarang kalau belum ada.
        if (on && songId != null && times.isEmpty() && lyricJob?.isActive != true) {
            loadLyrics()
        }
        pushLyricData()
        pushState()
    }

    private fun onSongChanged() {
        val p = player ?: return
        songId = p.currentMediaItem?.mediaId
        lastIndex = Int.MIN_VALUE
        times = DoubleArray(0)
        texts = emptyArray()
        pushLyricData()
        pushState()
        loadLyrics()
    }

    private fun loadLyrics() {
        lyricJob?.cancel()
        val p = player ?: return
        val sc = scope ?: return
        val song = p.currentMediaItem?.toSong() ?: return
        if (!wanted() || !AppSettings.syncedLyrics.value) return
        val wantedId = song.videoId
        val durationMs = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val context = app ?: return
        lyricJob = sc.launch {
            val lines = withContext(Dispatchers.IO) { fetchLines(context, song, durationMs) }
            if (lines == null || songId != wantedId) return@launch
            val synced = lines.filter { it.text.isNotBlank() && it.timeMs >= 0 }
            if (synced.isEmpty() || !EmbeddedLyrics.isSynced(lines)) return@launch
            times = DoubleArray(synced.size) { synced[it].timeMs / 1000.0 }
            texts = Array(synced.size) { synced[it].text.trim() }
            lastIndex = Int.MIN_VALUE
            pushLyricData()
            pushState()
        }
    }

    private suspend fun fetchLines(
        context: Context,
        song: Song,
        durationMs: Long,
    ): List<com.music.bitchord.data.lyrics.LyricLine>? = try {
        song.localUri?.let { EmbeddedLyrics.forUri(context, it) }
            ?.takeIf(EmbeddedLyrics::isSynced)
            ?: LyricsRepository.lyrics(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                durationMs = durationMs,
                album = song.albumName,
                sources = AppSettings.lyricsSources.value,
                order = AppSettings.lyricsSourceOrder.value,
            )?.lines
    } catch (e: Exception) {
        null
    }

    /** Daftar lirik bertimestamp ke island (pil) dan layar kunci (gaya kinetik). */
    private fun pushLyricData() {
        val ov = overlay ?: return
        val ready = times.isNotEmpty()
        val pill = ready && IslandSettings.lyrics.value
        ov.setLyrics(if (pill) times else DoubleArray(0), if (pill) texts else emptyArray())
        val lock = ready && IslandSettings.lockLyrics.value && IslandSettings.lockStyle.value == "webtype"
        ov.setLockLyricData(if (lock) times else DoubleArray(0), if (lock) texts else emptyArray())
    }

    private fun activeIndex(posSec: Double): Int {
        if (times.isEmpty()) return -1
        val t = posSec + 0.35
        var lo = 0
        var hi = times.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= t) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }

    private fun pushState() {
        val p = player ?: return
        val ov = overlay ?: return
        val song = p.currentMediaItem?.toSong()
        val pos = p.currentPosition.coerceAtLeast(0L) / 1000.0
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { it / 1000.0 } ?: 0.0
        val idx = activeIndex(pos)
        lastIndex = idx
        val line = if (idx >= 0) texts[idx] else ""
        val lines = Array(5) { i ->
            val j = idx - 2 + i
            if (idx >= 0 && j in texts.indices) texts[j] else ""
        }
        val lineMs = if (idx >= 0 && idx + 1 < times.size && times[idx + 1] > times[idx]) {
            ((times[idx + 1] - times[idx]) * 1000).roundToLong().toDouble()
        } else {
            0.0
        }
        ov.setLineMs(lineMs)
        ov.update(
            song?.title.orEmpty(),
            song?.artist.orEmpty(),
            song?.thumbnailUrl.orEmpty(),
            line,
            lines,
            p.isPlaying,
            song != null,
            pos,
            dur,
        )
        lastPushPos = pos
        lastPushAt = SystemClock.elapsedRealtime()
    }

    private fun tick() {
        val p = player ?: return
        if (!wanted()) return
        if (!p.isPlaying) return
        val pos = p.currentPosition.coerceAtLeast(0L) / 1000.0
        val expected = lastPushPos + (SystemClock.elapsedRealtime() - lastPushAt) / 1000.0
        // baris lirik berganti, atau posisi melompat (geser lagu): kabari island
        if (activeIndex(pos) != lastIndex || abs(pos - expected) > 1.5) pushState()
    }

    private const val POLL_MS = 500L
}
