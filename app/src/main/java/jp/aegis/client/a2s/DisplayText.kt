package jp.aegis.client.a2s

import java.util.Locale

// ========================================
// 📝 イベントの表示文・通知文の組み立て
// ========================================
// 📌 A2sEvent から画面表示と通知に使うタイトル・本文を作る純粋関数群。
// データ源に無い項目は作らない (不明な数値は「不明」と明示する)
object DisplayText {

    // 🏷️ 一覧表示用の短いタイトル
    fun title(ev: A2sEvent): String = when (ev.kind) {
        "quake" -> "🌍 " + quakeKindLabel(ev.quake?.issueType ?: "", ev.quake?.foreign ?: false) +
            " " + (ev.quake?.hypocenter ?: "") +
            " 最大震度 " + scaleLabel(ev.quake?.maxScale ?: -1)
        "eew" -> eewTitle(ev.eew)
        "tsunami" -> if (ev.tsunami?.cancelled == true) "🌊 津波情報 (解除)" else "🌊 " + tsunamiGradeLabel(ev.tsunami?.grade ?: "")
        "warning" -> "⚠️ " + (ev.warning?.prefName ?: "") + " " + (ev.warning?.areaName ?: "") +
            " 警報・注意報"
        "typhoon" -> "🌀 台風 " + (ev.typhoon?.name ?: "")
        "evacuation" -> evacuationTitle(ev.evacuation)
        "quake-advisory" -> quakeAdvisoryTitle(ev.quakeAdvisory)
        "weather-info" -> weatherInfoTitle(ev.weatherInfo)
        "power-outage" -> powerOutageTitle(ev.powerOutage)
        "telecom-outage" -> telecomOutageTitle(ev.telecomOutage)
        "road-closure" -> roadClosureTitle(ev.roadClosure)
        else -> {
            val g = ev.generic
            val t = if (g != null && g.title.isNotEmpty()) g.title else kindLabel(ev.kind)
            "📢 " + t
        }
    }

    // 📄 詳細表示用の本文 (末尾に出典行を付ける)
    fun body(ev: A2sEvent): String {
        val main = when (ev.kind) {
            "quake" -> quakeBody(ev.quake)
            "eew" -> eewBody(ev.eew, emptyList())
            "tsunami" -> tsunamiBody(ev.tsunami)
            "warning" -> warningBody(ev.warning)
            "typhoon" -> typhoonBody(ev.typhoon)
            "evacuation" -> evacuationBody(ev.evacuation)
            "quake-advisory" -> quakeAdvisoryBody(ev.quakeAdvisory)
            "weather-info" -> weatherInfoBody(ev.weatherInfo)
            "power-outage" -> powerOutageBody(ev.powerOutage)
            "telecom-outage" -> telecomOutageBody(ev.telecomOutage)
            "road-closure" -> roadClosureBody(ev.roadClosure)
            else -> genericBody(ev.generic)
        }
        val attr = attributionLine(ev)
        return if (main.isEmpty()) attr else main + "\n" + attr
    }

    // ----------------------------------------
    // 📰 出典帰属 (Aegis 系全体統一・段階 2)
    // ----------------------------------------
    // 📌 Bot (src/attribution.ts と embeds のフッター) と同じ機関名
    // モデル。国外地震は sources に実際に寄与した機関を名指しし、
    // 国内地震は「気象庁・P2P地震情報」、その他の種別は種別ごとの
    // 実際の提供元を出す。従来このアプリにはイベントごとの出典行が
    // 無かった

    // 🌏 国外地震の提供機関 ID → 表示名 (Bot の正典)
    private val QUAKE_AGENCY_LABELS = mapOf(
        "cwa" to "台湾中央気象署（CWA）",
        "usgs" to "USGS",
        "emsc" to "EMSC-CSEM",
        "bmkg" to "BMKG"
    )

