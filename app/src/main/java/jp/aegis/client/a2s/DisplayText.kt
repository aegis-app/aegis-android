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
        if (t.areas.isEmpty()) return "現在、発表されている津波警報・注意報はありません。"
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
