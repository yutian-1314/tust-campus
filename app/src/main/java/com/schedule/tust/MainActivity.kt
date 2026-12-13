package com.schedule.tust

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.schedule.tust.ui.TustApp
import com.schedule.tust.ui.theme.TustTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = (application as TimetableApp).repository
        setContent {
            TustTheme {
                TustApp(repository)
            }
        }
    }
}