    fun attributionLine(ev: A2sEvent): String = when (ev.kind) {
        "quake" -> {
            val q = ev.quake
            if (q != null && q.foreign) {
                val labels = ev.sources.mapNotNull { QUAKE_AGENCY_LABELS[it] }.distinct()
                "出典: " + (if (labels.isEmpty()) "国外の観測機関" else labels.joinToString("・")) + "｜A.A.S 編集電文"
            } else {
                "出典: 気象庁・P2P地震情報" + (if ("wolfx" in ev.sources) "・Wolfx" else "") + "｜A.A.S 編集電文"
            }
        }
        "eew" -> "出典: 気象庁 緊急地震速報（" + (if (ev.eew?.isWarn == true) "警報" else "予報") + "）｜A.A.S 編集電文"
        "tsunami" -> "出典: 気象庁・P2P地震情報（津波情報）｜A.A.S 編集電文"
        "evacuation" -> "出典: 都道府県防災ポータル｜A.A.S 編集電文"
        "power-outage" -> "出典: " + (ev.powerOutage?.utilityName?.ifEmpty { "電力会社" } ?: "電力会社") + "｜A.A.S 編集電文"
        "telecom-outage" -> "出典: " + (ev.telecomOutage?.carrierName?.ifEmpty { "通信事業者" } ?: "通信事業者") + "｜A.A.S 編集電文"
        "road-closure" -> "出典: " + (if (ev.roadClosure?.provider == "nexco-east-rss") "NEXCO東日本" else "国土交通省 道路情報提供システム") + "｜A.A.S 編集電文"
        "river", "dam" -> "出典: 国土交通省 川の防災情報｜A.A.S 編集電文"
        "heat" -> "出典: 環境省熱中症予防情報サイトからの提供情報を利用｜A.A.S 編集電文"
        else -> "出典: 気象庁｜A.A.S 編集電文"
    }

    // ----------------------------------------
    // 🌍 地震
    // ----------------------------------------

    fun quakeBody(q: QuakePayload?): String {
        if (q == null) return ""
        val sb = StringBuilder()
        sb.append("発生: ").append(q.time).append('\n')
        sb.append("種別: ").append(quakeKindLabel(q.issueType, q.foreign)).append('\n')
        sb.append("震源: ").append(q.hypocenter).append('\n')
        sb.append("最大震度: ").append(scaleLabel(q.maxScale)).append('\n')
        sb.append("規模: ").append(
            if (q.magnitude != null) "M" + trimNum(q.magnitude) else "不明"
        ).append('\n')
        sb.append("深さ: ").append(
            when {
                q.depthKm == null -> "不明"
                q.depthKm == 0 -> "ごく浅い"
                else -> "約" + q.depthKm + "km"
            }
        ).append('\n')
        sb.append("津波: ").append(tsunamiKindLabel(q.tsunamiKind, q.foreign)).append('\n')
        if (q.tsunamiText.isNotEmpty()) sb.append(q.tsunamiText).append('\n')
        // 📳 長周期地震動の観測情報 (ある場合のみ。階級は震度とは別の
        // 長周期地震動階級で、素の整数の階級表記で出す)
        val lg = q.lg
        if (lg != null) {
            sb.append("長周期地震動: 最大 ").append(lgIntLabel(lg.maxLgInt)).append('\n')
            if (lg.areas.isNotEmpty()) {
                sb.append("各地の長周期地震動: ")
                sb.append(lg.areas.take(12).joinToString("、") { it.name + " " + lgIntLabel(it.maxLgInt) })
                sb.append('\n')
            }
            if (lg.stations.isNotEmpty()) {
                sb.append("観測点の長周期地震動: ")
                sb.append(lg.stations.take(12).joinToString("、") { it.name + " " + lgIntLabel(it.lgInt) })
                sb.append('\n')
            }
        }
        // 🗾 県別の最大震度 (地域点があればそちらを優先し、無ければ prefScales)
        val areaPoints = q.points.filter { it.isArea }
        if (areaPoints.isNotEmpty()) {
            sb.append("各地の震度: ")
            sb.append(areaPoints.take(12).joinToString("、") { it.pref + " " + scaleLabel(it.scale) })
            sb.append('\n')
        } else if (q.prefScales.isNotEmpty()) {
            sb.append("各地の震度: ")
            sb.append(q.prefScales.take(12).joinToString("、") { it.pref + " " + scaleLabel(it.scale) })
            sb.append('\n')
        }
        sb.append("発表: ").append(q.announcedTime)
        return sb.toString()
    }

    // ----------------------------------------
    // 🚨 緊急地震速報 (EEW)
    // ----------------------------------------

    fun eewTitle(e: EewPayload?): String {
        if (e == null) return "🚨 緊急地震速報"
        return when {
            e.cancel -> "🚨 緊急地震速報 (取消)"
            e.isWarn -> "🚨 緊急地震速報 (警報)"
            else -> "🚨 緊急地震速報 (予報)"
        }
    }

