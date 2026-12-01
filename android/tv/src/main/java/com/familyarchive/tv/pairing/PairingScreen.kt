@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.pairing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.tv.ui.ErrorPanel
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

@Composable
fun PairingScreen(vm: PairingViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    // From the code/error views Back returns to the address form; on the form it leaves the app.
    BackHandler(enabled = state !is PairingState.EnterServer) { vm.editServer() }
    // Polling must not outlive the foreground: each expired code would otherwise create a new pairing.
    LifecycleStartEffect(vm) {
        vm.resume()
        onStopOrDispose { vm.pause() }
    }
    Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
        when (val s = state) {
            is PairingState.EnterServer -> ServerForm(s.serverUrl, onSubmit = vm::start)
            PairingState.Requesting -> Text("Requesting a code…", style = MaterialTheme.typography.headlineSmall)
            is PairingState.ShowCode -> CodePanel(s)
            PairingState.CodeExpired -> ExpiredPanel(onNewCode = vm::retry)
            is PairingState.Failed -> ErrorPanel(s.message, onRetry = vm::retry)
            PairingState.Paired -> Text("Connected", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun ServerForm(initial: String, onSubmit: (String) -> Unit) {
    var url by remember(initial) { mutableStateOf(initial) }
    var fieldFocused by remember { mutableStateOf(false) }
    val buttonFocus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text("Family Archive", style = MaterialTheme.typography.displaySmall)
        Text("Server address", style = MaterialTheme.typography.titleMedium)
        BasicTextField(
            value = url,
            onValueChange = { url = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onSubmit(url) }),
            modifier = Modifier
                .width(640.dp)
                .onFocusChanged { fieldFocused = it.isFocused }
                .background(colors.surfaceVariant, RoundedCornerShape(8.dp))
                .border(2.dp, if (fieldFocused) colors.primary else Color.Transparent, RoundedCornerShape(8.dp))
                .padding(16.dp),
        )
        Button(onClick = { onSubmit(url) }, modifier = Modifier.focusRequester(buttonFocus)) { Text("Get a code") }
    }
    // Focus the button, not the field: one OK press pairs with the prefilled address.
    LaunchedEffect(Unit) { buttonFocus.requestFocus() }
}

@Composable
private fun CodePanel(s: PairingState.ShowCode) {
    val secondsLeft by produceState(secondsUntil(s.expiresAt), s.expiresAt) {
        while (true) {
            value = secondsUntil(s.expiresAt)
            delay(1_000)
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        if (s.renewed) Text("Code expired — here is a new one", style = MaterialTheme.typography.titleMedium)
        Text("Open Devices on the website and enter this code", style = MaterialTheme.typography.headlineSmall)
        Text(s.code, fontSize = 120.sp, fontWeight = FontWeight.Bold, letterSpacing = 16.sp)
        Text("Expires in %d:%02d".format(secondsLeft / 60, secondsLeft % 60), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ExpiredPanel(onNewCode: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text("Code expired — press OK for a new code", style = MaterialTheme.typography.headlineSmall)
        Button(onClick = onNewCode, modifier = Modifier.focusRequester(focus)) { Text("Get a new code") }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

private fun secondsUntil(at: Instant): Long = Duration.between(Instant.now(), at).seconds.coerceAtLeast(0)
