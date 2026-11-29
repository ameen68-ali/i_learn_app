package com.ilearn.app.ui.player

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.ilearn.app.player.SubtitleMode
import com.ilearn.app.player.SubtitleSize

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun ExoPlayerViewport(
    exoPlayer: ExoPlayer,
    subtitleMode: SubtitleMode,
    dualSubtitles: Pair<String?, String?>?,
    subtitleSize: SubtitleSize,
    useController: Boolean,
    bottomPaddingFraction: Float,
    dualHorizontalPaddingDp: Int,
    dualVerticalPaddingDp: Int
) {
    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    this.useController = useController
                    subtitleView?.apply {
                        visibility = android.view.View.VISIBLE
                        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleSize.scale)
                        setBottomPaddingFraction(bottomPaddingFraction)
                        setStyle(
                            CaptionStyleCompat(
                                android.graphics.Color.WHITE,
                                android.graphics.Color.argb(180, 15, 23, 42),
                                android.graphics.Color.TRANSPARENT,
                                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                                android.graphics.Color.BLACK,
                                null
                            )
                        )
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { playerView ->
                if (playerView.player != exoPlayer) {
                    playerView.player = exoPlayer
                }
                if (playerView.useController != useController) {
                    playerView.useController = useController
                }
                playerView.subtitleView?.setFractionalTextSize(
                    SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleSize.scale
                )
            },
            modifier = Modifier.fillMaxSize()
        )

        if (subtitleMode == SubtitleMode.DUAL && dualSubtitles != null) {
            DualSubtitleOverlay(
                dual = dualSubtitles,
                subtitleSize = subtitleSize,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = dualHorizontalPaddingDp.dp, vertical = dualVerticalPaddingDp.dp)
            )
        }
    }
}

@Composable
fun DualSubtitleOverlay(
    dual: Pair<String?, String?>,
    subtitleSize: SubtitleSize,
    modifier: Modifier = Modifier
) {
    val ar = dual.first?.takeIf { it.isNotBlank() }
    val en = dual.second?.takeIf { it.isNotBlank() }
    if (ar == null && en == null) return

    Surface(
        color = Color(0xDE0F172A),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.widthIn(max = 540.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (ar != null) {
                Text(
                    text = ar,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (14f * subtitleSize.scale).sp,
                    lineHeight = (19f * subtitleSize.scale).sp,
                    textAlign = TextAlign.Center
                )
            }
            if (en != null) {
                Text(
                    text = en,
                    color = Color(0xFF7DD3FC),
                    fontWeight = FontWeight.Medium,
                    fontSize = (12.5f * subtitleSize.scale).sp,
                    lineHeight = (17f * subtitleSize.scale).sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
