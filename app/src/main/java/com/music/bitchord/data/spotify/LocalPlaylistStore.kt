package com.music.bitchord.data.spotify

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.Backup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class LocalPlaylist(
    val id: String,
    val title: String,
    val songs: List<Song>,
    /** Absolute path of a cover picked from the gallery (a copy kept in app storage), or null. */
    val coverPath: String? = null,
) {
    val browseId: String get() = "local:playlist:$id"

    /** What the card and the page show: the picked cover, else the first track's art. */
    val coverUrl: String?
        get() = coverPath?.let { "file://$it" }
            ?: songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
}

object LocalPlaylistStore {
    private const val PREF_NAME = "bitchord_local_playlists"
    private const val KEY_PLAYLISTS = "playlists_json"

    private lateinit var prefs: SharedPreferences
    private lateinit var coverDir: File

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        coverDir = File(context.applicationContext.filesDir, "playlist_covers")
        load()
    }

    private fun load() {
        if (!this::prefs.isInitialized) return
        val raw = prefs.getString(KEY_PLAYLISTS, null) ?: return
        runCatching {
            val list = mutableListOf<LocalPlaylist>()
            val jsonArray = JSONArray(raw)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.getString("id")
                val title = obj.getString("title")
                val songsArray = obj.getJSONArray("songs")
                val songs = mutableListOf<Song>()
                for (j in 0 until songsArray.length()) {
                    val sObj = songsArray.getJSONObject(j)
                    val song = Song(
                        videoId = sObj.optString("videoId", ""),
                        title = sObj.optString("title", ""),
                        artist = sObj.optString("artist", ""),
                        thumbnailUrl = sObj.optString("thumbnailUrl", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        durationText = sObj.optString("durationText", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        artistId = sObj.optString("artistId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        albumId = sObj.optString("albumId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        albumName = sObj.optString("albumName", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        isVideo = sObj.optBoolean("isVideo", false),
                    )
                    songs.add(song)
                }
                val cover = obj.optString("coverPath", "")
                    .takeIf { it.isNotBlank() && it != "null" && File(it).exists() }
                list.add(LocalPlaylist(id, title, songs, cover))
            }
            _playlists.value = list
        }
    }

    fun savePlaylist(title: String, songs: List<Song>): LocalPlaylist {
        val id = "sp_local_" + System.currentTimeMillis()
        val playlist = LocalPlaylist(id = id, title = title, songs = songs)
        val updated = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        _playlists.value = updated
        persist(updated)
        return playlist
    }

    class AddResult(val added: Int, val alreadyThere: Int)

    class ImportResult(val created: Int, val merged: Int, val songs: Int)

    /**
     * Reads a backup code from the first SpideyFy app (`{"app":"spideyfy",...}`)
     * and files its playlists here. A playlist whose name is already taken is
     * merged into that one instead (only the songs it lacks are added), so
     * importing the same code twice changes nothing. Throws on a code that
     * isn't a SpideyFy backup.
     */
    fun importSpideyfyBackup(raw: String): ImportResult {
        val root = JSONObject(raw.trim())
        require(root.optString("app") == "spideyfy") { "Not a SpideyFy backup" }
        val data = root.getJSONObject("data")
        val listed = data.opt("spideyfy-playlists")
        val array = when (listed) {
            is JSONArray -> listed
            is String -> JSONArray(listed)
            else -> JSONArray()
        }
        val incoming = ArrayList<Pair<String, List<Song>>>()
        for (i in 0 until array.length()) {
            val p = array.optJSONObject(i) ?: continue
            val title = p.optString("name").trim().ifBlank { "SpideyFy playlist" }
            val tracks = p.optJSONArray("tracks") ?: JSONArray()
            val songs = ArrayList<Song>()
            for (j in 0 until tracks.length()) {
                val t = tracks.optJSONObject(j) ?: continue
                val videoId = t.optString("videoId").ifBlank { t.optString("id") }
                if (videoId.isBlank()) continue
                val cover = t.optString("cover").takeIf { it.startsWith("http") }
                songs.add(
                    Song(
                        videoId = videoId,
                        title = t.optString("title"),
                        artist = t.optString("artist"),
                        thumbnailUrl = cover,
                        durationText = t.optString("durationLabel").takeIf { it.isNotBlank() },
                        albumName = t.optString("album").takeIf { it.isNotBlank() },
                    ),
                )
            }
            incoming.add(title to songs)
        }
        var current = _playlists.value
        var created = 0
        var merged = 0
        var songCount = 0
        val stamp = System.currentTimeMillis()
        incoming.forEachIndexed { index, (title, songs) ->
            val unique = songs.distinctBy { it.videoId }
            val existing = current.firstOrNull { it.title.equals(title, ignoreCase = true) }
            if (existing != null) {
                val known = existing.songs.mapTo(HashSet()) { it.videoId }
                val fresh = unique.filter { known.add(it.videoId) }
                if (fresh.isNotEmpty()) {
                    current = current.map { if (it.id == existing.id) it.copy(songs = it.songs + fresh) else it }
                    merged++
                    songCount += fresh.size
                }
            } else {
                current = listOf(LocalPlaylist(id = "sp_local_${stamp}_$index", title = title, songs = unique)) + current
                created++
                songCount += unique.size
            }
        }
        _playlists.value = current
        persist(current)
        return ImportResult(created, merged, songCount)
    }

    /**
     * Adds [songs] to every playlist whose id is in [ids], each song at most
     * once per playlist. [AddResult.added] counts the playlists that took at
     * least one song. Needs no account: this store lives on the device.
     */
    fun addSongs(ids: Collection<String>, songs: List<Song>): AddResult {
        val incoming = songs.distinctBy { it.videoId }
        var added = 0
        var alreadyThere = 0
        val updated = _playlists.value.map { playlist ->
            if (playlist.id !in ids) return@map playlist
            val known = playlist.songs.mapTo(HashSet()) { it.videoId }
            val fresh = incoming.filter { known.add(it.videoId) }
            if (fresh.isEmpty()) {
                alreadyThere++
                playlist
            } else {
                added++
                playlist.copy(songs = playlist.songs + fresh)
            }
        }
        _playlists.value = updated
        persist(updated)
        return AddResult(added, alreadyThere)
    }

    fun deletePlaylist(id: String) {
        _playlists.value
            .filter { it.id == id || it.browseId == id || it.id == id.removePrefix("local:playlist:") }
            .forEach { it.coverPath?.let { path -> File(path).delete() } }
        val updated = _playlists.value.filterNot { it.id == id || it.browseId == id || it.id == id.removePrefix("local:playlist:") }
        _playlists.value = updated
        persist(updated)
    }

    fun renamePlaylist(id: String, newTitle: String) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        val updated = _playlists.value.map {
            if (it.id == cleanId || it.id == id || it.browseId == id) {
                it.copy(title = newTitle)
            } else it
        }
        _playlists.value = updated
        persist(updated)
    }

    /**
     * Takes one row of [song] out of the playlist at [browseId]. The first
     * copy, when the playlist holds it twice: rows here carry no per-row id
     * to say which copy was picked, and they play the same either way.
     */
    fun removeSong(browseId: String, song: Song) {
        val updated = _playlists.value.map { playlist ->
            if (playlist.browseId != browseId) return@map playlist
            val index = playlist.songs.indexOfFirst { it.videoId == song.videoId }
            if (index < 0) playlist else playlist.copy(songs = playlist.songs.filterIndexed { i, _ -> i != index })
        }
        _playlists.value = updated
        persist(updated)
    }

    /**
     * Copies the gallery picture at [uri] into app storage (shrunk to at most
     * 1024 px, upright) and makes it the cover of the playlist at [id]. The
     * copy means the cover survives the gallery app, a moved file or a revoked
     * permission. Blocking: call it off the main thread. Returns the new cover
     * path, or null when the picture can't be read.
     */
    fun setCover(context: Context, id: String, uri: Uri): String? {
        if (!this::prefs.isInitialized) return null
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        val current = _playlists.value.firstOrNull { it.id == cleanId } ?: return null
        val resolver = context.contentResolver
        val bitmap = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= COVER_MAX_PX) sample *= 2
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val degrees = resolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
            val scale = COVER_MAX_PX.toFloat() / maxOf(decoded.width, decoded.height)
            val matrix = Matrix().apply {
                if (scale < 1f) postScale(scale, scale)
                if (degrees != 0f) postRotate(degrees)
            }
            if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        }.getOrNull() ?: return null
        // A new file name each time, so the image loader's cache never serves the old cover.
        val target = runCatching {
            coverDir.mkdirs()
            val file = File(coverDir, "cover_${cleanId}_${System.currentTimeMillis()}.jpg")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            file
        }.getOrNull() ?: return null
        current.coverPath?.let { File(it).delete() }
        updateCover(cleanId, target.absolutePath)
        return target.absolutePath
    }

    fun clearCover(id: String) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        _playlists.value.firstOrNull { it.id == cleanId }?.coverPath?.let { File(it).delete() }
        updateCover(cleanId, null)
    }

    private fun updateCover(cleanId: String, path: String?) {
        val updated = _playlists.value.map { if (it.id == cleanId) it.copy(coverPath = path) else it }
        _playlists.value = updated
        persist(updated)
    }

    // ---- Backup -------------------------------------------------------------

    /**
     * Every playlist, in the shape a backup keeps. With [withCovers] the picked
     * cover goes along as base64, so it comes back on a phone that has never had
     * the file; the Drive copy leaves them out to stay small.
     */
    fun snapshot(withCovers: Boolean): List<Backup.StoredPlaylist> =
        _playlists.value.map { p ->
            Backup.StoredPlaylist(
                id = p.id,
                title = p.title,
                songs = p.songs.map { s ->
                    Backup.StoredSong(
                        videoId = s.videoId,
                        title = s.title,
                        artist = s.artist,
                        thumbnailUrl = s.thumbnailUrl,
                        durationText = s.durationText,
                        artistId = s.artistId,
                        albumId = s.albumId,
                        albumName = s.albumName,
                        isVideo = s.isVideo,
                    )
                },
                cover = if (withCovers) {
                    p.coverPath?.let { path ->
                        runCatching { Base64.encodeToString(File(path).readBytes(), Base64.NO_WRAP) }.getOrNull()
                    }
                } else {
                    null
                },
            )
        }

    /**
     * Puts [backed] back. Merged by id rather than swapped in: a playlist in the
     * backup replaces the one with the same id, and playlists made since stay.
     * Returns how many playlists came back.
     */
    @Synchronized
    fun restore(backed: List<Backup.StoredPlaylist>): Int {
        if (!this::prefs.isInitialized || backed.isEmpty()) return 0
        val incoming = backed.filter { it.id.isNotBlank() }.map { b ->
            val old = _playlists.value.firstOrNull { it.id == b.id }
            val cover = b.cover?.let { writeCover(b.id, it) } ?: old?.coverPath
            LocalPlaylist(
                id = b.id,
                title = b.title,
                songs = b.songs.filter { it.videoId.isNotBlank() }.map { s ->
                    Song(
                        videoId = s.videoId,
                        title = s.title,
                        artist = s.artist,
                        thumbnailUrl = s.thumbnailUrl?.takeIf { it.isNotBlank() },
                        durationText = s.durationText?.takeIf { it.isNotBlank() },
                        artistId = s.artistId?.takeIf { it.isNotBlank() },
                        albumId = s.albumId?.takeIf { it.isNotBlank() },
                        albumName = s.albumName?.takeIf { it.isNotBlank() },
                        isVideo = s.isVideo,
                    )
                },
                coverPath = cover,
            )
        }
        val ids = incoming.mapTo(HashSet()) { it.id }
        val updated = incoming + _playlists.value.filterNot { it.id in ids }
        _playlists.value = updated
        persist(updated)
        return incoming.size
    }

    private fun writeCover(id: String, base64: String): String? = runCatching {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        coverDir.mkdirs()
        val file = File(coverDir, "cover_${id}_${System.currentTimeMillis()}.jpg")
        file.writeBytes(bytes)
        file.absolutePath
    }.getOrNull()

    private const val COVER_MAX_PX = 1024

    /** Puts [song] at the end of the playlist at [browseId], unless it is there already. */
    fun addSong(browseId: String, song: Song) {
        val target = getPlaylist(browseId)?.id ?: return
        val updated = _playlists.value.map { playlist ->
            if (playlist.id != target || playlist.songs.any { it.videoId == song.videoId }) {
                playlist
            } else {
                playlist.copy(songs = playlist.songs + song)
            }
        }
        _playlists.value = updated
        persist(updated)
    }

    fun getPlaylist(id: String): LocalPlaylist? {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        return _playlists.value.firstOrNull { it.id == cleanId || it.id == id || it.browseId == id }
    }

    private fun persist(list: List<LocalPlaylist>) {
        if (!this::prefs.isInitialized) return
        runCatching {
            val jsonArray = JSONArray()
            for (playlist in list) {
                val pObj = JSONObject()
                pObj.put("id", playlist.id)
                pObj.put("title", playlist.title)
                pObj.put("coverPath", playlist.coverPath ?: "")
                val songsArray = JSONArray()
                for (song in playlist.songs) {
                    val sObj = JSONObject()
                    sObj.put("videoId", song.videoId)
                    sObj.put("title", song.title)
                    sObj.put("artist", song.artist)
                    sObj.put("thumbnailUrl", song.thumbnailUrl)
                    sObj.put("durationText", song.durationText)
                    sObj.put("artistId", song.artistId)
                    sObj.put("albumId", song.albumId)
                    sObj.put("albumName", song.albumName)
                    sObj.put("isVideo", song.isVideo)
                    songsArray.put(sObj)
                }
                pObj.put("songs", songsArray)
                jsonArray.put(pObj)
            }
            prefs.edit().putString(KEY_PLAYLISTS, jsonArray.toString()).apply()
        }
    }
}
