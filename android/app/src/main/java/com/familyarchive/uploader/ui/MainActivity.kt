package com.familyarchive.uploader.ui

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
import kotlinx.coroutines.launch

private enum class Screen { HOME, FOLDER, ALBUMS }

class MainActivity : ComponentActivity() {
    private lateinit var graph: AppGraph

    /** Re-read in onResume: the upload worker signs the device out on 401. */
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph = (application as UploaderApp).graph
        loggedIn = graph.auth.isLoggedIn
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (loggedIn) {
                        AppScreens(graph)
                    } else {
                        LoginScreen(graph) {
                            loggedIn = true
                            graph.applySettings()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loggedIn = graph.auth.isLoggedIn
    }
}

@Composable
private fun AppScreens(graph: AppGraph) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    when (screen) {
        Screen.HOME -> HomeScreen(graph, onPickFolder = { screen = Screen.FOLDER }, onPickAlbums = { screen = Screen.ALBUMS })
        Screen.FOLDER -> {
            val api = remember { graph.api() }
            val scope = rememberCoroutineScope()
            if (api == null) {
                LaunchedEffect(Unit) { screen = Screen.HOME } // signed out meanwhile
            } else {
                FolderPicker(api, onCancel = { screen = Screen.HOME }) { picked ->
                    scope.launch {
                        graph.chooseAutoFolder(picked)
                        screen = Screen.HOME
                    }
                }
            }
        }
        Screen.ALBUMS -> AlbumPicker(graph) { screen = Screen.HOME }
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
