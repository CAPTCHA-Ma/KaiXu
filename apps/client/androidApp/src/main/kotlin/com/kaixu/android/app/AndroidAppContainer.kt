package com.kaixu.android.app

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import com.kaixu.android.data.AndroidSessionVault
import com.kaixu.android.data.AndroidWorkspaceApi
import com.kaixu.android.data.androidCredentials
import com.kaixu.android.data.SessionStore
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openAndroidDatabase
import java.util.UUID

/** 宿主范围的依赖容器；页面草稿由导航条目的 ViewModel 管理。 */
class AndroidAppContainer(application: Application) : AndroidViewModel(application) {
    internal fun openAccount(space: SpaceContext): LocalDataSources {
        requireNotNull(space.accountId)
        return LocalDataSources(openAndroidDatabase(getApplication(), space), space)
    }

    internal val sessions = SessionStore()
    internal val online = AndroidWorkspaceApi(
        vault = AndroidSessionVault(application),
        legacyCredentials = androidCredentials(application),
    ) {
        // 安装标识与加密的离线会话分开保存。
        val prefs = application.getSharedPreferences("installation", Context.MODE_PRIVATE)
        prefs.getString("deviceId", null) ?: UUID.randomUUID().toString().also {
            prefs.edit { putString("deviceId", it) }
        }
    }
}
