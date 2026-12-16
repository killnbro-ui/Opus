package com.opus.music.ui.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.opus.music.data.InnerTubeClient
import com.opus.music.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private data class LyricsCardTheme(
    val name: String,
    val start: Color,
    val mid: Color,
    val end: Color,
    val glow: Color,
    val text: Color,
    val muted: Color
)

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private val LYRICS_CARD_THEMES = listOf(
    LyricsCardTheme(
        name = "Aurora",
        start = Color(0xFF0E2A2B),
        mid = Color(0xFF153E47),
        end = Color(0xFF0B131E),
        glow = Color(0xFF5EEAD4),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFFB6D8D4)
    ),
    LyricsCardTheme(
        name = "Velvet",
        start = Color(0xFF3A102A),
        mid = Color(0xFF5C1B44),
        end = Color(0xFF170B1A),
        glow = Color(0xFFF472B6),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFFE4BDD2)
    ),
    LyricsCardTheme(
        name = "Ocean",
        start = Color(0xFF131B42),
        mid = Color(0xFF1D3E78),
        end = Color(0xFF0B1124),
        glow = Color(0xFF60A5FA),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFFBFD4F5)
    ),
    LyricsCardTheme(
        name = "Crimson",
        start = Color(0xFF5A1824),
        mid = Color(0xFF7D2433),
        end = Color(0xFF1D0B10),
        glow = Color(0xFFFB7185),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFFEAC2C9)
    ),
    LyricsCardTheme(
        name = "Sunset",
        start = Color(0xFFFDF2E9),
        mid = Color(0xFFF7DEC8),
        end = Color(0xFFECCBB4),
        glow = Color(0xFFFFB07C),
        text = Color(0xFF1A1614),
        muted = Color(0xFF6B584E)
    )
)

