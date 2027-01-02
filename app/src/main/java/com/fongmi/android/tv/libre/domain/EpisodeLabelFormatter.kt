package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.EpisodeItem

/**
 * 智能选集短标签格式化器：
 * - 连续剧/动漫（含显式 `第01集` / `S01E01` / `EP01` 或多集序号）精准提炼为 `第01集`；
 * - 单部电影/多版本片源（无显式集号）提炼为清晰画质/版本标（如 `4K HDR` / `1080P` / `蓝光`），绝不把文件体积 `[18.43GB]` 或编码 `H 264` 误判成集数；
 * - 同标签冲突时自动附加画质或文件体积短标（如 `4K·18G`）区分。
 */
object EpisodeLabelFormatter {

    private val cnEpisodeRegex = Regex("""第\s*(\d{1,4})\s*[集话期話回]""")
    private val seasonEpRegex = Regex("""(?:^|[^a-zA-Z0-9])S\d{1,2}\s*[-_.]?\s*E(\d{1,4})(?:[^a-zA-Z0-9]|$)""", RegexOption.IGNORE_CASE)
    private val epPrefixRegex = Regex("""(?:^|[^a-zA-Z0-9])EP?(\d{1,4})(?:[^a-zA-Z0-9]|$)""", RegexOption.IGNORE_CASE)
    private val pureNumRegex = Regex("""^\s*0*(\d{1,4})\s*(?:\.(?:mp4|mkv|ts|flv|avi|mov|m3u8))?\s*$""", RegexOption.IGNORE_CASE)
    private val fileExtRegex = Regex("""\.(mp4|mkv|ts|flv|avi|mov|webm|m3u8|rmvb)$""", RegexOption.IGNORE_CASE)
    private val fileSizeRegex = Regex("""\[?\s*(\d+(?:\.\d+)?)\s*(TB|GB|MB|KB|GiB|MiB|G|M)\s*\]?""", RegexOption.IGNORE_CASE)

    // 清理常见噪声词（文件体积、年份、分辨率、编码、帧率、音轨）后再兜底提取独立集号
    private val noiseRegex = Regex(
        """(19\d{2}|20\d{2}|2160[pP]?|1440[pP]?|1080[pP]?|720[pP]?|480[pP]?|4[kK]|8[kK]|[hHxX][\s._-]?26[45]|HEVC|AVC|AV1|10bit|8bit|120fps|60fps|30fps|24fps|120帧|60帧|30帧|HDR10?\+?|DV|Dolby|Vision|AAC[\s._-]?\d?(?:[\s._-]\d)?|DDP[\s._-]?\d(?:[\s._-]\d)?|AC3|DTS|TrueHD|Atmos|WEB[\s._-]?DL|BluRay|REMUX|HQ|SDR|DUAL|[257][\s.]1|2[\s.]0)""",
        RegexOption.IGNORE_CASE,
    )
    private val trailingNumRegex = Regex("""(?:^|[\s._\-\[\]()【】第\u4e00-\u9fa5])0*(\d{1,4})(?:$|[\s._\-\[\]()【】集话期\u4e00-\u9fa5])""")

    /** 批量格式化一组选集的按钮短标签（电影/多版本显示画质或体积区分，连续剧显示短集号） */
    fun formatLabels(episodes: List<EpisodeItem>, filmTitle: String? = null): List<String> {
        if (episodes.isEmpty()) return emptyList()
        val total = episodes.size
        val rawShorts = episodes.mapIndexed { idx, ep ->
            formatSingle(ep.name, idx, filmTitle, totalCount = total)
        }
        val counts = rawShorts.groupingBy { it }.eachCount()
        val disambiguated = rawShorts.mapIndexed { idx, shortLabel ->
            if ((counts[shortLabel] ?: 0) > 1) {
                val raw = episodes[idx].name.orEmpty()
                val q = extractQualityTag(raw)
                val sz = extractSizeTag(raw)
                when {
                    q != null && !shortLabel.contains(q, ignoreCase = true) -> "$shortLabel·$q"
                    sz != null -> "$shortLabel·$sz"
                    else -> "$shortLabel(#${idx + 1})"
                }
            } else {
                shortLabel
            }
        }
        val counts2 = disambiguated.groupingBy { it }.eachCount()
        return disambiguated.mapIndexed { idx, label ->
            if ((counts2[label] ?: 0) > 1) "$label(#${idx + 1})" else label
        }
    }

