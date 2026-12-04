package app.mewseum

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal const val WIDGET_MEMORY = "app.mewseum.WIDGET_MEMORY"
internal const val MEMORY_ID = "memory_id"
private const val PET_MIMI = "app.mewseum.PET_MIMI"
private const val WAVE = "wave"

class MimiWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, view(context, id, false))
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PET_MIMI) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
                AppWidgetManager.getInstance(context).updateAppWidget(id, view(context, id, intent.getBooleanExtra(WAVE, true)))
            }
        } else super.onReceive(context, intent)
    }

    private fun view(context: Context, id: Int, wave: Boolean): RemoteViews =
        RemoteViews(context.packageName, R.layout.mimi_widget).apply {
            val pet = Intent(context, MimiWidget::class.java).setAction(PET_MIMI)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(WAVE, !wave)
            setImageViewResource(R.id.mimi_widget_pet, if (wave) R.drawable.nav_mimi_wave_3 else R.drawable.nav_mimi_idle_1)
            setOnClickPendingIntent(R.id.mimi_widget_pet, PendingIntent.getBroadcast(context, id, pet,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            setOnClickPendingIntent(R.id.mimi_widget_open, openApp(context, id))
        }
}

class FavoriteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = LibraryStore.get(context)
                refresh(context, store.dao.photos().firstOrNull(Memory::favorite))
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        suspend fun refresh(context: Context, favorite: Memory?) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, FavoriteWidget::class.java))
            if (ids.isEmpty()) return
            val preview = favorite?.let { LibraryStore.get(context).thumbnail(it, detail = false) }
            val tiny = preview?.let {
                val scale = (210f / maxOf(it.width, it.height)).coerceAtMost(1f)
                Bitmap.createScaledBitmap(it, maxOf(1, (it.width * scale).toInt()), maxOf(1, (it.height * scale).toInt()), true)
            }
            for (id in ids) {
                val widget = RemoteViews(context.packageName, R.layout.favorite_widget).apply {
                    if (tiny == null) setImageViewResource(R.id.favorite_widget_photo, R.drawable.mimi_still)
                    else setImageViewBitmap(R.id.favorite_widget_photo, tiny)
                    setTextViewText(R.id.favorite_widget_title,
                        if (favorite != null) context.getString(R.string.widget_favorite_caption) else context.getString(R.string.widget_favorite_empty))
                    setOnClickPendingIntent(R.id.favorite_widget, openApp(context, id, favorite?.id))
                }
                manager.updateAppWidget(id, widget)
            }
            if (tiny != null && tiny !== preview) tiny.recycle()
        }
    }
}

private fun openApp(context: Context, request: Int, memoryId: String? = null): PendingIntent {
    val intent = Intent(context, MainActivity::class.java)
    if (memoryId != null) intent.setAction(WIDGET_MEMORY).putExtra(MEMORY_ID, memoryId)
    return PendingIntent.getActivity(context, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
