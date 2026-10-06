package com.fieldos.core.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import com.fieldos.designsystem.component.FosAvatar
import com.fieldos.designsystem.component.FosAvatarSize
import com.fieldos.designsystem.theme.FosTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.koin.compose.koinInject

/** Decoded member photos and the logo, by versioned path; a new upload gets a new version (and key). */
class ImageCache(private val api: SettingsApi) {
    private val lock = Mutex()
    private val images = mutableMapOf<String, ImageBitmap?>()

    @OptIn(ExperimentalResourceApi::class)
    suspend fun load(path: String): ImageBitmap? {
        lock.withLock { if (path in images) return images[path] }
        val bitmap = try {
            api.image(path).decodeToImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        lock.withLock { images[path] = bitmap }
        return bitmap
    }
}

fun memberPhotoPath(uid: String, version: Long) = "v1/members/$uid/photo?v=$version"

fun logoPath(version: Long) = "v1/organization/logo?v=$version"

@Composable
fun rememberRemoteImage(path: String?): ImageBitmap? {
    if (path == null) return null
    val cache = koinInject<ImageCache>()
    var image by remember(path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path) { image = cache.load(path) }
    return image
}

/** The member's photo when uploaded (Settings), otherwise initials. */
@Composable
fun MemberAvatar(
    uid: String,
    name: String,
    photoVersion: Long?,
    modifier: Modifier = Modifier,
    size: FosAvatarSize = FosAvatarSize.Medium,
    brand: Boolean = true,
) {
    val photo = rememberRemoteImage(photoVersion?.let { memberPhotoPath(uid, it) })
    if (photo == null) FosAvatar(initialsOf(name), modifier, size, brand)
    else Image(photo, name, modifier.size(size.dp).clip(CircleShape), contentScale = ContentScale.Crop)
}

/** Company logo, or a brand-colored square when none is uploaded. */
@Composable
fun OrgLogo(version: Long?, size: Dp, modifier: Modifier = Modifier) {
    val logo = rememberRemoteImage(version?.let(::logoPath))
    val shape = RoundedCornerShape(FosTheme.radius.md)
    if (logo != null) Image(logo, null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
    else Box(modifier.size(size).background(FosTheme.colors.bgBrand, shape))
}

fun initialsOf(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
