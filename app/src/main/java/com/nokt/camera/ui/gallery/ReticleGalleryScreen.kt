package com.nokt.camera.ui.gallery

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.frame.ExifMetadata
import com.nokt.camera.frame.ExifMetadataReader
import com.nokt.camera.gl.HistogramData
import com.nokt.camera.storage.SettingsStore
import com.nokt.camera.storage.UserSettings
import com.nokt.camera.ui.components.GlassPill
import com.nokt.camera.ui.components.RangefinderCard
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import com.nokt.camera.ui.viewfinder.LiveHistogramWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class ReticleMediaItem(
    val uri: Uri,
    val displayName: String,
    val dateAddedSec: Long,
    val isVideo: Boolean,
    val durationMs: Long = 0L
)

private enum class GalleryFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    FAVORITES("Favorites")
}

@Composable
fun ReticleGalleryScreen(
    settingsStore: SettingsStore,
    onOpenInLab: (Uri, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by settingsStore.settingsFlow.collectAsState(initial = UserSettings())

    var items by remember { mutableStateOf<List<ReticleMediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var activeFilter by remember { mutableStateOf(GalleryFilter.ALL) }
    var selectedItem by remember { mutableStateOf<ReticleMediaItem?>(null) }

    fun reload() {
        scope.launch {
            isLoading = true
            items = withContext(Dispatchers.IO) { queryReticleMedia(context) }
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val filtered = remember(items, activeFilter, settings.favoriteMediaUris) {
        when (activeFilter) {
            GalleryFilter.ALL -> items
            GalleryFilter.PHOTOS -> items.filter { !it.isVideo }
            GalleryFilter.VIDEOS -> items.filter { it.isVideo }
            GalleryFilter.FAVORITES -> items.filter { it.uri.toString() in settings.favoriteMediaUris }
        }
    }

    if (selectedItem != null) {
        val initialIdx = filtered.indexOfFirst { it.uri == selectedItem!!.uri }.coerceAtLeast(0)
        MediaDetailViewer(
            items = if (filtered.isNotEmpty()) filtered else listOf(selectedItem!!),
            initialIndex = initialIdx,
            favoriteUris = settings.favoriteMediaUris,
            onToggleFavorite = { uriStr ->
                scope.launch { settingsStore.toggleFavoriteMedia(uriStr) }
            },
            onOpenInLab = { uri, isVideo ->
                selectedItem = null
                onOpenInLab(uri, isVideo)
            },
            onDelete = { item ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }.getOrDefault(false)
                    }
                    if (ok) {
                        selectedItem = null
                        reload()
                    } else {
                        Toast.makeText(context, "Could not delete item (system protection)", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onClose = { selectedItem = null }
        )
        return
    }

    val groupedByDate = remember(filtered) {
        filtered.groupBy { formatDateSectionHeader(it.dateAddedSec) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = NoktColors.TextPrimary
                        )
                    }
                    Column {
                        Text(
                            text = "Library",
                            style = MaterialTheme.typography.headlineSmall,
                            color = NoktColors.TextPrimary
                        )
                        Text(
                            text = "${filtered.size} items · DCIM/Reticle",
                            style = NoktTextStyles.TelemetrySmall,
                            color = NoktColors.TextSecondary
                        )
                    }
                }
            }

            when {
                isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                    }
                }
                filtered.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "No Captures Yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = NoktColors.TextPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Photos and 3D LUT videos captured in Reticle appear here automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NoktColors.TextSecondary
                            )
                        }
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 84.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        groupedByDate.forEach { (dateLabel, groupItems) ->
                            item(key = "hdr_$dateLabel", span = { GridItemSpan(3) }) {
                                Text(
                                    text = dateLabel,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 8.dp)
                                )
                            }
                            items(groupItems, key = { it.uri.toString() }) { item ->
                                GalleryGridTile(
                                    item = item,
                                    isFavorite = item.uri.toString() in settings.favoriteMediaUris,
                                    onClick = { selectedItem = item }
                                )
                            }
                        }
                    }
                }
            }
        }

        // iOS 26 Photos Floating Liquid Glass Bottom Filter Pill
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(NoktColors.LiquidGlassActiveFill)
                .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            GalleryFilter.entries.forEach { f ->
                val sel = f == activeFilter
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (sel) Color(0x99383844) else Color.Transparent)
                            .clickable { activeFilter = f }
                            .padding(horizontal = 13.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = f.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (sel) Color.White else Color.White.copy(alpha = 0.65f)
                        )
                    }
            }
        }
    }
}