    // 📝 prefs は監視地点の都道府県名。到達予想がある地点だけ併記する
    fun eewBody(e: EewPayload?, prefs: List<String>): String {
        if (e == null) return ""
        if (e.cancel) return "先ほどの緊急地震速報は取り消されました。"
        val sb = StringBuilder()
        sb.append("発生: ").append(e.originTime).append('\n')
        sb.append("震源: ").append(e.hypocenter.ifEmpty { "不明" }).append('\n')
        sb.append("推定最大震度: ").append(scaleLabel(e.estScale)).append('\n')
        // 📳 予想長周期地震動階級 (ある場合のみ。震度とは別の階級)
        val lgForecast = e.lgForecast
        if (lgForecast != null) {
            sb.append("予想長周期地震動: ").append(lgForecastLabel(lgForecast)).append('\n')
        }
        val lgAreas = e.areaScales.filter { it.lgFrom != null }
        if (lgAreas.isNotEmpty()) {
            sb.append("区域別の予想長周期地震動: ")
            sb.append(lgAreas.take(12).joinToString("、") { a ->
                val f = LgForecast(a.lgFrom!!, a.lgTo)
                a.name + " " + lgForecastLabel(f)
            })
            sb.append('\n')
        }
        if (e.serial != null) {
            sb.append("第").append(e.serial).append("報")
            if (e.isFinal) sb.append(" (最終報)")
            sb.append('\n')
        }
        if (e.isAssumption) sb.append("仮定震源要素による速報です\n")
        // 🗾 地点のある都道府県の到達予想
        for (pref in prefs) {
            val arr = e.areaArrivals.firstOrNull { it.pref == pref } ?: continue
            if (arr.arrivalTime.isNotEmpty()) {
                sb.append(pref).append(" 到達予想: ").append(arr.arrivalTime).append('\n')
            }
        }
        // 📌 行動文言は推定最大震度と警報かどうかで出し分ける (過剰な促しを避ける)
        sb.append(eewActionText(e.estScale, e.isWarn))
        return sb.toString()
    }

    // 📌 EEW の行動文言: 震度5弱以上は強い文言、震度4は中間、震度3以下は
    // 注意喚起のみ。震度不明の場合は警報なら強い文言、予報なら注意喚起のみ
    fun eewActionText(estScale: Int, isWarn: Boolean): String = when {
        estScale >= 45 -> "強い揺れに備え、頭を守り安全な場所へ移動してください。"
        estScale == 40 -> "やや強い揺れに備えてください。落下物に注意し、頭を守ってください。"
        estScale in 0..39 -> "揺れに注意してください。"
        else -> if (isWarn) "強い揺れに備え、頭を守り安全な場所へ移動してください。" else "揺れに注意してください。"
    }

    // 🚨 EEW が表示・通知に値する新鮮さか: 発表から 15 分以内、かつ未来すぎないこと。
    // 古い EEW を遅れて表示・通知しないための鮮度ガード
    fun isEewFresh(e: EewPayload, nowMillis: Long): Boolean {
        val report = A2sParse.parseJstMillis(e.time)
        if (report <= 0) return false
        val age = nowMillis - report
        return age in -60_000L..(15 * 60_000L)
    }

    // ----------------------------------------
    // 🌊 津波
    // ----------------------------------------

    fun tsunamiBody(t: TsunamiPayload?): String {
        if (t == null) return ""
        if (t.cancelled) return "津波警報・注意報は解除されました。"
        if (t.areas.isEmpty() && t.observations.isEmpty()) {
            return "現在、発表されている津波警報・注意報はありません。"
        }
        val sb = StringBuilder()
        for (a in t.areas) {
            sb.append(a.name)
            // 📌 grade はハブの生文字列 (英語) を出さずラベル表を通す
            if (a.grade.isNotEmpty()) sb.append(" ").append(tsunamiGradeLabel(a.grade))
            val height = a.maxHeightLabel ?: a.maxHeightValue?.let { "予想 " + trimNum(it) + "m" }
            if (height != null) sb.append(" / ").append(height)
            if (a.arrivalLabel != null) sb.append(" / 到達 ").append(a.arrivalLabel)
            sb.append('\n')
        }
        // 🌊 観測値 (ある場合のみ)。高さは原文ラベルを優先し、無ければ数値
        if (t.observations.isNotEmpty()) {
            sb.append("観測値:\n")
            for (o in t.observations) {
                sb.append(o.station)
                if (o.offshore) sb.append("（沖合）")
                val h = o.heightLabel.ifEmpty { o.height?.let { trimNum(it) + "m" } ?: "" }
                if (h.isNotEmpty()) sb.append(" ").append(h)
                if (o.observedAt.isNotEmpty()) sb.append(" / ").append(o.observedAt)
                sb.append('\n')
            }
        }
        sb.append("発表: ").append(t.time)
        return sb.toString()
    }

