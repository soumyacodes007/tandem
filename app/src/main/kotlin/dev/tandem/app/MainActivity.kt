package dev.tandem.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import dev.tandem.app.ui.HomeScreen
import dev.tandem.app.ui.ModelScreen
import dev.tandem.app.ui.TandemTheme

class MainActivity : ComponentActivity() {

    private val runtime get() = (application as TandemApp).runtime

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent {
            TandemTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(if (screen == Screen.HOME) "Tandem" else "Model") },
                            actions = {
                                if (screen == Screen.HOME) {
                                    TextButton(onClick = { screen = Screen.MODEL }) { Text("Model") }
                                } else {
                                    TextButton(onClick = { screen = Screen.HOME }) { Text("Back") }
                                }
                            },
                        )
                    },
                ) { padding ->
                    when (screen) {
                        Screen.HOME -> HomeScreen(runtime, openModel = { screen = Screen.MODEL }, modifier = Modifier.padding(padding))
                        Screen.MODEL -> ModelScreen(runtime, done = { screen = Screen.HOME }, modifier = Modifier.padding(padding))
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** The Quick Settings tile opens the app with [EXTRA_LISTEN] when it cannot start listening itself. */
    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_LISTEN, false) == true) {
            intent.removeExtra(EXTRA_LISTEN)
            window.decorView.post { runtime.startListening() }
        }
    }

    private enum class Screen { HOME, MODEL }

    companion object {
        const val EXTRA_LISTEN = "dev.tandem.app.LISTEN"
    }
}
