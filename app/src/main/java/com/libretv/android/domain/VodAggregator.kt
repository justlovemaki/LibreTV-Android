package com.libretv.android.domain

import com.libretv.android.data.model.SearchResultItem
import com.libretv.android.data.model.VideoDetail
import com.libretv.android.data.model.VodGroup
import java.util.Locale
import kotlin.math.abs

/**
 * 点播搜索相关性过滤与跨源聚合领域服务（与 LibreTV 服务端 cms-parser.ts 对齐）：
 * 1. 过滤部分苹果 CMS 源无结果时强行返回最新目录（20 条无关片单）的脏数据；
 * 2. 支持去标点/大小写、多词命中与季数别名（「庆余年2」↔「庆余年 第二季」）；
 * 3. 在片名归一化的基础上，结合年份、影视类型（电影/剧集/动漫/综艺/短剧/纪录片/解说）、
 *    地区与分集特征区分「同名不同片」，避免把同名另一部影片的几十个片源错误合并到一起；
 * 4. 将同一部影片的多源结果折叠为单个 [VodGroup]，按匹配度（完全匹配 → 前缀匹配 → 包含 → 源数量 → 年份）排序。
 */
object VodAggregator {

    private val bracketSegmentRegex = Regex("""[\[\(（【]([^\]\)）】]*?)[\]\)）】]""")
    private val bracketSeasonKeepRegex = Regex("""(?i)(第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*[季部篇期集]|^s0?[1-9]\d?$|^season\s*\d+$|^[上中下]部?$|重制版|重置版|真人版|剧场版|动画版|电影版|特别篇|番外|\bova\b|\boad\b|\bsp\b)""")
    private val bareSeasonOnlyRegex = Regex("""(?i)^(第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*[季部篇]?|[1-9]\d?|s0?[1-9]\d?)$""")
    private val qualityTagRegex = Regex("""(?i)\b(4k|2k|1080p|720p|hd|bd|tc|ts|hc|cam|uhd|hdr)\b""")
    private val punctRegex = Regex("""[\s\p{P}\p{S}\p{Cf}]+""")

    private val explicitSeasonAllowAnnot = Regex("""^(.*?)\s*第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*季.*$""")
    private val explicitSeasonStrict = Regex("""^(.*?)\s*第\s*([1-9]\d?|[一二两三四五六七八九十]{1,3})\s*季$""")
    private val bareSeasonWithSpace = Regex("""^(.*?)\s+([1-9]\d?)$""")
    private val bareSeasonNoSpace = Regex("""^(.*?)\s*([1-9]\d?)$""")

    private val yearRegex = Regex("""(?<!\d)(19\d{2}|20\d{2})(?!\d)""")
    private val trailingYearRegex = Regex("""^(.+?)\s+(19\d{2}|20\d{2})\s*$""")
    private val episodicRemarksRegex = Regex("""(更新至|连载至|全|共|第)\s*([2-9]|[1-9]\d+)\s*(集|话|期)|([2-9]|[1-9]\d+)\s*(集|话)全|更新至\s*([2-9]|[1-9]\d+)(?!\d)""")
    private val episodeRangeCountRegex = Regex("""\d+\s*[-~至]\s*([1-9]\d{0,3})\s*[集话]""")
    private val episodeCountRegex = Regex("""(?:更新至|连载至|全|共|第)\s*([1-9]\d{0,3})\s*[集话]|([1-9]\d{0,3})\s*[集话](?:全|完结|更|$)|(?:更新至|连载至)\s*([1-9]\d{0,3})(?!\d)""")
    private val varietyRemarksRegex = Regex("""(更新至|连载至|全|共|第)\s*\d+\s*期|\b\d{6,8}期""")
    private val movieRemarksRegex = Regex("""(?i)(正片|枪版|抢先版|删减版|未删减|导演剪辑|加长版|\b(tc|ts|cam|hc|dvd)\b|(hd|bd|超清|蓝光|标清)(中字|国语|粤语|双语|英字|韩语|日语|原声|独播|修复))""")
    private val singleEpisodeNumberRegex = Regex("""(?i)(第\s*0*1\s*[集话期]|^e0*1$|^ep0*1$|^0*1$)""")

