package jp.aegis.client.log

import android.util.Log

// ========================================
// 📝 ログ出力 (Logcat への受け渡し)
// ========================================
// 📌 アプリ内のログはこの 1 か所に集約する。本文の整形は純粋層の
// LogFormat (Aegis ファミリー標準、COMMON-SPEC §6) が担い、ここは
// 整形済みの 1 行を Logcat へ渡すだけにする
// 📝 Logcat は自前の時刻・PID を前置するため、標準への適合はアプリが
// 組み立てる本文に標準プレフィックスを付ける形で行う。Logcat のタグに
// はソース名をそのまま使う (タグでも絞り込めるようにするため)
object AppLog {

    // 📝 INFO ログ (発生源タグつきで Logcat へ出す)
    fun info(source: String, message: String) {
        Log.i(source, LogFormat.formatLogLine(LogFormat.Level.INFO, source, message))
    }

    // 📝 WARN ログ
    fun warn(source: String, message: String) {
        Log.w(source, LogFormat.formatLogLine(LogFormat.Level.WARN, source, message))
    }

    // 📝 ERROR ログ (例外がある場合は原因チェーンを本文に連ねる)
    fun error(source: String, message: String, error: Throwable? = null) {
        val body = if (error == null) message else message + ": " + LogFormat.describeError(error)
        Log.e(source, LogFormat.formatLogLine(LogFormat.Level.ERROR, source, body))
    }
}
