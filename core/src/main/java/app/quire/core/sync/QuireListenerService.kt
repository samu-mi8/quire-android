package app.quire.core.sync

import app.quire.core.Quire
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking

/**
 * Woken by Play services whenever the paired device changes a Quire data item, even when the app
 * is closed. Runs on a background thread, so blocking until the merge is done is fine.
 */
class QuireListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        // The buffer is released when this method returns: freeze the events first.
        val events = dataEvents.map { it.freeze() }
        runBlocking { Quire.repository(this@QuireListenerService).onDataEvents(events) }
    }
}