    // ----------------------------------------
    // ⚠️ 警報・注意報 / 🌀 台風 / 📄 共通
    // ----------------------------------------

    fun warningBody(w: WarningPayload?): String {
        if (w == null) return ""
        if (w.released) return "警報・注意報は解除されました。"
        val sb = StringBuilder()
        if (w.headline.isNotEmpty()) sb.append(w.headline).append('\n')
        for (item in w.warnings) {
            sb.append(item.name)
            if (item.status.isNotEmpty()) sb.append(" (").append(item.status).append(")")
            sb.append('\n')
        }
        sb.append("発表: ").append(w.time.ifEmpty { w.reportDatetime })
        return sb.toString()
    }

    fun typhoonBody(t: TyphoonPayload?): String {
        if (t == null) return ""
        if (t.lines.isNotEmpty()) return t.lines.joinToString("\n")
        // 📝 lines が無い場合だけ、名称・英語名・番号から組み立てる
        val parts = ArrayList<String>()
        if (t.name.isNotEmpty()) parts.add(t.name)
        if (t.englishName.isNotEmpty()) parts.add(t.englishName)
        if (t.number != null) parts.add("第" + t.number + "号")
        return parts.joinToString(" ")
    }

    // ----------------------------------------
    // 🏠 避難情報
    // ----------------------------------------
    // 📝 構成は Bot の Embed (src/embeds/evacuation.ts) と同じ:
    // 警戒レベル・対象世帯数/人数・対象地区・発表・出典リンク。
    // 発表のみの種別なので時刻は「発表」で出し、発生時刻とは書かない

    fun evacuationTitle(e: EvacuationPayload?): String {
        if (e == null) return "🏠 避難情報"
        val place = e.prefName + e.cityName
        return if (e.status == "lifted") "🏠 避難情報 解除 " + place else "🏠 避難情報 " + place
    }

    fun evacuationBody(e: EvacuationPayload?): String {
        if (e == null) return ""
        val lifted = e.status == "lifted"
        val sb = StringBuilder()
        // ⚠️ 非公式ソース (Yahoo!天気・災害フォールバック) のイベントは、
        // 公式発表と取り違えないよう本文でも明示する (Bot と同じ文言)
        if (!e.official) {
            sb.append("⚠️ 非公式ソース: この情報は公式ポータル由来ではありません。")
            sb.append("避難の判断は自治体・都道府県の公式発表を確認してください\n")
        }
        if (lifted) {
            sb.append("避難情報は解除されました。\n")
        } else if (e.maxLevel != null) {
            sb.append("警戒レベル: ").append(evacuationLevelLabel(e.maxLevel)).append('\n')
        }
        if (e.totalHouseholds != null) {
            sb.append("対象世帯数: ").append(String.format(Locale.JAPAN, "%,d", e.totalHouseholds)).append("世帯\n")
        }
        if (e.totalPeople != null) {
            sb.append("対象人数: ").append(String.format(Locale.JAPAN, "%,d", e.totalPeople)).append("人\n")
        }
        if (e.districts.isNotEmpty()) {
            val lines = evacuationDistrictLines(e)
            sb.append("対象地区（").append(e.districts.size).append("地区）:\n")
            sb.append(lines.joinToString("\n"))
            val rest = e.districts.size - lines.size
            if (rest > 0) sb.append("\nほか").append(rest).append("地区")
            sb.append('\n')
        }
        if (e.headline.isNotEmpty()) sb.append(e.headline).append('\n')
        val announced = e.announcedAt.ifEmpty { e.time }
        if (announced.isNotEmpty()) sb.append("発表: ").append(announced).append('\n')
        if (e.sourceUrl.isNotEmpty()) {
            sb.append("出典: ").append(evacuationSourceLabel(e)).append(' ').append(e.sourceUrl)
        }
        return sb.toString().trim()
    }

    // ----------------------------------------
    // 🌏 地震関連情報 / 🌦️ 気象情報 / 🔌 停電情報 / 📶 通信障害 / 🛣️ 道路規制情報
    // ----------------------------------------
    // 📝 地震関連情報・気象情報は発表のみの種別なので時刻は「発表」で
    // 出す。停電情報・通信障害・道路規制情報は巡回由来のため出典側の
    // 時刻ラベルを使う

