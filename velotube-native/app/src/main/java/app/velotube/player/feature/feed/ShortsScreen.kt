package app.velotube.player.feature.feed

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.velotube.player.core.model.DislikeStats
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeComment
import app.velotube.player.core.model.formatCompactCount
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ShortsUiState(
    val shorts: List<VideoItem> = emptyList(),
    val commentsByVideoId: Map<String, List<YouTubeComment>> = emptyMap(),
    val dislikeStatsByVideoId: Map<String, DislikeStats> = emptyMap(),
    val likedVideoIds: Set<String> = emptySet(),
    val dislikedVideoIds: Set<String> = emptySet(),
    val savedVideoIds: Set<String> = emptySet(),
    val subscribedChannelIds: Set<String> = emptySet(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Stateless vertical Shorts pager with double-tap heart burst animation, glass right-edge action
 * stack (44.dp circles), comments bottom sheet, and bottom-left channel/subscribe/title overlay.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortsScreen(
    uiState: ShortsUiState,
    onRefresh: () -> Unit,
    onActiveShortChanged: (VideoItem) -> Unit,
    onToggleLike: (VideoItem) -> Unit,
    onToggleDislike: (VideoItem) -> Unit,
    onOpenComments: (VideoItem) -> Unit,
    onToggleSave: (VideoItem) -> Unit,
    onShare: (VideoItem) -> Unit,
    onToggleSubscribe: (VideoItem) -> Unit,
    onLoadMore: () -> Unit = {},
    onChannelClick: (String) -> Unit = {},
    onOpenVideo: (VideoItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var activeCommentsVideo by remember { mutableStateOf<VideoItem?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when {
            uiState.isLoading && uiState.shorts.isEmpty() -> {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            uiState.shorts.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = uiState.errorMessage ?: "Belum ada Shorts tersedia",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Button(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Muat Ulang")
                    }
                }
            }

            else -> {
                val pagerState = rememberPagerState(pageCount = { uiState.shorts.size })

                LaunchedEffect(pagerState.currentPage, uiState.shorts.size) {
                    uiState.shorts.getOrNull(pagerState.currentPage)?.let(onActiveShortChanged)
                    if (uiState.shorts.isNotEmpty() &&
                        pagerState.currentPage >= uiState.shorts.size - 3 &&
                        !uiState.isLoading &&
                        !uiState.isLoadingMore
                    ) {
                        onLoadMore()
                    }
                }

                VerticalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    key = { index -> uiState.shorts.getOrNull(index)?.videoId ?: index },
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val short = uiState.shorts[page]
                    val isLiked = short.videoId in uiState.likedVideoIds
                    val isDisliked = short.videoId in uiState.dislikedVideoIds
                    val isSaved = short.videoId in uiState.savedVideoIds
                    val isSubscribed = short.channelId in uiState.subscribedChannelIds
                    val stats = uiState.dislikeStatsByVideoId[short.videoId]
                    val isCurrentPage = page == pagerState.currentPage

                    ShortPageItem(
                        video = short,
                        stats = stats,
                        isCurrentPage = isCurrentPage,
                        isLiked = isLiked,
                        isDisliked = isDisliked,
                        isSaved = isSaved,
                        isSubscribed = isSubscribed,
                        onToggleLike = { onToggleLike(short) },
                        onToggleDislike = { onToggleDislike(short) },
                        onOpenComments = {
                            onOpenComments(short)
                            activeCommentsVideo = short
                        },
                        onToggleSave = { onToggleSave(short) },
                        onShare = { onShare(short) },
                        onToggleSubscribe = { onToggleSubscribe(short) },
                        onChannelClick = { onChannelClick(short.channelId) },
                        onOpenVideo = { onOpenVideo(short) },
                    )
                }
            }
        }

        // Top overlay header with 1-tap refresh button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Shorts",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.42f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Muat ulang Shorts",
                    tint = Color.White,
                )
            }
        }
    }

    activeCommentsVideo?.let { video ->
        val comments = uiState.commentsByVideoId[video.videoId].orEmpty()
        ShortsCommentsBottomSheet(
            comments = comments,
            onDismiss = { activeCommentsVideo = null },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ShortPageItem(
    video: VideoItem,
    stats: DislikeStats?,
    isCurrentPage: Boolean,
    isLiked: Boolean,
    isDisliked: Boolean,
    isSaved: Boolean,
    isSubscribed: Boolean,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onOpenComments: () -> Unit,
    onToggleSave: () -> Unit,
    onShare: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onChannelClick: () -> Unit,
    onOpenVideo: () -> Unit,
) {
    var titleExpanded by remember(video.videoId) { mutableStateOf(false) }
    var showHeartBurst by remember(video.videoId) { mutableStateOf(false) }
    val heartScale = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(video.videoId, isLiked) {
                detectTapGestures(
                    onDoubleTap = {
                        if (!isLiked) onToggleLike()
                        showHeartBurst = true
                        scope.launch {
                            heartScale.snapTo(0.4f)
                            heartScale.animateTo(
                                targetValue = 1.25f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessLow,
                                ),
                            )
                            delay(280)
                            showHeartBurst = false
                            heartScale.snapTo(0f)
                        }
                    },
                )
            },
    ) {
        // Poster / fallback thumbnail behind the inline player
        AsyncImage(
            model = video.thumbnail,
            contentDescription = video.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // Lightweight inline Shorts WebView playback on the active page only
        if (isCurrentPage) {
            val safeId = remember(video.videoId) {
                video.videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
            }
            var webViewRef by remember(safeId) { mutableStateOf<WebView?>(null) }
            val embedUrl = remember(safeId) {
                "https://www.youtube.com/embed/$safeId?autoplay=1&loop=1&playlist=$safeId&playsinline=1&controls=1&rel=0&modestbranding=1"
            }
            val embedHtml = remember(embedUrl) {
                """
                <!DOCTYPE html>
                <html>
                <head>
                  <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
                  <style>
                    html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
                    iframe{position:fixed;inset:0;width:100%;height:100%;border:0;}
                  </style>
                </head>
                <body>
                  <iframe src="$embedUrl" allow="autoplay; encrypted-media; picture-in-picture" allowfullscreen></iframe>
                </body>
                </html>
                """.trimIndent()
            }

            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        webChromeClient = WebChromeClient()
                        webViewClient = WebViewClient()
                        tag = safeId
                        loadDataWithBaseURL(
                            "https://www.youtube.com",
                            embedHtml,
                            "text/html",
                            "utf-8",
                            null,
                        )
                        webViewRef = this
                    }
                },
                update = { wv ->
                    if (wv.tag != safeId) {
                        wv.tag = safeId
                        wv.loadDataWithBaseURL(
                            "https://www.youtube.com",
                            embedHtml,
                            "text/html",
                            "utf-8",
                            null,
                        )
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            DisposableEffect(safeId) {
                onDispose {
                    webViewRef?.apply {
                        stopLoading()
                        loadUrl("about:blank")
                        destroy()
                    }
                    webViewRef = null
                }
            }
        }

        // Subtle top/bottom gradient scrims for guaranteed legibility over video frames
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.80f)),
                    ),
                ),
        )

        // Double-tap heart burst animation
        AnimatedVisibility(
            visible = showHeartBurst,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Icon(
                imageVector = Icons.Rounded.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(104.dp)
                    .scale(heartScale.value.coerceAtLeast(0.5f))
                    .alpha(0.95f),
            )
        }

        // Right-edge glass action stack (44.dp circles)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 92.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            GlassActionButton(
                icon = Icons.Rounded.OpenInFull,
                label = "Buka Penuh",
                isActive = false,
                contentDescription = "Buka Penuh",
                onClick = onOpenVideo,
            )
            GlassActionButton(
                icon = Icons.Rounded.ThumbUp,
                label = stats?.takeIf { it.likes > 0 }?.let { formatCompactCount(it.likes) } ?: "Suka",
                isActive = isLiked,
                contentDescription = "Suka",
                onClick = onToggleLike,
            )
            GlassActionButton(
                icon = Icons.Rounded.ThumbDown,
                label = stats?.takeIf { it.dislikes > 0 }?.let { formatCompactCount(it.dislikes) }
                    ?: "Dislike",
                isActive = isDisliked,
                contentDescription = "Tidak suka",
                onClick = onToggleDislike,
            )
            GlassActionButton(
                icon = Icons.Rounded.Comment,
                label = "Komentar",
                isActive = false,
                contentDescription = "Komentar",
                onClick = onOpenComments,
            )
            GlassActionButton(
                icon = if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                label = if (isSaved) "Disimpan" else "Simpan",
                isActive = isSaved,
                contentDescription = "Simpan",
                onClick = onToggleSave,
            )
            GlassActionButton(
                icon = Icons.Rounded.Share,
                label = "Bagikan",
                isActive = false,
                contentDescription = "Bagikan",
                onClick = onShare,
            )
        }

        // Bottom-left channel avatar + Subscribe pill + expandable title
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.76f)
                .padding(start = 16.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChannelAvatar(
                    avatarUrl = video.channelAvatar,
                    channelName = video.channelName,
                    onClick = onChannelClick,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = video.channelName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable(onClick = onChannelClick),
                )
                Button(
                    onClick = onToggleSubscribe,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    colors = if (isSubscribed) {
                        ButtonDefaults.buttonColors(
                            containerColor = Color.White.copy(alpha = 0.22f),
                            contentColor = Color.White,
                        )
                    } else {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    },
                    modifier = Modifier.height(32.dp),
                ) {
                    Text(
                        text = if (isSubscribed) "Disubscribe" else "Subscribe",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }

            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = if (titleExpanded) 8 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .animateContentSize()
                    .clickable { titleExpanded = !titleExpanded },
            )
        }
    }
}

@Composable
private fun GlassActionButton(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = if (isActive) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
            } else {
                Color.Black.copy(alpha = 0.44f)
            },
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (isActive) MaterialTheme.colorScheme.onPrimary else Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShortsCommentsBottomSheet(
    comments: List<YouTubeComment>,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp, max = 520.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Komentar (${comments.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (comments.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Belum ada komentar",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(items = comments, key = { it.id }) { comment ->
                        CommentRow(comment = comment)
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommentRow(
    comment: YouTubeComment,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ChannelAvatar(
            avatarUrl = comment.avatar,
            channelName = comment.author,
            modifier = Modifier.size(34.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = comment.author,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (comment.verified) {
                    Icon(
                        imageVector = Icons.Rounded.Verified,
                        contentDescription = "Terverifikasi",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = "• ${comment.published}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = comment.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (comment.likes > 0) {
                Text(
                    text = "${formatCompactCount(comment.likes)} suka",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
