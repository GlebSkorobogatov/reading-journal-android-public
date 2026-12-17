package ru.gleb.readingjournal.testing

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable

/** Non-exported host. Its content is supplied by the instrumentation APK. */
class FixtureActivity : ComponentActivity() {
    companion object {
        var render: (@Composable () -> Unit)? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val content = render ?: return finish()
        setContent { content() }
    }
}
