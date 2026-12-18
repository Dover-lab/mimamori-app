package jp.example.mimamori

/**
 * 見守りの手がかりにする対象アプリ。
 *
 * [packageNames] は候補を複数持てるようにしています。
 * 同じアプリでも地域・配布版によってパッケージ名が違うことがあるためです。
 * 候補を増やしたら AndroidManifest.xml の <queries> にも追加してください。
 */
data class TargetApp(
    val displayName: String,
    val packageNames: List<String>,
)

object TargetApps {
    val all: List<TargetApp> = listOf(
        TargetApp(
            displayName = "TikTok",
            packageNames = listOf(
                "com.zhiliaoapp.musically",
                "com.ss.android.ugc.trill",
            ),
        ),
        TargetApp(
            displayName = "めちゃコミック",
            packageNames = listOf(
                "jp.co.amutus.mechacomic.android.mangaapp",
            ),
        ),
        TargetApp(
            displayName = "YouTube",
            packageNames = listOf(
                "com.google.android.youtube",
            ),
        ),
        TargetApp(
            displayName = "LINE",
            packageNames = listOf(
                "jp.naver.line.android",
            ),
        ),
    )
}
