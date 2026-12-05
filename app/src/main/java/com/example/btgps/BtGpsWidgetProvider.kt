package com.example.btgps

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * 桌面 Widget：一键启动/停止 BT GPS 服务
 */
class BtGpsWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.example.btgps.TOGGLE_SERVICE"
        const val ACTION_UPDATE = "com.example.btgps.UPDATE_WIDGET"

        /** 由 Service 调用，刷新所有 Widget 状态 */
        fun updateAllWidgets(context: Context, running: Boolean) {
            val intent = Intent(context, BtGpsWidgetProvider::class.java).apply {
                action = ACTION_UPDATE
                putExtra("running", running)
            }
            context.sendBroadcast(intent)
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateWidget(context, appWidgetManager, id, BtGpsService.runningStatic)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE -> {
                // 切换服务状态
                val svcIntent = Intent(context, BtGpsService::class.java)
                if (BtGpsService.runningStatic) {
                    context.stopService(svcIntent)
                } else {
                    // 带默认参数（自动通道，1Hz）启动
                    svcIntent.putExtra("channel", 0)
                    svcIntent.putExtra("rate_ms", 1000L)
                    context.startForegroundService(svcIntent)
                }
            }
            ACTION_UPDATE -> {
                val running = intent.getBooleanExtra("running", false)
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, BtGpsWidgetProvider::class.java))
                for (id in ids) updateWidget(context, mgr, id, running)
            }
        }
    }

    private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int, running: Boolean) {
        val views = RemoteViews(context.packageName, R.layout.widget_btgps)

        // 状态文字
        views.setTextViewText(R.id.widgetStatus, if (running) "运行中" else "待机")
        views.setTextViewText(R.id.widgetToggle, if (running) "STOP" else "START")

        // 按钮点击：发送 TOGGLE 广播
        val toggleIntent = Intent(context, BtGpsWidgetProvider::class.java).apply {
            action = ACTION_TOGGLE
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context, 0, toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widgetToggle, pendingIntent)

        mgr.updateAppWidget(widgetId, views)
    }
}
