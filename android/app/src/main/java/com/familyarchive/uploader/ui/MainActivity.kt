package com.familyarchive.uploader.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.UploaderApp
import com.familyarchive.uploader.settings.FolderRef
import kotlinx.coroutines.launch

private enum class Screen { HOME, FOLDER, SHARE_FOLDER, ALBUMS }

class MainActivity : ComponentActivity() {
    private lateinit var graph: AppGraph

    /** Re-read in onResume: the upload worker signs the device out on 401. */
    private var loggedIn by mutableStateOf(false)

    /** Opened from "Share" before a share folder was set up. */
    private var shareNotReady by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph = (application as UploaderApp).graph
        loggedIn = graph.auth.isLoggedIn
        shareNotReady = intent.getBooleanExtra(EXTRA_SHARE_NOT_READY, false)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    UpdateDialog(graph.updates)
                    if (loggedIn) {
                        AppScreens(graph, shareNotReady) { shareNotReady = false }
                    } else {
                        LoginScreen(graph) {
                            loggedIn = true
                            graph.applySettings()
                            graph.updates.check(graph.tokenStore.serverUrl)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHARE_NOT_READY, false)) shareNotReady = true
    }

    override fun onResume() {
        super.onResume()
        loggedIn = graph.auth.isLoggedIn
        if (loggedIn) graph.updates.check(graph.tokenStore.serverUrl)
    }

    companion object {
        const val EXTRA_SHARE_NOT_READY = "share_not_ready"
    }
}

@Composable
private fun AppScreens(graph: AppGraph, shareNotReady: Boolean, onShareFolderChosen: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    when (screen) {
        Screen.HOME -> HomeScreen(
            graph,
            shareNotice = if (shareNotReady) "Choose a folder for Share, then share the files again." else null,
            onPickFolder = { screen = Screen.FOLDER },
            onPickShareFolder = { screen = Screen.SHARE_FOLDER },
            onPickAlbums = { screen = Screen.ALBUMS },
        )
        Screen.FOLDER -> PickFolderScreen(graph, onDone = { screen = Screen.HOME }) { graph.chooseAutoFolder(it) }
        Screen.SHARE_FOLDER -> PickFolderScreen(graph, onDone = { screen = Screen.HOME }) {
            graph.chooseShareFolder(it)
            onShareFolderChosen()
        }
        Screen.ALBUMS -> AlbumPicker(graph) { screen = Screen.HOME }
    }
}

@Composable
private fun PickFolderScreen(graph: AppGraph, onDone: () -> Unit, choose: suspend (FolderRef) -> Unit) {
    val api = remember { graph.api() }
    val scope = rememberCoroutineScope()
    if (api == null) {
        LaunchedEffect(Unit) { onDone() } // signed out meanwhile
    } else {
        FolderPicker(api, onCancel = onDone) { picked ->
            scope.launch {
                choose(picked)
                onDone()
            }
        }
    }
}

@Composable
private fun LoginScreen(graph: AppGraph, onLoggedIn: () -> Unit) {
    var server by remember { mutableStateOf("https://") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Family Archive", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(server, { server = it }, label = { Text("Server URL") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(username, { username = it }, label = { Text("Username") })
        OutlinedTextField(password, { password = it }, label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation())
        Button(onClick = {
            scope.launch {
                error = runCatching { graph.auth.login(server, username, password, Build.MODEL) }
                    .exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
                if (error == null) onLoggedIn()
            }
        }) { Text("Sign in") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
