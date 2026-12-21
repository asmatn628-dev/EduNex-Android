package edu.oakridge.campus

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import edu.oakridge.campus.ui.CampusApp
import edu.oakridge.campus.ui.theme.EduNexTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EduNexTheme {
                CampusApp()
            }
        }
    }
}
