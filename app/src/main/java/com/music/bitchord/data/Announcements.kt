package com.music.bitchord.data

/**
 * Pengumuman "yang baru" milik SpideyFy sendiri, tampil SEKALI di launch
 * pertama setelah APK versi baru terpasang. Tidak butuh internet / GitHub.
 *
 * CARA PAKAI SETIAP KALI UPDATE:
 *  1. Naikkan `bitchordVersionCode` (dan versionName) di build.gradle.kts.
 *  2. Tambahkan satu entri baru di [ALL] dengan `versionCode` yang sama.
 *  3. Build & install -> dialog muncul otomatis sekali.
 *
 * Isi [body] boleh Markdown (bullet, **tebal**, dll).
 */
object Announcements {

    data class Announcement(
        val versionCode: Int,
        val title: String,
        val body: String,
    )

    val ALL: List<Announcement> = listOf(
        Announcement(
            versionCode = 47,
            title = "Spideyfy Wrapped",
            body = "- Wrapped 3D dari lagu yang kamu putar tahun ini. Buka Replay, lalu ketuk **Spideyfy Wrapped**.",
        ),
        Announcement(
            versionCode = 46,
            title = "SpideyFy 1.11.1",
            body = """
                - Digabung dengan BitChord 1.11.1: fitur dan perbaikan terbaru ikut masuk.
                - Dynamic Island, playlist lokal, dan Tambahkan lagu tetap ada.
                - Update sekarang dicek dari repo SpideyFy sendiri, dan ada pengumuman otomatis seperti ini.
            """.trimIndent(),
        ),
    )

    /** Pengumuman untuk build yang sedang jalan, atau null kalau tidak ada. */
    fun forVersion(versionCode: Int): Announcement? =
        ALL.firstOrNull { it.versionCode == versionCode }
}