    fun quakeAdvisoryTitle(a: QuakeAdvisoryPayload?): String {
        if (a == null) return "🌏 地震関連情報"
        val base = quakeAdvisoryCategoryLabel(a.category)
        return if (a.keyword != null) "🌏 " + base + "（" + a.keyword + "）" else "🌏 " + base
    }

    fun quakeAdvisoryBody(a: QuakeAdvisoryPayload?): String {
        if (a == null) return ""
        val sb = StringBuilder()
        if (a.title.isNotEmpty()) sb.append(a.title).append('\n')
        if (a.headline.isNotEmpty()) sb.append(a.headline).append('\n')
        if (a.text.isNotEmpty()) sb.append(a.text).append('\n')
        val at = a.reportDatetime.ifEmpty { a.time }
        if (at.isNotEmpty()) sb.append("発表: ").append(at)
        return sb.toString().trim()
    }

    fun weatherInfoTitle(w: WeatherInfoPayload?): String {
        if (w == null) return "🌦️ 気象情報"
        return "🌦️ " + w.title.ifEmpty { "気象情報" }
    }

    fun weatherInfoBody(w: WeatherInfoPayload?): String {
        if (w == null) return ""
        val sb = StringBuilder()
        if (w.headline.isNotEmpty()) sb.append(w.headline).append('\n')
        if (w.areas.isNotEmpty()) sb.append("対象地域: ").append(w.areas.joinToString("、")).append('\n')
        if (w.text.isNotEmpty()) sb.append(w.text).append('\n')
        val at = w.reportDatetime.ifEmpty { w.time }
        if (at.isNotEmpty()) sb.append("発表: ").append(at)
        return sb.toString().trim()
    }

    fun powerOutageTitle(o: PowerOutagePayload?): String {
        if (o == null) return "🔌 停電情報"
        return if (o.status == "recovered") {
            "🔌 停電情報 復旧 " + o.prefName
        } else {
            "🔌 停電情報 " + o.prefName + " " + o.totalHouseholdsLabel
        }
    }

    fun powerOutageBody(o: PowerOutagePayload?): String {
        if (o == null) return ""
        val sb = StringBuilder()
        sb.append("事業者: ").append(o.utilityName).append('\n')
        sb.append("状態: ").append(powerOutageStatusLabel(o.status))
        val tr = powerOutageTransitionLabel(o.transition)
        if (tr.isNotEmpty()) sb.append("（").append(tr).append("）")
        sb.append('\n')
        if (o.status != "recovered") {
            if (o.totalHouseholdsLabel.isNotEmpty()) {
                sb.append("合計: ").append(o.totalHouseholdsLabel).append('\n')
            }
            if (o.municipalities.isNotEmpty()) {
                val shown = o.municipalities.take(POWER_OUTAGE_MUNICIPALITY_LIMIT)
                sb.append("停電中の市区町村（").append(o.municipalities.size).append("件）:\n")
                for (m in shown) {
                    sb.append(m.name)
                    if (m.householdsLabel.isNotEmpty()) sb.append(" ").append(m.householdsLabel)
                    sb.append('\n')
                    for (d in m.districts) {
                        sb.append("　").append(d.name)
                        if (d.householdsLabel.isNotEmpty()) sb.append(" ").append(d.householdsLabel)
                        sb.append('\n')
                    }
                }
                val rest = o.municipalities.size - shown.size
                if (rest > 0) sb.append("ほか").append(rest).append("市区町村\n")
            }
        }
        val at = o.reportedAt ?: o.time
        if (at.isNotEmpty()) sb.append("時点: ").append(at).append('\n')
        if (o.sourceUrl.isNotEmpty()) sb.append("出典ページ: ").append(o.sourceUrl)
        return sb.toString().trim()
    }

    fun telecomOutageTitle(t: TelecomOutagePayload?): String {
        if (t == null) return "📶 通信障害"
        return if (t.status == "recovered") {
            "📶 通信障害 復旧 " + t.carrierName
        } else {
            "📶 通信障害 " + t.carrierName + " " + telecomOutageStatusLabel(t.status)
        }
    }

