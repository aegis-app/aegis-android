package jp.aegis.client.a2s

// ========================================
// 📦 A.A.S (A2S) イベントのデータモデル
// ========================================
// 📌 A.A.S が配信するイベントの共通封筒 (kind / key / receivedAt / updatedAt) と、
// 種別ごとのペイロード。フィールド名と意味は A.A.S の公開契約そのままで、
// 数値の欠落は null で表す (深さ不明 = null、0 = ごく浅い、のように区別する)
// 📝 旧実装が詳細に扱った 5 種別 (quake / eew / tsunami / warning / typhoon) と
// 避難情報 (evacuation、段階 4 で追加) は専用ペイロードを持ち、残りの 9 種別は
// 表示行 (lines) を中心とした共通ペイロードで受ける
// (A.A.S は全 15 種別を同じ封筒で配信するため)

// 📦 イベント共通封筒
data class A2sEvent(
    val kind: String,        // 種別 (quake | eew | tsunami | warning | typhoon | flood | ...)
    val key: String,         // 同一視キー (種別ごとの規則は A.A.S 側が決める)
    val updatedAt: String,   // 最終更新時刻 (ISO 8601)。重複判定は key + updatedAt
    val receivedAt: String,  // 初回取り込み時刻 (ISO 8601)
    val quake: QuakePayload? = null,
    val eew: EewPayload? = null,
    val tsunami: TsunamiPayload? = null,
    val warning: WarningPayload? = null,
    val typhoon: TyphoonPayload? = null,
    val evacuation: EvacuationPayload? = null,
    val generic: GenericPayload? = null,
    val source: String = "",          // 主たる取り込み経路 ID (表示の出典帰属に使う)
    val sources: List<String> = emptyList() // 寄与した全経路 ID (出典帰属に使う)
)

// 🌍 地震ペイロード。points は観測点・地域ごとの震度、prefScales は県別最大震度
data class QuakePayload(
    val telegramId: String,  // 主電文 ID (通知 ID の基礎。空なら key で代替)
    val time: String,        // 発生時刻 (JST 表記)。国外地震では originTime が入ることもある
    val announcedTime: String, // 発表時刻 (JST 表記)
    val hypocenter: String,  // 震源名
    val magnitude: Double?,  // マグニチュード (不明は null)
    val depthKm: Int?,       // 深さ km (不明は null、0 は「ごく浅い」)
    val maxScale: Int,       // 最大震度コード (不明は -1)
    val tsunamiKind: String, // 津波の見通し種別 (Unknown 等)
    val foreign: Boolean,    // 国外地震かどうか
    val issueType: String,   // 発表種別
    val issueCorrect: String, // 訂正情報
    val lat: Double?,        // 緯度 (座標なしは null)
    val lon: Double?,        // 経度 (座標なしは null)
    val points: List<QuakePoint>,
    val prefScales: List<PrefScale>,
    val originTime: String,  // 国外地震の発生時刻の原表記 (無ければ "")
    val tsunamiText: String  // 津波コメント原文 (無ければ "")
)

// 📍 震度観測点 (isArea = true は地域代表点)
data class QuakePoint(val pref: String, val name: String, val scale: Int, val isArea: Boolean)

// 🗾 都道府県別の最大震度
data class PrefScale(val pref: String, val scale: Int)

// 🚨 緊急地震速報 (EEW) ペイロード
data class EewPayload(
    val baseKey: String,     // 取消でも変わらない同一視キー
    val time: String,        // 発表時刻 (JST 表記)
    val originTime: String,  // 発生時刻 (JST 表記)
    val cancel: Boolean,     // 取消報かどうか
    val isWarn: Boolean,     // 警報 (true) / 予報 (false)
    val serial: Int?,        // 報番号
    val eventId: String?,    // イベント ID
    val isAssumption: Boolean, // 仮定震源要素かどうか
    val isFinal: Boolean,    // 最終報かどうか
    val hypocenter: String,  // 震源名
    val estScale: Int,       // 推定最大震度コード (不明は -1)
    val estMagnitude: Double?, // 推定マグニチュード
    val lat: Double?,
    val lon: Double?,
    val depthKm: Int?,
    val areaScales: List<EewAreaScale>,     // 地域別の予想震度
    val areaArrivals: List<EewAreaArrival>  // 都道府県別の到達予想時刻
)

// 🗾 地域別の予想震度 (scaleTo は予想の上限。null は上限なし)
data class EewAreaScale(val pref: String, val name: String, val scale: Int, val scaleTo: Int?)

// 🕐 都道府県別の主要動到達予想時刻 (JST 表記)
data class EewAreaArrival(val pref: String, val arrivalTime: String)

// 🌊 津波ペイロード
data class TsunamiPayload(
    val time: String,        // 発表時刻 (JST 表記)
    val cancelled: Boolean,  // 解除かどうか
    val grade: String,       // 全体の格付け
    val areas: List<TsunamiArea>
)

