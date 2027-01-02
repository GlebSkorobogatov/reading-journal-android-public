package ru.gleb.readingjournal.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Android supplies a bundle for a restored task. A new task starts at CurrentlyReading.
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LocalJournalApp() }
    }
}
