package com.solutions5060.aria.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.solutions5060.aria.wear.ui.Routes
import com.solutions5060.aria.wear.ui.WearNav
import com.solutions5060.aria.wear.ui.theme.WearTheme

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Task 5 picks the start route from the pairing state.
        setContent { WearTheme { WearNav(startRoute = Routes.PAIR_FROM_PHONE) } }
    }
}
