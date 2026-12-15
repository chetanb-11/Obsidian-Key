package com.example

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityStartupTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun firstLaunch_rendersSetupScreen() {
        // Wait up to 5 seconds for Room + DataStore initial emission
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            val tree = composeRule.onRoot().printToString()
            tree.contains("Create master password")
        }
        val tree = composeRule.onRoot().printToString()
        println("COMPOSE_TREE:\n$tree")
        assertTrue(tree.contains("Create master password"))
    }
}
