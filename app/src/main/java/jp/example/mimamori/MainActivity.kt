package jp.example.mimamori

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Phase 0 検証画面（1画面だけ）。
 *
 * - 使用状況アクセスの許可状態を表示し、未許可なら設定画面へ誘導する
 * - 対象アプリの最終利用時刻・前面時間・前面に出た回数を一覧表示する
 * - 「更新」ボタンと画面復帰（onResume）で再取得する
 *
 * UI は依存を減らすためコードで組み立てています。
 * 本実装では Jetpack Compose などへ置き換えてください。
 */
class MainActivity : Activity() {

    private lateinit var repository: UsageStatsRepository
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView

    /** 「結果をコピー」でクリップボードへ入れる診断テキスト。 */
    private var lastReport: String = ""

    /** 取得期間（日数）。ボタンで 1日 / 7日 を切り替えます。 */
    private var rangeDays: Int = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = UsageStatsRepository(this)
        setContentView(buildLayout())
    }

    override fun onResume() {
        super.onResume()
        // 設定画面で許可して戻ってきたときに、そのまま結果が見えるようにする
        refresh()
    }

    private fun buildLayout(): ScrollView {
        val padding = dp(16)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.tv_title);
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
        })

        statusText = TextView(this).apply {
            textSize = 16f
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(statusText)

        root.addView(Button(this).apply {
            text = getString(R.string.btn_access);
            setOnClickListener { openUsageAccessSettings() }
        })

        val rangeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        rangeRow.addView(Button(this).apply {
            text = getString(R.string.btn_bf24);
            setOnClickListener {
                rangeDays = 1
                refresh()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rangeRow.addView(Button(this).apply {
            text = getString(R.string.btn_bf7d);
            setOnClickListener {
                rangeDays = 7
                refresh()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(rangeRow)

        root.addView(Button(this).apply {
            text = getString(R.string.btn_reload);
            setOnClickListener { refresh() }
        })

        root.addView(Button(this).apply {
            text = getString(R.string.btn_copyres);
            setOnClickListener { copyReport() }
        })

        resultText = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(16), 0, 0)
            // 生データをそのまま読めるよう等幅寄りにする
            typeface = Typeface.MONOSPACE
        }
        root.addView(resultText)

        return ScrollView(this).apply { addView(root) }
    }

    private fun refresh() {
        val hasAccess = repository.hasUsageAccess()
        statusText.text = if (hasAccess) {
            "使用状況アクセス：許可されています"
        } else {
            "使用状況アクセス：許可が必要です\n" +
                "下のボタンから設定画面を開き、このアプリを許可してください。"
        }

        val end = System.currentTimeMillis()
        val begin = end - TimeUnit.DAYS.toMillis(rangeDays.toLong())
        val snapshots = repository.loadSnapshots(begin, end)

        val body = buildString {
            appendLine("取得期間：過去${rangeDays}日間")
            appendLine("取得時刻：${formatDateTime(end)}")
            appendLine()
            snapshots.forEach { snapshot ->
                appendLine("■ ${snapshot.target.displayName}")
                if (!snapshot.isInstalled) {
                    appendLine("  未インストール（候補: ${snapshot.target.packageNames.joinToString()}）")
                } else {
                    appendLine("  パッケージ: ${snapshot.installedPackages.joinToString()}")
                    appendLine("  最終利用（判定用）: ${formatDateTime(snapshot.lastActiveAt)}${elapsedLabel(snapshot.lastActiveAt, end)}")
                    appendLine("  lastTimeUsed: ${formatDateTime(snapshot.lastTimeUsed)}")
                    appendLine("  最後に前面に出た時刻: ${formatDateTime(snapshot.lastResumedEventAt)}")
                    appendLine("  前面に出た回数: ${snapshot.resumedCount} 回")
                    appendLine("  前面時間の合計: ${formatDuration(snapshot.totalTimeInForeground)}")
                    if (hasAccess && snapshot.lastActiveAt == 0L) {
                        appendLine("  ※ この期間の利用データがありません")
                    }
                }
                appendLine()
            }
            if (!hasAccess) {
                appendLine("※ 許可がないため、利用時刻は取得できません。")
            }
        }
        resultText.text = body
        lastReport = buildString {
            appendLine("見守り Phase 0 結果")
            appendLine("バージョン: 0.2.0-phase0 (2)")
            appendLine("端末: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("使用状況アクセス: ${if (hasAccess) "許可" else "未許可"}")
            append(body)
        }
    }

    private fun copyReport() {
        if (lastReport.isEmpty()) refresh()
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("mimamori-phase0", lastReport))
        Toast.makeText(this, "コピーしました。チャットに貼ってください", Toast.LENGTH_LONG).show()
    }

    private fun openUsageAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            // メーカー独自UIなどで開けない場合のフォールバック
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e2: ActivityNotFoundException) {
                Toast.makeText(this, "設定画面を開けませんでした", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun formatDateTime(epochMillis: Long): String {
        if (epochMillis <= 0L) return "データなし"
        return SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN)
            .format(Date(epochMillis))
    }

    private fun elapsedLabel(epochMillis: Long, now: Long): String {
        if (epochMillis <= 0L) return ""
        val diffMinutes = TimeUnit.MILLISECONDS.toMinutes(now - epochMillis)
        return when {
            diffMinutes < 1 -> "（たった今）"
            diffMinutes < 60 -> "（${diffMinutes}分前）"
            diffMinutes < 60 * 24 -> "（${diffMinutes / 60}時間前）"
            else -> "（${diffMinutes / (60 * 24)}日前）"
        }
    }

    private fun formatDuration(millis: Long): String {
        val totalMinutes = TimeUnit.MILLISECONDS.toMinutes(millis)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (hours > 0) "${hours}時間${minutes}分" else "${minutes}分"
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