// 🏖️ 津波予報区ごとの情報
data class TsunamiArea(
    val name: String,                    // 予報区名
    val grade: String,                   // 警報・注意報の種別
    val maxHeightLabel: String?,         // 予想高さのラベル
    val maxHeightValue: Double?,         // 予想高さの数値 (m)
    val arrivalLabel: String?,           // 到達予想のラベル
    val firstHeightCondition: String?    // 第1波の状況
)

// ⚠️ 気象警報・注意報ペイロード (一次細分区域ごとに 1 件)
data class WarningPayload(
    val officeCode: String,  // 発表官署コード (= 都道府県コードで照合する)
    val prefName: String,    // 都道府県名
    val areaCode: String,    // 一次細分区域コード
    val areaName: String,    // 一次細分区域名
    val reportDatetime: String, // 発表日時
    val headline: String,    // 見出し文
    val warnings: List<WarningItem>,
    val maxSeverity: Int,    // 最大の重要度 (特別警報=4 / 警報=3 / 注意報=2)
    val time: String,        // 発表時刻
    val released: Boolean    // 解除イベント (SSE でのみ届く) かどうか
)

// ⚠️ 警報・注意報の個別項目
data class WarningItem(
    val code: String,        // 警報コード
    val name: String,        // 名称
    val status: String,      // 状態 (発表 / 継続 / 解除 等)
    val severity: Int        // 重要度 (特別警報=4 / 警報=3 / 注意報=2)
)

// 🌀 台風ペイロード (台風ごとに 1 件)。表示は lines を基準にする
data class TyphoonPayload(
    val number: String?,             // 台風番号
    val name: String,                // 名称
    val englishName: String,         // 英語名
    val lines: List<String>,         // 表示行 (A.A.S が組み立てた文章)
    val fields: Map<String, String>, // データ源の全スカラー値 (素データとして保持)
    val time: String                 // 発表時刻
)

// 🏠 避難情報ペイロード (市区町村ごとに 1 件)。A.A.S が都道府県の
// 防災ポータル (公式) または Yahoo!天気・災害 (非公式フォールバック)
// から取り込む。保持されるのは発令中 (issued) のみで、解除 (lifted) は
// ハブが配信専用に生成する (同じ key で updatedAt が進んだ更新として届く)
data class EvacuationPayload(
    val prefCode: String,    // 都道府県コード (JIS X 0401 の 2 桁)
    val prefName: String,    // 都道府県名
    val cityCode: String,    // 市区町村コード (ポータルが出さない県では "")
    val cityName: String,    // 市区町村名
    val status: String,      // "issued" (発令中) | "lifted" (解除)
    val maxLevel: Int?,      // 発令中の最大警戒レベル (読み取れない・解除時は null)
    val headline: String,    // 災害名・見出し (無ければ "")
    val announcedAt: String, // 最新の発表日時 (JST 表記。無ければ "")
    val time: String,        // 代表時刻 (= announcedAt)
    val districts: List<EvacuationDistrict>,
    val totalHouseholds: Int?, // 対象世帯数の合計 (読み取れない場合は null)
    val totalPeople: Int?,     // 対象人数の合計 (読み取れない場合は null)
    val official: Boolean,   // 公式ポータル由来かどうか (false は非公式として明示する)
    val sourceUrl: String    // 参照した詳細ページの URL
)

// 📍 避難情報の地区別の内訳
data class EvacuationDistrict(
    val name: String,        // 地区名
    val category: String,    // 区分名 (緊急安全確保 / 避難指示 / 高齢者等避難 など原表記)
    val level: Int?,         // 警戒レベル (決まらない場合は null)
    val status: String,      // "issued" | "lifted"
    val issuedAt: String,    // 発令・解除日時 (JST 表記。無ければ "")
    val households: Int?,    // 対象世帯数 (ポータルが出さない場合は null)
    val people: Int?         // 対象人数 (ポータルが出さない場合は null)
)

// 📄 詳細ペイロードを持たない種別 (flood / sediment / tornado / record-rain /
// linear-rain / volcano / river / dam / heat) の共通ペイロード
data class GenericPayload(
    val title: String,          // 見出し (title / headline のどちらか。無ければ "")
    val lines: List<String>,    // 表示行
    val time: String,           // 発表時刻
    val released: Boolean       // 解除イベントかどうか
)

// ========================================
// 🔢 震度コードの表記
// ========================================
// 📝 気象庁の震度コード (10=震度1 … 45=5弱、50=5強、55=6弱、60=6強、70=7) を
// 表示文字列へ変換する。コード体系外・不明 (-1) は「不明」
fun scaleLabel(code: Int): String = when (code) {
    10 -> "1"
    20 -> "2"
    30 -> "3"
    40 -> "4"
    45 -> "5弱"
    50 -> "5強"
    55 -> "6弱"
    60 -> "6強"
    70 -> "7"
    else -> "不明"
}

// 📝 種別の表示名 (日本語)。未知の種別はそのまま返す
fun kindLabel(kind: String): String = when (kind) {
    "quake" -> "地震"
    "eew" -> "緊急地震速報"
    "tsunami" -> "津波"
    "warning" -> "気象警報・注意報"
    "typhoon" -> "台風"
    "flood" -> "洪水"
    "sediment" -> "土砂災害"
    "tornado" -> "竜巻注意情報"
    "record-rain" -> "記録的短時間大雨"
    "linear-rain" -> "顕著な大雨"
    "volcano" -> "噴火"
    "river" -> "河川"
    "dam" -> "ダム放流"
    "heat" -> "熱中症"
    "evacuation" -> "避難情報"
    else -> kind
}