@Composable
fun ShareLyricsSheet(
    track: Track,
    selectedLines: List<String>,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var themeIdx by remember { mutableIntStateOf(0) } // 0..4 preset, -1 = Custom
    var customHue1 by remember { mutableFloatStateOf(265f) }
    var customHue2 by remember { mutableFloatStateOf(195f) }
    var customMood by remember { mutableIntStateOf(0) } // 0=Deep, 1=Vibrant, 2=Pastel
    var busy by remember { mutableStateOf(false) }

    val cardTheme = remember(themeIdx, customHue1, customHue2, customMood) {
        if (themeIdx in LYRICS_CARD_THEMES.indices) {
            LYRICS_CARD_THEMES[themeIdx]
        } else {
            val (cStart, cEnd, cGlow, isLight) = when (customMood) {
                1 -> Quadruple(
                    Color.hsv(customHue1, 0.78f, 0.56f),
                    Color.hsv(customHue2, 0.82f, 0.34f),
                    Color.hsv(customHue1, 0.68f, 0.96f),
                    false
                )
                2 -> Quadruple(
                    Color.hsv(customHue1, 0.22f, 0.96f),
                    Color.hsv(customHue2, 0.28f, 0.88f),
                    Color.hsv(customHue1, 0.45f, 0.98f),
                    true
                )
                else -> Quadruple(
                    Color.hsv(customHue1, 0.68f, 0.30f),
                    Color.hsv(customHue2, 0.72f, 0.14f),
                    Color.hsv(customHue1, 0.65f, 0.92f),
                    false
                )
            }
            val cMid = Color(
                red = (cStart.red * 0.55f + cEnd.red * 0.45f).coerceIn(0f, 1f),
                green = (cStart.green * 0.55f + cEnd.green * 0.45f).coerceIn(0f, 1f),
                blue = (cStart.blue * 0.55f + cEnd.blue * 0.45f).coerceIn(0f, 1f),
                alpha = 1f
            )
            LyricsCardTheme(
                name = "Custom",
                start = cStart,
                mid = cMid,
                end = cEnd,
                glow = cGlow,
                text = if (isLight) Color(0xFF1A1614) else Color(0xFFFFFFFF),
                muted = if (isLight) Color(0xFF5A4E48) else Color(0xFFD6DCE2)
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onDismiss)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(Color(0xFF121216))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Text(
                    text = "Share lyrics",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).padding(end = 48.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }

            Spacer(Modifier.height(10.dp))

            // Live Gradient Card Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(cardTheme.start, cardTheme.mid, cardTheme.end),
                            start = Offset(0f, 0f),
                            end = Offset(900f, 1100f)
                        )
                    )
                    .background(
                        Brush.radialGradient(
                            colors = listOf(cardTheme.glow.copy(alpha = 0.24f), Color.Transparent),
                            center = Offset(140f, 110f),
                            radius = 520f
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp))
                    .padding(24.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = InnerTubeClient.upgradeThumbUrl(track.thumbnail),
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                color = cardTheme.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = track.channel,
                                color = cardTheme.muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(22.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        selectedLines.forEach { line ->
                            Text(
                                text = line,
                                color = cardTheme.text,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 27.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(26.dp))

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = cardTheme.muted,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Opus",
                            color = cardTheme.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Gradient Background Swatches
            Text(
                text = "Background · ${cardTheme.name}",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LYRICS_CARD_THEMES.forEachIndexed { idx, theme ->
                    val sel = idx == themeIdx
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(theme.start, theme.mid, theme.end)
                                )
                            )
                            .border(
                                width = if (sel) 2.5.dp else 1.dp,
                                color = if (sel) Color.White else Color.White.copy(alpha = 0.28f),
                                shape = CircleShape
                            )
                            .clickable { themeIdx = idx }
                    )
                }
                val customSel = themeIdx == -1
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.sweepGradient(
                                listOf(
                                    Color.hsv(0f, 0.85f, 0.95f),
                                    Color.hsv(90f, 0.85f, 0.95f),
                                    Color.hsv(180f, 0.85f, 0.95f),
                                    Color.hsv(270f, 0.85f, 0.95f),
                                    Color.hsv(360f, 0.85f, 0.95f)
                                )
                            )
                        )
                        .border(
                            width = if (customSel) 2.5.dp else 1.dp,
                            color = if (customSel) Color.White else Color.White.copy(alpha = 0.28f),
                            shape = CircleShape
                        )
                        .clickable { themeIdx = -1 }
                ) {
                    Icon(
                        Icons.Rounded.Palette,
                        contentDescription = "Custom gradient",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (themeIdx == -1) {
                val rainbow = remember {
                    listOf(
                        Color.hsv(0f, 1f, 1f),
                        Color.hsv(60f, 1f, 1f),
                        Color.hsv(120f, 1f, 1f),
                        Color.hsv(180f, 1f, 1f),
                        Color.hsv(240f, 1f, 1f),
                        Color.hsv(300f, 1f, 1f),
                        Color.hsv(360f, 1f, 1f)
                    )
                }
                Spacer(Modifier.height(14.dp))
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    // Top color slider
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color.hsv(customHue1, 0.85f, 0.95f))
                                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                        )
                        Text("Top", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(44.dp))
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Brush.horizontalGradient(rainbow))
                            )
                            Slider(
                                value = customHue1,
                                onValueChange = { customHue1 = it },
                                valueRange = 0f..360f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.Transparent,
                                    inactiveTrackColor = Color.Transparent
                                )
                            )
                        }
                    }

                    // Bottom color slider
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color.hsv(customHue2, 0.85f, 0.95f))
                                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                        )
                        Text("Bottom", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(44.dp))
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Brush.horizontalGradient(rainbow))
                            )
                            Slider(
                                value = customHue2,
                                onValueChange = { customHue2 = it },
                                valueRange = 0f..360f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.Transparent,
                                    inactiveTrackColor = Color.Transparent
                                )
                            )
                        }
                    }

                    // Style pills: Deep / Vibrant / Pastel
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(0 to "Deep", 1 to "Vibrant", 2 to "Pastel").forEach { (mIdx, mLabel) ->
                            val sel = customMood == mIdx
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (sel) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
                                    .clickable { customMood = mIdx }
                                    .padding(vertical = 7.dp)
                            ) {
                                Text(
                                    text = mLabel,
                                    color = if (sel) Color.White else Color.White.copy(alpha = 0.68f),
                                    fontSize = 11.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Save image + Share buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        if (busy) return@OutlinedButton
                        busy = true
                        scope.launch {
                            val ok = saveLyricsCardToGallery(context, track, selectedLines, cardTheme)
                            busy = false
                            onToast(if (ok) "Saved to Pictures/Opus" else "Could not save image")
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Save image", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }

                Button(
                    onClick = {
                        if (busy) return@Button
                        busy = true
                        scope.launch {
                            val shared = shareLyricsCardImage(context, track, selectedLines, cardTheme)
                            busy = false
                            if (!shared) onToast("Could not share lyrics card")
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF111111)),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) {
                    if (busy) {
                        CircularProgressIndicator(color = Color(0xFF111111), strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Share", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

private suspend fun loadArtBitmap(context: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
    if (url.isBlank()) return@withContext null
    try {
        val loader = ImageLoader(context)
        val req = ImageRequest.Builder(context)
            .data(InnerTubeClient.upgradeThumbUrl(url))
            .allowHardware(false)
            .size(256)
            .build()
        val result = loader.execute(req)
        if (result is SuccessResult) {
            (result.drawable as? BitmapDrawable)?.bitmap
        } else null
    } catch (_: Exception) {
        null
    }
}

@Suppress("DEPRECATION")
private fun buildStaticLayout(text: String, paint: TextPaint, width: Int): StaticLayout {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(16f, 1f)
            .build()
    } else {
        StaticLayout(text, paint, width, Layout.Alignment.ALIGN_NORMAL, 1f, 16f, true)
    }
}

private suspend fun renderLyricsCardBitmap(
    context: Context,
    track: Track,
    lines: List<String>,
    theme: LyricsCardTheme
): Bitmap = withContext(Dispatchers.IO) {
    val art = loadArtBitmap(context, track.thumbnail)
    val cardW = 1080
    val pad = 88
    val textW = cardW - pad * 2
    val artSize = 132f

    val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.text.toArgb()
        textSize = 56f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val layouts = lines.map { buildStaticLayout(it, lyricPaint, textW) }
    val lineGap = 38
    val lyricsHeight = layouts.sumOf { it.height } + (layouts.size - 1).coerceAtLeast(0) * lineGap
    val cardH = (pad + artSize.toInt() + 84 + lyricsHeight + 136 + pad).coerceAtLeast(940)

    val bmp = Bitmap.createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    // Full-bleed edge-to-edge diagonal gradient (zero transparent corner clipping when shared!)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f,
            cardW.toFloat(), cardH.toFloat(),
            intArrayOf(theme.start.toArgb(), theme.mid.toArgb(), theme.end.toArgb()),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, cardW.toFloat(), cardH.toFloat(), bgPaint)

    // Soft ambient radial glow behind header for depth
    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            pad + artSize * 0.7f,
            pad + artSize * 0.6f,
            cardW * 0.68f,
            intArrayOf(theme.glow.copy(alpha = 0.26f).toArgb(), Color.Transparent.toArgb()),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, cardW.toFloat(), cardH.toFloat(), glowPaint)

    // Album art
    val artRect = RectF(pad.toFloat(), pad.toFloat(), pad + artSize, pad + artSize)
    if (art != null) {
        val saveCount = canvas.save()
        val path = android.graphics.Path().apply {
            addRoundRect(artRect, 26f, 26f, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(path)
        canvas.drawBitmap(art, null, artRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restoreToCount(saveCount)
    } else {
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.muted.copy(alpha = 0.25f).toArgb() }
        canvas.drawRoundRect(artRect, 26f, 26f, placeholderPaint)
    }

    // Track title + artist
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.text.toArgb()
        textSize = 44f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.muted.toArgb()
        textSize = 34f
        typeface = Typeface.DEFAULT
    }
    val metaX = pad + artSize + 36f
    val maxMetaW = (cardW - pad - metaX).coerceAtLeast(100f)
    val safeTitle = android.text.TextUtils.ellipsize(track.title, TextPaint(titlePaint), maxMetaW, android.text.TextUtils.TruncateAt.END).toString()
    val safeArtist = android.text.TextUtils.ellipsize(track.channel, TextPaint(artistPaint), maxMetaW, android.text.TextUtils.TruncateAt.END).toString()
    canvas.drawText(safeTitle, metaX, pad + 58f, titlePaint)
    canvas.drawText(safeArtist, metaX, pad + 108f, artistPaint)

    // Lyric lines
    var curY = pad + artSize + 84f
    for (layout in layouts) {
        canvas.save()
        canvas.translate(pad.toFloat(), curY)
        layout.draw(canvas)
        canvas.restore()
        curY += layout.height + lineGap
    }

    // Watermark
    val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.muted.toArgb()
        textSize = 34f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText("♪  Opus", pad.toFloat(), (cardH - pad).toFloat(), brandPaint)
    bmp
}

private suspend fun saveLyricsCardToGallery(
    context: Context,
    track: Track,
    lines: List<String>,
    theme: LyricsCardTheme
): Boolean = withContext(Dispatchers.IO) {
    try {
        val bmp = renderLyricsCardBitmap(context, track, lines, theme)
        val fileName = "opus_lyrics_${System.currentTimeMillis()}.png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Opus")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return@withContext false
            true
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Opus").apply { mkdirs() }
            val outFile = File(dir, fileName)
            FileOutputStream(outFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            true
        }
    } catch (_: Exception) {
        false
    }
}

private suspend fun shareLyricsCardImage(
    context: Context,
    track: Track,
    lines: List<String>,
    theme: LyricsCardTheme
): Boolean {
    val file = withContext(Dispatchers.IO) {
        try {
            val bmp = renderLyricsCardBitmap(context, track, lines, theme)
            val dir = File(context.cacheDir, "shared_lyrics").apply { mkdirs() }
            val outFile = File(dir, "opus_lyrics_share.png")
            FileOutputStream(outFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            outFile
        } catch (_: Exception) {
            null
        }
    } ?: return false

    return try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.channel}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share lyrics"))
        true
    } catch (_: Exception) {
        false
    }
}
