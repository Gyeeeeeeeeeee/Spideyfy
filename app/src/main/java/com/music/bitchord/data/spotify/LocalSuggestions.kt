package com.music.bitchord.data.spotify

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Pencarian dan rekomendasi lagu untuk playlist di perangkat (LocalPlaylistStore).
 *
 * Rekomendasi mengikuti selera: diambil dari artis yang paling baru ada di
 * playlist, lalu hasilnya digabung bergantian supaya variatif.
 */
object LocalSuggestions {
    private val SUFFIXES = listOf("lagu populer", "terbaik", "hits", "terbaru", "lagu pilihan", "mix", "favorit")
    private val FALLBACK = listOf("lagu populer indonesia", "top hits", "lagu pilihan terbaik")

    /** Pintasan genre / mood di sheet Tambahkan lagu. */
    val GENRES: List<String> = listOf(
        "Pop Indonesia", "Indie", "Galau", "Santai", "Semangat", "Romantis",
        "Dangdut", "Rock", "Hip-hop", "K-Pop", "Lo-fi", "Akustik",
    )

    private fun artistOf(song: Song): String =
        song.artist.split(",", "&", " x ", " feat", " ft.").first().trim()

    /** Cari lagu (bukan album/artis). */
    suspend fun search(query: String): List<Song> =
        YtMusicRepository.search(query, SearchFilter.SONGS)
            .getOrNull()
            .orEmpty()
            .mapNotNull { row ->
                when (row) {
                    is SearchResult.TopTrack -> row.song
                    is SearchResult.Track -> row.song
                    else -> null
                }
            }
            .filter { it.videoId.isNotBlank() }

    /**
     * Rekomendasi dari selera [seeds] (lagu yang terbaru di depan akhir daftar).
     * Lagu yang sudah ada di [exclude] tidak ikut.
     */
    suspend fun forTaste(seeds: List<Song>, exclude: Set<String>, limit: Int = 30): List<Song> {
        val artists = seeds.asReversed()
            .map(::artistOf)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .take(3)
        val queries = if (artists.isEmpty()) FALLBACK else artists.map { "$it ${SUFFIXES.random()}" }
        val lists = coroutineScope {
            queries.map { q -> async { runCatching { search(q) }.getOrDefault(emptyList()) } }
                .map { it.await() }
        }
        val seen = HashSet(exclude)
        val merged = ArrayList<Song>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        var i = 0
        while (i < longest && merged.size < limit) {
            for (list in lists) {
                val s = list.getOrNull(i) ?: continue
                if (seen.add(s.videoId)) merged.add(s)
                if (merged.size >= limit) break
            }
            i++
        }
        return merged
    }
}
