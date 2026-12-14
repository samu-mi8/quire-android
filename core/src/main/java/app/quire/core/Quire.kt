package app.quire.core

import android.content.Context
import app.quire.core.data.ImageStore
import app.quire.core.data.NoteDatabase
import app.quire.core.data.NoteRepository
import app.quire.core.sync.WearSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Manual dependency container, shared by the phone app, the watch app and the sync service.
 * One repository per process, created on first use.
 */
object Quire {
    @Volatile private var repository: NoteRepository? = null

    fun repository(context: Context): NoteRepository =
        repository ?: synchronized(this) {
            repository ?: create(context.applicationContext).also { repository = it }
        }

    private fun create(app: Context): NoteRepository {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        return NoteRepository(
            dao = NoteDatabase.create(app).notes(),
            images = ImageStore(app),
            sync = WearSync(app),
            scope = scope,
        )
    }
}
