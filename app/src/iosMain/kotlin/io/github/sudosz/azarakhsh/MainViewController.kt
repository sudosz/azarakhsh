package io.github.sudosz.azarakhsh

import androidx.compose.ui.window.ComposeUIViewController

/**
 * Entry point for the SwiftUI host. Exported to Swift as MainViewControllerKt.MainViewController().
 */
fun MainViewController() = ComposeUIViewController { Azarakhsh(IosPlatform) }
