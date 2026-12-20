package com.kaixu.data.datasource.local.database

import android.content.Context
import androidx.room.Room
import com.kaixu.core.session.SpaceContext

/** 使用应用私有数据库目录，避免持有 Activity；复用公共驱动和迁移配置。 */
fun openAndroidDatabase(context: Context, space: SpaceContext = SpaceContext.local(0)): KaiXuDatabase {
    val file = space.accountId?.let { "kaixu-account-$it.db" } ?: "kaixu.db"
    val applicationContext = context.applicationContext
    return buildDatabase(
        Room.databaseBuilder<KaiXuDatabase>(
            context = applicationContext,
            name = applicationContext.getDatabasePath(file).absolutePath,
        )
    )
}
