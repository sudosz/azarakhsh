package io.github.sudosz.azarakhsh

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import kotlinx.serialization.json.Json

class HomeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        runCatching {
            HomeWidgets.update(context.applicationContext, appWidgetManager, appWidgetIds)
        }
    }
}

internal object HomeWidgets {
    private const val REQUEST_CODE = 4306

    fun refreshAll(context: Context, encodedState: String? = null) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(appContext, HomeWidgetProvider::class.java))
        if (ids.isEmpty()) return
        update(appContext, manager, ids, encodedState)
    }

    fun update(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        encodedState: String? = null,
    ) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val state =
            if (encodedState != null) {
                runCatching { Json.decodeFromString<Household>(encodedState) }.getOrNull()
                    ?: Household(theme = ThemeMode.SYSTEM)
            } else {
                runCatching { load(AndroidPlatform(context)) }.getOrNull()
                    ?: Household(theme = ThemeMode.SYSTEM)
            }
        val view =
            runCatching { widgetView(state, now) }.getOrNull()
                ?: widgetView(Household(theme = ThemeMode.SYSTEM), now)
        val rendered = render(context, view)
        for (id in ids) manager.updateAppWidget(id, rendered)
    }

    private fun render(context: Context, view: WidgetView): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.home_widget)
        views.setTextViewText(R.id.widget_title, view.title)
        if (view.demo != null) {
            views.setTextViewText(R.id.widget_demo, view.demo)
            views.setViewVisibility(R.id.widget_demo, View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_demo, View.GONE)
        }
        views.setTextViewText(R.id.widget_window, view.headline)
        if (view.status != null) {
            views.setTextViewText(R.id.widget_status, view.status)
            views.setViewVisibility(R.id.widget_status, View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_status, View.GONE)
        }
        if (view.checked != null) {
            views.setTextViewText(R.id.widget_checked, view.checked)
            views.setViewVisibility(R.id.widget_checked, View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_checked, View.GONE)
        }
        views.setContentDescription(R.id.widget_root, view.description)
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
        return views
    }

    private fun openApp(context: Context): PendingIntent? =
        PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
