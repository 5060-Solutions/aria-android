package com.solutions5060.aria.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.solutions5060.aria.wear.status.WatchLineStatus
import com.solutions5060.aria.wear.status.WatchStatus
import com.solutions5060.aria.wear.ui.Routes
import com.solutions5060.aria.wear.ui.WearNav
import com.solutions5060.aria.wear.ui.theme.WearTheme

class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WatchStatus.refresh(this)
        val start = when (WatchStatus.current.value) {
            WatchLineStatus.UNPAIRED, WatchLineStatus.NEEDS_PAIRING -> Routes.PAIR_FROM_PHONE
            else -> Routes.HOME
        }
        setContent { WearTheme { WearNav(startRoute = start) } }
    }
}
