package com.heaven.editor.studio.android.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.heaven.editor.studio.android.R
import com.heaven.editor.studio.android.ui.theme.InterFontFamily
import com.heaven.editor.studio.android.ui.theme.StudioPureWhite
import com.heaven.editor.studio.android.ui.theme.StudioSelectedOnWhite
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
    reducedMotion: Boolean = false,
    durationMs: Long = 1300L,
    onFinished: () -> Unit
) {
    val reveal = remember(reducedMotion) { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(reducedMotion, durationMs) {
        if (!reducedMotion) {
            reveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            )
        }
        delay(durationMs)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioPureWhite)
            .drawBehind {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val radius = maxOf(size.width, size.height) * 0.65f
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFFFFFFFF), Color(0xFFF3F4F6)),
                        center = center,
                        radius = radius
                    )
                )
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 32.dp, vertical = 24.dp)
            .testTag("splash_screen_container"),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.graphicsLayer {
                val p = reveal.value
                alpha = p
                val s = 0.94f + (0.06f * p)
                scaleX = s
                scaleY = s
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.heaven_splash_icon),
                contentDescription = stringResource(id = R.string.splash_brand_icon_cd),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(72.dp)
                    .testTag("splash_brand_icon")
            )
            Text(
                text = stringResource(id = R.string.splash_brand_name),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 34.sp,
                    lineHeight = 40.sp,
                    letterSpacing = 7.sp
                ),
                color = StudioSelectedOnWhite,
                maxLines = 1,
                modifier = Modifier.testTag("splash_brand_name")
            )
        }
    }
}
