package io.github.sudosz.azarakhsh

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.IOException

/** Shell-only, no INTERNET permission, synthetic responses and no Android household storage. */
class SignInFixtureActivity : ComponentActivity() {
    private val client =
        HttpClient(MockEngine) {
            engine {
                addHandler { request ->
                    when (request.url.encodedPath) {
                        "/api/otp/sendCode" -> {
                            if (intent.getBooleanExtra("offline", false)) throw IOException()
                            respond("""{"status":200}""")
                        }
                        "/api/otp/verifyCode" ->
                            respond("""{"status":200,"data":{"Token":"fixture"}}""")
                        "/api/ebills/GetBills" -> respond("{}", HttpStatusCode.Unauthorized)
                        else -> error("Unexpected fixture request")
                    }
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val service = Provider(client)
        val memory = MemoryPlatform()
        if (intent.getBooleanExtra("expired", false)) {
            val place = Place(Feed(status = SyncStatus.EXPIRED), issue = FetchIssue.SESSION)
            save(memory, Household(places = listOf(place)))
        }
        // Keep paste and link activation in the fixture, away from personal apps and data.
        val clipboard =
            object : ClipboardManager {
                override fun getText() = AnnotatedString("۰۱ ٢٣-۴5")

                override fun setText(annotatedString: AnnotatedString) = Unit
            }
        val links =
            object : UriHandler {
                override fun openUri(uri: String) {
                    if (uri == "https://github.com/sudosz")
                        cacheDir.resolve("credit-click").writeText("ok")
                }
            }
        cacheDir.resolve("credit-click").delete()
        setContent {
            CompositionLocalProvider(
                LocalSignInProvider provides service,
                LocalUriHandler provides links,
                LocalClipboardManager provides clipboard,
            ) {
                Azarakhsh(memory)
            }
        }
    }

    // Capture only this synthetic window, never the keyboard, system bars or other apps.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode != android.view.KeyEvent.KEYCODE_F8) return super.onKeyDown(keyCode, event)
        val view = window.decorView
        val bitmap =
            android.graphics.Bitmap.createBitmap(
                view.width,
                view.height,
                android.graphics.Bitmap.Config.ARGB_8888,
            )
        view.draw(android.graphics.Canvas(bitmap))
        cacheDir.resolve("fixture.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        return true
    }

    override fun onDestroy() {
        client.close()
        super.onDestroy()
    }

    private class MemoryPlatform : Platform {
        private var snapshot: String? = null
        override val canConnect = true
        override val notificationsSupported = false

        override fun read() = snapshot

        override fun save(value: String) {
            snapshot = value
        }

        override fun schedule(alerts: List<Alert>) = Unit

        override fun enabled() = false

        override fun requestNotifications() = Unit

        override fun test(title: String, body: String) = Unit
    }
}
