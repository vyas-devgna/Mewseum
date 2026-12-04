package app.mewseum

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val WIDGET_MEMORY = "app.mewseum.WIDGET_MEMORY"
internal const val MEMORY_ID = "memory_id"
private const val PET = "app.mewseum.PET_MIMI"
private const val TREAT = "app.mewseum.FEED_MIMI"
private const val SHUFFLE = "app.mewseum.SHUFFLE_WIDGET"
private val widgetLock = Mutex()

class MimiWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, view(context, id, R.drawable.mimi_widget_sit))
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PET, TREAT -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val manager = AppWidgetManager.getInstance(context)
                if (manager.getAppWidgetInfo(id)?.provider?.className != javaClass.name) return
                val state = context.getSharedPreferences("widget-mimi", Context.MODE_PRIVATE)
                val previous = state.getInt(id.toString(), R.drawable.mimi_widget_sit)
                val mood = if (intent.action == TREAT) R.drawable.mimi_widget_treat else when (previous) {
                    R.drawable.mimi_widget_purr -> R.drawable.mimi_widget_sleep
                    else -> R.drawable.mimi_widget_purr
                }
                state.edit().putInt(id.toString(), mood).apply()
                manager.updateAppWidget(id, view(context, id, mood))
            }
            else -> super.onReceive(context, intent)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val edit = context.getSharedPreferences("widget-mimi", Context.MODE_PRIVATE).edit()
        appWidgetIds.forEach { edit.remove(it.toString()) }
        edit.apply()
    }

    private fun view(context: Context, id: Int, mood: Int): RemoteViews =
        RemoteViews(context.packageName, R.layout.mimi_widget).apply {
            setImageViewResource(R.id.mimi_widget_pet, mood)
            setOnClickPendingIntent(R.id.mimi_widget_pet, widgetAction(context, MimiWidget::class.java, id, PET))
            setOnClickPendingIntent(R.id.mimi_widget_feed, widgetAction(context, MimiWidget::class.java, id, TREAT))
            setOnClickPendingIntent(R.id.mimi_widget_open, openApp(context, id))
        }
}

class FavoriteWidget : PhotoWidget(R.layout.favorite_widget)
class StickerWidget : PhotoWidget(R.layout.sticker_widget)

abstract class PhotoWidget(private val layout: Int) : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context, ids)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SHUFFLE) return super.onReceive(context, intent)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className == javaClass.name) {
            update(context, intArrayOf(id), shuffle = true)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val edit = context.getSharedPreferences("widget-photos", Context.MODE_PRIVATE).edit()
        appWidgetIds.forEach { edit.remove(it.toString()) }
        edit.apply()
    }

    private fun update(context: Context, ids: IntArray, shuffle: Boolean = false) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val photos = LibraryStore.get(context).dao.photos()
                drawWidgets(context, this@PhotoWidget.javaClass, layout, ids, photos, shuffle)
            } finally {
                result.finish()
            }
        }
    }
}

internal suspend fun refreshPhotoWidgets(context: Context, photos: List<Memory>) {
    val manager = AppWidgetManager.getInstance(context)
    val favorite = manager.getAppWidgetIds(ComponentName(context, FavoriteWidget::class.java))
    val stickers = manager.getAppWidgetIds(ComponentName(context, StickerWidget::class.java))
    drawWidgets(context, FavoriteWidget::class.java, R.layout.favorite_widget, favorite, photos, false)
    drawWidgets(context, StickerWidget::class.java, R.layout.sticker_widget, stickers, photos, false)
}

private suspend fun drawWidgets(context: Context, receiver: Class<out PhotoWidget>, layout: Int,
    ids: IntArray, photos: List<Memory>, shuffle: Boolean) = widgetLock.withLock {
    if (ids.isEmpty()) return@withLock
    val stickers = layout == R.layout.sticker_widget
    val items = if (stickers) photos.filter { it.isSticker } else photos.filter(Memory::favorite)
    val settings = context.getSharedPreferences("widget-photos", Context.MODE_PRIVATE)
    val manager = AppWidgetManager.getInstance(context)
    val store = LibraryStore.get(context)
    for (id in ids) {
        val current = items.indexOfFirst { it.id == settings.getString(id.toString(), null) }
        val photo = if (items.isEmpty()) null else items[if (shuffle) (current + 1) % items.size else current.coerceAtLeast(0)]
        settings.edit().putString(id.toString(), photo?.id).apply()
        val preview = photo?.let { store.thumbnail(it, detail = false) }
        val tiny = preview?.let {
            val scale = (260f / maxOf(it.width, it.height)).coerceAtMost(1f)
            Bitmap.createScaledBitmap(it, maxOf(1, (it.width * scale).toInt()), maxOf(1, (it.height * scale).toInt()), true)
        }
        try {
            val widget = RemoteViews(context.packageName, layout).apply {
                if (stickers) {
                    if (tiny == null) setImageViewResource(R.id.sticker_widget_image, R.drawable.mimi_widget_purr)
                    else setImageViewBitmap(R.id.sticker_widget_image, tiny)
                    setOnClickPendingIntent(R.id.sticker_widget_image, if (items.size > 1)
                        widgetAction(context, receiver, id, SHUFFLE) else openApp(context, id, photo?.id))
                } else {
                    if (tiny == null) setImageViewResource(R.id.favorite_widget_photo, R.drawable.mimi_sunbeam)
                    else setImageViewBitmap(R.id.favorite_widget_photo, tiny)
                    setTextViewText(R.id.favorite_widget_title, context.getString(
                        if (photo != null) R.string.widget_favorite_caption else R.string.widget_favorite_empty))
                    setOnClickPendingIntent(R.id.favorite_widget, openApp(context, id, photo?.id))
                    setViewVisibility(R.id.favorite_widget_shuffle, if (items.size > 1) View.VISIBLE else View.GONE)
                    setOnClickPendingIntent(R.id.favorite_widget_shuffle, widgetAction(context, receiver, id, SHUFFLE))
                }
            }
            manager.updateAppWidget(id, widget)
        } finally {
            if (tiny != null && tiny !== preview) tiny.recycle()
        }
    }
}

private fun widgetAction(context: Context, receiver: Class<*>, id: Int, action: String): PendingIntent =
    PendingIntent.getBroadcast(context, id, Intent(context, receiver).setAction(action)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

private fun openApp(context: Context, request: Int, memoryId: String? = null): PendingIntent {
    val intent = Intent(context, MainActivity::class.java)
    if (memoryId != null) intent.setAction(WIDGET_MEMORY).putExtra(MEMORY_ID, memoryId)
    return PendingIntent.getActivity(context, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
