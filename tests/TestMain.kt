package jp.aegis.client

import jp.aegis.client.a2s.A2sParse
import jp.aegis.client.a2s.DisplayText
import jp.aegis.client.a2s.EewAreaArrival
import jp.aegis.client.a2s.EewAreaScale
import jp.aegis.client.a2s.EewCountdown
import jp.aegis.client.a2s.EewPayload
import jp.aegis.client.a2s.EventStore
import jp.aegis.client.a2s.NotifyPlanner
import jp.aegis.client.a2s.SseParser
import jp.aegis.client.briefing.Briefing
import jp.aegis.client.demo.Demo
import jp.aegis.client.diag.Diagnose
import jp.aegis.client.a2s.A2S_KINDS
import jp.aegis.client.a2s.evacuationColor
import jp.aegis.client.a2s.evacuationDistrictLines
import jp.aegis.client.a2s.evacuationLevelLabel
import jp.aegis.client.a2s.kindLabel
import jp.aegis.client.a2s.lgForecastLabel
import jp.aegis.client.a2s.lgIntLabel
import jp.aegis.client.a2s.powerOutageStatusLabel
import jp.aegis.client.a2s.powerOutageTransitionLabel
import jp.aegis.client.a2s.roadClosureCategoryLabel
import jp.aegis.client.a2s.roadClosureStatusLabel
import jp.aegis.client.a2s.quakeAdvisoryCategoryLabel
import jp.aegis.client.a2s.quakeKindLabel
import jp.aegis.client.a2s.telecomOutageStatusLabel
import jp.aegis.client.a2s.reconnectBackoffMs
import jp.aegis.client.a2s.scaleLabel
import jp.aegis.client.a2s.tsunamiGradeLabel
import jp.aegis.client.a2s.tsunamiKindLabel
import jp.aegis.client.json.MiniJson
import jp.aegis.client.log.LogFormat
import java.time.Instant
import jp.aegis.client.news.News
import jp.aegis.client.news.NewsItem
import jp.aegis.client.places.Places
import jp.aegis.client.radar.Radar
import jp.aegis.client.server.ServerMode
import jp.aegis.client.weather.WeatherParse

// ========================================
// 🧪 単体テスト (純粋層のみ。Android には触れない)
// ========================================
// 📝 実行は tests/run-tests.sh。失敗が 1 件でもあれば終了コード 1 で終わる

private var passed = 0 // 通過した件数
private var failed = 0 // 失敗した件数

private fun check(name: String, cond: Boolean) {
    if (cond) {
        passed++
    } else {
        failed++
        println("FAIL: $name")
    }
}

private fun eq(name: String, expected: Any?, actual: Any?) {
    check("$name (expected=$expected actual=$actual)", expected == actual)
}

// 📦 テスト用の地震イベント JSON
private fun quakeJson(updatedAt: String, maxScale: Int = 40, telegramId: String = "TEL1"): String = """
    {"kind":"quake","key":"551:2026/11/26 12:00:00|@36.3,139.0","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-26T03:00:10.000Z","telegramId":"$telegramId",
     "time":"2026/11/26 12:00:00","announcedTime":"2026/11/26 12:03:00","hypocenter":"茨城県南部",
     "magnitude":5.1,"depthKm":50,"maxScale":$maxScale,"tsunamiKind":"Unknown","foreign":false,
     "issueType":"DetailScale","issueCorrect":"","lat":36.0,"lon":140.0,
     "points":[{"pref":"茨城県","name":"水戸市","scale":40,"isArea":false}],
     "prefScales":[{"pref":"茨城県","scale":40}],"originTime":"","tsunamiText":""}
""".trimIndent()

// 📦 テスト用の EEW イベント JSON
private fun eewJson(updatedAt: String, cancel: Boolean = false, estScale: Int = 45, isWarn: Boolean = true): String = """
    {"kind":"eew","key":"eew-2026/11/26 12:00:00@茨城県南部${if (cancel) "-cancel" else ""}",
     "baseKey":"eew-2026/11/26 12:00:00@茨城県南部","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-26T03:00:05.000Z","time":"2026/11/26 12:00:05","originTime":"2026/11/26 12:00:00",
     "cancel":$cancel,"isWarn":$isWarn,"serial":3,"eventId":"20261126120000","isAssumption":false,
     "isFinal":false,"hypocenter":"茨城県南部","estScale":$estScale,"estMagnitude":5.4,
     "lat":36.0,"lon":140.0,"depthKm":50,
     "areaScales":[{"pref":"茨城県","name":"茨城県南部","scale":45,"scaleTo":50}],
     "areaArrivals":[{"pref":"群馬県","arrivalTime":"2026/11/26 12:01:00"}]}
""".trimIndent()

// 📦 テスト用の避難情報イベント JSON (ハブの EvacuationEvent の形。
// 市原市・レベル4 の発令が Bot のフィクスチャと同型)
private fun evacuationJson(
    updatedAt: String,
    status: String = "issued",
    maxLevel: String = "4",
    official: Boolean = true,
    districtCount: Int = 2
): String {
    val districts = (1..districtCount).joinToString(",") { i ->
        """{"name":"地区$i","category":"避難指示","level":4,"status":"$status",""" +
            """"issuedAt":"2026/11/29 06:30","households":100,"people":200}"""
    }
    val source = if (official) "evac-portal" else "evac-yahoo"
    val sourceUrl = if (official) {
        "https://www.bousai.pref.chiba.lg.jp/PUB_VF_Detail_Hinan?pid=xxx"
    } else {
        "https://example.invalid/yahoo-evacuation"
    }
    return """
    {"kind":"evacuation","key":"evacuation:12:12219","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"$source","sources":["$source"],
     "prefCode":"12","prefName":"千葉県","cityCode":"12219","cityName":"市原市",
     "status":"$status","maxLevel":$maxLevel,"headline":"令和8年台風第25号",
     "announcedAt":"2026/11/29 06:30","time":"2026/11/29 06:30",
     "districts":[$districts],"totalHouseholds":1083,"totalPeople":2089,
     "official":$official,"sourceUrl":"$sourceUrl"}
""".trimIndent()
}

// 📦 テスト用の地震関連情報イベント JSON (ハブの QuakeAdvisoryEvent の形)
private fun quakeAdvisoryJson(
    updatedAt: String,
    category: String = "nankai-temporary",
    keyword: String = "\"巨大地震警戒\""
): String = """
    {"kind":"quake-advisory","key":"quake-advisory:気象庁:2026-11-29T06:00:00+09:00","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"jma-xml","sources":["jma-xml"],
     "category":"$category","keyword":$keyword,"office":"気象庁",
     "title":"南海トラフ地震臨時情報（巨大地震警戒）","headline":"南海トラフ地震臨時情報が発表されました",
     "text":"本文テキスト","reportDatetime":"2026-11-29T06:00:00+09:00","time":"2026-11-29T06:00:00+09:00"}
""".trimIndent()

// 📦 テスト用の気象情報イベント JSON (ハブの WeatherInfoEvent の形)
private fun weatherInfoJson(updatedAt: String): String = """
    {"kind":"weather-info","key":"weather-info:水戸地方気象台:2026-11-29T06:00:00+09:00","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"jma-xml","sources":["jma-xml"],
     "office":"水戸地方気象台","title":"大雨に関する茨城県気象情報","category":"大雨",
     "areas":["茨城県"],"reportDatetime":"2026-11-29T06:00:00+09:00","time":"2026-11-29T06:00:00+09:00",
     "headline":"大雨に関する見出し","text":"気象情報の本文"}
""".trimIndent()

// 📦 テスト用の停電情報イベント JSON (ハブの PowerOutageEvent の形)
private fun powerOutageJson(
    updatedAt: String,
    status: String = "ongoing",
    transition: String = "\"occurred\"",
    municipalityCount: Int = 2
): String {
    val municipalities = (1..municipalityCount).joinToString(",") { i ->
        "{\"name\":\"市" + i + "\",\"households\":100,\"householdsLabel\":\"約100軒\",\"lessThan\":false," +
            "\"districts\":[{\"name\":\"地区" + i + "\",\"households\":40,\"householdsLabel\":\"約40軒\",\"lessThan\":false}]}"
    }
    return """
    {"kind":"power-outage","key":"power-outage:tepco-pg:12","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"power-outage","sources":["power-outage"],
     "utilityId":"tepco-pg","utilityName":"東京電力パワーグリッド","prefCode":"12","prefName":"千葉県",
     "status":"$status","municipalities":[$municipalities],"totalHouseholds":200,
     "totalHouseholdsLabel":"約200軒","reportedAt":"2026-11-29T06:00:00+09:00",
     "time":"2026-11-29T06:00:00+09:00","sourceUrl":"https://example.invalid/tepco-outage",
     "transition":$transition}
""".trimIndent()
}

// 📦 テスト用の通信障害イベント JSON (ハブの TelecomOutageEvent の形)。
// docomo はエリアごとに状態を持ち、startedAt は検知時刻が入る。
// reportedAt は docomo では null のため、既定は "null" リテラルにする
private fun telecomOutageJson(
    updatedAt: String,
    carrier: String = "docomo",
    carrierName: String = "NTTドコモ",
    status: String = "degraded",
    startedAt: String = "\"2026-11-29T05:30:00+09:00\"",
    endedAt: String = "null",
    reportedAt: String = "null",
    areaCount: Int = 2,
    areaStatus: String = "\"down\""
): String {
    val areas = (1..areaCount).joinToString(",") { i ->
        "{\"name\":\"県" + i + "\",\"status\":$areaStatus}"
    }
    return """
    {"kind":"telecom-outage","key":"telecom-outage:$carrier","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"telecom-outage","sources":["telecom-outage"],
     "carrier":"$carrier","carrierName":"$carrierName","status":"$status",
     "areas":[$areas],"startedAt":$startedAt,"endedAt":$endedAt,
     "detail":"音声通話・データ通信が利用しづらい状況が発生しています",
     "reportedAt":$reportedAt,"time":"2026-11-29T05:30:00+09:00",
     "sourceUrl":"https://example.invalid/docomo-outage"}
""".trimIndent()
}

// 📦 テスト用の道路規制情報イベント JSON (ハブの RoadClosureEvent の形)。
// 既定は MLIT 一覧由来 (aegis-lib-road-closure の実フィクスチャ
// mlit_82 の 1 件が基)。RSS 由来は provider / prefecture 等が変わる
private fun roadClosureJson(
    updatedAt: String,
    status: String = "active",
    provider: String = "mlit",
    administrator: String = "青森県",
    roadName: String = "県道9号 夏泊公園線",
    routeCode: String = "null",
    direction: String = "null",
    section: String = "平内町深沢",
    category: String = "planned-work",
    causeText: String = "道路工事",
    startedAt: String = "\"2026-09-15T08:00:00+09:00\"",
    liftPlannedAt: String = "\"2026-12-20T17:00:00+09:00\"",
    announcedAt: String = "null",
    prefecture: String = "\"青森県\"",
    lengthKm: String = "0.03",
    note: String = "null",
    winter: Boolean = false,
    title: String = "県道9号 夏泊公園線 平内町深沢 通行止（道路工事）",
    time: String = "2026-09-15T08:00:00+09:00",
    sourceUrl: String = "https://www.road-info-prvs.mlit.go.jp/roadinfo/pc/pcTukokiseiList_82_1.html"
): String = """
    {"kind":"road-closure","key":"road-closure:$administrator:$roadName:$section","updatedAt":"$updatedAt",
     "receivedAt":"2026-11-29T00:00:00.000Z","source":"mlit-road","sources":["mlit-road"],
     "provider":"$provider","administrator":"$administrator","roadName":"$roadName",
     "routeCode":$routeCode,"direction":$direction,"section":"$section",
     "sectionStart":"$section","sectionEnd":"$section","category":"$category",
     "causeText":"$causeText","status":"$status","startedAt":$startedAt,
     "liftPlannedAt":$liftPlannedAt,"announcedAt":$announcedAt,"prefecture":$prefecture,
     "roadClass":"prefectural","winter":$winter,"lengthKm":$lengthKm,"note":$note,
     "title":"$title","time":"$time","sourceUrl":"$sourceUrl"}
""".trimIndent()

