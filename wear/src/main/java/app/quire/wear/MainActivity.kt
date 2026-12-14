package app.quire.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import app.quire.core.Quire

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = Quire.repository(this)
        setContent {
            MaterialTheme {
                val vm = viewModel { WearViewModel(repo) }
                val nav = rememberSwipeDismissableNavController()
                AppScaffold {
                    SwipeDismissableNavHost(navController = nav, startDestination = "list") {
                        composable("list") {
                            NoteListScreen(vm, openNote = { nav.navigate("note/$it") })
                        }
                        composable("note/{id}") { entry ->
                            val id = entry.arguments?.getString("id") ?: return@composable
                            NoteScreen(vm, id, onGone = { nav.popBackStack() })
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Quire.repository(this).syncAll()
    }
}