private fun formatDateSectionHeader(dateAddedSec: Long): String {
    if (dateAddedSec <= 0L) return "Recent"
    val calNow = Calendar.getInstance()
    val calItem = Calendar.getInstance().apply { timeInMillis = dateAddedSec * 1000L }
    val sameYear = calNow.get(Calendar.YEAR) == calItem.get(Calendar.YEAR)
    val dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calItem.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "Today"
        sameYear && dayDiff == 1 -> "Yesterday"
        sameYear -> SimpleDateFormat("MMM d", Locale.US).format(Date(dateAddedSec * 1000L))
        else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(dateAddedSec * 1000L))
    }
}

@Composable
private fun GalleryGridTile(
    item: ReticleMediaItem,
    isFavorite: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(item.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.uri) {
        thumb = withContext(Dispatchers.IO) { loadThumbnailBitmap(context, item, 320) }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(NoktColors.SurfaceElevated)
            .clickable(onClick = onClick)
    ) {
        val bmp = thumb
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (isFavorite) {
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = "Favorite",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(14.dp)
            )
        }
        if (item.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = formatDurationMs(item.durationMs),
                    style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.sp),
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun MediaDetailViewer(
    items: List<ReticleMediaItem>,
    initialIndex: Int,
    favoriteUris: Set<String>,
    onToggleFavorite: (String) -> Unit,
    onOpenInLab: (Uri, Boolean) -> Unit,
    onDelete: (ReticleMediaItem) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val pagerState = rememberPagerState(initialPage = initialIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    val item = items[pagerState.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0))]
    val isFavorite = item.uri.toString() in favoriteUris

    var exif by remember(item.uri) { mutableStateOf(ExifMetadata()) }
    var histogram by remember(item.uri) { mutableStateOf(HistogramData()) }
    var showInfoPanel by remember { mutableStateOf(false) }
    var showChrome by remember { mutableStateOf(true) }

    LaunchedEffect(item.uri) {
        val loaded = withContext(Dispatchers.IO) {
            val bmp = loadThumbnailBitmap(context, item, 1200)
            val meta = if (!item.isVideo) ExifMetadataReader.readFromUri(context, item.uri) else ExifMetadata()
            val hist = if (bmp != null) computeBitmapHistogram(bmp) else HistogramData()
            meta to hist
        }
        exif = loaded.first
        histogram = loaded.second
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
    ) {
        // Full-Screen Swipeable HorizontalPager with Pinch-to-Zoom & Double-Tap 2× Zoom!
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val pageItem = items[page]
            var pageBmp by remember(pageItem.uri) { mutableStateOf<Bitmap?>(null) }
            var scale by remember(pageItem.uri) { mutableStateOf(1f) }
            var pan by remember(pageItem.uri) { mutableStateOf(Offset.Zero) }

            LaunchedEffect(pageItem.uri) {
                pageBmp = withContext(Dispatchers.IO) { loadThumbnailBitmap(context, pageItem, 1600) }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(pageItem.uri) {
                        detectTapGestures(
                            onTap = { showChrome = !showChrome },
                            onDoubleTap = {
                                if (scale > 1.2f) {
                                    scale = 1f
                                    pan = Offset.Zero
                                } else {
                                    scale = 2.2f
                                }
                            }
                        )
                    }
                    .pointerInput(pageItem.uri) {
                        detectTransformGestures { _, panChange, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            pan = if (nextScale > 1.02f) pan + panChange else Offset.Zero
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = pageBmp
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = pageItem.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = pan.x,
                                translationY = pan.y
                            )
                    )
                } else {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                }

                if (pageItem.isVideo) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(NoktColors.LiquidGlassActiveFill)
                            .border(0.75.dp, NoktColors.LiquidGlassSpecularBorder, CircleShape)
                            .clickable {
                                val playIntent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(pageItem.uri, "video/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(playIntent) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play Video", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                }
            }
        }

        // Translucent Top Bar (hides smoothly on tap just like Apple Photos!)
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = item.displayName, style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextPrimary)
                    if (!item.isVideo) {
                        Text(text = exif.formatTelemetryLine(), style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.5.sp), color = NoktColors.TextSecondary)
                    }
                }
                IconButton(onClick = { showInfoPanel = !showInfoPanel }) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = "EXIF Info",
                        tint = if (showInfoPanel) Color.White else NoktColors.TextSecondary
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(bottom = 8.dp)
            ) {
                if (showInfoPanel) {
                    RangefinderCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(text = exif.formatDeviceLabel(), style = MaterialTheme.typography.titleSmall, color = NoktColors.TextPrimary)
                                    Text(text = exif.formatTelemetryLine(), style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextSecondary)
                                }
                                if (!item.isVideo) {
                                    LiveHistogramWidget(data = histogram, mode = HistogramMode.RGB)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onOpenInLab(item.uri, item.isVideo) }) {
                        Icon(Icons.Filled.Tune, contentDescription = "Edit in Lab", tint = Color.White)
                    }
                    IconButton(onClick = { onToggleFavorite(item.uri.toString()) }) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "Favorite",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = if (item.isVideo) "video/*" else "image/*"
                                putExtra(Intent.EXTRA_STREAM, item.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(share, "Share")) }
                        }
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = "Share", tint = Color.White)
                    }
                    IconButton(onClick = { onDelete(item) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = NoktColors.AccentOpticalRed)
                    }
                }
            }
        }
    }
}

