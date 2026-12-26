package io.github.sudosz.azarakhsh

import android.Manifest
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private class CalendarExportRequest(
    var content: String,
    var result: ((CalendarExportResult) -> Unit)?,
)

class MainActivity : ComponentActivity() {
    private var reload by mutableIntStateOf(0)
    private var calendarExport: CalendarExportRequest? = null
    private var calendarPermissionContinuation: CancellableContinuation<Boolean>? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            platform.onNotificationPermissionResult()
            reload++
        }

    private val calendarPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            val continuation = calendarPermissionContinuation
            calendarPermissionContinuation = null
            if (continuation?.isActive == true) continuation.resume(hasCalendarPermissions())
        }

    private val calendarExportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
            val request = calendarExport ?: return@registerForActivityResult
            if (uri == null) {
                finishCalendarExport(request, CalendarExportResult.CANCELLED)
                return@registerForActivityResult
            }
            val content = request.content
            request.content = ""
            val resolver = applicationContext.contentResolver
            lifecycleScope.launch {
                val outcome =
                    try {
                        val saved =
                            withContext(Dispatchers.IO) {
                                writeCalendarDocument(resolver, uri, content)
                            }
                        if (saved) CalendarExportResult.SAVED else CalendarExportResult.FAILED
                    } catch (cancelled: CancellationException) {
                        clearCalendarExport(request)
                        throw cancelled
                    } catch (_: Exception) {
                        CalendarExportResult.FAILED
                    }
                finishCalendarExport(request, outcome)
            }
        }

    private lateinit var platform: AndroidPlatform

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        platform =
            AndroidPlatform(
                context = applicationContext,
                activity = this,
                launchNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
                        notificationPermissionLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS,
                        )
                },
                createCalendarFile = { fileName, content, result ->
                    if (calendarExport != null) {
                        result(CalendarExportResult.FAILED)
                    } else {
                        val request = CalendarExportRequest(content, result)
                        calendarExport = request
                        if (runCatching { calendarExportLauncher.launch(fileName) }.isFailure) {
                            finishCalendarExport(request, CalendarExportResult.FAILED)
                        }
                    }
                },
                requestCalendarPermissions = { requestCalendarPermissionsSuspending() },
            )
        setContent {
            Azarakhsh(platform, reload)
        }
    }

    override fun onResume() {
        super.onResume()
        reload++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reload++
    }

    override fun onDestroy() {
        calendarPermissionContinuation?.let { continuation ->
            calendarPermissionContinuation = null
            if (continuation.isActive) continuation.resume(false)
        }
        calendarExport?.let(::clearCalendarExport)
        super.onDestroy()
    }

    private fun hasCalendarPermissions(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED

    private suspend fun requestCalendarPermissionsSuspending(): Boolean {
        if (hasCalendarPermissions()) return true
        return suspendCancellableCoroutine { continuation ->
            if (calendarPermissionContinuation != null) {
                if (continuation.isActive) continuation.resume(false)
                return@suspendCancellableCoroutine
            }
            calendarPermissionContinuation = continuation
            continuation.invokeOnCancellation {
                if (calendarPermissionContinuation === continuation) {
                    calendarPermissionContinuation = null
                }
            }
            val launched = runCatching {
                calendarPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_CALENDAR,
                        Manifest.permission.WRITE_CALENDAR,
                    ),
                )
            }
                .isSuccess
            if (!launched) {
                if (calendarPermissionContinuation === continuation) {
                    calendarPermissionContinuation = null
                }
                if (continuation.isActive) continuation.resume(false)
            }
        }
    }

    private fun writeCalendarDocument(
        resolver: ContentResolver,
        uri: Uri,
        content: String,
    ): Boolean = runCatching {
        resolver.openOutputStream(uri, "wt")?.use { output ->
            output.write(content.toByteArray(Charsets.UTF_8))
            output.flush()
        } != null
    }
        .getOrDefault(false)

    private fun finishCalendarExport(
        request: CalendarExportRequest,
        result: CalendarExportResult,
    ) {
        if (calendarExport !== request) return
        val callback = request.result
        clearCalendarExport(request)
        callback?.invoke(result)
    }

    private fun clearCalendarExport(request: CalendarExportRequest) {
        if (calendarExport !== request) return
        calendarExport = null
        request.content = ""
        request.result = null
    }
}