    private val commentaryTagRegex = Regex("""解说|速看|预告|花絮|影评|精讲""")
    private val shortDramaTagRegex = Regex("""短剧|爽剧|微剧|爽文|女频|反转爽|竖屏|脑洞悬疑|年代穿越|大男主|大女主""")
    private val documentaryTagRegex = Regex("""纪录|记录|纪实""")
    private val varietyTagRegex = Regex("""综艺|真人秀|脱口秀|晚会|演唱会""")
    private val animatedMovieTagRegex = Regex("""动画片|动画电影|动漫电影|剧场版""")
    private val animeTagRegex = Regex("""动漫|动画|番剧|里番|国漫|日漫|美漫""")
    private val tvTagRegex = Regex("""电视|连续剧|剧集|国产剧|大陆剧|内地剧|港剧|香港剧|台剧|台湾剧|港台剧|欧美剧|美剧|英剧|韩剧|韩国剧|日剧|日本剧|泰剧|泰国剧|海外剧|日韩剧|新马剧|剧场|网剧|剧版""")
    private val movieTagRegex = Regex("""电影|大片|院线|邵氏|理论|微电影""")

    private val regionZhRegex = Regex("""国产|大陆|内地|中国|华语|香港|港剧|港台|台湾|台剧|港版|台版|中版""")
    private val regionWestRegex = Regex("""欧美|美国|英国|法国|德国|意大利|西班牙|加拿大|澳大利亚|澳洲|俄罗斯|瑞典|挪威|丹麦|荷兰|巴西|墨西哥|美剧|英剧|美版|英版""")
    private val regionJpKrRegex = Regex("""日韩""")
    private val regionKrRegex = Regex("""韩国|韩剧|韩版""")
    private val regionJpRegex = Regex("""日本|日剧|日版|日漫""")
    private val regionThaiRegex = Regex("""泰国|泰剧|泰版""")

    private data class SeasonInfo(val base: String, val season: Int, val explicit: Boolean)
    private data class PreparedQuery(
        val normalized: String,
        val season: SeasonInfo?,
        val tokens: List<String>,
    )

    private enum class MediaKind {
        MOVIE,
        ANIMATED_MOVIE,
        TV,
        ANIME,
        VARIETY,
        SHORT_DRAMA,
        DOCUMENTARY,
        COMMENTARY,
        UNKNOWN,
    }

    private enum class WorkRegion {
        ZH,
        WEST,
        KR,
        JP,
        THAI,
    }

    private data class WorkSignature(
        val normTitle: String,
        val year: Int?,
        val kind: MediaKind,
        val episodicFromRemarks: Boolean,
        val movieHintFromRemarks: Boolean,
        val episodeCount: Int?,
        val regions: Set<WorkRegion>,
    ) {
        val hasIdentity: Boolean
            get() = year != null || kind != MediaKind.UNKNOWN || regions.isNotEmpty() || episodicFromRemarks || movieHintFromRemarks || episodeCount != null

        val richness: Int
            get() {
                var r = 0
                if (year != null) r += 4
                if (kind != MediaKind.UNKNOWN && kind != MediaKind.ANIMATED_MOVIE) r += 4
                else if (kind == MediaKind.ANIMATED_MOVIE) r += 2
                if (regions.size == 1) r += 2
                else if (regions.isNotEmpty()) r += 1
                if (episodeCount != null) r += 2
                if (episodicFromRemarks || movieHintFromRemarks) r += 1
                return r
            }
    }

    private class WorkCluster(firstItem: SearchResultItem, firstSig: WorkSignature) {
        val items = mutableListOf(firstItem)
        val sigs = mutableListOf(firstSig)
        private val yearCounts = LinkedHashMap<Int, Int>()
        private val episodeCounts = mutableListOf<Int>()
        var anchorYear: Int? = firstSig.year
            private set
        var anchorKind: MediaKind = firstSig.kind
            private set
        var anchorRegions: Set<WorkRegion> = firstSig.regions
            private set
        var anchorEpisodeCount: Int? = firstSig.episodeCount
            private set
        var hasEpisodicCue: Boolean = firstSig.episodicFromRemarks
            private set
        var hasMovieCue: Boolean = firstSig.movieHintFromRemarks
            private set

        init {
            firstSig.year?.let { yearCounts[it] = 1 }
            firstSig.episodeCount?.let { episodeCounts.add(it) }
        }

