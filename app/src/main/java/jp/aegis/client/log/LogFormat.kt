package jp.aegis.client.log

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ========================================
// 📝 ログ整形 (Aegis ファミリー標準・純粋層)
// ========================================
// 📌 形式は Aegis ファミリー標準 (COMMON-SPEC §6、2026-12-02 利用者判断):
//   `2026-12-02 14:19:33 JST [WARN] [sync] 本文`
// - 時刻は JST (Asia/Tokyo) の壁時計表記。端末のタイムゾーンには依存しない
// - レベルタグ [INFO]/[WARN]/[ERROR]、ソースタグ (モジュール名) を付ける
// - エラーは describeError で原因チェーン (cause) を最大 4 段まで 1 行に
//   展開する (Bot の src/log.ts / ハブの src/util.ts と同一規則)
// - トークン等の秘密情報はログに出さない
// 📝 整形だけを Android 非依存の純粋関数に分け、JVM 単体テストで検証する。
// 実際の出力 (Logcat への受け渡し) は AppLog が担う
object LogFormat {

    enum class Level { INFO, WARN, ERROR }

    // 🕐 JST 固定の整形 (端末設定に引きずられないよう ZoneId を明示する)
    private val JST: ZoneId = ZoneId.of("Asia/Tokyo")
    private val TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US).withZone(JST)

    // 🕐 時刻を JST 壁時計表記にする (例: 2026-12-02 14:19:33 JST)
    fun formatLogTime(instant: Instant): String {
        return TIME_FORMAT.format(instant) + " JST"
    }

    // 📝 1 行分のログ文字列を組み立てる
    fun formatLogLine(level: Level, source: String, message: String, instant: Instant = Instant.now()): String {
        return formatLogTime(instant) + " [" + level.name + "] [" + source + "] " + message
    }

    // 🧯 エラーを原因チェーン (cause) まで 1 行に展開する。
    // 取得失敗は本体の message だけでは原因 (DNS・タイムアウト等) が
    // 分からないため、cause を最大 4 段まで辿り、各段に例外クラス名を
    // 併記して ` ← ` で連ねる。例:
    //   fetch failed ← SocketTimeoutException: connection timed out
    fun describeError(t: Throwable): String {
        val parts = ArrayList<String>()
        var cur: Throwable? = t
        while (cur != null && parts.size < 4) {
            val name = cur.javaClass.simpleName
            val msg = cur.message?.takeIf { it.isNotEmpty() } ?: name
            var s = msg
            if (parts.isNotEmpty() && name.isNotEmpty() && !s.startsWith(name)) {
                s = "$name: $s"
            }
            parts.add(s)
            cur = cur.cause
        }
        return parts.joinToString(" ← ")
    }
}
