package io.github.sudosz.azarakhsh

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

/** Production Telegram client with OkHttp redirects and connection retries explicitly disabled. */
internal actual fun telegramHttpClient(): HttpClient =
    HttpClient(OkHttp) {
        configureTelegramClient()
        engine {
            config {
                retryOnConnectionFailure(false)
                followRedirects(false)
                followSslRedirects(false)
            }
        }
    }
