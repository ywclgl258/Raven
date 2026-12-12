package com.raven.app.core.database.datastore

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.database.datastore.SettingsKeys as Keys
import com.raven.app.core.database.datastore.SettingsSerialization.decodeStringSet
import com.raven.app.core.model.FeatureTutorialIds

/**
 * 应用安装态：区分「全新安装」与「从旧版本升级」。
 *
 * 首入引导的可见性遵循 **新装显示一次，升级不打扰**：全新安装时引导在对应界面各出现一次；
 * 升级安装沿用旧版本行为，避免老用户升级后被无关提示打扰。
 */
enum class RavenInstallState {
    /** 全新安装：此前没有任何应用数据，引导应当显示一次。 */
    FRESH_INSTALL,
    /** 从旧版本升级：沿用旧版本已看状态，不打扰老用户。 */
    UPGRADE,
    ;

    companion object {
        /**
         * 依据系统记录的安装与更新时间判定安装态：两者相同即从未被覆盖安装过，属于全新安装。
         */
        internal fun resolve(firstInstallTime: Long, lastUpdateTime: Long): RavenInstallState =
            if (firstInstallTime == lastUpdateTime) FRESH_INSTALL else UPGRADE

        /**
         * 通过包信息探测安装态；探测失败时按升级处理，宁可不显示也不打扰老用户。
         */
        @Suppress("DEPRECATION")
        internal fun detect(context: Context): RavenInstallState = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            resolve(info.firstInstallTime, info.lastUpdateTime)
        }.getOrDefault(UPGRADE)
    }
}

/**
 * 解析「已看过的首入引导」集合。
 *
 * - 键存在：以持久化内容为准（用户看过哪些就是哪些，含「重置功能新手引导」后的空集合）。
 * - 键缺失：全新安装视为一个都没看过（引导各出现一次）；升级视为全部已看（不打扰）。
 */
internal fun resolveSeenTutorials(prefs: Preferences, installState: RavenInstallState): Set<String> {
    val stored = prefs[Keys.SEEN_TUTORIALS]
    if (stored != null) return decodeStringSet(stored)
    return when (installState) {
        RavenInstallState.FRESH_INSTALL -> emptySet()
        RavenInstallState.UPGRADE -> FeatureTutorialIds.ALL
    }
}
