package com.music.bitchord.ui.replay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.music.bitchord.data.stats.ListeningStats
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.data.stats.ReplaySummary
import kotlin.math.*

private val Paper = Color(0xFFF5F1EE)
private val Ink = Color(0xFF100C14)
private val Red = Color(0xFFEB2D46)
private val Tints = listOf(Red, Color(0xFF465ADC), Color(0xFFF5AA32), Color(0xFF28AA8C), Color(0xFF9650C8))
private val Seconds = floatArrayOf(4f, 5f, 7f, 6f, 8f, 8f)

private fun spring(x: Float): Float = if (x <= 0f) 0f else 1f - exp(-5.5f * x) * cos(6.5f * x)
private fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * it * (it * (it * 6 - 15) + 10) }

/** Wrapped layar penuh. Semua angka dan cover berasal dari riwayat putar tahun ini. */
@Composable
fun SpideyfyWrapped(onStart: (ReplaySummary) -> Unit, onClose: () -> Unit) {
    var data by remember { mutableStateOf<ReplaySummary?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val s = ListeningStats.summary(ReplayPeriod.THIS_YEAR)
        data = s
        if (!s.isEmpty) onStart(s)
    }
    LaunchedEffect(page, data != null) {
        t = 0f
        val start = withFrameNanos { it }
        while (t < Seconds[page]) t = (withFrameNanos { it } - start) / 1e9f
        if (page < Seconds.lastIndex) page++
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Paper)
                .drawBehind {
                    listOf(Red, Tints[4], Tints[2], Tints[1]).forEachIndexed { i, c ->
                        val a = t * .35f + page * 2f + i * 1.7f
                        val o = Offset(size.width * (.5f + .5f * sin(a)), size.height * (.5f + .45f * cos(a * .8f)))
                        drawCircle(Brush.radialGradient(listOf(c.copy(alpha = .28f), Color.Transparent), o, size.width * .8f), size.width * .8f, o)
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        page = (if (p.x < size.width / 3) page - 1 else page + 1).coerceIn(0, Seconds.lastIndex)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val fit = min(maxWidth / 360.dp, maxHeight / 700.dp)
            Box(
                Modifier.requiredSize(360.dp, 700.dp).graphicsLayer {
                    // Masuk dari kedalaman di tiap halaman.
                    val e = smooth(t / .8f)
                    scaleX = fit * (.6f + .4f * e)
                    scaleY = scaleX
                    alpha = smooth(t / .4f)
                },
                contentAlignment = Alignment.Center,
            ) {
                val s = data
                when {
                    s == null -> Label("Menyiapkan…", 20)
                    s.isEmpty -> Label("Belum ada lagu yang diputar tahun ini", 18)
                    else -> Page(page, t, s)
                }
            }
            Text("✕", color = Ink, fontSize = 24.sp, modifier = Modifier.align(Alignment.TopEnd)
                .statusBarsPadding().padding(16.dp).pointerInput(Unit) { detectTapGestures { onClose() } })
        }
    }
}

