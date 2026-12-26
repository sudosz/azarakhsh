package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin

/** Telegram sending is not exposed on iOS; this keeps the shared client configuration available. */
internal actual fun telegramHttpClient(): HttpClient =
    HttpClient(Darwin) { configureTelegramClient() }
