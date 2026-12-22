package com.routepanel.android.vpn

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.RemoteViews
import com.routepanel.android.MainActivity
import com.routepanel.android.R
import com.routepanel.android.data.AppRepository

open class RoutePanelWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.routepanel.android.WIDGET_TOGGLE"

        fun toggleVpn(context: Context) {
            val rt = RoutePanelVpnService.runtime.value
            if (rt.connected || rt.connecting) {
                RoutePanelVpnService.stop(context)
            } else {
                val prep = VpnService.prepare(context)
                if (prep == null) {
                    RoutePanelVpnService.start(context)
                } else {
                    val open = Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("auto_connect", true)
                    context.startActivity(open)
                }
            }
        }

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val rt = RoutePanelVpnService.runtime.value
            val repo = AppRepository.getInstance(context)
            val state = repo.state.value
            val active = state.profiles.find { it.id == state.activeProfileId } ?: state.profiles.firstOrNull()
            val isOn = rt.connected || rt.connecting

            val modeLabel = when (state.mode) {
                "proxy" -> "Всё VPN"
                "direct" -> "Напрямую"
                else -> "По правилам"
            }
            val titleText = if (active != null) "${active.name} · ${active.shortProto}" else "RoutePanel"
            val statusText = when {
                rt.connected -> String.format("● %s · ↓ %.1f ↑ %.1f Мбит/с", modeLabel, rt.downMbps, rt.upMbps)
                rt.connecting -> "Подключение…"
                else -> "Отключено · $modeLabel"
            }

            val togglePi = PendingIntent.getBroadcast(
                context, 200,
                Intent(context, RoutePanelWidgetProvider::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val openPi = PendingIntent.getActivity(
                context, 201,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // 1. Dark 3x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RoutePanelWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_routepanel)
                views.setTextViewText(R.id.widget_title, titleText)
                views.setTextViewText(R.id.widget_status, statusText)
                views.setTextViewText(R.id.widget_toggle, if (isOn) "ВЫКЛ" else "ВКЛ")
                views.setInt(R.id.widget_toggle, "setBackgroundResource", if (isOn) R.drawable.widget_btn_on else R.drawable.widget_btn_off)
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                views.setOnClickPendingIntent(R.id.widget_root, openPi)
                mgr.updateAppWidget(id, views)
            }

            // 2. Light 3x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RoutePanelLightWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_routepanel_light)
                views.setTextViewText(R.id.widget_title, titleText)
                views.setTextViewText(R.id.widget_status, statusText)
                views.setTextViewText(R.id.widget_toggle, if (isOn) "ВЫКЛ" else "ВКЛ")
                views.setInt(R.id.widget_toggle, "setBackgroundResource", if (isOn) R.drawable.widget_btn_light_on else R.drawable.widget_btn_light_off)
                views.setTextColor(R.id.widget_toggle, if (isOn) 0xFFFFFFFF.toInt() else 0xFF080808.toInt())
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                views.setOnClickPendingIntent(R.id.widget_root, openPi)
                mgr.updateAppWidget(id, views)
            }

            // 3. Mini 1x1 widget
            for (id in mgr.getAppWidgetIds(ComponentName(context, RoutePanelMiniWidgetProvider::class.java))) {
                val views = RemoteViews(context.packageName, R.layout.widget_routepanel_mini)
                views.setInt(R.id.widget_toggle, "setBackgroundResource", if (isOn) R.drawable.widget_btn_on else R.drawable.widget_bg)
                views.setTextViewText(R.id.widget_mini_label, if (isOn) "ON" else "OFF")
                views.setTextColor(R.id.widget_mini_label, if (isOn) 0xFFFFFFFF.toInt() else 0xFF9CA3AF.toInt())
                views.setOnClickPendingIntent(R.id.widget_toggle, togglePi)
                mgr.updateAppWidget(id, views)
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_TOGGLE) {
            toggleVpn(context)
            updateAll(context)
        }
    }
}

class RoutePanelLightWidgetProvider : RoutePanelWidgetProvider()
class RoutePanelMiniWidgetProvider : RoutePanelWidgetProvider()
