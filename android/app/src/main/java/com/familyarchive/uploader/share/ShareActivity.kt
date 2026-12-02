package com.familyarchive.uploader.share

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.familyarchive.core.i18n.localized
import com.familyarchive.uploader.R
import com.familyarchive.uploader.UploaderApp
import com.familyarchive.uploader.ui.MainActivity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Target of Android "Share": queues the files for the share folder, or opens the app when that isn't set up. */
class ShareActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.localized())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as UploaderApp).graph
        val uris = sharedUris(intent)
        if (uris.isEmpty()) {
            toast(getString(R.string.nothing_to_upload))
            finish()
            return
        }
        val folder = graph.shareFolderIfReady
        if (folder == null) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_SHARE_NOT_READY, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
            finish()
            return
        }

        setFinishOnTouchOutside(false)
        setContent {
            MaterialTheme {
                Surface {
                    BackHandler {} // the copy must finish: the share grant ends with this activity
                    Row(
                        Modifier.padding(24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator()
                        Text(pluralStringResource(R.plurals.share_preparing, uris.size, uris.size))
                    }
                }
            }
        }
        val model: ShareImportModel by viewModels()
        model.start { graph.shareImporter.import(uris, folder.id).also { if (it.queued > 0) graph.kickShare() } }
        lifecycleScope.launch {
            val result = model.result.filterNotNull().first()
            toast(
                buildString {
                    if (result.queued > 0) {
                        append(resources.getQuantityString(R.plurals.share_queued, result.queued, result.queued, folder.label))
                    }
                    if (result.failed > 0) {
                        if (isNotEmpty()) append("; ")
                        append(resources.getQuantityString(R.plurals.share_unreadable, result.failed, result.failed))
                    }
                },
            )
            finish()
        }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
}

/**
 * Runs the import once per share: it survives activity recreation (a second run would queue duplicates),
 * and once started it is not cancelled, so no copy is left without its queue row or worker.
 */
class ShareImportModel : ViewModel() {
    private var started = false
    val result = MutableStateFlow<ShareImporter.Result?>(null)

    fun start(import: suspend () -> ShareImporter.Result) {
        if (started) return
        started = true
        viewModelScope.launch { result.value = withContext(NonCancellable) { import() } }
    }
}
