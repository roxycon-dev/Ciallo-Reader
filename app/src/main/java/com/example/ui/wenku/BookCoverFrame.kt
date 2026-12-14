package com.example.ui.wenku

import androidx.compose.ui.graphics.asImageBitmap

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import me.trishiraj.shadowglow.consistentShadow

/** Only the cover face clips here. Titles, gestures and flight-bound registration stay outside. */
@Composable
internal fun BookCoverFrame(
    modifier: Modifier,
    reflected: Color? = null,
    elevation: Dp = 0.dp,
    background: Brush? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = PaperCrystal.BookShape
    val shade = PaperCrystal.coverShadow(reflected)
    val face = modifier.consistentShadow(
        elevation, shape,
        ambientColor = shade.copy(alpha = .10f),
        spotColor = shade.copy(alpha = .16f),
        offsetY = elevation * (-PaperCrystal.LightY * .13f),
    ).clip(shape)
    Box(
        modifier = (if (background != null) face.background(background) else face.background(wenkuColors().raised))
            .border(.65.dp, shade.copy(alpha = .13f), shape)
            .drawWithCache {
                val spine = minOf(size.width * .14f, 9.dp.toPx())
                val crease = Brush.horizontalGradient(
                    0f to shade.copy(alpha = .22f),
                    .26f to Color.White.copy(alpha = .13f),
                    .53f to shade.copy(alpha = .18f),
                    1f to shade.copy(alpha = 0f),
                    endX = spine.coerceAtLeast(1f)
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(crease, size = Size(spine, size.height))
                }
            },
        contentAlignment = contentAlignment,
        content = content
    )
}

/** One stationary diffuse reflection. It does not subscribe to a per-frame clock. */
internal fun Modifier.coverWash(tint: Color, strength: Float = .08f): Modifier = drawWithCache {
    val center = Offset(size.width * (.5f + PaperCrystal.LightX), size.height * (.5f + PaperCrystal.LightY * .17f))
    val wash = Brush.radialGradient(
        listOf(tint.copy(alpha = strength), tint.copy(alpha = 0f)),
        center, maxOf(size.width * .78f, size.height * .85f, 1f)
    )
    onDrawBehind { drawRect(wash) }
}

internal class CoverArtwork(
    val painter: AsyncImagePainter?,
    val bitmap: Bitmap?,
    val color: Color,
)

/** Reuse the displayed Coil result rather than fetching a second image just for its color. */
@Composable
internal fun rememberCoverArtwork(key: String, model: Any?, title: String, targetPx: Int = 460): CoverArtwork {
    val context = LocalContext.current
    val request = remember(context, model, targetPx) {
        when (model) {
            null -> null
            is ImageRequest -> model
            else -> ImageRequest.Builder(context).data(model).size(targetPx, (targetPx * 1.4f).toInt())
                .allowHardware(false).crossfade(false).build()
        }
    }
    val painter = if (request == null) null else androidx.compose.runtime.key(key, request) {
        rememberAsyncImagePainter(
            model = request, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High
        )
    }
    val success = painter?.state as? AsyncImagePainter.State.Success
    val bitmap = (success?.result?.drawable as? BitmapDrawable)?.bitmap?.takeUnless { it.isRecycled }
    val color = rememberCoverAtmosphere(key, bitmap, Color(coverCloth(title)))
    return remember(painter, bitmap, color) { CoverArtwork(painter, bitmap, color) }
}

@Composable
internal fun CoverArtwork.Face(
    title: String, author: String, tag: String, modifier: Modifier = Modifier,
    description: String? = title,
    onImage: ((androidx.compose.ui.graphics.ImageBitmap?) -> Unit)? = null,
) {
    if (painter == null || painter.state is AsyncImagePainter.State.Error) {
        EditorialCover(title, author, tag, onImage)
    } else {
        if (onImage != null) androidx.compose.runtime.SideEffect {
            onImage(bitmap?.takeUnless { it.isRecycled }?.asImageBitmap())
        }
        Image(painter, description, modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
