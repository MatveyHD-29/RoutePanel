package com.routepanel.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.routepanel.android.data.AppRepository
import com.routepanel.android.ui.RoutePanelApp
import com.routepanel.android.vpn.RoutePanelVpnService

class MainActivity : ComponentActivity() {

    private lateinit var repository: AppRepository

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            RoutePanelVpnService.start(this)
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = AppRepository.getInstance(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (intent?.getBooleanExtra("auto_connect", false) == true) {
            requestVpnStart()
        }

        setContent {
            RoutePanelApp(
                repository = repository,
                onRequestConnect = { requestVpnStart() },
                onRequestDisconnect = { RoutePanelVpnService.stop(this) },
                onSwitchLiveProxy = { nodeTag -> RoutePanelVpnService.switchProxy(this, nodeTag) },
                onChangeLauncherIcon = { key -> switchLauncherIcon(applicationContext, key) }
            )
        }
    }

    override fun onStart() {
        super.onStart()
        RoutePanelVpnService.setUiVisible(true)
    }

    override fun onStop() {
        RoutePanelVpnService.setUiVisible(false)
        super.onStop()
    }

    private fun requestVpnStart() {
        val intent: Intent? = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            RoutePanelVpnService.start(this)
        }
    }

    companion object {
        private val iconAliases = mapOf(
            "dark" to "com.routepanel.android.MainActivityDark",
            "light" to "com.routepanel.android.MainActivityLight",
            "blue" to "com.routepanel.android.MainActivityBlue",
            "metal" to "com.routepanel.android.MainActivityMetal"
        )

        fun switchLauncherIcon(context: Context, key: String) {
            val target = iconAliases[key] ?: iconAliases["dark"]!!
            val pm = context.packageManager
            for ((_, cls) in iconAliases) {
                val newState = if (cls == target) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, cls),
                    newState,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }
}
