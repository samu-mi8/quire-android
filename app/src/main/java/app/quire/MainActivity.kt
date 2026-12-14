package app.quire

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.quire.core.Quire
import app.quire.core.model.newId
import app.quire.inbox.Inbox
import app.quire.ui.inbox.InboxScreen
import app.quire.ui.editor.EditorScreen
import app.quire.ui.editor.EditorViewModel
import app.quire.ui.home.HomeScreen
import app.quire.ui.home.HomeViewModel
import app.quire.ui.home.NewKind
import app.quire.ui.theme.QuireTheme
import java.net.URLEncoder

/** Content shared to Quire from another app, waiting to become a note. */
private sealed interface Shared {
    data class Text(val text: String, val subject: String?) : Shared
    data class Image(val uri: Uri, val text: String?) : Shared
}

class MainActivity : ComponentActivity() {
    private var shared by mutableStateOf<Shared?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) shared = readShare(intent)
        val repo = Quire.repository(this)

        setContent {
            QuireTheme {
                val nav = rememberNavController()
                val home = viewModel { HomeViewModel(repo) { Inbox.pullInBackground(applicationContext) } }
                val open: (String) -> Unit = { id -> nav.navigate("editor/$id") { launchSingleTop = true } }

                LaunchedEffect(shared) {
                    when (val s = shared) {
                        is Shared.Text -> home.newTextNote(s.text, s.subject, open)
                        is Shared.Image -> home.newImageNote(s.uri, s.text, open)
                        null -> Unit
                    }
                    shared = null
                }

                NavHost(navController = nav, startDestination = "home") {
                    composable("home") {
                        HomeScreen(
                            vm = home,
                            imageFile = repo.images::file,
                            openNote = open,
                            newNote = { kind, label ->
                                val l = label?.let { "&label=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
                                nav.navigate("editor/${newId()}?kind=${kind.name}$l")
                            },
                            openInbox = { nav.navigate("inbox") { launchSingleTop = true } },
                        )
                    }
                    composable("inbox") {
                        InboxScreen(onBack = { nav.popBackStack() })
                    }
                    composable(
                        "editor/{id}?kind={kind}&label={label}",
                        arguments = listOf(
                            navArgument("id") { type = NavType.StringType },
                            navArgument("kind") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("label") { type = NavType.StringType; nullable = true; defaultValue = null },
                        ),
                    ) { entry ->
                        val args = entry.arguments
                        val id = args?.getString("id") ?: return@composable
                        val kind = args.getString("kind")?.let { k -> NewKind.entries.firstOrNull { it.name == k } }
                        val label = args.getString("label")
                        val vm = viewModel(key = id) { EditorViewModel(repo, id, kind, label) }
                        EditorScreen(vm, onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Pull anything the watch changed while the app was closed, push anything it missed.
        Quire.repository(this).syncAll()
        // Notes left by AI assistants since the last check.
        Inbox.pullInBackground(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)?.let { shared = it }
    }

    private fun readShare(intent: Intent?): Shared? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        return when {
            stream != null && intent.type?.startsWith("image/") == true -> Shared.Image(stream, text)
            !text.isNullOrBlank() -> Shared.Text(text, intent.getStringExtra(Intent.EXTRA_SUBJECT))
            else -> null
        }
    }
}