    /** 格式化单个分集名用于按钮展示 */
    fun formatSingle(
        rawName: String?,
        index: Int,
        filmTitle: String? = null,
        totalCount: Int = 1,
    ): String {
        val raw = rawName?.trim().orEmpty()
        if (raw.isEmpty()) return if (totalCount <= 1) "正片" else "第${index + 1}集"

        // 原本就足够短小清晰（如 "第1集" / "HD国语" / "TC抢先" / "先导片" / "BD中字"），直接保留
        val noExt = raw.replace(fileExtRegex, "").trim()
        if (noExt.length <= 7 && !noExt.contains('.')) {
            val pure = pureNumRegex.find(noExt)
            if (pure != null) return formatEpNumber(pure.groupValues[1])
            return noExt
        }

        // 1. 优先匹配显式中文集号：`第01集` / `第12话`
        cnEpisodeRegex.find(noExt)?.let { m ->
            return formatEpNumber(m.groupValues[1])
        }

        // 2. 匹配 `S01E01` / `S1.E12`
        seasonEpRegex.find(noExt)?.let { m ->
            return formatEpNumber(m.groupValues[1])
        }

        // 3. 匹配 `EP01` / `E05`
        epPrefixRegex.find(noExt)?.let { m ->
            return formatEpNumber(m.groupValues[1])
        }

        // 4. 仅在列表明显是多集剧集（>=3 集）时，才去掉文件体积/片名/画质/编码噪声后提取独立集号，
        //    且提取出的集号必须在合理集数范围内（避免把电影里的年份、体积、编码数字误认成「第264集」）
        if (totalCount >= 3) {
            var cleaned = noExt.replace(fileSizeRegex, " ")
            if (!filmTitle.isNullOrBlank() && filmTitle.length >= 2) {
                cleaned = cleaned.replace(filmTitle.trim(), " ", ignoreCase = true)
            }
            cleaned = cleaned.replace(noiseRegex, " ")
            val maxReasonableEp = (totalCount + 10).coerceAtLeast(30)
            val numMatches = trailingNumRegex.findAll(cleaned)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it in 1..maxReasonableEp }
                .toList()
            if (numMatches.isNotEmpty()) {
                return formatEpNumber(numMatches.last().toString())
            }
        }

        // 5. 电影 / 单片多版本 / 特殊短词（正片/预告/花絮/番外/画质）
        val special = listOf("正片", "预告", "花絮", "番外", "彩蛋", "特辑", "先导", "抢先", "TC", "蓝光", "原画")
            .firstOrNull { noExt.contains(it, ignoreCase = true) }
        val quality = extractQualityTag(noExt)
        if (special != null && quality != null && !special.equals(quality, ignoreCase = true)) {
            return "$special·$quality"
        }
        if (quality != null) return quality
        if (special != null) return special

        // 6. 兜底截短（先去掉前置体积标签如 `[7.59GB]`）
        val stripped = noExt.replace(fileSizeRegex, "").trim()
        val base = stripped.ifBlank { noExt }
        return if (base.length > 8) base.take(8) else base
    }

    fun extractQualityTag(text: String): String? {
        val upper = text.uppercase()
        return when {
            upper.contains("8K") -> "8K"
            upper.contains("4K") || upper.contains("2160") -> if (upper.contains("HDR") || upper.contains("DV") || upper.contains("VISION")) "4K HDR" else "4K"
            upper.contains("2K") || upper.contains("1440") -> "2K"
            upper.contains("1080") -> if (upper.contains("HDR") || upper.contains("DV")) "1080P HDR" else "1080P"
            upper.contains("720") -> "720P"
            upper.contains("原画") -> "原画"
            upper.contains("蓝光") || upper.contains("BLURAY") -> "蓝光"
            upper.contains("REMUX") -> "REMUX"
            upper.contains("超清") -> "超清"
            upper.contains("高清") -> "高清"
            else -> null
        }
    }

    fun extractSizeTag(text: String): String? {
        val m = fileSizeRegex.find(text) ?: return null
        val num = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].uppercase().firstOrNull() ?: return null
        val numStr = if (num >= 10.0) "${num.toInt()}" else String.format("%.1f", num).removeSuffix(".0")
        return "$numStr$unit"
    }

    private fun formatEpNumber(numStr: String): String {
        val n = numStr.toIntOrNull() ?: return numStr
        return if (n < 10) "第0${n}集" else "第${n}集"
    }
}
