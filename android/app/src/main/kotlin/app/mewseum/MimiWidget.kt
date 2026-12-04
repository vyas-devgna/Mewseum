package app.mewseum

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class MimiWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val view = RemoteViews(context.packageName, R.layout.mimi_widget)
        view.setOnClickPendingIntent(R.id.mimi_widget, open)
        manager.updateAppWidget(ids, view)
    }
}