// ========================================
// 🏷️ 地震の報種別ラベル
// ========================================
// 📝 文言の正は Aegis Bot の quakeKindLabel (src/embeds/quake.ts、
// 共通仕様 §3.3)。国外は「国外地震情報」、国内で震度速報
// (ScalePrompt) の段階は「震度速報」、それ以外は「震源・震度情報」。
// 従来は issueType を解析するだけで表示していなかった (段階 5
// 追補 G-1)
fun quakeKindLabel(issueType: String, foreign: Boolean = false): String = when {
    foreign -> "国外地震情報"
    issueType == "ScalePrompt" -> "震度速報"
    else -> "震源・震度情報"
}

// ========================================
// 🌊 津波のラベル表
// ========================================
// 📝 文言の正は Aegis Bot の表 (aegis-bot src/scale.ts の
// TSUNAMI_KIND_TEXTS と src/embeds/tsunami.ts の tsunamiGradeLabel)。
// Aegis 系全体統一・段階 1 で Bot 文言へ統一した。A.A.S の語彙は
// 閉じている (tsunamiKind 7 値 / grade 5 値) が、表に無い値は生の
// 英語を出さず中立な文言へ倒す

// 🌊 津波グレードの表示名 (Bot の tsunamiGradeLabel と同一)。
// Unknown・表に無い値は「津波情報」
fun tsunamiGradeLabel(grade: String): String = when (grade) {
    "MajorWarning" -> "大津波警報"
    "Warning" -> "津波警報"
    "Watch" -> "津波注意報"
    else -> "津波情報"
}

// 🌊 津波の見通し (tsunamiKind) の表示文 (Bot の文の形と同一)。
// 国外イベントの Unknown は「情報が無い」の意味のため「情報なし」
// へ振り替える。Checking・Unknown・表に無い値は「調査中」
fun tsunamiKindLabel(kind: String, foreign: Boolean = false): String {
    if (foreign && kind == "Unknown") return "情報なし"
    return when (kind) {
        "None" -> "津波の心配はありません"
        "NonEffective" -> "若干の海面変動が予想されますが、津波被害の心配はありません"
        "Forecast" -> "若干の海面変動の可能性があります"
        "Advisory" -> "津波注意報が発表されています"
        "Warning" -> "津波警報が発表されています"
        else -> "調査中"
    }
}

// ========================================
// 🏠 避難情報のラベル表と色
// ========================================
// 📝 文言と色の正は Aegis Bot (src/embeds/evacuation.ts)。色は
// bosai (lib/kind-labels.ts) と同じ CSS hex 文字列で持つ

// ⚠️ 警戒レベルの名称 (3=高齢者等避難 / 4=避難指示 / 5=緊急安全確保)
fun evacuationLevelLabel(level: Int): String = when (level) {
    3 -> "レベル3 高齢者等避難"
    4 -> "レベル4 避難指示"
    5 -> "レベル5 緊急安全確保"
    else -> "レベル" + level
}

// 🎨 避難情報の色。発令中は警戒レベルの公式色 (3=赤 / 4=紫 / 5=黒)、
// レベルが読み取れない発令は警戒色のオレンジ、解除は灰色
fun evacuationColor(e: EvacuationPayload): String {
    if (e.status == "lifted") return "#78909c"
    return when (e.maxLevel) {
        5 -> "#212121"
        4 -> "#8e24aa"
        3 -> "#d32f2f"
        else -> "#ef6c00"
    }
}

// 📋 対象地区の表示行の上限 (Bot の EVACUATION_DISTRICT_LIMIT と同一)。
// 地区が数百件になる市区町村でも収まるよう、先頭だけに絞り
// 残りは表示側で「ほかN地区」とする
const val EVACUATION_DISTRICT_LIMIT = 10

// 📍 対象地区の表示行 (地区名 + ポータル原表記の区分名)
fun evacuationDistrictLines(
    e: EvacuationPayload,
    limit: Int = EVACUATION_DISTRICT_LIMIT
): List<String> =
    e.districts.take(limit).map { d -> if (d.category.isNotEmpty()) d.name + "（" + d.category + "）" else d.name }

// 🔗 出典ラベルは由来に合わせる (Bot と同一の規則): 公式ポータル由来は
// 「<都道府県>防災ポータル」、非公式フォールバック (Yahoo!天気・災害)
// 由来は媒体名そのものにして、公式発表と取り違えないようにする
fun evacuationSourceLabel(e: EvacuationPayload): String =
    if (e.official) e.prefName + "防災ポータル" else "Yahoo!天気・災害"

// 📝 A.A.S が配信する全 15 種別
val A2S_KINDS: List<String> = listOf(
    "quake", "eew", "tsunami", "warning", "typhoon", "flood", "sediment",
    "tornado", "record-rain", "linear-rain", "volcano", "river", "dam", "heat",
    "evacuation"
)