private fun queryReticleMedia(context: Context): List<ReticleMediaItem> {
    val result = mutableListOf<ReticleMediaItem>()
    val resolver = context.contentResolver

    // 1. Photos in DCIM/Reticle
    val imgProj = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_ADDED
    )
    val imgSel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
    } else {
        "${MediaStore.Images.Media.DATA} LIKE ?"
    }
    runCatching {
        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            imgProj,
            imgSel,
            arrayOf("%Reticle%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                result.add(
                    ReticleMediaItem(
                        uri = uri,
                        displayName = c.getString(nameCol) ?: "Photo",
                        dateAddedSec = c.getLong(dateCol),
                        isVideo = false
                    )
                )
            }
        }
    }

    // 2. Videos in DCIM/Reticle
    val vidProj = arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DURATION
    )
    val vidSel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
    } else {
        "${MediaStore.Video.Media.DATA} LIKE ?"
    }
    runCatching {
        resolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            vidProj,
            vidSel,
            arrayOf("%Reticle%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                result.add(
                    ReticleMediaItem(
                        uri = uri,
                        displayName = c.getString(nameCol) ?: "Video",
                        dateAddedSec = c.getLong(dateCol),
                        isVideo = true,
                        durationMs = c.getLong(durCol)
                    )
                )
            }
        }
    }

    return result.sortedByDescending { it.dateAddedSec }
}

private fun loadThumbnailBitmap(context: Context, item: ReticleMediaItem, maxDim: Int): Bitmap? {
    return runCatching {
        if (item.isVideo) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(context, item.uri)
                mmr.getFrameAtTime(0L)
            } finally {
                mmr.release()
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && maxDim <= 400) {
            context.contentResolver.loadThumbnail(item.uri, Size(maxDim, maxDim), null)
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val longest = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
            var sample = 1
            while (longest / (sample * 2) >= maxDim) sample *= 2
            val dec = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, dec) }
        }
    }.getOrNull()
}

private fun computeBitmapHistogram(bmp: Bitmap): HistogramData {
    val scaled = Bitmap.createScaledBitmap(bmp, 48, 48, false)
    val luma = FloatArray(64)
    val red = FloatArray(64)
    val green = FloatArray(64)
    val blue = FloatArray(64)
    val pixels = IntArray(48 * 48)
    scaled.getPixels(pixels, 0, 48, 0, 0, 48, 48)
    scaled.recycle()
    for (p in pixels) {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val l = (0.2126f * r + 0.7152f * g + 0.0722f * b)
        luma[((l / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
        red[((r / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
        green[((g / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
        blue[((b / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
    }
    listOf(luma, red, green, blue).forEach { arr ->
        val maxV = arr.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        for (i in arr.indices) arr[i] = (arr[i] / maxV).coerceIn(0f, 1f)
    }
    return HistogramData(luma = luma, red = red, green = green, blue = blue)
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}