        fun add(item: SearchResultItem, sig: WorkSignature) {
            if (items.none { it.sourceKey == item.sourceKey && it.vodId == item.vodId }) {
                items.add(item)
            }
            sigs.add(sig)
            sig.year?.let { y ->
                yearCounts[y] = (yearCounts[y] ?: 0) + 1
                anchorYear = yearCounts.entries.maxByOrNull { it.value }?.key
            }
            sig.episodeCount?.let { ep ->
                episodeCounts.add(ep)
                val sorted = episodeCounts.sorted()
                anchorEpisodeCount = sorted[sorted.size / 2]
            }
            if (sig.kind != MediaKind.UNKNOWN) {
                anchorKind = when {
                    anchorKind == MediaKind.UNKNOWN -> sig.kind
                    anchorKind == MediaKind.ANIMATED_MOVIE && (sig.kind == MediaKind.MOVIE || sig.kind == MediaKind.ANIME) -> sig.kind
                    else -> anchorKind
                }
            }
            if (sig.regions.isNotEmpty()) {
                anchorRegions = if (anchorRegions.isEmpty()) {
                    sig.regions
                } else {
                    val inter = anchorRegions intersect sig.regions
                    if (inter.isNotEmpty()) inter else anchorRegions
                }
            }
            if (sig.episodicFromRemarks) hasEpisodicCue = true
            if (sig.movieHintFromRemarks) hasMovieCue = true
        }

        fun toRepresentativeSignature(normTitle: String): WorkSignature = WorkSignature(
            normTitle = normTitle,
            year = anchorYear,
            kind = anchorKind,
            episodicFromRemarks = hasEpisodicCue,
            movieHintFromRemarks = hasMovieCue,
            episodeCount = anchorEpisodeCount,
            regions = anchorRegions,
        )

        fun contains(target: SearchResultItem): Boolean =
            items.any { it.sourceKey == target.sourceKey && it.vodId == target.vodId }

        fun hasSource(sourceKey: String): Boolean =
            items.any { it.sourceKey == sourceKey }

        fun matchScore(sig: WorkSignature): Int? {
            val rep = toRepresentativeSignature(sig.normTitle)
            if (!areSignaturesCompatible(rep, sig)) return null
            var score = 0
            if (anchorYear != null && sig.year != null) {
                score += if (anchorYear == sig.year) 10 else 4
            }
            if (anchorKind != MediaKind.UNKNOWN && sig.kind != MediaKind.UNKNOWN) {
                score += if (anchorKind == sig.kind) 10 else 4
            }
            if (anchorRegions.isNotEmpty() && sig.regions.isNotEmpty()) {
                score += if (anchorRegions == sig.regions) 6 else 3
            }
            val aEp = anchorEpisodeCount
            val bEp = sig.episodeCount
            if (aEp != null && bEp != null) {
                val diff = abs(aEp - bEp)
                val minEp = minOf(aEp, bEp)
                when {
                    diff <= maxOf(3, minEp / 10) -> score += 12
                    diff <= maxOf(10, minEp / 4) -> score += 6
                }
            }
            if ((hasEpisodicCue && sig.episodicFromRemarks) || (hasMovieCue && sig.movieHintFromRemarks)) {
                score += 2
            }
            return score
        }
    }

    /** 严格标题归一化（去常规括号标签、画质标签、所有空白与标点，保留括号内季数/部数与标题主体） */
    fun normalizeTitle(rawTitle: String): String {
        val trimmed = rawTitle.trim()
        var s = bracketSegmentRegex.replace(trimmed) { mr ->
            val inner = mr.groupValues[1].trim()
            if (bracketSeasonKeepRegex.containsMatchIn(inner)) " $inner " else ""
        }
        // 防止如「【我推的孩子】第二季」把真正片名删掉后只剩「第二季」
        if (s.isBlank() || bareSeasonOnlyRegex.matches(s.trim())) {
            s = trimmed
        }
        s = qualityTagRegex.replace(s, "")
        s = punctRegex.replace(s, "")
        return s.lowercase(Locale.ROOT).ifBlank { normalizeRaw(rawTitle) }
    }

    /** 基础归一化（仅去空白与标点转小写，用于相关性关键词匹配） */
    private fun normalizeRaw(s: String): String {
        return punctRegex.replace(s.trim(), "").lowercase(Locale.ROOT)
    }

