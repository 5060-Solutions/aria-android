package com.solutions5060.aria.wear.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.solutions5060.aria.wear.ui.theme.WearTheme
import org.junit.Rule
import org.junit.Test

class AriaComponentsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun badgedShortcutDescriptionIncludesCount() {
        rule.setContent {
            WearTheme { BadgedShortcut(icon = Icons.Filled.Call, label = "Recents", badge = 3, labelWidth = 56.dp, onClick = {}) }
        }
        rule.onNodeWithContentDescription("Recents, 3 new").assertContentDescriptionEquals("Recents, 3 new")
    }
}
