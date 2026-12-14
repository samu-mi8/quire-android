package app.quire.ui.components

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

/** Launchers for "pick from gallery" and "take a photo"; both hand back a content Uri. */
class ImagePickers(val pickImage: () -> Unit, val takePhoto: () -> Unit)

@Composable
fun rememberImagePickers(onImage: (Uri) -> Unit): ImagePickers {
    val context = LocalContext.current
    // Survives the activity being recreated while the camera app is in front.
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onImage(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingPhoto?.let(Uri::parse)
        pendingPhoto = null
        if (ok && uri != null) onImage(uri)
    }
    return remember(gallery, camera) {
        ImagePickers(
            pickImage = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            takePhoto = {
                val uri = newCameraUri(context)
                pendingPhoto = uri.toString()
                camera.launch(uri)
            },
        )
    }
}

private fun newCameraUri(context: Context): Uri {
    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
    // Old shots were already imported (and re-encoded) into the image store.
    dir.listFiles()?.forEach { it.delete() }
    val file = File(dir, "shot-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