    private fun extractYear(item: SearchResultItem): Int? {
        item.year?.let { raw ->
            yearRegex.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        }
        // 从片名括号内提取年份，如「沙丘(1984)」「白雪公主[2025]」
        bracketSegmentRegex.findAll(item.name).forEach { mr ->
            yearRegex.find(mr.groupValues[1])?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        }
        // 从片名尾部空格后提取年份，如「沙丘 2021」（避免误伤本身就是年份的片名如「2012」「1917」）
        trailingYearRegex.matchEntire(item.name.trim())?.let { mr ->
            if (normalizeRaw(mr.groupValues[1]).isNotEmpty()) {
                mr.groupValues[2].toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun extractMediaKind(
        item: SearchResultItem,
        movieHintFromRemarks: Boolean,
        episodicFromRemarks: Boolean,
    ): MediaKind {
        val type = item.typeName?.trim().orEmpty()
        val name = item.name.trim()
        val bracketText = bracketSegmentRegex.findAll(name).joinToString(" ") { it.groupValues[1] }

        if (commentaryTagRegex.containsMatchIn(type) || commentaryTagRegex.containsMatchIn(name)) {
            return MediaKind.COMMENTARY
        }
        if (shortDramaTagRegex.containsMatchIn(type) || shortDramaTagRegex.containsMatchIn(name)) {
            return MediaKind.SHORT_DRAMA
        }
        if (documentaryTagRegex.containsMatchIn(type) || documentaryTagRegex.containsMatchIn(bracketText)) {
            return MediaKind.DOCUMENTARY
        }
        if (varietyTagRegex.containsMatchIn(type) ||
            varietyTagRegex.containsMatchIn(bracketText) ||
            (type.isBlank() && !item.remarks.isNullOrBlank() && varietyRemarksRegex.containsMatchIn(item.remarks))
        ) {
            return MediaKind.VARIETY
        }
        if (animatedMovieTagRegex.containsMatchIn(type) || animatedMovieTagRegex.containsMatchIn(name)) {
            return MediaKind.ANIMATED_MOVIE
        }
        if (animeTagRegex.containsMatchIn(type) || animeTagRegex.containsMatchIn(bracketText)) {
            // 部分采集站把动画电影放在「欧美动漫/国产动漫」下但备注为 HD中字/正片，按动画电影归类便于与「动画片」聚合
            return if (movieHintFromRemarks && !episodicFromRemarks) MediaKind.ANIMATED_MOVIE else MediaKind.ANIME
        }
        if (tvTagRegex.containsMatchIn(type) || type.endsWith("剧") || tvTagRegex.containsMatchIn(bracketText)) {
            return MediaKind.TV
        }
        if (movieTagRegex.containsMatchIn(type) || type.endsWith("片") || movieTagRegex.containsMatchIn(bracketText)) {
            return MediaKind.MOVIE
        }
        return MediaKind.UNKNOWN
    }

    private fun extractRegions(item: SearchResultItem): Set<WorkRegion> {
        val bracketText = bracketSegmentRegex.findAll(item.name).joinToString(" ") { it.groupValues[1] }
        val combined = listOfNotNull(item.typeName, item.area, bracketText)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (combined.isBlank()) return emptySet()

        val set = LinkedHashSet<WorkRegion>()
        if (regionZhRegex.containsMatchIn(combined)) set.add(WorkRegion.ZH)
        if (regionWestRegex.containsMatchIn(combined)) set.add(WorkRegion.WEST)
        if (regionJpKrRegex.containsMatchIn(combined)) {
            set.add(WorkRegion.JP)
            set.add(WorkRegion.KR)
        }
        if (regionKrRegex.containsMatchIn(combined)) set.add(WorkRegion.KR)
        if (regionJpRegex.containsMatchIn(combined)) set.add(WorkRegion.JP)
        if (regionThaiRegex.containsMatchIn(combined)) set.add(WorkRegion.THAI)
        return set
    }

    private fun extractEpisodeCount(remarks: String): Int? {
        if (remarks.isBlank()) return null
        episodeRangeCountRegex.find(remarks)?.groupValues?.get(1)?.toIntOrNull()?.let { n ->
            if (n in 1..1900) return n
        }
        val m = episodeCountRegex.find(remarks) ?: return null
        val n = (1..3).firstNotNullOfOrNull { idx -> m.groupValues[idx].takeIf { it.isNotEmpty() }?.toIntOrNull() }
        return n?.takeIf { it in 1..1900 }
    }

    private fun buildSignature(item: SearchResultItem): WorkSignature {
        val remarks = item.remarks?.trim().orEmpty()
        val epCount = extractEpisodeCount(remarks)
        val episodic = remarks.isNotEmpty() && episodicRemarksRegex.containsMatchIn(remarks)
        val movieHint = !episodic && remarks.isNotEmpty() && movieRemarksRegex.containsMatchIn(remarks)
        return WorkSignature(
            normTitle = normalizeTitle(item.name),
            year = extractYear(item),
            kind = extractMediaKind(item, movieHintFromRemarks = movieHint, episodicFromRemarks = episodic),
            episodicFromRemarks = episodic,
            movieHintFromRemarks = movieHint,
            episodeCount = epCount,
            regions = extractRegions(item),
        )
    }

    private fun areSignaturesCompatible(a: WorkSignature, b: WorkSignature): Boolean {
        if (a.normTitle != b.normTitle) return false

        // 1. 年份冲突检测（允许 ±1 年的制片/上映年份偏差，差 >= 2 年视为同名不同片）
        if (a.year != null && b.year != null && abs(a.year - b.year) > 1) {
            return false
        }

        // 2. 影视类型与分集/电影特征冲突检测
        if (!areKindsCompatible(a, b)) {
            return false
        }

        // 3. 地区冲突检测（如 国产剧《三体》vs 欧美剧《三体》、韩剧 vs 日剧；合拍片多地区取交集）
        if (a.regions.isNotEmpty() && b.regions.isNotEmpty() && (a.regions intersect b.regions).isEmpty()) {
            return false
        }

        // 4. 集数悬殊冲突检测（如 206 集长篇动漫 vs 11/21/30 集同名短剧或真人剧）
        if (a.episodeCount != null && b.episodeCount != null) {
            val hi = maxOf(a.episodeCount, b.episodeCount)
            val lo = minOf(a.episodeCount, b.episodeCount)
            if (hi >= 60 && lo <= hi / 3) {
                return false
            }
        }

        return true
    }

    private fun areKindsCompatible(a: WorkSignature, b: WorkSignature): Boolean {
        val ka = a.kind
        val kb = b.kind
        if (ka == MediaKind.COMMENTARY || kb == MediaKind.COMMENTARY) {
            return ka == kb
        }
        if (ka != MediaKind.UNKNOWN && kb != MediaKind.UNKNOWN) {
            if (ka == kb) return true
            val animMoviePair = (ka == MediaKind.ANIMATED_MOVIE && (kb == MediaKind.MOVIE || (kb == MediaKind.ANIME && !b.episodicFromRemarks))) ||
                (kb == MediaKind.ANIMATED_MOVIE && (ka == MediaKind.MOVIE || (ka == MediaKind.ANIME && !a.episodicFromRemarks)))
            return animMoviePair
        }
        // 其中一方或双方类型未知时，用 remarks 中的多集连载 / 单部电影强信号做兜底判冲突
        val known = if (ka != MediaKind.UNKNOWN) ka else kb
        val other = if (ka != MediaKind.UNKNOWN) b else a
        return when (known) {
            MediaKind.MOVIE -> !other.episodicFromRemarks
            MediaKind.TV, MediaKind.SHORT_DRAMA, MediaKind.VARIETY -> !other.movieHintFromRemarks
            MediaKind.UNKNOWN -> !(a.episodicFromRemarks && b.movieHintFromRemarks) &&
                !(b.episodicFromRemarks && a.movieHintFromRemarks)
            else -> true
        }
    }

    /** 将同一标准化片名下的候选条目按作品身份（年份/类型/地区）拆分为独立作品簇；同一源的不同 vodId 绝不互相吞并 */
    private fun clusterSameTitleItems(items: List<SearchResultItem>): List<WorkCluster> {
        if (items.isEmpty()) return emptyList()
        val withSigs = items.map { it to buildSignature(it) }
        val (identified, bare) = withSigs.partition { it.second.hasIdentity }

        val clusters = mutableListOf<WorkCluster>()
        // Pass 1：信息更完整的条目优先建簇；同源不同 vodId 视为该站独立片目，不合入同一簇
        for ((item, sig) in identified.sortedByDescending { it.second.richness }) {
            val scored = clusters.mapNotNull { cluster ->
                if (cluster.hasSource(item.sourceKey)) return@mapNotNull null
                cluster.matchScore(sig)?.let { sc -> cluster to sc }
            }
            if (scored.isEmpty()) {
                clusters.add(WorkCluster(item, sig))
            } else if (scored.size == 1) {
                scored.first().first.add(item, sig)
            } else {
                val bestScore = scored.maxOf { it.second }
                val topMatches = scored.filter { it.second == bestScore }
                if (topMatches.size == 1 && bestScore > 0) {
                    topMatches.first().first.add(item, sig)
                } else {
                    // 同时兼容多个不同作品且无法唯一区分（例如无年份的同类同名片），独立成簇避免张冠李戴
                    clusters.add(WorkCluster(item, sig))
                }
            }
        }

        // Pass 2：完全缺少元数据的条目（如部分无年份/无分类的 TVBox 爬虫结果）
        if (bare.isNotEmpty()) {
            if (clusters.size == 1) {
                // 仅当该片名下存在唯一作品且该源尚未出现在该簇中时，才安全归入跨源聚合
                val onlyCluster = clusters.first()
                for ((item, sig) in bare) {
                    if (!onlyCluster.hasSource(item.sourceKey)) {
                        onlyCluster.add(item, sig)
                    } else {
                        clusters.add(WorkCluster(item, sig))
                    }
                }
            } else {
                // 该片名下已存在多部同名不同片（或全无元数据），同源不同 vodId 保持独立展示，绝不互相吞并
                val bareClusters = mutableListOf<WorkCluster>()
                for ((item, sig) in bare) {
                    val target = bareClusters.firstOrNull { !it.hasSource(item.sourceKey) }
                    if (target != null) {
                        target.add(item, sig)
                    } else {
                        bareClusters.add(WorkCluster(item, sig))
                    }
                }
                clusters.addAll(bareClusters)
            }
        }

        return clusters
    }

    /** 判断条目是否携带除片名外的作品识别信息（年份/分类/地区/备注特征） */
    fun hasWorkIdentity(item: SearchResultItem): Boolean = buildSignature(item).hasIdentity

    /** 用详情接口返回的真实元数据补全搜索条目，供精准换源过滤与后台补源使用 */
    fun enrichWithDetail(item: SearchResultItem, detail: VideoDetail): SearchResultItem {
        val info = detail.videoInfo
        val eps = detail.normalizedEpisodes()
        var mergedRemarks = item.remarks?.takeIf { it.isNotBlank() } ?: info.remarks?.takeIf { it.isNotBlank() }
        val mergedType = item.typeName?.takeIf { it.isNotBlank() } ?: info.typeName?.takeIf { it.isNotBlank() }
        if (mergedType.isNullOrBlank()) {
            if (eps.size >= 6 && (mergedRemarks.isNullOrBlank() || !episodicRemarksRegex.containsMatchIn(mergedRemarks))) {
                mergedRemarks = "全${eps.size}集"
            } else if (eps.size == 1) {
                val epName = eps.first().name?.trim().orEmpty()
                if (epName.isNotEmpty() && !singleEpisodeNumberRegex.matches(epName) && movieRemarksRegex.containsMatchIn(epName)) {
                    mergedRemarks = epName
                }
            }
        }
        val titleFromDetail = info.title?.trim().orEmpty()
        val yearFromDetailTitle = titleFromDetail.takeIf { it.isNotEmpty() }?.let { t ->
            extractYear(item.copy(name = t, year = null))?.toString()
        }
        val mergedYear = item.year?.takeIf { yearRegex.containsMatchIn(it) }
            ?: info.year?.takeIf { yearRegex.containsMatchIn(it) }
            ?: yearFromDetailTitle
            ?: item.year
        val mergedName = when {
            item.name.isBlank() -> titleFromDetail
            titleFromDetail.isNotBlank() &&
                normalizeTitle(titleFromDetail) == normalizeTitle(item.name) &&
                titleFromDetail.length > item.name.length -> titleFromDetail
            else -> item.name
        }
        return item.copy(
            name = mergedName,
            year = mergedYear,
            typeName = mergedType,
            area = item.area?.takeIf { it.isNotBlank() } ?: info.area?.takeIf { it.isNotBlank() },
            remarks = mergedRemarks,
        )
    }

    /** 判断两条搜索结果是否属于同一部作品（片名一致且年份/类型/地区无冲突） */
    fun isSameWork(a: SearchResultItem, b: SearchResultItem): Boolean {
        return areSignaturesCompatible(buildSignature(a), buildSignature(b))
    }

    /** 详情加载完成后，剔除与当前影片真实年份/类型/地区冲突的异片片源（始终保留当前片源本身） */
    fun filterCompatibleVariants(
        anchor: SearchResultItem,
        variants: List<SearchResultItem>,
    ): List<SearchResultItem> {
        if (variants.size <= 1) return variants
        val anchorSig = buildSignature(anchor)
        if (!anchorSig.hasIdentity) return variants
        return variants.filter { v ->
            (v.sourceKey == anchor.sourceKey && v.vodId == anchor.vodId) ||
                areSignaturesCompatible(anchorSig, buildSignature(v))
        }.ifEmpty { listOf(anchor) }
    }

    private fun parseSeasonSuffix(
        title: String,
        allowAnnotations: Boolean = false,
        bareNeedsSpace: Boolean = true,
    ): SeasonInfo? {
        val trimmed = title.trim()
        val expMatch = (if (allowAnnotations) explicitSeasonAllowAnnot else explicitSeasonStrict).matchEntire(trimmed)
        val bareMatch = if (expMatch == null) {
            (if (bareNeedsSpace) bareSeasonWithSpace else bareSeasonNoSpace).matchEntire(trimmed)
        } else null
        val match = expMatch ?: bareMatch ?: return null
        val base = match.groupValues[1]
        if (normalizeRaw(base).isEmpty()) return null
        val rawNum = match.groupValues[2]
        val season = parseChineseOrArabicInt(rawNum) ?: return null
        return SeasonInfo(base = base, season = season, explicit = expMatch != null)
    }

    private fun parseChineseOrArabicInt(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val digits = "零一二三四五六七八九"
        val ch = raw.replace('两', '二')
        if (ch.length == 1) {
            val idx = digits.indexOf(ch[0])
            return if (idx > 0) idx else null
        }
        if (ch.contains('十')) {
            val parts = ch.split('十', limit = 2)
            val tens = if (parts[0].isEmpty()) 1 else digits.indexOf(parts[0][0])
            val units = if (parts[1].isEmpty()) 0 else digits.indexOf(parts[1][0])
            if (tens > 0 && units >= 0) return tens * 10 + units
        }
        return null
    }

    private fun includesKeyword(title: String, keyword: String): Boolean {
        if (title.isEmpty() || keyword.isEmpty()) return false
        val kwStartsDigit = keyword.first().isDigit()
        val kwEndsDigit = keyword.last().isDigit()
        var idx = title.indexOf(keyword)
        while (idx >= 0) {
            val beforeDigit = idx > 0 && title[idx - 1].isDigit()
            val afterPos = idx + keyword.length
            val afterDigit = afterPos < title.length && title[afterPos].isDigit()
            if ((!kwStartsDigit || !beforeDigit) && (!kwEndsDigit || !afterDigit)) {
                return true
            }
            idx = title.indexOf(keyword, idx + 1)
        }
        return false
    }

    private fun prepareQuery(wd: String): PreparedQuery? {
        val norm = normalizeRaw(wd)
        if (norm.isEmpty()) return null
        val tokens = wd.trim().split(Regex("\\s+")).map { normalizeRaw(it) }.filter { it.isNotEmpty() }
        return PreparedQuery(
            normalized = norm,
            season = parseSeasonSuffix(wd, allowAnnotations = false, bareNeedsSpace = false),
            tokens = tokens,
        )
    }

    private fun matchesPrepared(nName: String, query: PreparedQuery): Boolean {
        if (includesKeyword(nName, query.normalized)) return true
        return query.tokens.size > 1 && query.tokens.all { token -> includesKeyword(nName, token) }
    }

    private fun isRelevantPrepared(name: String, query: PreparedQuery): Boolean {
        val nName = normalizeRaw(name)
        if (nName.isEmpty()) return false
        val titleSeason = parseSeasonSuffix(name, allowAnnotations = true, bareNeedsSpace = true)
        if (query.season != null && titleSeason != null) {
            if (query.season.season != titleSeason.season) return false
            if (query.season.explicit || titleSeason.explicit) {
                val baseQuery = prepareQuery(query.season.base)
                if (baseQuery != null) return matchesPrepared(normalizeRaw(titleSeason.base), baseQuery)
            }
        }
        return matchesPrepared(nName, query)
    }

    /** 过滤与关键词不相关的脏结果（苹果 CMS 无结果时返回最新目录的常见坑） */
    fun filterRelevant(items: List<SearchResultItem>, keyword: String): List<SearchResultItem> {
        val query = prepareQuery(keyword) ?: return items
        return items.filter { isRelevantPrepared(it.name, query) }
    }

    /** 将搜索结果按标准化片名 + 作品身份（年份/类型/地区）分组，并按关键词相关度 + 源数量排序 */
    fun aggregate(items: List<SearchResultItem>, keyword: String = ""): List<VodGroup> {
        if (items.isEmpty()) return emptyList()
        val titleBuckets = LinkedHashMap<String, MutableList<SearchResultItem>>()
        for (item in items) {
            val key = normalizeTitle(item.name)
            val list = titleBuckets.getOrPut(key) { mutableListOf() }
            if (list.none { it.sourceKey == item.sourceKey && it.vodId == item.vodId }) {
                list.add(item)
            }
        }

        val groups = mutableListOf<VodGroup>()
        for ((normTitle, sameTitleItems) in titleBuckets) {
            val clusters = clusterSameTitleItems(sameTitleItems)
            clusters.forEachIndexed { idx, cluster ->
                val variants = cluster.items.toList()
                val primary = variants.maxByOrNull { scoreItem(it) } ?: variants.first()
                val groupKey = if (clusters.size == 1) {
                    normTitle
                } else {
                    "$normTitle|${cluster.anchorKind.name}|${cluster.anchorYear ?: 0}|${primary.sourceKey}_${primary.vodId}|$idx"
                }
                groups.add(
                    VodGroup(
                        groupKey = groupKey,
                        primary = primary,
                        variants = variants,
                    )
                )
            }
        }

        val normKw = normalizeTitle(keyword)
        if (normKw.isEmpty()) return groups
        return groups.sortedWith(
            compareBy<VodGroup>(
                { relevanceRank(normalizeTitle(it.primary.name), it.primary.name, normKw) },
                { -it.sourceCount },
                { -(extractYear(it.primary) ?: 0) },
            )
        )
    }

    private fun relevanceRank(normTitle: String, rawName: String, normKw: String): Int {
        val rawNorm = normalizeRaw(rawName)
        return when {
            rawNorm == normKw || normTitle == normKw -> 0 // 完全精准匹配
            rawNorm.startsWith(normKw) || normTitle.startsWith(normKw) -> 1 // 前缀匹配
            else -> 2 // 子串匹配
        }
    }

    /**
     * 为指定影片找到全部「同一作品」的不同源候选列表（供详情页换源使用）：
     * 复用与 [aggregate] 完全一致的作品身份聚类规则，确保同名不同片绝不混入。
     */
    fun findAlternatives(
        target: SearchResultItem,
        allResults: List<SearchResultItem>,
    ): List<SearchResultItem> {
        val norm = normalizeTitle(target.name)
        val sameTitle = allResults.filter { normalizeTitle(it.name) == norm }
        val pool = if (sameTitle.any { it.sourceKey == target.sourceKey && it.vodId == target.vodId }) {
            sameTitle
        } else {
            listOf(target) + sameTitle
        }.distinctBy { "${it.sourceKey}_${it.vodId}" }

        val clusters = clusterSameTitleItems(pool)
        val matchedCluster = clusters.firstOrNull { it.contains(target) }
            ?: return listOf(target)
        return matchedCluster.items.distinctBy { "${it.sourceKey}_${it.vodId}" }
    }

    private fun scoreItem(item: SearchResultItem): Int {
        var score = 0
        if (!item.pic.isNullOrBlank()) score += 4
        if (!item.remarks.isNullOrBlank()) score += 2
        if (!item.year.isNullOrBlank()) score += 1
        if (!item.typeName.isNullOrBlank()) score += 1
        if (!item.name.contains("解说")) score += 3
        return score
    }
}
