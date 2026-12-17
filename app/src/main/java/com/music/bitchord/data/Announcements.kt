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
            versionCode = 43,
            title = "SpideyFy diperbarui",
            body = """
                - Notifikasi update dari repo BitChord asli sudah dihapus.
                - Sekarang ada pengumuman otomatis setiap kali SpideyFy diperbarui.
            """.trimIndent(),
        ),
    )

    /** Pengumuman untuk build yang sedang jalan, atau null kalau tidak ada. */
    fun forVersion(versionCode: Int): Announcement? =
        ALL.firstOrNull { it.versionCode == versionCode }
}
