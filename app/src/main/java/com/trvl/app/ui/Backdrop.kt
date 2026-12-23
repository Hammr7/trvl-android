package com.trvl.app.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.trvl.app.catalog.TitleCard
import com.trvl.app.catalog.TmdbImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Artwork behind a page, the only way it is drawn: the picture, a light wash that is always there, and as much more of the page's
 * colour as this picture needs for the text on it to be read ([washNeeded]). A dark picture is left alone; a snowy one, or any
 * dark one under a light theme, is covered more.
 */

/** How much of [background] must cover [pixels], already under [base] of it, for secondary text to reach 4.5:1 on nineteen in twenty of them. */
internal fun washNeeded(pixels: List<Color>, base: Float, background: Color, text: Color): Float {
    if (pixels.isEmpty()) return 0f
    fun contrast(pixel: Color, wash: Float): Float {
        val under = background.copy(alpha = 1 - (1 - base) * (1 - wash)).compositeOver(pixel)
        val (hi, lo) = listOf(text.compositeOver(under).luminance(), under.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }
    // The pixels nearest the text's own brightness are the hard ones.
    val ink = text.copy(alpha = 1f).luminance()
    val hard = pixels.sortedBy { kotlin.math.abs(it.luminance() - ink) }[pixels.size / 20]
    return (0..19).map { it / 20f }.firstOrNull { contrast(hard, it) >= 4.5f } ?: 0.95f
}

/** A few pixels of the picture, from the copy the screen has just loaded: enough to know how bright it is. */
private suspend fun thumbnail(context: Context, url: String): Bitmap? = withContext(Dispatchers.Default) {
    val request = ImageRequest.Builder(context).data(url).size(Specs.Backdrop.SAMPLE).allowHardware(false).build()
    (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
}

private fun Bitmap.pixels(x: ClosedFloatingPointRange<Float>, y: ClosedFloatingPointRange<Float>): List<Color> = buildList {
    for (i in 0 until width) for (j in 0 until height) if ((i + 0.5f) / width in x && (j + 0.5f) / height in y) add(Color(getPixel(i, j)))
}

/**
 * [url] full screen. Changing it crossfades by paint alpha (cheap on the Streamer). [dim]: more of the page's colour all over.
 * On a phone the text runs across the whole picture; elsewhere it is on the left, with the rows or the files at the bottom.
 */
@Composable
fun Backdrop(url: String?, dim: Float = 0f, alignment: Alignment = Alignment.Center) {
    val context = LocalContext.current
    val phone = isPhone()
    val config = LocalConfiguration.current
    val background = Tokens.background
    val text = Tokens.textSecondary
    var shown by remember { mutableStateOf(url) }
    var leaving by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf<String?>(null) }
    var side by remember { mutableStateOf(0f) }
    var bottom by remember { mutableStateOf(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(url) {
        if (url == shown) return@LaunchedEffect
        leaving = shown
        shown = url
        fade.snapTo(0f)
        fade.animateTo(1f, tween(Tokens.BACKDROP_FADE_MS))
        leaving = null
    }
    LaunchedEffect(loaded, background, dim, phone, config.orientation) {
        val picture = loaded?.let { thumbnail(context, it) } ?: return@LaunchedEffect
        // A picture wider than the screen loses its sides.
        val visible = (config.screenWidthDp.toFloat() / config.screenHeightDp * picture.height / picture.width).coerceAtMost(1f)
        val x = 0.5f - visible / 2..0.5f + visible / 2
        fun under(wash: Float) = 1 - (1 - wash) * (1 - dim)
        if (phone) side = washNeeded(picture.pixels(x, 0f..1f), under(Specs.Backdrop.SIDE_FAR), background, text)
        else {
            side = washNeeded(picture.pixels(0f..Specs.Backdrop.TEXT_TO, 0f..1f), under(Specs.Backdrop.SIDE_FAR), background, text)
            bottom = washNeeded(picture.pixels(0f..1f, 0.6f..1f), under(Specs.Backdrop.BOTTOM_NEAR), background, text)
        }
    }
    val sideWash by animateFloatAsState(side, tween(Tokens.BACKDROP_FADE_MS), label = "side")
    val bottomWash by animateFloatAsState(bottom, tween(Tokens.BACKDROP_FADE_MS), label = "bottom")
    Box(Modifier.fillMaxSize().background(background)) {
        leaving?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = alignment, alpha = 1 - fade.value) }
        shown?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = alignment, alpha = fade.value, onSuccess = { _ -> loaded = it }) }
        fun wash(alpha: Float) = background.copy(alpha = alpha)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to wash(0.6f), 0.45f to wash(Specs.Backdrop.SIDE_FAR), 0.7f to Color.Transparent)))
        if (dim > 0f) Box(Modifier.fillMaxSize().background(wash(dim)))
        if (sideWash > 0f) Box(
            Modifier.fillMaxSize().then(
                if (phone) Modifier.background(wash(sideWash))
                else Modifier.background(Brush.horizontalGradient(0f to wash(sideWash), Specs.Backdrop.TEXT_TO to wash(sideWash), 1f to Color.Transparent)),
            ),
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.47f to Color.Transparent, 0.65f to wash(Specs.Backdrop.BOTTOM_NEAR), 0.83f to wash(0.65f), 1f to wash(0.88f))))
        if (bottomWash > 0f && !phone) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.47f to Color.Transparent, 0.62f to wash(bottomWash), 1f to wash(bottomWash))))
    }
}

/** TV and tablet Home's background: the focused title's. */
@Composable
fun HomeBackdrop(dim: Float = 0f) =
    Backdrop(HomeFocus.value?.let { TmdbImages.backdrop(it.backdropPath) ?: TmdbImages.posterLarge(it.posterPath) }, dim, Specs.Hero.posterCrop)

/** A title's page, and whatever stands before its video. Drawn outside the overscan padding so it reaches the edges. */
@Composable
fun TitleBackdrop(card: TitleCard) {
    Backdrop(TmdbImages.backdrop(card.backdropPath) ?: return, if (isPhone()) Specs.TitlePage.BACKDROP_DIM_PHONE else 0f)
}
