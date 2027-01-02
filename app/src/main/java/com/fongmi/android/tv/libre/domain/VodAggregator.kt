package com.fongmi.android.tv.libre.domain

import com.fongmi.android.tv.libre.data.model.SearchResultItem
import com.fongmi.android.tv.libre.data.model.VideoDetail
import com.fongmi.android.tv.libre.data.model.VodGroup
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

    /** 无锁 O(1) 繁转简查表（基于 OpenCC TSCharacters 3155 字标准单字表，绝无 ICU 全局锁竞争与主线程 ANR 风险） */
    private const val CJK_TABLE_BASE = 0x3400
    private const val CJK_TABLE_END = 0xA000
    private const val TRAD_CHARS = "㑯㑳㑶㓨㘚㜄㜏㠏㥮㩜㩳㩵䁻䃮䊷䋙䋚䋹䋻䍦䎱䙡䜀䝼䥇䥑䥱䦛䦟䯀䰾䱷䱽䲁䲘䴉丟並乾亂亙亞佇佈佔併來侖侶侷俁係俔俠俥俬倀倆倈倉個們倖倫倲偉偑側偵偽傌傑傖傘備傢傭傯傳傴債傷傾僂僅僉僑僕僞僥僨僱價儀儁儂億儈儉儎儐儔儕儘償優儲儷儸儺儻儼兇兌兒兗內兩冊冑冪凈凍凜凱別刪剄則剋剎剗剛剝剮剴創剷劃劄劇劉劊劌劍劏劑劚勁動務勛勝勞勢勩勱勳勵勸勻匭匯匱區協卹卻卽厙厠厤厭厲厴參叄叢吒吳吶呂咼員唄唸問啓啞啟啢喎喚喪喫喬單喲嗆嗇嗊嗎嗚嗩嗶嘆嘍嘓嘔嘖嘗嘜嘩嘮嘯嘰嘵嘸嘽噁噓噚噝噠噥噦噯噲噴噸噹嚀嚇嚌嚐嚕嚙嚥嚦嚨嚮嚲嚳嚴嚶囀囁囂囅囈囉囌囑囪圇國圍園圓圖團垻埡埰執堅堊堖堝堯報場塊塋塏塒塗塚塢塤塵塹墊墜墮墰墳墶墻墾壇壋壎壓壘壙壚壜壞壟壠壢壩壪壯壺壼壽夠夢夥夾奐奧奩奪奬奮奼妝姍姦娛婁婦婭媧媯媰媼媽嫋嫗嫵嫺嫻嫿嬀嬃嬈嬋嬌嬙嬡嬤嬪嬰嬸孃孋孌孫學孿宮寀寢實寧審寫寬寵寶將專尋對導尷屆屍屓屜屢層屨屬岡峯峴島峽崍崑崗崙崢崬嵐嵗嵾嶁嶄嶇嶔嶗嶠嶢嶧嶨嶮嶸嶺嶼嶽巋巒巔巖巰巹帥師帳帶幀幃幓幗幘幟幣幫幬幷幹幾庫廁廂廄廈廎廕廚廝廟廠廡廢廣廩廬廳弒弔弳張強彆彈彌彎彔彙彠彥彫彲彿後徑從徠復徵徹恆恥悅悞悵悶悽惡惱惲惻愛愜愨愴愷愾慄態慍慘慚慟慣慤慪慫慮慳慶慺慼慾憂憊憐憑憒憖憚憤憫憮憲憶懇應懌懍懞懟懣懤懨懲懶懷懸懺懼懾戀戇戔戧戩戰戱戲戶扞拋拚挩挱挾捨捫捱捲掃掄掆掗掙掛採揀揚換揮揯損搖搗搧搵搶摑摜摟摯摳摶摺摻撈撏撐撓撝撟撣撥撫撲撳撻撾撿擁擄擇擊擋擓擔據擠擡擣擬擯擰擱擲擴擷擺擻擼擽擾攄攆攏攔攖攙攛攜攝攢攣攤攪攬敎敓敗敘敵數斂斃斆斕斬斷於旂旣昇時晉晝暈暉暘暢暫曄曆曇曉曏曖曠曨曬書會朧朮東枴柵柺査桿梔梘條梟梲棄棊棖棗棟棡棧棲棶椏椲楊楓楨業極榘榦榪榮榲榿構槍槓槤槧槨槮槳槶槼樁樂樅樑樓標樞樢樣樧樫樳樸樹樺樿橈橋機橢橫檁檉檔檜檟檢檣檮檯檳檸檻櫃櫓櫚櫛櫝櫞櫟櫥櫧櫨櫪櫫櫬櫱櫳櫸櫻欄欅權欏欒欖欞欽歎歐歟歡歲歷歸歿殘殞殤殨殫殭殮殯殰殲殺殻殼毀毆毿氂氈氌氣氫氬氳氾汎汙決沒沖況泝洩洶浹涇涗涼淒淚淥淨淩淪淵淶淺渙減渢渦測渾湊湞湧湯溈準溝溫溮溳溼滄滅滌滎滙滬滯滲滷滸滻滾滿漁漊漚漢漣漬漲漵漸漿潁潑潔潙潚潛潤潯潰潷潿澀澆澇澐澗澠澤澦澩澮澱澾濁濃濄濕濘濚濛濜濟濤濧濫濰濱濺濼濾瀂瀅瀆瀇瀉瀋瀏瀕瀘瀝瀟瀠瀦瀧瀨瀰瀲瀾灃灄灑灕灘灝灡灣灤灧灩災為烏烴無煉煒煙煢煥煩煬煱熅熒熗熱熲熾燁燈燉燒燙燜營燦燬燭燴燶燻燼燾爍爐爛爭爲爺爾牀牆牘牴牽犖犛犢犧狀狹狽猙猶猻獁獃獄獅獎獨獪獫獮獰獱獲獵獷獸獺獻獼玀現琱琺琿瑋瑒瑣瑤瑩瑪瑲璉璡璣璦璫璯環璵璸璽璿瓊瓏瓔瓚甌甕產産畝畢畫異畵當疇疊痙痠痾瘂瘋瘍瘓瘞瘡瘧瘮瘲瘺瘻療癆癇癉癒癘癟癡癢癤癥癧癩癬癭癮癰癱癲發皁皚皰皸皺盃盜盞盡監盤盧盪眞眥眾睏睜睞瞘瞜瞞瞶瞼矇矓矚矯硃硜硤硨硯碕碩碭碸確碼碽磑磚磠磣磧磯磽磾礄礎礙礦礪礫礬礱祕祿禍禎禕禡禦禪禮禰禱禿秈稅稈稏稜稟種稱穀穇穌積穎穠穡穢穩穫穭窩窪窮窯窵窶窺竄竅竇竈竊竪競筆筍筧筴箇箋箏箚節範築篋篔篠篤篩篳簀簍簑簞簡簣簫簹簽簾籃籌籔籙籛籜籟籠籤籩籪籬籮籲粵糉糝糞糧糰糲糴糶糹糾紀紂約紅紆紇紈紉紋納紐紓純紕紖紗紘紙級紛紜紝紡紬紮細紱紲紳紵紹紺紼紿絀終絃組絅絆絎結絕絛絝絞絡絢給絨絰統絲絳絶絹綁綃綆綈綉綌綏綐綑經綜綞綠綢綣綫綬維綯綰綱網綳綴綵綸綹綺綻綽綾綿緄緇緊緋緑緒緓緔緗緘緙線緝緞締緡緣緦編緩緬緯緱緲練緶緹緻緼縈縉縊縋縐縑縕縗縛縝縞縟縣縧縫縭縮縱縲縳縴縵縶縷縹總績繃繅繆繒織繕繚繞繡繢繩繪繫繭繮繯繰繳繸繹繼繽繾繿纇纈纊續纍纏纓纔纖纘纜缽罃罈罌罎罰罵罷羅羆羈羋羣羥羨義羶習翫翬翹翽耬耮聖聞聯聰聲聳聵聶職聹聽聾肅脅脈脛脣脩脫脹腎腖腡腦腫腳腸膃膕膚膞膠膩膽膾膿臉臍臏臘臚臟臠臢臥臨臺與興舉舊舖舘艙艤艦艫艱艷芻苧茲荊莊莖莢莧華菴菸萇萊萬萴萵葉葒葤葦葯葷蒐蒓蒔蒕蒞蒼蓀蓆蓋蓮蓯蓴蓽蔔蔘蔞蔣蔥蔦蔭蕁蕆蕎蕒蕓蕕蕘蕢蕩蕪蕭蕷薀薈薊薌薑薔薘薟薦薩薴薵薹薺藍藎藝藥藪藭藴藶藹藺蘀蘄蘆蘇蘊蘋蘚蘞蘢蘭蘺蘿虆處虛虜號虧虯蛺蛻蜆蝕蝟蝦蝨蝸螄螞螢螮螻螿蟄蟈蟎蟣蟬蟯蟲蟶蟻蠁蠅蠆蠍蠐蠑蠔蠟蠣蠨蠱蠶蠻衆衊術衕衚衛衝袞袷裊裏補裝裡製複褌褘褲褳褸褻襇襉襏襖襝襠襤襪襬襯襲襴覈見覎規覓視覘覡覥覦親覬覯覲覷覺覽覿觀觴觶觸訁訂訃計訊訌討訐訒訓訕訖託記訛訝訟訢訣訥訩訪設許訴訶診註証詁詆詎詐詒詔評詖詗詘詛詞詠詡詢詣試詩詫詬詭詮詰話該詳詵詼詿誄誅誆誇誌認誑誒誕誘誚語誠誡誣誤誥誦誨說説誰課誶誹誼誾調諂諄談諉請諍諏諑諒論諗諛諜諝諞諡諢諤諦諧諫諭諮諱諳諶諷諸諺諼諾謀謁謂謄謅謊謎謐謔謖謗謙謚講謝謠謡謨謫謬謭謳謹謾譁證譎譏譖識譙譚譜譟譫譭譯議譴護譸譽譾讀讅變讋讌讎讒讓讕讖讚讜讞谿豈豎豐豔豬豶貍貓貙貝貞貟負財貢貧貨販貪貫責貯貰貲貳貴貶買貸貺費貼貽貿賀賁賂賃賄賅資賈賊賑賒賓賕賙賚賜賞賠賡賢賣賤賦賧質賫賬賭賰賴賵賺賻購賽賾贄贅贇贈贊贋贍贏贐贓贔贖贗贛贜赬趕趙趨趲跡踐踰踴蹌蹕蹟蹠蹣蹤蹺躂躉躊躋躍躎躑躒躓躕躚躡躥躦躪軀車軋軌軍軑軒軔軛軟軤軫軲軸軹軺軻軼軾較輅輇輈載輊輒輓輔輕輛輜輝輞輟輥輦輩輪輬輯輳輸輻輼輾輿轀轂轄轅轆轉轍轎轔轟轡轢轤辦辭辮辯農迴逕這連週進遊運過達違遙遜遞遠遡適遲遶遷選遺遼邁還邇邊邏邐郟郵鄆鄉鄒鄔鄖鄧鄭鄰鄲鄴鄶鄺酇酈醃醖醜醞醟醣醫醬醱釀釁釃釅釋釐釒釓釔釕釗釘釙針釣釤釦釧釩釵釷釹釺釾鈀鈁鈃鈄鈅鈈鈉鈍鈎鈐鈑鈒鈔鈕鈞鈡鈣鈥鈦鈧鈮鈰鈳鈴鈷鈸鈹鈺鈽鈾鈿鉀鉅鉆鉈鉉鉋鉍鉑鉕鉗鉚鉛鉞鉢鉤鉦鉬鉭鉳鉶鉸鉺鉻鉿銀銃銅銍銑銓銖銘銚銛銜銠銣銥銦銨銩銪銫銬銱銳銷銹銻銼鋁鋃鋅鋇鋌鋏鋒鋙鋝鋟鋣鋤鋥鋦鋨鋩鋪鋭鋮鋯鋰鋱鋶鋸鋼錁錄錆錇錈錏錐錒錕錘錙錚錛錟錠錡錢錦錨錩錫錮錯録錳錶錸錼鍀鍁鍃鍅鍆鍇鍈鍊鍋鍍鍔鍘鍚鍛鍠鍤鍥鍩鍬鍰鍵鍶鍺鍼鍾鎂鎄鎇鎊鎌鎔鎖鎘鎚鎛鎡鎢鎣鎦鎧鎩鎪鎬鎭鎮鎰鎲鎳鎵鎶鎸鎿鏃鏇鏈鏌鏍鏐鏑鏗鏘鏜鏝鏞鏟鏡鏢鏤鏨鏰鏵鏷鏹鏺鏽鐃鐋鐐鐒鐓鐔鐘鐙鐝鐠鐥鐦鐧鐨鐫鐮鐯鐲鐳鐵鐶鐸鐺鐿鑄鑊鑌鑑鑒鑔鑕鑞鑠鑣鑥鑭鑰鑱鑲鑷鑹鑼鑽鑾鑿钁钂長門閂閃閆閈閉開閌閎閏閑閒間閔閘閡閣閤閥閨閩閫閬閭閱閲閶閹閻閼閽閾閿闃闆闇闈闊闋闌闍闐闒闓闔闕闖關闞闠闡闢闤闥陘陝陞陣陰陳陸陽隉隊階隕際隨險隯隱隴隸隻雋雖雙雛雜雞離難雲電霑霢霧霽靂靄靆靈靉靚靜靝靦靨鞏鞝鞦鞽韁韃韆韉韋韌韍韓韙韜韝韞韻響頁頂頃項順頇須頊頌頎頏預頑頒頓頗領頜頡頤頦頭頮頰頲頴頷頸頹頻頽顆題額顎顏顒顓顔願顙顛類顢顥顧顫顬顯顰顱顳顴風颭颮颯颱颳颶颸颺颻颼飀飄飆飈飛飠飢飣飥飩飪飫飭飯飱飲飴飼飽飾飿餃餄餅餈餉養餌餎餏餑餒餓餕餖餘餚餛餜餞餡館餬餱餳餵餶餷餺餼餾餿饁饃饅饈饉饊饋饌饑饒饗饜饞饢馬馭馮馱馳馴馹駁駐駑駒駔駕駘駙駛駝駟駡駢駭駰駱駸駿騁騂騅騌騍騎騏騖騙騤騧騫騭騮騰騶騷騸騾驀驁驂驃驄驅驊驌驍驏驕驗驚驛驟驢驤驥驦驪驫骯髏髒體髕髖髮鬆鬍鬚鬢鬥鬧鬨鬩鬮鬱鬹魎魘魚魛魢魨魯魴魷魺鮁鮃鮊鮋鮍鮎鮐鮑鮒鮓鮚鮜鮝鮞鮣鮦鮪鮫鮭鮮鮳鮶鮺鯀鯁鯇鯉鯊鯒鯔鯕鯖鯗鯛鯝鯡鯢鯤鯧鯨鯪鯫鯰鯴鯷鯽鯿鰁鰂鰃鰆鰈鰉鰌鰍鰏鰐鰒鰓鰛鰜鰟鰠鰣鰥鰧鰨鰩鰭鰮鰱鰲鰳鰵鰷鰹鰺鰻鰼鰾鱂鱅鱈鱉鱒鱔鱖鱗鱘鱝鱟鱠鱣鱤鱧鱨鱭鱯鱷鱸鱺鳥鳧鳩鳬鳲鳳鳴鳶鳾鴆鴇鴉鴒鴕鴛鴝鴞鴟鴣鴦鴨鴯鴰鴴鴷鴻鴿鵁鵂鵃鵐鵑鵒鵓鵜鵝鵠鵡鵪鵬鵮鵯鵰鵲鵷鵾鶄鶇鶉鶊鶓鶖鶘鶚鶡鶥鶩鶪鶬鶯鶲鶴鶹鶺鶻鶼鶿鷀鷁鷂鷄鷉鷊鷓鷖鷗鷙鷚鷥鷦鷫鷯鷲鷳鷴鷸鷹鷺鷽鸂鸇鸊鸌鸏鸕鸘鸚鸛鸝鸞鹵鹹鹺鹼鹽麗麥麩麪麫麯麴麵麼麽黃黌點黨黲黴黶黷黽黿鼂鼉鼕鼴齊齋齎齏齒齔齕齗齙齜齟齠齡齣齦齧齪齬齲齶齷龍龎龐龑龔龕龜鿁鿓"
    private const val SIMP_CHARS = "㑔㑇㐹刾㘎㚯㛣㟆㤘㨫㧐擜䀥鿎䌶䌺䌻䌿䌾䍠䎬䙌䜧䞍䦂鿏䥾䦶䦷䯅鲃䲣䲝鳚鳤鹮丢并干乱亘亚伫布占并来仑侣局俣系伣侠伡私伥俩俫仓个们幸伦㑈伟㐽侧侦伪㐷杰伧伞备家佣偬传伛债伤倾偻仅佥侨仆伪侥偾雇价仪俊侬亿侩俭傤傧俦侪尽偿优储俪㑩傩傥俨凶兑儿兖内两册胄幂净冻凛凯别删刭则克刹刬刚剥剐剀创铲划札剧刘刽刿剑㓥剂㔉劲动务勋胜劳势勚劢勋励劝匀匦汇匮区协恤却即厍厕历厌厉厣参叁丛咤吴呐吕呙员呗念问启哑启唡㖞唤丧吃乔单哟呛啬唝吗呜唢哔叹喽啯呕啧尝唛哗唠啸叽哓呒啴恶嘘㖊咝哒哝哕嗳哙喷吨当咛吓哜尝噜啮咽呖咙向亸喾严嘤啭嗫嚣冁呓啰苏嘱囱囵国围园圆图团坝垭采执坚垩垴埚尧报场块茔垲埘涂冢坞埙尘堑垫坠堕坛坟垯墙垦坛垱埙压垒圹垆坛坏垄垅坜坝塆壮壶壸寿够梦伙夹奂奥奁夺奖奋姹妆姗奸娱娄妇娅娲妫㛀媪妈袅妪妩娴娴婳妫媭娆婵娇嫱嫒嬷嫔婴婶娘㛤娈孙学孪宫采寝实宁审写宽宠宝将专寻对导尴届尸屃屉屡层屦属冈峰岘岛峡崃昆岗仑峥岽岚岁㟥嵝崭岖嵚崂峤峣峄峃崄嵘岭屿岳岿峦巅岩巯卺帅师帐带帧帏㡎帼帻帜币帮帱并干几库厕厢厩厦庼荫厨厮庙厂庑废广廪庐厅弑吊弪张强别弹弥弯录汇彟彦雕彨佛后径从徕复征彻恒耻悦悮怅闷凄恶恼恽恻爱惬悫怆恺忾栗态愠惨惭恸惯悫怄怂虑悭庆㥪戚欲忧惫怜凭愦慭惮愤悯怃宪忆恳应怿懔蒙怼懑㤽恹惩懒怀悬忏惧慑恋戆戋戗戬战戯戏户捍抛拼捝挲挟舍扪挨卷扫抡㧏挜挣挂采拣扬换挥搄损摇捣扇揾抢掴掼搂挚抠抟折掺捞挦撑挠㧑挢掸拨抚扑揿挞挝捡拥掳择击挡㧟担据挤抬捣拟摈拧搁掷扩撷摆擞撸㧰扰摅撵拢拦撄搀撺携摄攒挛摊搅揽教敚败叙敌数敛毙敩斓斩断于旗既升时晋昼晕晖旸畅暂晔历昙晓向暧旷昽晒书会胧术东拐栅拐查杆栀枧条枭棁弃棋枨枣栋㭎栈栖梾桠㭏杨枫桢业极矩干杩荣榅桤构枪杠梿椠椁椮桨椢椝桩乐枞梁楼标枢㭤样榝㭴桪朴树桦椫桡桥机椭横檩柽档桧槚检樯梼台槟柠槛柜橹榈栉椟橼栎橱槠栌枥橥榇蘖栊榉樱栏榉权椤栾榄棂钦叹欧欤欢岁历归殁残殒殇㱮殚僵殓殡㱩歼杀壳壳毁殴毵牦毡氇气氢氩氲泛泛污决没冲况溯泄汹浃泾涚凉凄泪渌净凌沦渊涞浅涣减沨涡测浑凑浈涌汤沩准沟温浉涢湿沧灭涤荥汇沪滞渗卤浒浐滚满渔溇沤汉涟渍涨溆渐浆颍泼洁沩㴋潜润浔溃滗涠涩浇涝沄涧渑泽滪泶浍淀㳠浊浓㳡湿泞溁蒙浕济涛㳔滥潍滨溅泺滤澛滢渎㲿泻沈浏濒泸沥潇潆潴泷濑弥潋澜沣滠洒漓滩灏㳕湾滦滟滟灾为乌烃无炼炜烟茕焕烦炀㶽煴荧炝热颎炽烨灯炖烧烫焖营灿毁烛烩㶶熏烬焘烁炉烂争为爷尔床墙牍抵牵荦牦犊牺状狭狈狰犹狲犸呆狱狮奖独狯猃狝狞㺍获猎犷兽獭献猕猡现雕珐珲玮玚琐瑶莹玛玱琏琎玑瑷珰㻅环玙瑸玺璇琼珑璎瓒瓯瓮产产亩毕画异画当畴叠痉酸疴痖疯疡痪瘗疮疟瘆疭瘘瘘疗痨痫瘅愈疠瘪痴痒疖症疬癞癣瘿瘾痈瘫癫发皂皑疱皲皱杯盗盏尽监盘卢荡真眦众困睁睐眍䁖瞒瞆睑蒙眬瞩矫朱硁硖砗砚埼硕砀砜确码䂵硙砖硵碜碛矶硗䃅硚础碍矿砺砾矾砻秘禄祸祯祎祃御禅礼祢祷秃籼税秆䅉棱禀种称谷䅟稣积颖秾穑秽稳获穞窝洼穷窑窎窭窥窜窍窦灶窃竖竞笔笋笕䇲个笺筝札节范筑箧筼筿笃筛筚箦篓蓑箪简篑箫筜签帘篮筹䉤箓篯箨籁笼签笾簖篱箩吁粤粽糁粪粮团粝籴粜纟纠纪纣约红纡纥纨纫纹纳纽纾纯纰纼纱纮纸级纷纭纴纺䌷扎细绂绁绅纻绍绀绋绐绌终弦组䌹绊绗结绝绦绔绞络绚给绒绖统丝绛绝绢绑绡绠绨绣绤绥䌼捆经综缍绿绸绻线绶维绹绾纲网绷缀彩纶绺绮绽绰绫绵绲缁紧绯绿绪绬绱缃缄缂线缉缎缔缗缘缌编缓缅纬缑缈练缏缇致缊萦缙缢缒绉缣缊缞缚缜缟缛县绦缝缡缩纵缧䌸纤缦絷缕缥总绩绷缫缪缯织缮缭绕绣缋绳绘系茧缰缳缲缴䍁绎继缤缱䍀颣缬纩续累缠缨才纤缵缆钵䓨坛罂坛罚骂罢罗罴羁芈群羟羡义膻习玩翚翘翙耧耢圣闻联聪声耸聩聂职聍听聋肃胁脉胫唇修脱胀肾胨脶脑肿脚肠腽腘肤䏝胶腻胆脍脓脸脐膑腊胪脏脔臜卧临台与兴举旧铺馆舱舣舰舻艰艳刍苎兹荆庄茎荚苋华庵烟苌莱万荝莴叶荭荮苇药荤搜莼莳蒀莅苍荪席盖莲苁莼荜卜参蒌蒋葱茑荫荨蒇荞荬芸莸荛蒉荡芜萧蓣蕰荟蓟芗姜蔷荙莶荐萨苧䓓苔荠蓝荩艺药薮䓖蕴苈蔼蔺萚蕲芦苏蕴苹藓蔹茏兰蓠萝蔂处虚虏号亏虬蛱蜕蚬蚀猬虾虱蜗蛳蚂萤䗖蝼螀蛰蝈螨虮蝉蛲虫蛏蚁蚃蝇虿蝎蛴蝾蚝蜡蛎蟏蛊蚕蛮众蔑术同胡卫冲衮夹袅里补装里制复裈袆裤裢褛亵裥裥袯袄裣裆褴袜摆衬袭襕核见觃规觅视觇觋觍觎亲觊觏觐觑觉览觌观觞觯触讠订讣计讯讧讨讦讱训讪讫托记讹讶讼䜣诀讷讻访设许诉诃诊注证诂诋讵诈诒诏评诐诇诎诅词咏诩询诣试诗诧诟诡诠诘话该详诜诙诖诔诛诓夸志认诳诶诞诱诮语诚诫诬误诰诵诲说说谁课谇诽谊訚调谄谆谈诿请诤诹诼谅论谂谀谍谞谝谥诨谔谛谐谏谕咨讳谙谌讽诸谚谖诺谋谒谓誊诌谎谜谧谑谡谤谦谥讲谢谣谣谟谪谬谫讴谨谩哗证谲讥谮识谯谭谱噪谵毁译议谴护诪誉谫读谉变詟䜩雠谗让谰谶赞谠谳溪岂竖丰艳猪豮狸猫䝙贝贞贠负财贡贫货贩贪贯责贮贳赀贰贵贬买贷贶费贴贻贸贺贲赂赁贿赅资贾贼赈赊宾赇赒赉赐赏赔赓贤卖贱赋赕质赍账赌䞐赖赗赚赙购赛赜贽赘赟赠赞赝赡赢赆赃赑赎赝赣赃赪赶赵趋趱迹践逾踊跄跸迹跖蹒踪跷跶趸踌跻跃䟢踯跞踬蹰跹蹑蹿躜躏躯车轧轨军轪轩轫轭软轷轸轱轴轵轺轲轶轼较辂辁辀载轾辄挽辅轻辆辎辉辋辍辊辇辈轮辌辑辏输辐辒辗舆辒毂辖辕辘转辙轿辚轰辔轹轳办辞辫辩农回径这连周进游运过达违遥逊递远溯适迟绕迁选遗辽迈还迩边逻逦郏邮郓乡邹邬郧邓郑邻郸邺郐邝酂郦腌酝丑酝蒏糖医酱酦酿衅酾酽释厘钅钆钇钌钊钉钋针钓钐扣钏钒钗钍钕钎䥺钯钫钘钭钥钚钠钝钩钤钣钑钞钮钧钟钙钬钛钪铌铈钶铃钴钹铍钰钸铀钿钾巨钻铊铉铇铋铂钷钳铆铅钺钵钩钲钼钽锫铏铰铒铬铪银铳铜铚铣铨铢铭铫铦衔铑铷铱铟铵铥铕铯铐铞锐销锈锑锉铝锒锌钡铤铗锋铻锊锓铘锄锃锔锇铓铺锐铖锆锂铽锍锯钢锞录锖锫锩铔锥锕锟锤锱铮锛锬锭锜钱锦锚锠锡锢错录锰表铼镎锝锨锪钫钔锴锳炼锅镀锷铡钖锻锽锸锲锘锹锾键锶锗针钟镁锿镅镑镰镕锁镉锤镈镃钨蓥镏铠铩锼镐镇镇镒镋镍镓鿔镌镎镞旋链镆镙镠镝铿锵镗镘镛铲镜镖镂錾镚铧镤镪䥽锈铙铴镣铹镦镡钟镫镢镨䦅锎锏镄镌镰䦃镯镭铁镮铎铛镱铸镬镔鉴鉴镲锧镴铄镳镥镧钥镵镶镊镩锣钻銮凿镢镋长门闩闪闫闬闭开闶闳闰闲闲间闵闸阂阁合阀闺闽阃阆闾阅阅阊阉阎阏阍阈阌阒板暗闱阔阕阑阇阗阘闿阖阙闯关阚阓阐辟阛闼陉陕升阵阴陈陆阳陧队阶陨际随险陦隐陇隶只隽虽双雏杂鸡离难云电沾霡雾霁雳霭叇灵叆靓静靔腼靥巩绱秋鞒缰鞑千鞯韦韧韨韩韪韬鞲韫韵响页顶顷项顺顸须顼颂颀颃预顽颁顿颇领颌颉颐颏头颒颊颋颕颔颈颓频颓颗题额颚颜颙颛颜愿颡颠类颟颢顾颤颥显颦颅颞颧风飐飑飒台刮飓飔飏飖飕飗飘飙飚飞饣饥饤饦饨饪饫饬饭飧饮饴饲饱饰饳饺饸饼糍饷养饵饹饻饽馁饿馂饾余肴馄馃饯馅馆糊糇饧喂馉馇馎饩馏馊馌馍馒馐馑馓馈馔饥饶飨餍馋馕马驭冯驮驰驯驲驳驻驽驹驵驾骀驸驶驼驷骂骈骇骃骆骎骏骋骍骓骔骒骑骐骛骗骙䯄骞骘骝腾驺骚骟骡蓦骜骖骠骢驱骅骕骁骣骄验惊驿骤驴骧骥骦骊骉肮髅脏体髌髋发松胡须鬓斗闹哄阋阄郁鬶魉魇鱼鱽鱾鲀鲁鲂鱿鲄鲅鲆鲌鲉鲏鲇鲐鲍鲋鲊鲒鲘鲞鲕䲟鲖鲔鲛鲑鲜鲓鲪鲝鲧鲠鲩鲤鲨鲬鲻鲯鲭鲞鲷鲴鲱鲵鲲鲳鲸鲮鲰鲶鲺鳀鲫鳊鳈鲗鳂䲠鲽鳇䲡鳅鲾鳄鳆鳃鳁鳒鳑鳋鲥鳏䲢鳎鳐鳍鳁鲢鳌鳓鳘鲦鲣鲹鳗鳛鳔鳉鳙鳕鳖鳟鳝鳜鳞鲟鲼鲎鲙鳣鳡鳢鲿鲚鳠鳄鲈鲡鸟凫鸠凫鸤凤鸣鸢䴓鸩鸨鸦鸰鸵鸳鸲鸮鸱鸪鸯鸭鸸鸹鸻䴕鸿鸽䴔鸺鸼鹀鹃鹆鹁鹈鹅鹄鹉鹌鹏鹐鹎雕鹊鹓鹍䴖鸫鹑鹒鹋鹙鹕鹗鹖鹛鹜䴗鸧莺鹟鹤鹠鹡鹘鹣鹚鹚鹢鹞鸡䴘鹝鹧鹥鸥鸷鹨鸶鹪鹔鹩鹫鹇鹇鹬鹰鹭鸴㶉鹯䴙鹱鹲鸬鹴鹦鹳鹂鸾卤咸鹾碱盐丽麦麸面面曲曲面么么黄黉点党黪霉黡黩黾鼋鼌鼍冬鼹齐斋赍齑齿龀龁龂龅龇龃龆龄出龈啮龊龉龋腭龌龙厐庞䶮龚龛龟䜤鿒"

    private val tradToSimpTable: CharArray by lazy {
        val table = CharArray(CJK_TABLE_END - CJK_TABLE_BASE)
        val len = minOf(TRAD_CHARS.length, SIMP_CHARS.length)
        for (i in 0 until len) {
            val code = TRAD_CHARS[i].code
            if (code in CJK_TABLE_BASE until CJK_TABLE_END) {
                table[code - CJK_TABLE_BASE] = SIMP_CHARS[i]
            }
        }
        table
    }

    private fun toSimplifiedChinese(s: String): String {
        val table = tradToSimpTable
        var sb: StringBuilder? = null
        for (i in s.indices) {
            val ch = s[i]
            val code = ch.code
            val mapped = if (code in CJK_TABLE_BASE until CJK_TABLE_END) table[code - CJK_TABLE_BASE] else '\u0000'
            if (mapped != '\u0000' && mapped != ch) {
                if (sb == null) {
                    sb = StringBuilder(s.length)
                    sb.append(s, 0, i)
                }
                sb.append(mapped)
            } else {
                sb?.append(ch)
            }
        }
        return sb?.toString() ?: s
    }

    /** 基础归一化（繁转简 + 去空白与标点 + 转小写，用于相关性关键词匹配） */
    private fun normalizeRaw(s: String): String {
        val simplified = toSimplifiedChinese(s.trim())
        return punctRegex.replace(simplified, "").lowercase(Locale.ROOT)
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