fun main() {
    // ----------------------------------------
    // 🧩 MiniJson
    // ----------------------------------------
    run {
        val v = MiniJson.parse("""{"a":1,"b":[true,null,"x"],"c":{"d":1.5e2}}""")
        val m = MiniJson.obj(v)!!
        eq("json num", 1.0, m["a"])
        eq("json arr size", 3, MiniJson.arr(m["b"])!!.size)
        eq("json nested", 150.0, MiniJson.obj(m["c"])!!["d"])
        eq("json str escape", "a\nb\"c", MiniJson.parse("\"a\\nb\\\"c\""))
        eq("json unicode", "あ", MiniJson.parse("\"\\u3042\""))
        check("json broken is null", MiniJson.parseOrNull("{oops") == null)
        check("json trailing rejected", try {
            MiniJson.parse("{} x"); false
        } catch (e: Exception) {
            true
        })
    }

    // ----------------------------------------
    // 📦 A2sParse: URL・時刻・有効判定
    // ----------------------------------------
    run {
        check("enabled both", A2sParse.isEnabled("https://x", "tok"))
        check("disabled empty token", !A2sParse.isEnabled("https://x", " "))
        eq("normalize trims slashes", "https://x", A2sParse.normalizeBaseUrl(" https://x// "))
        eq(
            "events url with since",
            "https://x/v1/events?limit=50&kind=quake&since=1795662010000",
            A2sParse.eventsUrl("https://x/", "quake", "2026-11-26T03:00:10.000Z", 50)
        )
        eq(
            "events url without since",
            "https://x/v1/events?limit=10",
            A2sParse.eventsUrl("https://x", "", "", 10)
        )
        eq("iso millis", 1795662010000L, A2sParse.parseIsoMillis("2026-11-26T03:00:10.000Z"))
        check("iso offset form", A2sParse.parseIsoMillis("2026-11-26T12:00:10+09:00") == 1795662010000L)
        eq("iso bad is 0", 0L, A2sParse.parseIsoMillis("not-a-date"))
        eq("jst millis", 1795662000000L, A2sParse.parseJstMillis("2026/11/26 12:00:00"))
    }

    // ----------------------------------------
    // 🌍 A2sParse: 地震イベントの変換と検証
    // ----------------------------------------
    run {
        val ev = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        eq("quake kind", "quake", ev.kind)
        eq("quake hypocenter", "茨城県南部", ev.quake!!.hypocenter)
        eq("quake magnitude", 5.1, ev.quake!!.magnitude)
        eq("quake points", 1, ev.quake!!.points.size)
        check("quake missing hypocenter invalid", A2sParse.eventFromJsonString(
            quakeJson("2026-11-26T03:00:10.000Z").replace("茨城県南部", "")
        ) == null)
        check("quake missing updatedAt invalid", A2sParse.eventFromJsonString(
            quakeJson("2026-11-26T03:00:10.000Z").replace("\"updatedAt\":\"2026-11-26T03:00:10.000Z\"", "\"updatedAt\":\"\"")
        ) == null)
        check("unknown kind rejected", A2sParse.eventFromJsonString(
            """{"kind":"nope","key":"k","updatedAt":"2026-11-26T03:00:10.000Z"}"""
        ) == null)
        val list = A2sParse.eventsFromJson("""{"events":[${quakeJson("2026-11-26T03:00:10.000Z")}]}""")
        eq("events list size", 1, list.size)
        eq("events broken body empty", 0, A2sParse.eventsFromJson("not json").size)
    }

    // ----------------------------------------
    // 🚨 A2sParse: EEW と鮮度・行動文言
    // ----------------------------------------
    run {
        val ev = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z"))!!
        eq("eew baseKey", "eew-2026/11/26 12:00:00@茨城県南部", ev.eew!!.baseKey)
        eq("eew scaleTo", 50, ev.eew!!.areaScales[0].scaleTo)
        val reportMs = A2sParse.parseJstMillis("2026/11/26 12:00:05")
        check("eew fresh within 15min", DisplayText.isEewFresh(ev.eew!!, reportMs + 10 * 60_000L))
        check("eew stale after 15min", !DisplayText.isEewFresh(ev.eew!!, reportMs + 16 * 60_000L))
        eq("action strong", "強い揺れに備え、頭を守り安全な場所へ移動してください。", DisplayText.eewActionText(45, true))
        eq("action mid", "やや強い揺れに備えてください。落下物に注意し、頭を守ってください。", DisplayText.eewActionText(40, false))
        eq("action light", "揺れに注意してください。", DisplayText.eewActionText(30, false))
        eq("action unknown warn", "強い揺れに備え、頭を守り安全な場所へ移動してください。", DisplayText.eewActionText(-1, true))
        eq("action unknown forecast", "揺れに注意してください。", DisplayText.eewActionText(-1, false))
    }

    // ----------------------------------------
    // 🌊 津波ラベル表 (Aegis Bot の正典文言、全値列挙)
    // ----------------------------------------
    run {
        // 📌 grade の閉じた語彙 5 値 (A.A.S)。文言は Bot の
        // tsunamiGradeLabel と同一で、Unknown は中立な「津波情報」
        eq("grade MajorWarning", "大津波警報", tsunamiGradeLabel("MajorWarning"))
        eq("grade Warning", "津波警報", tsunamiGradeLabel("Warning"))
        eq("grade Watch", "津波注意報", tsunamiGradeLabel("Watch"))
        eq("grade Forecast", "津波情報", tsunamiGradeLabel("Forecast"))
        eq("grade Unknown", "津波情報", tsunamiGradeLabel("Unknown"))
        eq("grade out-of-table", "津波情報", tsunamiGradeLabel("SomethingNew"))
        eq("grade empty", "津波情報", tsunamiGradeLabel(""))
        // 📌 tsunamiKind の閉じた語彙 7 値。文言は Bot の
        // TSUNAMI_KIND_TEXTS (文の形) と同一
        eq("kind None", "津波の心配はありません", tsunamiKindLabel("None"))
        eq("kind NonEffective", "若干の海面変動が予想されますが、津波被害の心配はありません", tsunamiKindLabel("NonEffective"))
        eq("kind Forecast", "若干の海面変動の可能性があります", tsunamiKindLabel("Forecast"))
        eq("kind Advisory", "津波注意報が発表されています", tsunamiKindLabel("Advisory"))
        eq("kind Warning", "津波警報が発表されています", tsunamiKindLabel("Warning"))
        eq("kind Checking", "調査中", tsunamiKindLabel("Checking"))
        eq("kind Unknown", "調査中", tsunamiKindLabel("Unknown"))
        eq("kind Unknown foreign", "情報なし", tsunamiKindLabel("Unknown", foreign = true))
        eq("kind out-of-table", "調査中", tsunamiKindLabel("SomethingNew"))
        // 📌 本文では grade の生文字列 (英語) を出さない
        val tJson = """
            {"kind":"tsunami","key":"552:TSU2","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","time":"2026/11/26 12:00:00","cancelled":false,
             "grade":"Warning","areas":[{"name":"茨城県","grade":"Warning","maxHeightLabel":"1m",
             "maxHeightValue":1.0,"arrivalLabel":"12:40","firstHeightCondition":""}]}
        """.trimIndent()
        val t = A2sParse.eventFromJsonString(tJson)!!
        check("tsunami body uses grade label", DisplayText.body(t).contains("茨城県 津波警報"))
        check("tsunami body never leaks raw grade", !DisplayText.body(t).contains("Warning"))
        eq("tsunami title uses grade label", "🌊 津波警報", DisplayText.title(t))
        // 📌 地震本文に津波の見通しの行が出る (ラベル表経由)
        val q = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        check("quake body has tsunami kind line", DisplayText.body(q).contains("津波: 調査中"))
    }

    // ----------------------------------------
    // 🏷️ 地震の報種別ラベル (段階 5 追補 G-1)
    // ----------------------------------------
    run {
        // 📌 Bot の quakeKindLabel と同一規則 (共通仕様 §3.3)
        eq("quake kind DetailScale", "震源・震度情報", quakeKindLabel("DetailScale"))
        eq("quake kind ScaleAndDestination", "震源・震度情報", quakeKindLabel("ScaleAndDestination"))
        eq("quake kind ScalePrompt", "震度速報", quakeKindLabel("ScalePrompt"))
        eq("quake kind empty", "震源・震度情報", quakeKindLabel(""))
        eq("quake kind unknown type", "震源・震度情報", quakeKindLabel("SomethingNew"))
        eq("quake kind foreign", "国外地震情報", quakeKindLabel("Foreign", foreign = true))
        eq("quake kind foreign wins over prompt", "国外地震情報", quakeKindLabel("ScalePrompt", foreign = true))
        // 📌 タイトルと本文に種別が出る (従来は解析のみで未表示)
        val detail = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        eq("quake title shows kind label", "🌍 震源・震度情報 茨城県南部 最大震度 4", DisplayText.title(detail))
        check("quake body shows kind line", DisplayText.body(detail).contains("種別: 震源・震度情報"))
        val promptJson = quakeJson("2026-11-26T03:00:10.000Z").replace("\"issueType\":\"DetailScale\"", "\"issueType\":\"ScalePrompt\"")
        val prompt = A2sParse.eventFromJsonString(promptJson)!!
        eq("quake prompt title shows kind label", "🌍 震度速報 茨城県南部 最大震度 4", DisplayText.title(prompt))
        check("quake prompt body shows kind line", DisplayText.body(prompt).contains("種別: 震度速報"))
    }

    // ----------------------------------------
    // 📰 出典帰属 (段階 2): イベントごとの出典行
    // ----------------------------------------
    run {
        val domestic = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        eq("attribution domestic quake", "出典: 気象庁・P2P地震情報｜A.A.S 編集電文",
            DisplayText.attributionLine(domestic))
        check("attribution appended to body",
            DisplayText.body(domestic).endsWith("出典: 気象庁・P2P地震情報｜A.A.S 編集電文"))

        val foreignJson = """
            {"kind":"quake","key":"551:2026/11/26 12:00:00|@0.0,120.0","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","telegramId":"F1","source":"emsc","sources":["emsc","bmkg"],
             "time":"2026/11/26 12:00:00","announcedTime":"2026/11/26 12:03:00","hypocenter":"インドネシア付近",
             "magnitude":6.1,"depthKm":50,"maxScale":-1,"tsunamiKind":"Unknown","foreign":true,
             "issueType":"Foreign","issueCorrect":"","lat":0.0,"lon":120.0,
             "points":[],"prefScales":[],"originTime":"2026/11/26 12:00:00","tsunamiText":""}
        """.trimIndent()
        val foreign = A2sParse.eventFromJsonString(foreignJson)!!
        eq("attribution keeps sources", listOf("emsc", "bmkg"), foreign.sources)
        eq("attribution foreign emsc bmkg", "出典: EMSC-CSEM・BMKG｜A.A.S 編集電文",
            DisplayText.attributionLine(foreign))
        val foreignUsgs = foreign.copy(sources = listOf("usgs"))
        eq("attribution foreign usgs", "出典: USGS｜A.A.S 編集電文",
            DisplayText.attributionLine(foreignUsgs))
        val foreignUnknown = foreign.copy(sources = listOf("dmdss"))
        eq("attribution foreign no agency label", "出典: 国外の観測機関｜A.A.S 編集電文",
            DisplayText.attributionLine(foreignUnknown))

        val t = A2sParse.eventFromJsonString(
            """{"kind":"tsunami","key":"552:TSU9","updatedAt":"2026-11-26T03:00:10.000Z",
                "receivedAt":"2026-11-26T03:00:10.000Z","time":"2026/11/26 12:00:00","cancelled":false,
                "grade":"Warning","areas":[]}"""
        )!!
        eq("attribution tsunami", "出典: 気象庁・P2P地震情報（津波情報）｜A.A.S 編集電文",
            DisplayText.attributionLine(t))

        val e = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z"))!!
        eq("attribution eew warn", "出典: 気象庁 緊急地震速報（警報）｜A.A.S 編集電文",
            DisplayText.attributionLine(e))

        val river = A2sParse.eventFromJsonString(
            """{"kind":"river","key":"r1","updatedAt":"2026-11-26T03:00:10.000Z",
                "receivedAt":"2026-11-26T03:00:10.000Z","title":"氾濫警戒情報",
                "lines":["利根川氾濫警戒情報"],"time":"2026/11/26 12:00:00","released":false}"""
        )!!
        eq("attribution river", "出典: 国土交通省 川の防災情報｜A.A.S 編集電文",
            DisplayText.attributionLine(river))
    }

    // ----------------------------------------
    // 🗄️ EventStore: 重複排除・マージ・解除
    // ----------------------------------------
    run {
        val store = EventStore()
        val q1 = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        eq("ingest new", EventStore.IngestResult.NEW, store.ingest(q1))
        eq("ingest duplicate", EventStore.IngestResult.DUPLICATE, store.ingest(q1))
        val q2 = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:05:10.000Z", maxScale = 45))!!
        eq("ingest updated", EventStore.IngestResult.UPDATED, store.ingest(q2))
        eq("store keeps one", 1, store.snapshot().size)
        eq("store lastUpdatedAt", "2026-11-26T03:05:10.000Z", store.lastUpdatedAt)
        // EEW は取消でも baseKey で同一視される
        val e1 = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z"))!!
        val e2 = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:01:10.000Z", cancel = true))!!
        store.ingest(e1)
        eq("eew cancel is update of same identity", EventStore.IngestResult.UPDATED, store.ingest(e2))
        eq("eew still one", 1, store.byKind("eew").size)
        check("latest eew is cancel", store.latestEew()!!.eew!!.cancel)
        // 警報の解除で取り除かれる
        val wJson = """
            {"kind":"warning","key":"warning:080000:082010","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","officeCode":"080000","prefName":"茨城県",
             "areaCode":"082010","areaName":"茨城県南部","reportDatetime":"2026/11/26 12:00:00",
             "headline":"","warnings":[{"code":"33","name":"大雨警報","status":"発表","severity":3}],
             "maxSeverity":3,"time":"2026/11/26 12:00:00","released":false}
        """.trimIndent()
        val w = A2sParse.eventFromJsonString(wJson)!!
        store.ingest(w)
        eq("warning stored", 1, store.byKind("warning").size)
        val wRel = A2sParse.eventFromJsonString(wJson.replace("\"released\":false", "\"released\":true"))!!
        eq("warning release result", EventStore.IngestResult.RELEASED, store.ingest(wRel))
        eq("warning removed", 0, store.byKind("warning").size)
    }

    // ----------------------------------------
    // 📡 SseParser とバックオフ
    // ----------------------------------------
    run {
        val p = SseParser()
        var frames = p.push("event: quake\ndata: {\"a\":1}\n\n")
        eq("sse one frame", 1, frames.size)
        eq("sse frame type", "quake", frames[0].type)
        frames = p.push(": heartbeat\n\nevent: ready\ndata: {}\n\n")
        eq("sse ready frame", 1, frames.size)
        eq("sse ready type", "ready", frames[0].type)
        // 断片が途中で割れても組み立てられる
        val p2 = SseParser()
        eq("sse partial no frame", 0, p2.push("event: eew\nda").size)
        val f2 = p2.push("ta: x\n\n")
        eq("sse reassembled", 1, f2.size)
        eq("sse reassembled data", "x", f2[0].data)
        // 複数行 data は改行で連結される
        val p3 = SseParser()
        val f3 = p3.push("data: line1\ndata: line2\n\n")
        eq("sse multiline data", "line1\nline2", f3[0].data)
        eq("sse default type", "message", f3[0].type)
        eq("backoff 0", 5_000L, reconnectBackoffMs(0))
        eq("backoff 1", 10_000L, reconnectBackoffMs(1))
        eq("backoff 2", 30_000L, reconnectBackoffMs(2))
        eq("backoff capped", 60_000L, reconnectBackoffMs(9))
    }

    // ----------------------------------------
    // 🔔 NotifyPlanner
    // ----------------------------------------
    run {
        val now = A2sParse.parseJstMillis("2026/11/26 12:05:00")
        val q = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z", maxScale = 40))!!
        check("quake above threshold notifies", NotifyPlanner.plan(q, false, true, now, 30, 1) != null)
        check("quake below threshold silent", NotifyPlanner.plan(q, false, true, now, 45, 1) == null)
        check("replay never notifies", NotifyPlanner.plan(q, true, true, now, 30, 1) == null)
        check("duplicate never notifies", NotifyPlanner.plan(q, false, false, now, 30, 1) == null)
        eq("quake plan id", "quake:TEL1", NotifyPlanner.plan(q, false, true, now, 30, 1)!!.id)
        val eew = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z"))!!
        val eewPlan = NotifyPlanner.plan(eew, false, true, now, 30, 1)
        check("eew warn notifies urgent", eewPlan != null && eewPlan.urgent)
        val eewSmall = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z", estScale = 30, isWarn = false))!!
        check("eew small forecast silent", NotifyPlanner.plan(eewSmall, false, true, now, 30, 1) == null)
        val eewCancel = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:01:10.000Z", cancel = true))!!
        check("eew cancel notifies", NotifyPlanner.plan(eewCancel, false, true, now, 30, 1) != null)
        check("eew stale silent", NotifyPlanner.plan(eew, false, true, now + 60 * 60_000L, 30, 1) == null)
        val tJson = """
            {"kind":"tsunami","key":"552:TSU1","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","time":"2026/11/26 12:00:00","cancelled":false,
             "grade":"注意報","areas":[{"name":"茨城県","grade":"津波注意報","maxHeightLabel":"1m",
             "maxHeightValue":1.0,"arrivalLabel":"到達","firstHeightCondition":""}]}
        """.trimIndent()
        val t = A2sParse.eventFromJsonString(tJson)!!
        val tPlan = NotifyPlanner.plan(t, false, true, now, 30, 1)
        check("tsunami notifies urgent", tPlan != null && tPlan.urgent)
        eq("tsunami plan id strips prefix", "tsunami:TSU1", tPlan!!.id)
        val wJson = """
            {"kind":"warning","key":"warning:080000:082010","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","officeCode":"080000","prefName":"茨城県",
             "areaCode":"082010","areaName":"茨城県南部","reportDatetime":"2026/11/26 12:00:00",
             "headline":"","warnings":[{"code":"33","name":"大雨警報","status":"発表","severity":3}],
             "maxSeverity":3,"time":"2026/11/26 12:00:00","released":false}
        """.trimIndent()
        val w = A2sParse.eventFromJsonString(wJson)!!
        check("warning alerts-only notifies severity3", NotifyPlanner.plan(w, false, true, now, 30, 1) != null)
        check("warning off silent", NotifyPlanner.plan(w, false, true, now, 30, 0) == null)
        val typoJson = """
            {"kind":"typhoon","key":"typhoon:15","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","number":"15","name":"台風第15号",
             "englishName":"TYPHOON","lines":["台風第15号が発生しました"],"fields":{},"time":"2026/11/26 12:00:00"}
        """.trimIndent()
        val typo = A2sParse.eventFromJsonString(typoJson)!!
        check("typhoon display only", NotifyPlanner.plan(typo, false, true, now, 30, 2) == null)
        eq("typhoon body uses lines", "台風第15号が発生しました", DisplayText.typhoonBody(typo.typhoon))
    }

    // ----------------------------------------
    // 📝 DisplayText / scaleLabel / 共通種別
    // ----------------------------------------
    run {
        eq("scale 45", "5弱", scaleLabel(45))
        eq("scale 70", "7", scaleLabel(70))
        eq("scale unknown", "不明", scaleLabel(-1))
        val q = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        check("quake body has hypocenter", DisplayText.body(q).contains("茨城県南部"))
        check("quake body depth", DisplayText.body(q).contains("約50km"))
        val g = A2sParse.eventFromJsonString(
            """{"kind":"tornado","key":"t1","updatedAt":"2026-11-26T03:00:10.000Z",
                "receivedAt":"2026-11-26T03:00:10.000Z","title":"竜巻注意情報",
                "lines":["群馬県竜巻注意情報 第1号"],"time":"2026/11/26 12:00:00","released":false}"""
        )!!
        eq("generic kind parsed", "tornado", g.kind)
        check("generic body has line", DisplayText.body(g).contains("群馬県竜巻注意情報"))
        check("generic never notifies", NotifyPlanner.plan(g, false, true, 0L, 10, 2) == null)
    }

    // ----------------------------------------
    // 📳 長周期地震動 (カバレッジ拡張): EEW 予想・地震観測・津波観測値
    // ----------------------------------------
    run {
        // 📌 階級は 1〜4 の素の整数で、震度表 (scaleLabel) とは別物
        eq("lg label 1", "階級1", lgIntLabel(1))
        eq("lg label 4", "階級4", lgIntLabel(4))
        eq("lg label out of range", "不明", lgIntLabel(5))
        eq("lg label zero", "不明", lgIntLabel(0))

        // 🚨 EEW: lgForecast と区域別 lgFrom / lgTo の変換と表示
        val eewLgJson = eewJson("2026-11-26T03:00:10.000Z")
            .replace(
                "\"scale\":45,\"scaleTo\":50}",
                "\"scale\":45,\"scaleTo\":50,\"lgFrom\":2,\"lgTo\":3}"
            )
            .replace(
                "\"areaArrivals\"",
                "\"lgForecast\":{\"from\":2,\"to\":3},\"areaArrivals\""
            )
        val eewLg = A2sParse.eventFromJsonString(eewLgJson)!!
        eq("eew lgForecast from", 2, eewLg.eew!!.lgForecast!!.from)
        eq("eew lgForecast to", 3, eewLg.eew!!.lgForecast!!.to)
        eq("eew area lgFrom", 2, eewLg.eew!!.areaScales[0].lgFrom)
        eq("eew area lgTo", 3, eewLg.eew!!.areaScales[0].lgTo)
        eq("lg forecast label range", "階級2〜階級3", lgForecastLabel(eewLg.eew!!.lgForecast!!))
        val eewBodyLg = DisplayText.eewBody(eewLg.eew, emptyList())
        check("eew body shows lg forecast", eewBodyLg.contains("予想長周期地震動: 階級2〜階級3"))
        check("eew body shows area lg", eewBodyLg.contains("茨城県南部 階級2〜階級3"))
        // 📌 欠落時は null で、表示行も出ない (未知を階級として出さない)
        val eewPlain = A2sParse.eventFromJsonString(eewJson("2026-11-26T03:00:10.000Z"))!!
        check("eew lgForecast absent is null", eewPlain.eew!!.lgForecast == null)
        check("eew area lg absent is null", eewPlain.eew!!.areaScales[0].lgFrom == null)
        check("eew body omits lg when absent", !DisplayText.eewBody(eewPlain.eew, emptyList()).contains("長周期"))

        // 🌍 地震: 観測長周期地震動 (lg) の変換と表示
        val quakeLgJson = quakeJson("2026-11-26T03:00:10.000Z")
            .replace(
                "\"originTime\":\"\",\"tsunamiText\":\"\"}",
                "\"originTime\":\"\",\"tsunamiText\":\"\",\"lg\":{\"maxLgInt\":3,\"category\":1," +
                    "\"areas\":[{\"pref\":\"茨城県\",\"name\":\"茨城県南部\",\"maxLgInt\":3}]," +
                    "\"stations\":[{\"name\":\"水戸市\",\"lgInt\":2}]}}"
            )
        val quakeLg = A2sParse.eventFromJsonString(quakeLgJson)!!
        eq("quake lg max", 3, quakeLg.quake!!.lg!!.maxLgInt)
        eq("quake lg area", "茨城県南部", quakeLg.quake!!.lg!!.areas[0].name)
        eq("quake lg station", 2, quakeLg.quake!!.lg!!.stations[0].lgInt)
        val quakeLgBody = DisplayText.body(quakeLg)
        check("quake body shows lg max", quakeLgBody.contains("長周期地震動: 最大 階級3"))
        check("quake body shows lg area", quakeLgBody.contains("茨城県南部 階級3"))
        check("quake body shows lg station", quakeLgBody.contains("水戸市 階級2"))
        val quakePlain = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        check("quake lg absent is null", quakePlain.quake!!.lg == null)
        check("quake body omits lg when absent", !DisplayText.body(quakePlain).contains("長周期"))

        // 🌊 津波: 観測値 (沿岸・沖合) の変換と表示
        val tObsJson = """
            {"kind":"tsunami","key":"552:TSU3","updatedAt":"2026-11-26T03:00:10.000Z",
             "receivedAt":"2026-11-26T03:00:10.000Z","time":"2026/11/26 12:00:00","cancelled":false,
             "grade":"Warning","areas":[{"name":"茨城県","grade":"Warning","maxHeightLabel":"1m",
             "maxHeightValue":1.0,"arrivalLabel":"12:40","firstHeightCondition":""}],
             "observations":[
               {"station":"大洗","observedAt":"2026/11/26 12:35:00","height":0.5,"heightLabel":"0.5m","offshore":false},
               {"station":"茨城沖GPS","observedAt":"2026/11/26 12:30:00","height":null,"heightLabel":"微弱","offshore":true}]}
        """.trimIndent()
        val tObs = A2sParse.eventFromJsonString(tObsJson)!!
        eq("tsunami observations count", 2, tObs.tsunami!!.observations.size)
        eq("tsunami observation height", 0.5, tObs.tsunami!!.observations[0].height)
        check("tsunami observation offshore", tObs.tsunami!!.observations[1].offshore)
        val tObsBody = DisplayText.body(tObs)
        check("tsunami body shows observation", tObsBody.contains("大洗 0.5m"))
        check("tsunami body shows offshore observation", tObsBody.contains("茨城沖GPS（沖合） 微弱"))
        val tPlain = A2sParse.eventFromJsonString(
            """{"kind":"tsunami","key":"552:TSU4","updatedAt":"2026-11-26T03:00:10.000Z",
                "receivedAt":"2026-11-26T03:00:10.000Z","time":"2026/11/26 12:00:00","cancelled":false,
                "grade":"Warning","areas":[]}"""
        )!!
        eq("tsunami observations absent is empty", 0, tPlain.tsunami!!.observations.size)
        check("tsunami body omits observations when absent", !DisplayText.body(tPlain).contains("観測値"))
    }

    // ----------------------------------------
    // 🌏🌦️🔌 拡張 3 種別 (カバレッジ拡張): 変換・表示・通知しないこと
    // ----------------------------------------
    run {
        // 🌏 地震関連情報
        eq("advisory category temporary", "南海トラフ地震臨時情報", quakeAdvisoryCategoryLabel("nankai-temporary"))
        eq("advisory category commentary", "南海トラフ地震関連解説情報", quakeAdvisoryCategoryLabel("nankai-commentary"))
        eq("advisory category hokkaido", "北海道・三陸沖後発地震注意情報", quakeAdvisoryCategoryLabel("hokkaido-sanriku"))
        eq("advisory category unknown", "地震関連情報", quakeAdvisoryCategoryLabel("something-new"))
        val adv = A2sParse.eventFromJsonString(quakeAdvisoryJson("2026-11-29T00:00:00.000Z"))!!
        eq("advisory kind", "quake-advisory", adv.kind)
        eq("advisory keyword", "巨大地震警戒", adv.quakeAdvisory!!.keyword)
        eq("advisory office", "気象庁", adv.quakeAdvisory!!.office)
        eq("advisory title display", "🌏 南海トラフ地震臨時情報（巨大地震警戒）", DisplayText.title(adv))
        val advBody = DisplayText.body(adv)
        check("advisory body has headline", advBody.contains("南海トラフ地震臨時情報が発表されました"))
        check("advisory body has text", advBody.contains("本文テキスト"))
        check("advisory body announced as 発表", advBody.contains("発表: 2026-11-29T06:00:00+09:00"))
        val commentary = A2sParse.eventFromJsonString(
            quakeAdvisoryJson("2026-11-29T00:00:00.000Z", category = "nankai-commentary", keyword = "null")
        )!!
        check("advisory commentary keyword null", commentary.quakeAdvisory!!.keyword == null)
        eq("advisory commentary title", "🌏 南海トラフ地震関連解説情報", DisplayText.title(commentary))
        check("advisory missing title invalid", A2sParse.eventFromJsonString(
            quakeAdvisoryJson("2026-11-29T00:00:00.000Z").replace("南海トラフ地震臨時情報（巨大地震警戒）", "")
        ) == null)
        check("advisory never notifies", NotifyPlanner.plan(adv, false, true, 0L, 10, 2) == null)

        // 🌦️ 気象情報
        val wi = A2sParse.eventFromJsonString(weatherInfoJson("2026-11-29T00:00:00.000Z"))!!
        eq("weather-info kind", "weather-info", wi.kind)
        eq("weather-info category", "大雨", wi.weatherInfo!!.category)
        eq("weather-info areas", listOf("茨城県"), wi.weatherInfo!!.areas)
        eq("weather-info title display", "🌦️ 大雨に関する茨城県気象情報", DisplayText.title(wi))
        val wiBody = DisplayText.body(wi)
        check("weather-info body has headline", wiBody.contains("大雨に関する見出し"))
        check("weather-info body has areas", wiBody.contains("対象地域: 茨城県"))
        check("weather-info body has text", wiBody.contains("気象情報の本文"))
        check("weather-info missing office invalid", A2sParse.eventFromJsonString(
            weatherInfoJson("2026-11-29T00:00:00.000Z").replace("水戸地方気象台", "")
        ) == null)
        check("weather-info never notifies", NotifyPlanner.plan(wi, false, true, 0L, 10, 2) == null)

        // 🔌 停電情報
        eq("outage status ongoing", "停電中", powerOutageStatusLabel("ongoing"))
        eq("outage status recovered", "復旧", powerOutageStatusLabel("recovered"))
        eq("outage transition occurred", "新規発生", powerOutageTransitionLabel("occurred"))
        eq("outage transition grew", "増加", powerOutageTransitionLabel("grew"))
        eq("outage transition shrank", "減少（一部復旧）", powerOutageTransitionLabel("shrank"))
        eq("outage transition recovered", "全復旧", powerOutageTransitionLabel("recovered"))
        eq("outage transition null", "", powerOutageTransitionLabel(null))
        val out = A2sParse.eventFromJsonString(powerOutageJson("2026-11-29T00:00:00.000Z"))!!
        eq("outage kind", "power-outage", out.kind)
        eq("outage utility", "東京電力パワーグリッド", out.powerOutage!!.utilityName)
        eq("outage municipalities", 2, out.powerOutage!!.municipalities.size)
        eq("outage district", "地区1", out.powerOutage!!.municipalities[0].districts[0].name)
        eq("outage total", 200, out.powerOutage!!.totalHouseholds)
        eq("outage title display", "🔌 停電情報 千葉県 約200軒", DisplayText.title(out))
        val outBody = DisplayText.body(out)
        check("outage body has utility", outBody.contains("事業者: 東京電力パワーグリッド"))
        check("outage body has status+transition", outBody.contains("状態: 停電中（新規発生）"))
        check("outage body has municipality", outBody.contains("市1 約100軒"))
        check("outage body has district", outBody.contains("地区1 約40軒"))
        eq("outage attribution names utility", "出典: 東京電力パワーグリッド｜A.A.S 編集電文",
            DisplayText.attributionLine(out))
        check("outage missing pref invalid", A2sParse.eventFromJsonString(
            powerOutageJson("2026-11-29T00:00:00.000Z").replace("千葉県", "")
        ) == null)
        // 📋 市区町村は 10 件で打ち切り、残りは「ほかN市区町村」
        val manyOut = A2sParse.eventFromJsonString(
            powerOutageJson("2026-11-29T00:00:00.000Z", municipalityCount = 12)
        )!!
        check("outage body municipality cap note", DisplayText.body(manyOut).contains("ほか2市区町村"))
        // 🔄 復旧は除去ではなく更新として保持され「復旧」表示になる
        val recovered = A2sParse.eventFromJsonString(
            powerOutageJson("2026-11-29T01:00:00.000Z", status = "recovered", transition = "\"recovered\"")
        )!!
        eq("outage recovered title", "🔌 停電情報 復旧 千葉県", DisplayText.title(recovered))
        val outStore = EventStore()
        eq("outage ingest new", EventStore.IngestResult.NEW, outStore.ingest(out))
        eq("outage recovered is update", EventStore.IngestResult.UPDATED, outStore.ingest(recovered))
        eq("outage recovered kept", 1, outStore.byKind("power-outage").size)
        check("outage never notifies", NotifyPlanner.plan(out, false, true, 0L, 10, 2) == null)
        check("outage recovered never notifies", NotifyPlanner.plan(recovered, false, true, 0L, 10, 2) == null)
    }

    // ----------------------------------------
    // 📶 通信障害 (telecom-outage): 変換・表示・通知しないこと・復旧の保持
    // ----------------------------------------
    run {
        eq("telecom status degraded", "利用しづらい", telecomOutageStatusLabel("degraded"))
        eq("telecom status down", "利用不可", telecomOutageStatusLabel("down"))
        eq("telecom status recovered", "復旧", telecomOutageStatusLabel("recovered"))
        eq("telecom status unknown", "通信障害", telecomOutageStatusLabel("something-new"))
        eq("telecom kind label", "通信障害情報", kindLabel("telecom-outage"))
        val tel = A2sParse.eventFromJsonString(telecomOutageJson("2026-11-29T00:00:00.000Z"))!!
        eq("telecom kind", "telecom-outage", tel.kind)
        eq("telecom carrier", "docomo", tel.telecomOutage!!.carrier)
        eq("telecom carrier name", "NTTドコモ", tel.telecomOutage!!.carrierName)
        eq("telecom areas", 2, tel.telecomOutage!!.areas.size)
        eq("telecom area name", "県1", tel.telecomOutage!!.areas[0].name)
        eq("telecom area status", "down", tel.telecomOutage!!.areas[0].status)
        eq("telecom startedAt", "2026-11-29T05:30:00+09:00", tel.telecomOutage!!.startedAt)
        check("telecom endedAt null", tel.telecomOutage!!.endedAt == null)
        check("telecom reportedAt null", tel.telecomOutage!!.reportedAt == null)
        eq("telecom title display", "📶 通信障害 NTTドコモ 利用しづらい", DisplayText.title(tel))
        val telBody = DisplayText.body(tel)
        check("telecom body has carrier", telBody.contains("事業者: NTTドコモ"))
        check("telecom body has status", telBody.contains("状態: 利用しづらい"))
        check("telecom body has area with status", telBody.contains("県1（利用不可）"))
        check("telecom body has detail", telBody.contains("概要: 音声通話・データ通信が利用しづらい状況が発生しています"))
        check("telecom body has started", telBody.contains("発生: 2026-11-29T05:30:00+09:00"))
        check("telecom body omits ended when null", !telBody.contains("復旧:"))
        check("telecom body omits reported when null", !telBody.contains("掲載:"))
        eq("telecom attribution names carrier", "出典: NTTドコモ｜A.A.S 編集電文",
            DisplayText.attributionLine(tel))
        check("telecom missing carrier name invalid", A2sParse.eventFromJsonString(
            telecomOutageJson("2026-11-29T00:00:00.000Z").replace("NTTドコモ", "")
        ) == null)
        // 📶 docomo 以外はエリアに状態が付かない (出典に行ごとの状態が無い)
        val rakuten = A2sParse.eventFromJsonString(
            telecomOutageJson(
                "2026-11-29T00:00:00.000Z", carrier = "rakuten", carrierName = "楽天モバイル",
                status = "down", areaStatus = "null",
                reportedAt = "\"2026-11-29T06:00:00+09:00\""
            )
        )!!
        check("telecom rakuten area status null", rakuten.telecomOutage!!.areas[0].status == null)
        eq("telecom rakuten title", "📶 通信障害 楽天モバイル 利用不可", DisplayText.title(rakuten))
        val rakutenBody = DisplayText.body(rakuten)
        check("telecom rakuten area has no status", rakutenBody.contains("県1") && !rakutenBody.contains("県1（"))
        check("telecom rakuten body has reported", rakutenBody.contains("掲載: 2026-11-29T06:00:00+09:00"))
        // 📋 エリアは 10 件で打ち切り、残りは「ほかNエリア」
        val manyTel = A2sParse.eventFromJsonString(
            telecomOutageJson("2026-11-29T00:00:00.000Z", areaCount = 12)
        )!!
        check("telecom body area cap note", DisplayText.body(manyTel).contains("ほか2エリア"))
        // 🔄 復旧は除去ではなく更新として保持され「復旧」表示になる
        val telRecovered = A2sParse.eventFromJsonString(
            telecomOutageJson(
                "2026-11-29T01:00:00.000Z", status = "recovered",
                endedAt = "\"2026-11-29T07:00:00+09:00\""
            )
        )!!
        eq("telecom recovered title", "📶 通信障害 復旧 NTTドコモ", DisplayText.title(telRecovered))
        check("telecom recovered body has ended",
            DisplayText.body(telRecovered).contains("復旧: 2026-11-29T07:00:00+09:00"))
        val telStore = EventStore()
        eq("telecom ingest new", EventStore.IngestResult.NEW, telStore.ingest(tel))
        eq("telecom recovered is update", EventStore.IngestResult.UPDATED, telStore.ingest(telRecovered))
        eq("telecom recovered kept", 1, telStore.byKind("telecom-outage").size)
        eq("telecom stored status recovered", "recovered",
            telStore.byKind("telecom-outage")[0].telecomOutage!!.status)
        check("telecom never notifies", NotifyPlanner.plan(tel, false, true, 0L, 10, 2) == null)
        check("telecom recovered never notifies", NotifyPlanner.plan(telRecovered, false, true, 0L, 10, 2) == null)
    }

    // ----------------------------------------
    // 🛣️ 道路規制情報 (road-closure): 変換・表示・通知しないこと・解除の保持
    // ----------------------------------------
    run {
        eq("road status active", "通行止め", roadClosureStatusLabel("active"))
        eq("road status lifted", "解除", roadClosureStatusLabel("lifted"))
        eq("road category accident", "事故", roadClosureCategoryLabel("accident"))
        eq("road category planned-work", "工事・作業", roadClosureCategoryLabel("planned-work"))
        eq("road category unknown", "その他", roadClosureCategoryLabel("something-new"))
        eq("road kind label", "道路規制情報", kindLabel("road-closure"))
        val rc = A2sParse.eventFromJsonString(roadClosureJson("2026-11-29T00:00:00.000Z"))!!
        eq("road kind", "road-closure", rc.kind)
        eq("road provider", "mlit", rc.roadClosure!!.provider)
        eq("road administrator", "青森県", rc.roadClosure!!.administrator)
        eq("road name", "県道9号 夏泊公園線", rc.roadClosure!!.roadName)
        eq("road section", "平内町深沢", rc.roadClosure!!.section)
        eq("road cause", "道路工事", rc.roadClosure!!.causeText)
        eq("road prefecture", "青森県", rc.roadClosure!!.prefecture)
        eq("road length", 0.03, rc.roadClosure!!.lengthKm)
        check("road routeCode null", rc.roadClosure!!.routeCode == null)
        check("road direction null", rc.roadClosure!!.direction == null)
        check("road announcedAt null", rc.roadClosure!!.announcedAt == null)
        eq("road title display", "🚧 道路規制情報 県道9号 夏泊公園線 平内町深沢", DisplayText.title(rc))
        val rcBody = DisplayText.body(rc)
        check("road body has road", rcBody.contains("路線: 県道9号 夏泊公園線"))
        check("road body has section", rcBody.contains("区間: 平内町深沢"))
        check("road body has prefecture", rcBody.contains("都道府県: 青森県"))
        check("road body has administrator", rcBody.contains("管理者: 青森県"))
        check("road body has cause with category", rcBody.contains("原因: 道路工事（工事・作業）"))
        check("road body has status", rcBody.contains("状態: 通行止め"))
        check("road body has length", rcBody.contains("延長: 0.03km"))
        check("road body has started", rcBody.contains("開始: 2026-09-15T08:00:00+09:00"))
        check("road body has lift planned", rcBody.contains("解除予定: 2026-12-20T17:00:00+09:00"))
        check("road body omits announced when null", !rcBody.contains("発表:"))
        check("road body omits winter when false", !rcBody.contains("冬期通行規制"))
        eq("road attribution mlit", "出典: 国土交通省 道路情報提供システム｜A.A.S 編集電文",
            DisplayText.attributionLine(rc))
        check("road missing road name invalid", A2sParse.eventFromJsonString(
            roadClosureJson("2026-11-29T00:00:00.000Z", roadName = "")
        ) == null)
        // 🛣️ RSS 由来は都道府県・開始・解除予定が無く、路線番号・方向・発表がある
        val nexco = A2sParse.eventFromJsonString(
            roadClosureJson(
                "2026-12-02T08:28:44.000Z", provider = "nexco-east-rss",
                administrator = "NEXCO東日本", roadName = "道央自動車道",
                routeCode = "\"E5\"", direction = "\"両方向\"",
                section = "長万部IC～豊浦IC", category = "emergency-work",
                causeText = "緊急", startedAt = "null", liftPlannedAt = "null",
                announcedAt = "\"2026-12-02T17:28:44+09:00\"", prefecture = "null",
                lengthKm = "null",
                title = "【E5】道央自動車道 長万部IC⇔豊浦IC（両方向）緊急夜間通行止めのお知らせ",
                time = "2026-12-02T17:28:44+09:00",
                sourceUrl = "https://example.invalid/nexco-notice"
            )
        )!!
        check("road nexco prefecture null", nexco.roadClosure!!.prefecture == null)
        eq("road nexco routeCode", "E5", nexco.roadClosure!!.routeCode)
        val nexcoBody = DisplayText.body(nexco)
        check("road nexco body has route and direction", nexcoBody.contains("路線: 道央自動車道（E5） 両方向"))
        check("road nexco body omits prefecture", !nexcoBody.contains("都道府県:"))
        check("road nexco body omits started", !nexcoBody.contains("開始:"))
        check("road nexco body has announced", nexcoBody.contains("発表: 2026-12-02T17:28:44+09:00"))
        eq("road attribution nexco", "出典: NEXCO東日本｜A.A.S 編集電文",
            DisplayText.attributionLine(nexco))
        // 🔄 解除は除去ではなく更新として保持され「解除」表示になる
        val rcLifted = A2sParse.eventFromJsonString(
            roadClosureJson("2026-11-29T01:00:00.000Z", status = "lifted")
        )!!
        eq("road lifted title", "🚧 道路規制情報 解除 県道9号 夏泊公園線 平内町深沢",
            DisplayText.title(rcLifted))
        check("road lifted body says lifted",
            DisplayText.body(rcLifted).contains("この通行止めは解除されました。"))
        val rcStore = EventStore()
        eq("road ingest new", EventStore.IngestResult.NEW, rcStore.ingest(rc))
        eq("road ingest duplicate", EventStore.IngestResult.DUPLICATE, rcStore.ingest(rc))
        eq("road lifted is update", EventStore.IngestResult.UPDATED, rcStore.ingest(rcLifted))
        eq("road lifted kept", 1, rcStore.byKind("road-closure").size)
        eq("road stored status lifted", "lifted", rcStore.byKind("road-closure")[0].roadClosure!!.status)
        check("road never notifies", NotifyPlanner.plan(rc, false, true, 0L, 10, 2) == null)
        check("road lifted never notifies", NotifyPlanner.plan(rcLifted, false, true, 0L, 10, 2) == null)
    }

    // 🏠 避難情報 (段階 4): 変換・表示・ライフサイクル
    // ----------------------------------------
    run {
        // 📌 警戒レベルの名称 (Bot の evacuationLevelLabel と同一)
        eq("evac level 3", "レベル3 高齢者等避難", evacuationLevelLabel(3))
        eq("evac level 4", "レベル4 避難指示", evacuationLevelLabel(4))
        eq("evac level 5", "レベル5 緊急安全確保", evacuationLevelLabel(5))
        eq("evac level other", "レベル2", evacuationLevelLabel(2))

        // 📦 変換と検証
        val ev = A2sParse.eventFromJsonString(evacuationJson("2026-11-29T00:00:00.000Z"))!!
        eq("evac kind", "evacuation", ev.kind)
        eq("evac pref", "千葉県", ev.evacuation!!.prefName)
        eq("evac city", "市原市", ev.evacuation!!.cityName)
        eq("evac maxLevel", 4, ev.evacuation!!.maxLevel)
        eq("evac districts", 2, ev.evacuation!!.districts.size)
        eq("evac district name", "地区1", ev.evacuation!!.districts[0].name)
        eq("evac households", 1083, ev.evacuation!!.totalHouseholds)
        check("evac official", ev.evacuation!!.official)
        check("evac missing city invalid", A2sParse.eventFromJsonString(
            evacuationJson("2026-11-29T00:00:00.000Z").replace("市原市", "")
        ) == null)

        // 🎨 色 (Bot の evacuationColor と同一)
        eq("evac color L3", "#d32f2f", evacuationColor(
            A2sParse.eventFromJsonString(evacuationJson("2026-11-29T00:00:00.000Z", maxLevel = "3"))!!.evacuation!!))
        eq("evac color L4", "#8e24aa", evacuationColor(ev.evacuation!!))
        eq("evac color L5", "#212121", evacuationColor(
            A2sParse.eventFromJsonString(evacuationJson("2026-11-29T00:00:00.000Z", maxLevel = "5"))!!.evacuation!!))
        eq("evac color no level", "#ef6c00", evacuationColor(
            A2sParse.eventFromJsonString(evacuationJson("2026-11-29T00:00:00.000Z", maxLevel = "null"))!!.evacuation!!))
        val lifted = A2sParse.eventFromJsonString(
            evacuationJson("2026-11-29T01:00:00.000Z", status = "lifted", maxLevel = "null"))!!
        eq("evac color lifted", "#78909c", evacuationColor(lifted.evacuation!!))

        // 📝 タイトルと本文 (発令)
        eq("evac title issued", "🏠 避難情報 千葉県市原市", DisplayText.title(ev))
        eq("evac title lifted", "🏠 避難情報 解除 千葉県市原市", DisplayText.title(lifted))
        val body = DisplayText.body(ev)
        check("evac body level", body.contains("警戒レベル: レベル4 避難指示"))
        check("evac body households", body.contains("対象世帯数: 1,083世帯"))
        check("evac body people", body.contains("対象人数: 2,089人"))
        check("evac body districts", body.contains("対象地区（2地区）") && body.contains("地区1（避難指示）"))
        check("evac body headline", body.contains("令和8年台風第25号"))
        check("evac body announced as 発表", body.contains("発表: 2026/11/29 06:30"))
        check("evac body never 発生", !body.contains("発生"))
        check("evac body official source", body.contains("出典: 千葉県防災ポータル"))
        check("evac body no unofficial note", !body.contains("非公式ソース"))
        eq("evac attribution", "出典: 都道府県防災ポータル｜A.A.S 編集電文",
            DisplayText.attributionLine(ev))
        check("evac body ends with attribution",
            body.endsWith("出典: 都道府県防災ポータル｜A.A.S 編集電文"))

        // 📋 地区は 10 件で打ち切り、残りは「ほかN地区」
        val many = A2sParse.eventFromJsonString(
            evacuationJson("2026-11-29T00:00:00.000Z", districtCount = 12))!!
        eq("evac district lines capped", 10, evacuationDistrictLines(many.evacuation!!).size)
        val manyBody = DisplayText.body(many)
        check("evac body district cap note", manyBody.contains("ほか2地区"))
        check("evac body district 10 shown", manyBody.contains("地区10（避難指示）"))
        check("evac body district 11 hidden", !manyBody.contains("地区11（避難指示）"))

        // ⚠️ 非公式ソース (Yahoo!天気・災害) は媒体名で明示する
        val yahoo = A2sParse.eventFromJsonString(
            evacuationJson("2026-11-29T00:00:00.000Z", official = false))!!
        val yahooBody = DisplayText.body(yahoo)
        check("evac body unofficial note", yahooBody.contains("⚠️ 非公式ソース"))
        check("evac body yahoo source label", yahooBody.contains("出典: Yahoo!天気・災害"))

        // 🔄 ライフサイクル: 発令 → (key, updatedAt) 重複排除 → 解除は
        // 除去ではなく更新として保持され、「解除」表示になる
        val store = EventStore()
        eq("evac ingest new", EventStore.IngestResult.NEW, store.ingest(ev))
        eq("evac ingest duplicate", EventStore.IngestResult.DUPLICATE, store.ingest(ev))
        eq("evac ingest lifted is update", EventStore.IngestResult.UPDATED, store.ingest(lifted))
        eq("evac lifted kept", 1, store.byKind("evacuation").size)
        eq("evac stored status lifted", "lifted", store.byKind("evacuation")[0].evacuation!!.status)
        check("evac lifted body says lifted",
            DisplayText.body(store.byKind("evacuation")[0]).contains("避難情報は解除されました。"))
        // 🔔 避難情報は共通種別と同じく表示のみ (通知しない)
        check("evac never notifies", NotifyPlanner.plan(ev, false, true, 0L, 10, 2) == null)
        check("evac lifted never notifies", NotifyPlanner.plan(lifted, false, true, 0L, 10, 2) == null)
    }

    // ----------------------------------------
    // 🚫 全 20 種別の無言破棄がないこと (parse → 表示を通す)
    // ----------------------------------------
    run {
        eq("20 kinds registered", 20, A2S_KINDS.size)
        check("evacuation registered", "evacuation" in A2S_KINDS)
        check("quake-advisory registered", "quake-advisory" in A2S_KINDS)
        check("weather-info registered", "weather-info" in A2S_KINDS)
        check("power-outage registered", "power-outage" in A2S_KINDS)
        check("telecom-outage registered", "telecom-outage" in A2S_KINDS)
        check("road-closure registered", "road-closure" in A2S_KINDS)
        val upd = "2026-11-26T03:00:10.000Z"
        val samples = linkedMapOf(
            "quake" to quakeJson(upd),
            "eew" to eewJson(upd),
            "tsunami" to """{"kind":"tsunami","key":"552:TSU1","updatedAt":"$upd","receivedAt":"$upd",
                "time":"2026/11/26 12:00:00","cancelled":false,"grade":"Warning",
                "areas":[{"name":"茨城県","grade":"Warning","maxHeightLabel":"1m","maxHeightValue":1.0,
                "arrivalLabel":"12:40","firstHeightCondition":""}]}""",
            "warning" to """{"kind":"warning","key":"warning:080000:082010","updatedAt":"$upd","receivedAt":"$upd",
                "officeCode":"080000","prefName":"茨城県","areaCode":"082010","areaName":"茨城県南部",
                "reportDatetime":"2026/11/26 12:00:00","headline":"",
                "warnings":[{"code":"33","name":"大雨警報","status":"発表","severity":3}],
                "maxSeverity":3,"time":"2026/11/26 12:00:00","released":false}""",
            "typhoon" to """{"kind":"typhoon","key":"typhoon:15","updatedAt":"$upd","receivedAt":"$upd",
                "number":"15","name":"台風第15号","englishName":"TYPHOON",
                "lines":["台風第15号が発生しました"],"fields":{},"time":"2026/11/26 12:00:00"}""",
            "evacuation" to evacuationJson(upd),
            "quake-advisory" to quakeAdvisoryJson(upd),
            "weather-info" to weatherInfoJson(upd),
            "power-outage" to powerOutageJson(upd),
            "telecom-outage" to telecomOutageJson(upd),
            "road-closure" to roadClosureJson(upd)
        )
        // 共通ペイロード 9 種別は title / lines の最小形で通す
        for (kind in listOf(
            "flood", "sediment", "tornado", "record-rain", "linear-rain",
            "volcano", "river", "dam", "heat"
        )) {
            samples[kind] = """{"kind":"$kind","key":"${kind}:1","updatedAt":"$upd","receivedAt":"$upd",
                "title":"テスト情報","lines":["テスト行"],"time":"2026/11/26 12:00:00","released":false}"""
        }
        eq("20 samples prepared", 20, samples.size)
        val store = EventStore()
        for ((kind, json) in samples) {
            val parsed = A2sParse.eventFromJsonString(json)
            check("no silent discard: $kind parses", parsed != null)
            if (parsed == null) continue
            eq("no silent discard: $kind kind", kind, parsed.kind)
            check("no silent discard: $kind stored",
                store.ingest(parsed) == EventStore.IngestResult.NEW)
            check("no silent discard: $kind title", DisplayText.title(parsed).isNotEmpty())
            check("no silent discard: $kind body", DisplayText.body(parsed).isNotEmpty())
        }
        eq("all 20 kinds stored", 20, store.snapshot().size)
    }

    // ----------------------------------------
    // 📍 Places: 都道府県テーブル・距離・座標検証・区域解析
    // ----------------------------------------
    run {
        eq("47 prefectures", 47, Places.PREFS.size)
        // 予報区コードの例外 3 件 (家族標準): 北海道・鹿児島・沖縄は XX0000 ではない
        eq("prefCode hokkaido", "016000", Places.PREFS.first { it.name == "北海道" }.code)
        eq("prefCode kagoshima", "460100", Places.PREFS.first { it.name == "鹿児島県" }.code)
        eq("prefCode okinawa", "471000", Places.PREFS.first { it.name == "沖縄県" }.code)
        eq("prefName hokkaido", "北海道", Places.prefNameForCode("016000"))
        eq("prefName kagoshima", "鹿児島県", Places.prefNameForCode("460100"))
        eq("prefName okinawa", "沖縄県", Places.prefNameForCode("471000"))
        eq("prefName old hokkaido code", "", Places.prefNameForCode("010000"))
        eq("prefName old kagoshima code", "", Places.prefNameForCode("460000"))
        eq("prefName old okinawa code", "", Places.prefNameForCode("470000"))
        // 例外 3 件以外は全て XX0000 形式・6 桁であること
        check(
            "prefCode pattern",
            Places.PREFS.all { p ->
                p.code.length == 6 && p.code.all { c -> c.isDigit() } &&
                    (p.code.endsWith("0000") || p.code == "016000" || p.code == "460100" || p.code == "471000")
            }
        )
        eq("nearestPref sapporo", "016000", Places.nearestPref(43.0642, 141.3469).code)
        eq("nearestPref kagoshima", "460100", Places.nearestPref(31.5602, 130.5581).code)
        eq("nearestPref naha", "471000", Places.nearestPref(26.2124, 127.6809).code)
        eq("prefName gunma", "群馬県", Places.prefNameForCode("100000"))
        eq("prefName tokyo", "東京都", Places.prefNameForCode("130000"))
        eq("prefName unknown", "", Places.prefNameForCode("999999"))
        eq("prefName null", "", Places.prefNameForCode(null))
        // 球面距離: 高崎〜大宮は約 72.5km
        val distKm = Places.haversineKm(36.3219, 139.0023, 35.9064, 139.6239)
        check("haversine takasaki-omiya ~72.5km", distKm > 68 && distKm < 77)
        eq("nearestPref takasaki", "100000", Places.nearestPref(36.3219, 139.0023).code)
        eq("nearestPref omiya", "110000", Places.nearestPref(35.9064, 139.6239).code)
        eq("nearestPref tokyo", "130000", Places.nearestPref(35.6895, 139.6917).code)
        // 座標の範囲チェック
        eq("coord ok", "", Places.coordRangeError(35.0, 139.0))
        eq("coord lat range", "緯度は -90〜90 の範囲で入力してください", Places.coordRangeError(91.0, 139.0))
        eq("coord lon range", "経度は -180〜180 の範囲で入力してください", Places.coordRangeError(35.0, 181.0))
        eq("coord NaN", "緯度・経度が不正です", Places.coordRangeError(Double.NaN, 139.0))
        eq("japan warning inside", "", Places.coordJapanWarning(35.0, 139.0))
        check("japan warning outside", Places.coordJapanWarning(0.0, 0.0).isNotEmpty())
        // 予報 JSON の一次細分区域 (名称 + コード、重複名は畳む)
        val forecastJson = """[{"timeSeries":[{"areas":[
          {"area":{"name":"南部","code":"100010"},"weatherCodes":["200"]},
          {"area":{"name":"北部","code":"100020"},"weatherCodes":["100"]},
          {"area":{"name":"南部","code":"100010"},"weatherCodes":["200"]}]}]}]"""
        val fAreas = Places.parseForecastAreas(forecastJson)
        eq("forecast areas count", 3, fAreas.size)
        eq("forecast area first name", "南部", fAreas[0].name)
        eq("forecast area first code", "100010", fAreas[0].code)
        eq("forecast area names dedup", listOf("南部", "北部"), Places.forecastAreaNames(forecastJson))
        eq("forecast areas broken", 0, Places.parseForecastAreas("{}").size)
    }

    // ----------------------------------------
    // 🌧️ Radar: タイル計算・フレーム解析・鮮度
    // ----------------------------------------
    run {
        eq("tileX takasaki z8", 226, Radar.tileX(139.0023, 8))
        eq("tileY takasaki z8", 100, Radar.tileY(36.3219, 8))
        check("tileX clamp", Radar.tileX(-180.0, 8) == 0 && Radar.tileX(180.0, 8) == 255)
        // 雨タイル (z7) のカバー範囲: 中心タイルが偶数なら 2×2 枚・オフセット -256/256
        val rainEven = Radar.rainTilesFor(225, 99)
        eq("rainTiles even count", 4, rainEven.size)
        check(
            "rainTiles even set",
            rainEven.any { it.contentEquals(intArrayOf(112, 49, -256, -256)) } &&
                rainEven.any { it.contentEquals(intArrayOf(113, 50, 256, 256)) }
        )
        // 中心タイルが奇数ならオフセット 0/512
        val rainOdd = Radar.rainTilesFor(226, 100)
        check(
            "rainTiles odd set",
            rainOdd.any { it.contentEquals(intArrayOf(113, 50, 0, 0)) } &&
                rainOdd.any { it.contentEquals(intArrayOf(114, 51, 512, 512)) }
        )
        // マーカー位置: 高崎は中心タイル (226,100) の中にある
        val marker = Radar.markerPixel(36.3219, 139.0023, 8, 225, 99, 256)
        check("marker inside canvas", marker[0] in 256f..512f && marker[1] in 256f..512f)
        // 鮮度 (フレーム時刻は 2026/11/26 12:00:00 JST)
        val frameSec = 1795662000L
        eq("radar age 10min", 10L, Radar.radarAgeMinutes(frameSec, frameSec * 1000L + 10 * 60_000L))
        eq("radar age future is 0", 0L, Radar.radarAgeMinutes(frameSec, frameSec * 1000L - 60_000L))
        eq("freshness fresh", "約5分前の観測", Radar.radarFreshnessText(frameSec, frameSec * 1000L + 5 * 60_000L))
        eq("freshness at threshold", "約20分前の観測", Radar.radarFreshnessText(frameSec, frameSec * 1000L + 20 * 60_000L))
        val staleText = Radar.radarFreshnessText(frameSec, frameSec * 1000L + 21 * 60_000L)
        check("freshness stale note", staleText.startsWith("約21分前の観測") && staleText.contains("古い観測です"))
        // URL 構築
        eq(
            "jma tile url",
            "https://www.jma.go.jp/bosai/jmatile/data/nowc/20261126120000/none/20261126120000/surf/hrpns/8/226/100.png",
            Radar.jmaNowcastTileUrl("20261126120000", "20261126120000", 8, 226, 100)
        )
        eq(
            "gsi tile url",
            "https://cyberjapandata.gsi.go.jp/xyz/std/8/226/100.png",
            Radar.gsiTileUrl(8, 226, 100)
        )
        eq(
            "rainviewer tile url",
            "https://tilecache.rainviewer.com/v2/radar/1795662000/256/7/113/50/2/1_1.png",
            Radar.rainViewerTileUrl("/v2/radar/1795662000", 113, 50)
        )
        // フレーム解析: 実況フレーム (basetime == validtime) の中で validtime 最大を選ぶ。
        // 予報フレーム (basetime != validtime) は配列順によらず対象外
        val tt = """[{"basetime":"20261126115500","validtime":"20261126120000"},
                     {"basetime":"20261126115000","validtime":"20261126115000"},
                     {"basetime":"20261126115500","validtime":"20261126115500"}]"""
        val frame = Radar.parseJmaNowcastLatest(tt)!!
        eq("jma latest basetime", "20261126115500", frame.basetime)
        eq("jma latest validtime", "20261126115500", frame.validtime)
        check(
            "jma latest forecast only",
            Radar.parseJmaNowcastLatest("""[{"basetime":"20261126115500","validtime":"20261126120000"}]""") == null
        )
        check(
            "jma latest short digits",
            Radar.parseJmaNowcastLatest("""[{"basetime":"202611261155","validtime":"202611261155"}]""") == null
        )
        check(
            "jma latest non digits",
            Radar.parseJmaNowcastLatest("""[{"basetime":"2026112611550x","validtime":"2026112611550x"}]""") == null
        )
        check("jma latest broken", Radar.parseJmaNowcastLatest("{}") == null)
        eq("jma time14 epoch", 1795662000L, Radar.jmaTime14ToEpochSec("20261126120000"))
        eq("jma time14 invalid", 0L, Radar.jmaTime14ToEpochSec("x"))
        val rv = """{"radar":{"past":[{"path":"/v2/radar/1795658400","time":1795658400},
                                      {"path":"/v2/radar/1795662000","time":1795662000}]}}"""
        val rain = Radar.parseRainViewerLatest(rv)!!
        eq("rainviewer latest path", "/v2/radar/1795662000", rain.path)
        eq("rainviewer latest time", 1795662000L, rain.epochSec)
        check("rainviewer broken", Radar.parseRainViewerLatest("{}") == null)
        // タイル欠落の注記
        eq("missing note complete", "", Radar.tileMissingNote("レーダータイル", 9, 9))
        eq("missing note total loss", "", Radar.tileMissingNote("レーダータイル", 9, 0))
        check("missing note partial", Radar.tileMissingNote("レーダータイル", 9, 7).contains("7/9枚"))
        eq("missing note zero expected", "", Radar.tileMissingNote("地図タイル", 0, 0))
    }

    // ----------------------------------------
    // 🌅 Briefing: 次回時刻・通知 ID・まとめ本文
    // ----------------------------------------
    run {
        val tz = java.util.TimeZone.getTimeZone("Asia/Tokyo")
        fun at(day: Int, hour: Int, minute: Int): Long {
            val c = java.util.Calendar.getInstance(tz)
            c.set(2026, java.util.Calendar.NOVEMBER, day, hour, minute, 0)
            c.set(java.util.Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
        eq("briefing same day 7:00", at(17, 7, 0), Briefing.nextBriefingMillis(7, 0, at(17, 6, 0), tz))
        eq("briefing exactly 7:00 -> next day", at(18, 7, 0), Briefing.nextBriefingMillis(7, 0, at(17, 7, 0), tz))
        eq("briefing 21:30 -> next day 7:00", at(18, 7, 0), Briefing.nextBriefingMillis(7, 0, at(17, 21, 30), tz))
        eq("briefing same day 21:00", at(17, 21, 0), Briefing.nextBriefingMillis(21, 0, at(17, 20, 0), tz))
        eq("briefing id am", "briefing:2026-11-28:am", Briefing.notificationId("2026-11-28", true))
        eq("briefing id pm", "briefing:2026-11-28:pm", Briefing.notificationId("2026-11-28", false))
        eq("briefing title am", "🌅 朝のブリーフィング", Briefing.title(true))
        eq("briefing title pm", "🌆 夜のブリーフィング", Briefing.title(false))
        // まとめ本文: 警報は地点に一致するものだけ、地震は最新 1 件
        val places = jp.aegis.client.weather.DEFAULT_PLACES
        val emptySummary = Briefing.summaryText(emptyList(), places)
        check("summary no warnings line", emptySummary.contains("発表中の警報・注意報はありません"))
        check("summary no tsunami line", emptySummary.contains("津波警報・注意報はありません"))
        val quake = A2sParse.eventFromJsonString(quakeJson("2026-11-26T03:00:10.000Z"))!!
        val warnGunma = A2sParse.eventFromJsonString(
            """{"kind":"warning","key":"warning:100000:100010","updatedAt":"2026-11-26T03:00:10.000Z",
                "receivedAt":"2026-11-26T03:00:10.000Z","officeCode":"100000","prefName":"群馬県",
                "areaCode":"100010","areaName":"群馬県南部","reportDatetime":"2026/11/26 12:00:00",
                "headline":"","warnings":[{"code":"33","name":"大雨警報","status":"発表","severity":3}],
                "maxSeverity":3,"time":"2026/11/26 12:00:00","released":false}"""
        )!!
        val summary = Briefing.summaryText(listOf(quake, warnGunma), places)
        check("summary warning for takasaki", summary.contains("高崎: 大雨警報"))
        check("summary no warning for omiya", !summary.contains("大宮:"))
        check("summary quake line", summary.contains("最新地震: 茨城県南部 最大震度 4"))
    }

    // ----------------------------------------
    // ⏱️ EewCountdown: 到達推定・地域照合・カウントダウン
    // ----------------------------------------
    run {
        val takasaki = jp.aegis.client.weather.DEFAULT_PLACES[0]
        fun mkEew(
            originTime: String, lat: Double?, lon: Double?, depthKm: Int?,
            arrivals: List<EewAreaArrival> = emptyList(),
            scales: List<EewAreaScale> = emptyList(), cancel: Boolean = false
        ) = EewPayload(
            baseKey = "k", time = originTime, originTime = originTime, cancel = cancel,
            isWarn = true, serial = 1, eventId = null, isAssumption = false, isFinal = false,
            hypocenter = "テスト震源", estScale = 45, estMagnitude = 5.0,
            lat = lat, lon = lon, depthKm = depthKm, areaScales = scales, areaArrivals = arrivals
        )
        // S 波推定: 震源直上 (震央距離 0)・深さ 35km → 35/3.5 = 10 秒後
        val est = BooleanArray(1)
        val swEew = mkEew("1970/01/01 09:16:40", takasaki.lat, takasaki.lon, 35)
        eq("arrival S-wave estimate", 1_010_000L, EewCountdown.arrivalMillis(swEew, takasaki, est))
        check("arrival S-wave flagged estimated", est[0])
        // 到達予想時刻があればそれを優先する
        val arrEew = mkEew(
            "2026/11/26 12:00:00", null, null, null,
            arrivals = listOf(EewAreaArrival("群馬県", "2026/11/26 12:01:00"))
        )
        val expectedArr = A2sParse.parseJstMillis("2026/11/26 12:01:00")
        eq("arrival uses area arrivalTime", expectedArr, EewCountdown.arrivalMillis(arrEew, takasaki, est))
        check("arrival from table not estimated", !est[0])
        // 情報が無ければ -1
        val noEew = mkEew("2026/11/26 12:00:00", null, null, null)
        eq("arrival unknown is -1", -1L, EewCountdown.arrivalMillis(noEew, takasaki, est))
        // カウントダウンの活性判定: 到達前は true、到達 +30 秒を過ぎたら false、取消は false
        check("countdown active before arrival", EewCountdown.countdownActive(arrEew, listOf(takasaki), expectedArr - 5000))
        check("countdown ends after +30s", !EewCountdown.countdownActive(arrEew, listOf(takasaki), expectedArr + 31000))
        val cancelEew = mkEew(
            "2026/11/26 12:00:00", null, null, null,
            arrivals = listOf(EewAreaArrival("群馬県", "2026/11/26 12:01:00")), cancel = true
        )
        check("countdown inactive on cancel", !EewCountdown.countdownActive(cancelEew, listOf(takasaki), expectedArr - 5000))
        // 地域照合: 都道府県で絞り、区域名の一致を優先する
        val scaleEew = mkEew(
            "2026/11/26 12:00:00", null, null, null,
            scales = listOf(
                EewAreaScale("群馬県", "群馬県北部", 30, null),
                EewAreaScale("群馬県", "群馬県南部", 40, null),
                EewAreaScale("埼玉県", "埼玉県南部", 45, null)
            )
        )
        eq("area match by areaName", "群馬県南部", EewCountdown.eewAreaForLocation(scaleEew, takasaki)?.name)
        val noAreaPlace = jp.aegis.client.weather.Place("高崎", 36.32, 139.00, "100000", "")
        eq("area fallback is max scale in pref", "群馬県南部", EewCountdown.eewAreaForLocation(scaleEew, noAreaPlace)?.name)
        check(
            "local forecast text",
            EewCountdown.localForecastText(scaleEew, listOf(takasaki))
                .contains("高崎: 予想震度 4（推定・対象地域「群馬県南部」）")
        )
        // カウントダウン本文: 残り秒数と到達後の文言
        val bodyBefore = EewCountdown.countdownBody(arrEew, listOf(takasaki), expectedArr - 5000)
        check("countdown body seconds", bodyBefore.contains("⏱ 高崎: あと約5秒"))
        val bodyAfter = EewCountdown.countdownBody(arrEew, listOf(takasaki), expectedArr + 10000)
        check("countdown body arrived", bodyAfter.contains("⏱ 高崎: 到達した可能性が高いです"))
    }

    // ----------------------------------------
    // 📰 News: RSS 解析・要約整形・選別
    // ----------------------------------------
    run {
        eq("summary strips html", "abc def", News.truncateSummary("<p>abc</p>  def", 80))
        val truncated = News.truncateSummary("あ".repeat(100), 80)
        check("summary truncates with ellipsis", truncated.length == 81 && truncated.endsWith("…"))
        eq("summary null is empty", "", News.truncateSummary(null, 80))
        eq("pubDate to JST time", "12:04", News.pubDateToTimeText("Sat, 28 Nov 2026 03:04:05 +0000"))
        eq("pubDate broken is empty", "", News.pubDateToTimeText("not-a-date"))
        val rss = """<?xml version="1.0" encoding="UTF-8"?>
        <rss><channel>
        <item><title>関東で地震 震度4</title><link>https://example.jp/1</link>
        <description><![CDATA[<p>関東地方で地震がありました。震度4を観測。</p>]]></description>
        <pubDate>Sat, 28 Nov 2026 03:04:05 +0000</pubDate></item>
        <item><title>大リーグ 大谷が本塁打</title><link>https://example.jp/2</link>
        <description>大谷選手が&amp;本塁打を放った</description>
        <pubDate>Sat, 28 Nov 2026 02:00:00 +0000</pubDate></item>
        </channel></rss>"""
        val parsed = News.parseRss(rss)
        eq("rss item count", 2, parsed.size)
        eq("rss title", "関東で地震 震度4", parsed[0].title)
        eq("rss time", "12:04", parsed[0].timeText)
        eq("rss summary cdata stripped", "関東地方で地震がありました。震度4を観測。", parsed[0].summary)
        eq("rss entity unescaped", "大谷選手が&本塁打を放った", parsed[1].summary)
        check("rss disaster detection", News.isDisaster(parsed[0]) && !News.isDisaster(parsed[1]))
        check("rss broken is empty", News.parseRss("not xml").isEmpty())
        // 選別: リンク重複の排除と防災優先
        fun item(title: String, link: String) = NewsItem(title, "", "", link)
        val sel = News.selectItems(
            listOf(item("通常ニュース", "https://example.jp/a"), item("地震が発生", "https://example.jp/b")),
            listOf(item("重複", "https://example.jp/b"), item("リンクなし", ""))
        )
        eq("select dedupes and drops empty link", 2, sel.size)
        eq("select disaster first", "地震が発生", sel[0].title)
        // 防災 5 件 + 一般 5 件 → 一般は混ざらない (防災>=4 かつ合計>=4 で打ち切り)
        val many = News.selectItems(
            (1..5).map { item("地震その$it", "https://example.jp/d$it") },
            (1..5).map { item("一般その$it", "https://example.jp/g$it") }
        )
        eq("select disaster>=4 blocks general fill", 5, many.size)
        // 防災 2 件 + 一般 10 件 → 合計 8 件まで一般で埋める
        val filled = News.selectItems(
            (1..2).map { item("台風その$it", "https://example.jp/d$it") },
            (1..10).map { item("一般その$it", "https://example.jp/g$it") }
        )
        eq("select fills up to 8", 8, filled.size)
        // 防災 10 件 → 8 件に切り詰める
        val capped = News.selectItems((1..10).map { item("大雨その$it", "https://example.jp/d$it") }, emptyList())
        eq("select caps at 8", 8, capped.size)
    }

    // ----------------------------------------
    // 🌐 ServerMode: /api/briefing の変換
    // ----------------------------------------
    run {
        eq("normalize trims slash", "http://h:8765", ServerMode.normalizeBase(" http://h:8765/ "))
        eq("briefing url", "http://h:8765/api/briefing", ServerMode.briefingUrl("http://h:8765/"))
        eq("history url", "http://h:8765/api/history", ServerMode.historyUrl("http://h:8765"))
        eq("emoji critical", "🔴", ServerMode.severityEmoji("CRITICAL"))
        eq("emoji high", "🟠", ServerMode.severityEmoji("HIGH"))
        eq("emoji medium", "🟡", ServerMode.severityEmoji("MEDIUM"))
        eq("emoji low", "🟢", ServerMode.severityEmoji("LOW"))
        eq("emoji other", "ℹ️", ServerMode.severityEmoji("INFO"))
        eq("level critical", "danger", ServerMode.levelOf("CRITICAL"))
        eq("level high", "warn", ServerMode.levelOf("HIGH"))
        eq("level medium", "warn", ServerMode.levelOf("MEDIUM"))
        eq("level low", "info", ServerMode.levelOf("LOW"))
        val json = """{"events":[
          {"severity":"CRITICAL","title":"緊急地震速報","body":"本文です","action_guide":"頭を守ってください"},
          {"severity":"LOW","title":"天気","body":"晴れです","action_guide":""}
        ]}"""
        val sections = ServerMode.parseSections(json)
        eq("server sections count", 2, sections.size)
        eq("server section title", "🔴 緊急地震速報", sections[0].title)
        eq("server section level", "danger", sections[0].level)
        check("server section guide appended", sections[0].body.contains("\n▶ 行動ガイド： 頭を守ってください"))
        check("server section no empty guide", !sections[1].body.contains("行動ガイド"))
        val emptySections = ServerMode.parseSections("""{"events":[]}""")
        eq("server empty is one section", 1, emptySections.size)
        eq("server empty title", "🛡️ AEGIS ブリーフィング", emptySections[0].title)
        eq("server empty level", "warn", emptySections[0].level)
        eq("server broken json falls back", 1, ServerMode.parseSections("not json").size)
    }

    // ----------------------------------------
    // 🧪 Demo: サンプル EEW とセクション
    // ----------------------------------------
    run {
        val start = A2sParse.parseJstMillis("2026/11/28 12:00:00")
        val eew = Demo.buildDemoEew(start)
        eq("demo hypocenter", "テスト震源（サンプル）", eew.hypocenter)
        eq("demo estScale", 45, eew.estScale)
        eq("demo origin", "2026/11/28 12:00:00", eew.originTime)
        check("demo not warn/cancel", !eew.isWarn && !eew.cancel)
        eq("demo depth", 40, eew.depthKm)
        // 到達は 30 秒後 (カウントダウンが実際に動く)
        val places = jp.aegis.client.weather.DEFAULT_PLACES
        val est = BooleanArray(1)
        eq(
            "demo arrival +30s", start + 30_000L,
            EewCountdown.arrivalMillis(eew, places[0], est)
        )
        check("demo countdown active at start", EewCountdown.countdownActive(eew, places, start))
        check(
            "demo countdown body ticks",
            EewCountdown.countdownBody(eew, places, start).contains("あと約30秒")
        )
        eq("demo banner title", "🧪 テスト表示中", Demo.banner().title)
        check("demo banner body", Demo.banner().body.contains("サンプルデータです"))
        val bSections = Demo.briefingSections()
        eq("demo briefing sections", 4, bSections.size)
        eq("demo briefing summary title", "📌 現在のまとめ", bSections[1].title)
        check("demo briefing summary body", bSections[1].body.contains("大雨警報"))
        val eSections = Demo.eventsSections(start)
        eq("demo events sections", 4, eSections.size)
        eq("demo events tsunami level", "ok", eSections[1].level)
        check("demo events quake1", eSections[2].body.contains("M5.8"))
        check("demo events quake2 is 42min ago", eSections[3].body.contains(Demo.formatShort(start - 42 * 60000L)))
    }

    // ----------------------------------------
    // 🩺 Diagnose: 結果行・エラー文言・対象・実行
    // ----------------------------------------
    run {
        eq("diag line ok", "○ 気象庁 予報：接続OK（123ms）", Diagnose.diagLine("気象庁 予報", true, 123, ""))
        eq("diag line fail", "× 気象庁 予報：失敗（理由）", Diagnose.diagLine("気象庁 予報", false, 0, "理由"))
        eq("diag line fail no reason", "× x：失敗（不明なエラー）", Diagnose.diagLine("x", false, 0, null))
        eq(
            "friendly timeout", "通信がタイムアウトしました",
            Diagnose.friendlyError(java.net.SocketTimeoutException("read timed out"))
        )
        eq(
            "friendly http", "サーバーエラー（HTTP 500）",
            Diagnose.friendlyError(jp.aegis.client.a2s.HttpFetchException(500))
        )
        eq(
            "friendly unknown host", "サーバーに接続できませんでした",
            Diagnose.friendlyError(java.net.UnknownHostException("example.jp"))
        )
        eq(
            "friendly reset", "通信が切断されました",
            Diagnose.friendlyError(Exception("connection reset by peer"))
        )
        eq("friendly generic", "通信エラーが発生しました", Diagnose.friendlyError(Exception("something")))
        check(
            "open-meteo diag url",
            Diagnose.openMeteoDiagUrl(36.32, 139.0)
                .contains("models=jma_seamless,ecmwf_ifs025") &&
                Diagnose.openMeteoDiagUrl(36.32, 139.0).contains("latitude=36.32")
        )
        val place = jp.aegis.client.weather.DEFAULT_PLACES[0]
        val baseTargets = Diagnose.targets(place, false, null)
        eq("diag targets count", 5, baseTargets.size)
        eq("diag targets first", "気象庁 予報", baseTargets[0].name)
        eq("diag targets last", "NHK ニュース RSS", baseTargets[4].name)
        val serverTargets = Diagnose.targets(place, true, "http://h:8765/")
        eq("diag targets server added", 6, serverTargets.size)
        eq("diag targets server url", "http://h:8765/api/briefing", serverTargets[5].url)
        // 実行 (スタブ取得): 全成功なら 5 行すべて ○、A.A.S 有効時は 6 行目に A.A.S
        val okLines = Diagnose.diagnose(place, false, null, "", "", fetch = { "{}" }, fetchA2s = { _, _ -> })
        eq("diagnose all ok count", 5, okLines.size)
        check("diagnose all ok marks", okLines.all { it.startsWith("○") })
        val a2sLines = Diagnose.diagnose(
            place, false, null, "https://a2s.example", "tok",
            fetch = { "{}" }, fetchA2s = { _, _ -> }
        )
        eq("diagnose with a2s count", 6, a2sLines.size)
        check("diagnose a2s line", a2sLines[5].startsWith("○ A.A.S (Aegis Alert Service)"))
        // 1 ソースだけ失敗させると、その行だけ × になる
        val failLines = Diagnose.diagnose(
            place, true, "http://h:8765", "", "",
            fetch = { url -> if (url.contains("rainviewer")) throw java.net.UnknownHostException("x") else "{}" },
            fetchA2s = { _, _ -> }
        )
        eq("diagnose server mode count", 6, failLines.size)
        check("diagnose failed line marked", failLines[2].startsWith("× RainViewer レーダー"))
        check("diagnose server line last", failLines[5].startsWith("○ AEGISサーバー"))
    }

    // ----------------------------------------
    // 🌤️ WeatherParse
    // ----------------------------------------
    run {
        val jma = """
            [{"publishingOffice":"前橋地方気象台","reportDatetime":"2026-11-26T11:00:00+09:00",
              "timeSeries":[
                {"timeDefines":["2026-11-26T11:00:00+09:00"],
                 "areas":[{"area":{"name":"南部","code":"100010"},"weathers":["晴れ　時々　くもり"],"pops":["10","20"],"temps":["5","15"]}]},
                {"timeDefines":["2026-11-26T17:00:00+09:00"],
                 "areas":[{"area":{"name":"南部","code":"100010"},"tempsMin":["4"],"tempsMax":["14"]}]}
              ]}]
        """.trimIndent()
        val f = WeatherParse.parseJmaForecast(jma, "100010")!!
        check("jma weather text", f.weatherText.contains("晴れ"))
        eq("jma max temp", "15", f.maxTemp)
        check("jma pop text", f.popText!!.contains("10"))
        check("jma wrong area null", WeatherParse.parseJmaForecast(jma, "999999") == null)
        val om = """{"current":{"temperature_2m":18.2,"relative_humidity_2m":65,"weather_code":0}}"""
        eq("open-meteo current", "18.2℃ / 湿度65%", WeatherParse.parseOpenMeteoCurrent(om))
        check("open-meteo broken null", WeatherParse.parseOpenMeteoCurrent("{}") == null)
    }

    // ----------------------------------------
    // 📝 LogFormat (ファミリー標準ログ形式)
    // ----------------------------------------
    run {
        // 🕐 UTC の Instant が JST 壁時計表記になる (端末 TZ に依存しない)
        val instant = Instant.parse("2026-12-02T05:19:33Z")
        eq("logformat time jst", "2026-12-02 14:19:33 JST", LogFormat.formatLogTime(instant))
        eq(
            "logformat line format", "2026-12-02 14:19:33 JST [WARN] [sync] 本文",
            LogFormat.formatLogLine(LogFormat.Level.WARN, "sync", "本文", instant)
        )
        // 🧯 原因チェーンはクラス名つきで ` ← ` 連結になる
        val chained = RuntimeException(
            "fetch failed",
            IllegalStateException("bad state", java.io.IOException("disk full"))
        )
        eq(
            "logformat describe error chain",
            "fetch failed ← IllegalStateException: bad state ← IOException: disk full",
            LogFormat.describeError(chained)
        )
        // 🧯 チェーンは最大 4 段で止まる
        var deep: Throwable = RuntimeException("d5")
        for (i in 4 downTo 0) deep = RuntimeException("d$i", deep)
        eq("logformat describe error cap", 4, LogFormat.describeError(deep).split(" ← ").size)
        // 🧯 message が無い例外はクラス名で表す
        eq("logformat describe error no message", "RuntimeException", LogFormat.describeError(RuntimeException()))
    }

    println("tests: $passed passed, $failed failed")
    if (failed > 0) kotlin.system.exitProcess(1)
}
