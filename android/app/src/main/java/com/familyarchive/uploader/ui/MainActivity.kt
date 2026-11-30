package com.familyarchive.uploader.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.UploaderApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as UploaderApp).graph
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var loggedIn by remember { mutableStateOf(graph.auth.isLoggedIn) }
                    if (loggedIn) HomeScreen(graph) else LoginScreen(graph) { loggedIn = true }
                }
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

@Composable
private fun HomeScreen(graph: AppGraph) {
    val items by graph.queue.observeRecent().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { scope.launch { graph.enqueueSkeletonTest() } }) { Text("Test upload") }
        LazyColumn {
            items(items, key = { it.id }) { Text("${it.name} — ${it.status}${it.error?.let { e -> " ($e)" } ?: ""}") }
        }
    }
}