@Composable
private fun BoxScope.Page(page: Int, t: Float, s: ReplaySummary) {
    val songs = s.songRows(5)
    val artists = s.artistRows(5)
    val covers = s.songRows(12).map { it.artworkUrl }
    when (page) {
        0 -> {
            covers.forEachIndexed { i, url ->
                val e = spring(t - i * .06f)
                val away = smooth((t - 1.4f) / .9f)
                Cover(url, i, 96.dp, Modifier.graphicsLayer {
                    translationX = ((i % 3 - 1) * 112).dp.toPx() * (1f + .6f * away)
                    translationY = ((i / 3 - 1.5f) * 112).dp.toPx() * (1f + .7f * away) + (1f - e) * 700.dp.toPx()
                    rotationY = 30f - t * 8f
                    rotationX = 10f
                })
            }
            Column(Modifier.graphicsLayer {
                val e = spring(t - 1.5f)
                scaleX = e; scaleY = e; rotationY = (1f - e) * 70f
            }, horizontalAlignment = Alignment.CenterHorizontally) {
                Label("Spideyfy", 64, Red)
                Label("Wrapped", 40)
            }
        }
        1 -> {
            covers.take(8).forEachIndexed { i, url ->
                val a = i * (2f * PI.toFloat() / 8) + t * .6f
                Cover(url, i, 64.dp, Modifier.graphicsLayer {
                    translationX = cos(a) * 150.dp.toPx()
                    translationY = sin(a) * 250.dp.toPx()
                    scaleX = 1f + .25f * sin(a); scaleY = scaleX
                    rotationY = cos(a) * 55f
                })
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(grouped((s.minutes * smooth(t / 2.8f)).toLong()), 62, Red)
                Label("menit mendengarkan", 22)
            }
        }
        2 -> Column(Modifier.graphicsLayer {
            rotationY = 38f * (1f - smooth((t - 1f) / 4f)); cameraDistance = 14f * density
        }) {
            Label("Top 5 Lagumu", 30)
            Spacer(Modifier.height(16.dp))
            songs.forEachIndexed { i, row ->
                SongRow(row, i, Modifier.graphicsLayer { translationX = (1f - spring(t - i * .2f)) * 500.dp.toPx() })
            }
        }
        3 -> {
            val liked = t > 1.6f
            Column(
                Modifier.graphicsLayer {
                    rotationY = 22f * (1f - smooth(t / 2.5f)) - 8f * smooth((t - 2.5f) / 3f)
                    cameraDistance = 14f * density
                    translationY = (1f - spring(t)) * 600.dp.toPx()
                    shadowElevation = 20.dp.toPx()
                    shape = RoundedCornerShape(20.dp); clip = true
                }.width(310.dp).background(Color.White).padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).background(Red, CircleShape), Alignment.Center) { Label("S", 16, Color.White) }
                    Spacer(Modifier.width(8.dp)); Label("spideyfy", 15)
                }
                Spacer(Modifier.height(10.dp))
                Box(contentAlignment = Alignment.Center) {
                    Column { songs.forEachIndexed { i, row -> SongRow(row, i, Modifier) } }
                    val pop = spring((t - 1.6f) * 1.5f) * (1f - smooth((t - 2.4f) / .4f))
                    Text("♥", color = Color.White, fontSize = 150.sp, modifier = Modifier.graphicsLayer { scaleX = pop; scaleY = pop })
                }
                Label(if (liked) "♥" else "♡", 30, if (liked) Red else Ink)
                val likes = if (liked) (s.totalPlays * smooth((t - 1.6f) / 2.5f)).toLong() else 0L
                Label("${grouped(likes)} suka", 14)
                Label("#SpideyfyWrapped", 13, Tints[1])
            }
            if (liked) repeat(10) { i ->
                val u = t - 1.7f - i * .18f
                if (u > 0f) Text("♥", color = Red, fontSize = (22 + i % 3 * 10).sp, modifier = Modifier.graphicsLayer {
                    translationX = ((i * 137 % 300) - 150).dp.toPx()
                    translationY = (320f - u * 260f).dp.toPx()
                    rotationY = u * 140f
                })
            }
        }
        4 -> {
            Label("Artis teratasmu", 28, modifier = Modifier.align(Alignment.TopCenter).padding(top = 90.dp))
            val pos = (artists.size - 1) * (1f - smooth(t / 5f))
            artists.indices.sortedByDescending { abs(it - pos) }.forEach { i ->
                val o = i - pos
                Column(
                    Modifier.graphicsLayer {
                        translationX = sin(o * .75f) * 220.dp.toPx()
                        rotationY = (-o * 40f).coerceIn(-60f, 60f)
                        scaleX = 1f - min(abs(o), 2f) * .2f; scaleY = scaleX
                        shadowElevation = 18.dp.toPx()
                        shape = RoundedCornerShape(24.dp); clip = true
                    }.width(230.dp).background(Tints[(i + 1) % 5]).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Cover(artists[i].artworkUrl, i, 198.dp, Modifier)
                    Spacer(Modifier.height(16.dp))
                    Label(artists[i].title, 22, Color.White)
                    Label("#${i + 1} • ${artists[i].plays}× diputar", 13, Color.White)
                }
            }
        }
        else -> Column(
            Modifier.graphicsLayer {
                rotationY = (1f - smooth(t / 2f)) * -90f + 10f * sin(t)
                cameraDistance = 14f * density
                shadowElevation = 20.dp.toPx()
                shape = RoundedCornerShape(28.dp); clip = true
            }.width(310.dp).background(Color.White).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Label("Tahunmu di Spideyfy", 22)
            Spacer(Modifier.height(16.dp))
            Cover(songs.firstOrNull()?.artworkUrl, 0, 200.dp, Modifier)
            Spacer(Modifier.height(16.dp))
            Fact("Menit", grouped(s.minutes))
            Fact("Lagu teratas", songs.firstOrNull()?.title ?: "-")
            Fact("Artis teratas", artists.firstOrNull()?.title ?: "-")
            Fact("Genre", s.genres.firstOrNull()?.title ?: "-")
        }
    }
}

@Composable
private fun Label(text: String, size: Int, color: Color = Ink, modifier: Modifier = Modifier) =
    Text(text, modifier, color, fontSize = size.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
private fun Cover(url: String?, index: Int, side: Dp, modifier: Modifier) =
    AsyncImage(url, null, modifier.size(side).clip(RoundedCornerShape(12.dp)).background(Tints[index % 5]), contentScale = ContentScale.Crop)

@Composable
private fun SongRow(row: ReplayRow, index: Int, modifier: Modifier) =
    Row(
        modifier.padding(vertical = 4.dp).width(282.dp).background(Ink, RoundedCornerShape(14.dp)).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label("${row.rank}", 18, Red, Modifier.width(26.dp))
        Cover(row.artworkUrl, index, 48.dp, Modifier)
        Column(Modifier.padding(start = 10.dp)) {
            Text(row.title, color = Paper, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(row.subtitle.orEmpty(), color = Paper.copy(alpha = .6f), fontSize = 12.sp, maxLines = 1)
        }
    }

@Composable
private fun Fact(name: String, value: String) =
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.SpaceBetween) {
        Text(name, color = Color.Gray, fontSize = 14.sp)
        Text(value, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
    }
