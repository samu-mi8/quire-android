package app.quire.wear

import android.app.RemoteInput
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.wear.input.RemoteInputIntentHelper

private const val KEY = "quire_text"

/**
 * Opens the system input screen of Wear OS (voice, keyboard, handwriting) and returns the text.
 * Returns a function that launches it with a prompt label.
 */
@Composable
fun rememberTextInput(onText: (String) -> Unit): (String) -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@rememberLauncherForActivityResult
        val text = RemoteInput.getResultsFromIntent(data)?.getCharSequence(KEY)?.toString()
        if (!text.isNullOrBlank()) onText(text)
    }
    return remember(launcher) {
        { label: String ->
            val intent: Intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
            val input = RemoteInput.Builder(KEY).setLabel(label).build()
            RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(input))
            launcher.launch(intent)
        }
    }
}
