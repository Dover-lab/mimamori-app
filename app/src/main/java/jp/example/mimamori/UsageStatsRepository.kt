package jp.example.mimamori

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process

/** 対象アプリ1件分の、Phase 0 で目視確認したい生データ。 */
data class AppUsageSnapshot(
    val target: TargetApp,
    /** 候補パッケージのうち、インストールされていたもの。 */
    val installedPackages: List<String>,
    /** queryAndAggregateUsageStats の lastTimeUsed の最大値（epoch millis）。0 = データなし。 */
    val lastTimeUsed: Long,
    /** 期間内の前面表示時間の合計（millis）。 */
    val totalTimeInForeground: Long,
    /** ACTIVITY_RESUMED（旧: MOVE_TO_FOREGROUND）イベントの最新時刻。0 = イベントなし。 */
    val lastResumedEventAt: Long,
    /** 期間内に前面に出た回数。 */
    val resumedCount: Int,
) {
    val isInstalled: Boolean get() = installedPackages.isNotEmpty()

    /** 見守り判定に使う「最後に使った時刻」の候補。イベントと集計の新しい方を採用する。 */
    val lastActiveAt: Long get() = maxOf(lastTimeUsed, lastResumedEventAt)
}

/**
 * 使用状況アクセスの許可確認と、対象アプリの最終利用時刻の取得を担当します。
 *
 * Phase 1 以降では、このクラスを WorkManager の Worker から呼んで
 * [AppUsageSnapshot.lastActiveAt] だけをサーバーへ送る想定です。
 * 詳細な利用履歴を端末の外へ出さないのがプライバシー上の要点です。
 */
class UsageStatsRepository(private val context: Context) {

    /** 「使用状況へのアクセス」がこのアプリに許可されているか。 */
    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * [beginTime] から [endTime] までの対象アプリの使用状況を取得します。
     * 許可がない場合、集計は空（= 全て 0）になります。例外は投げません。
     */
    fun loadSnapshots(beginTime: Long, endTime: Long): List<AppUsageSnapshot> {
        val usageStatsManager =
            context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager

        // 1) 集計データ: lastTimeUsed / totalTimeInForeground
        val aggregated = try {
            usageStatsManager.queryAndAggregateUsageStats(beginTime, endTime)
        } catch (e: SecurityException) {
            emptyMap()
        }

        // 2) イベントデータ: 「実際に前面に出た時刻」
        //    自動再生で放置されている場合と区別する手がかりになります。
        val lastResumedAt = mutableMapOf<String, Long>()
        val resumedCounts = mutableMapOf<String, Int>()
        val targetPackages = TargetApps.all.flatMap { it.packageNames }.toSet()
        try {
            val events = usageStatsManager.queryEvents(beginTime, endTime)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName !in targetPackages) continue
                if (!isResumedEvent(event.eventType)) continue
                val previous = lastResumedAt[event.packageName] ?: 0L
                if (event.timeStamp > previous) {
                    lastResumedAt[event.packageName] = event.timeStamp
                }
                resumedCounts[event.packageName] =
                    (resumedCounts[event.packageName] ?: 0) + 1
            }
        } catch (e: SecurityException) {
            // 許可がない場合はイベントも取れない。集計側と同じく空として扱う。
        }

        return TargetApps.all.map { target ->
            val installed = target.packageNames.filter { isInstalled(it) }
            AppUsageSnapshot(
                target = target,
                installedPackages = installed,
                lastTimeUsed = target.packageNames
                    .mapNotNull { aggregated[it]?.lastTimeUsed }
                    .maxOrNull() ?: 0L,
                totalTimeInForeground = target.packageNames
                    .mapNotNull { aggregated[it]?.totalTimeInForeground }
                    .sum(),
                lastResumedEventAt = target.packageNames
                    .mapNotNull { lastResumedAt[it] }
                    .maxOrNull() ?: 0L,
                resumedCount = target.packageNames
                    .mapNotNull { resumedCounts[it] }
                    .sum(),
            )
        }
    }

    private fun isResumedEvent(eventType: Int): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            eventType == UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            @Suppress("DEPRECATION")
            eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
        }
    }

    private fun isInstalled(packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