    // 📝 欠落・null の項目は行自体を出さない (カバレッジ拡張と同じ作法)。
    // エリアの状態は docomo の県単位の状態がある行だけに付け、それ以外の
    // 事業者の行には状態を付けない (出典に無い状態を作らない)
    fun telecomOutageBody(t: TelecomOutagePayload?): String {
        if (t == null) return ""
        val sb = StringBuilder()
        sb.append("事業者: ").append(t.carrierName).append('\n')
        sb.append("状態: ").append(telecomOutageStatusLabel(t.status)).append('\n')
        if (t.areas.isNotEmpty()) {
            val shown = t.areas.take(TELECOM_OUTAGE_AREA_LIMIT)
            sb.append("影響エリア（").append(t.areas.size).append("件）:\n")
            for (a in shown) {
                sb.append(a.name)
                if (a.status != null) sb.append("（").append(telecomOutageStatusLabel(a.status)).append("）")
                sb.append('\n')
            }
            val rest = t.areas.size - shown.size
            if (rest > 0) sb.append("ほか").append(rest).append("エリア\n")
        }
        if (t.detail.isNotEmpty()) sb.append("概要: ").append(t.detail).append('\n')
        if (t.startedAt != null) sb.append("発生: ").append(t.startedAt).append('\n')
        if (t.endedAt != null) sb.append("復旧: ").append(t.endedAt).append('\n')
        if (t.reportedAt != null) {
            sb.append("掲載: ").append(t.reportedAt).append('\n')
        } else if (t.startedAt == null && t.endedAt == null && t.time.isNotEmpty()) {
            // 📝 代表時刻だけが残る場合は「時点」として出す (発生・掲載と
            // 二重に数えない)
            sb.append("時点: ").append(t.time).append('\n')
        }
        if (t.sourceUrl.isNotEmpty()) sb.append("出典ページ: ").append(t.sourceUrl)
        return sb.toString().trim()
    }

    fun roadClosureTitle(r: RoadClosurePayload?): String {
        if (r == null) return "🚧 道路規制情報"
        val place = r.roadName + " " + r.section
        return if (r.status == "lifted") {
            "🚧 道路規制情報 解除 " + place
        } else {
            "🚧 道路規制情報 " + place
        }
    }

    // 📝 欠落・null の項目は行自体を出さない (停電・通信障害と同じ作法)。
    // 原因は出典の表記 (causeText) を主とし、分類ラベルを併記する。
    // 時刻は出典の ISO 8601 表記をそのまま使う (開始・解除予定・発表)
    fun roadClosureBody(r: RoadClosurePayload?): String {
        if (r == null) return ""
        val sb = StringBuilder()
        val lifted = r.status == "lifted"
        if (lifted) sb.append("この通行止めは解除されました。\n")
        sb.append("路線: ").append(r.roadName)
        if (r.routeCode != null) sb.append("（").append(r.routeCode).append("）")
        if (r.direction != null) sb.append(" ").append(r.direction)
        sb.append('\n')
        sb.append("区間: ").append(r.section).append('\n')
        if (r.prefecture != null) sb.append("都道府県: ").append(r.prefecture).append('\n')
        if (r.administrator.isNotEmpty()) sb.append("管理者: ").append(r.administrator).append('\n')
        if (r.causeText.isNotEmpty()) {
            sb.append("原因: ").append(r.causeText)
            sb.append("（").append(roadClosureCategoryLabel(r.category)).append("）")
            sb.append('\n')
        }
        sb.append("状態: ").append(roadClosureStatusLabel(r.status)).append('\n')
        if (r.winter) sb.append("冬期通行規制（冬期通行止め）です\n")
        if (r.lengthKm != null) sb.append("延長: ").append(trimNum(r.lengthKm)).append("km\n")
        if (r.startedAt != null) sb.append("開始: ").append(r.startedAt).append('\n')
        if (r.liftPlannedAt != null) sb.append("解除予定: ").append(r.liftPlannedAt).append('\n')
        if (r.announcedAt != null) sb.append("発表: ").append(r.announcedAt).append('\n')
        if (r.note != null) sb.append("備考: ").append(r.note).append('\n')
        if (r.sourceUrl.isNotEmpty()) sb.append("出典ページ: ").append(r.sourceUrl)
        return sb.toString().trim()
    }

    fun genericBody(g: GenericPayload?): String {
        if (g == null) return ""
        if (g.released) return "解除されました。"
        val sb = StringBuilder()
        if (g.title.isNotEmpty()) sb.append(g.title).append('\n')
        if (g.lines.isNotEmpty()) sb.append(g.lines.joinToString("\n")).append('\n')
        if (g.time.isNotEmpty()) sb.append("発表: ").append(g.time)
        return sb.toString().trim()
    }

    // 🔢 数値の表示 (5.0 → "5"、5.25 → "5.25" のように末尾ゼロを落とす)
    fun trimNum(v: Double): String {
        val s = v.toString()
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }
}
