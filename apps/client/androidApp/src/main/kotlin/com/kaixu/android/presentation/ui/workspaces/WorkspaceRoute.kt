package com.kaixu.android.presentation.ui.workspaces

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import com.kaixu.android.BuildConfig
import com.kaixu.android.data.isDebugApi
import java.net.URL
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel

@Composable
internal fun ObserveAccount(model: WorkspaceViewModel) {
    val manager = LocalContext.current.getSystemService(ConnectivityManager::class.java)!!
    LifecycleResumeEffect(model, manager) {
        // 模拟器可直接访问宿主机，即使默认网络尚未通过外网验证。
        val localApi = isDebugApi(URL(BuildConfig.API_ROOT))
        var observing = true
        var current: Network? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!observing) return
                current = network
                model.availability(false)
            }

            override fun onLost(network: Network) {
                if (observing && current == network) model.availability(false)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!observing || current != network) return
                model.availability(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (localApi || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)))
            }
        }
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        onPauseOrDispose {
            observing = false
            model.availability(false)
            manager.unregisterNetworkCallback(callback)
        }
    }
}

@Composable
internal fun WorkspaceRoute(model: WorkspaceViewModel, onClose: () -> Unit) {
    LaunchedEffect(model) {
        while (true) {
            delay(60_000)
            model.poll()
        }
    }
    val state by model.state.collectAsState()
    val back: () -> Unit = {
        if (state.nested) model.back() else {
            onClose()
        }
    }
    BackHandler(enabled = state.signedIn, onBack = back)
    WorkspaceScreen(model, state, back, model::login, { model.signOut() }, model::search, model::applyFilter,
        model::openWorkspace, model::openCourse, model::openTask, model::next, model::refresh,
        model::register, model::perform)
}
