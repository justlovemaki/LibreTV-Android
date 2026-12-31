package com.libretv.android.data.config

import com.libretv.android.data.model.LiveSourceConfig
import com.libretv.android.data.model.SourceConfig

/**
 * 全应用外部服务地址、公共 CDN 镜像与内置默认源的单一维护入口。
 * 后续增删/更换任何接口域名、镜像节点或内置点播/直播源，仅需修改本文件。
 */
object AppEndpoints {

    /** 公共标识 UA（用于 Bangumi / 60s 等公开接口） */
    const val PROJECT_USER_AGENT = "LibreTV (+https://github.com/LibreSpark/LibreTV)"

    /** TVBox 兼容 UA（部分 TVBox 订阅源校验 okhttp UA，浏览器 UA 会返回伪装 HTML） */
    const val TVBOX_USER_AGENT = "okhttp/3.15"

    // ==================== 1. 豆瓣（分类推荐 / 周榜 Rexxar / 封面图镜像） ====================
    object Douban {
        const val WEB_BASE = "https://movie.douban.com"
        const val MOBILE_BASE = "https://m.douban.com"
        const val REFERER_WEB = "$WEB_BASE/"
        const val REFERER_MOBILE = "$MOBILE_BASE/"

        /** 豆瓣分类接口候选链（按优先级：原站直连 → 腾讯 CDN → 阿里 CDN） */
        val RECOMMEND_BASES: List<String> = listOf(
            WEB_BASE,
            "https://movie.douban.cmliussss.net",
            "https://movie.douban.cmliussss.com",
        )

        /** 豆瓣移动端 Rexxar 周榜接口候选链（60s 热榜不可用时兜底） */
        val REXXAR_BASES: List<String> = listOf(
            "https://m.douban.cmliussss.net",
            "https://m.douban.cmliussss.com",
            MOBILE_BASE,
        )

        /** 豆瓣封面图公共 CDN 镜像域名（替换 img*.doubanio.com） */
        val IMAGE_MIRROR_HOSTS: List<String> = listOf(
            "img.doubanio.cmliussss.net",
            "img.doubanio.cmliussss.com",
        )

        /** 豆瓣封面图官方备用子域（原站个别子域抽风时兜底） */
        const val IMAGE_FALLBACK_HOST = "img3.doubanio.com"
    }

    // ==================== 2. 影视热榜（60s API 双实例） ====================
    object HotList {
        val API_BASES: List<String> = listOf(
            "https://60s.crystelf.top",
            "https://60s.viki.moe",
        )
    }

    // ==================== 3. Bangumi 新番放送表 ====================
    object Bangumi {
        /** 按序尝试；如需新增自建镜像，直接追加到列表即可 */
        val CALENDAR_URLS: List<String> = listOf(
            "https://api.bgm.tv/calendar",
        )
    }

    // ==================== 4. 搜索拼音首字母联想 ====================
    object SearchSuggest {
        const val IQIYI_URL_PREFIX = "https://suggest.video.iqiyi.com/?if=mobile&key="
        const val BILIBILI_URL_PREFIX = "https://s.search.bilibili.com/main/suggest?term="
    }

    // ==================== 5. GitHub / jsDelivr 远程文本镜像（M3U / EPG / 订阅） ====================
    object GitHubMirror {
        const val RAW_PROXY_PREFIX = "https://ghfast.top/"
        const val JSDELIVR_PRIMARY_HOST = "cdn.jsdmirror.com"
        val JSDELIVR_FALLBACK_HOSTS: List<String> = listOf(
            "fastly.jsdelivr.net",
            "gcore.jsdelivr.net",
        )
    }

    // ==================== 6. 内置默认点播源（直连实测 Top 10） ====================
    val BUILTIN_VOD_SOURCES: List<SourceConfig> = listOf(
        SourceConfig(
            key = "builtin_vod_huya",
            name = "虎牙",
            url = "https://www.huyaapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_haohua",
            name = "豪华",
            url = "https://hhzyapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_hongniu",
            name = "红牛",
            url = "https://www.hongniuzy2.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_uku",
            name = "U酷",
            url = "https://api.ukuapi88.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_guangsu",
            name = "光速",
            url = "https://api.guangsuapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_jinying",
            name = "金庸",
            url = "https://jinyingzy.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_feifan",
            name = "非凡",
            url = "https://api.ffzyapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_iqiyi",
            name = "iqiyi",
            url = "https://iqiyizyapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_modu",
            name = "魔都",
            url = "https://www.mdzyapi.com/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
        SourceConfig(
            key = "builtin_vod_modudm",
            name = "魔都动漫",
            url = "https://caiji.moduapi.cc/api.php/provide/vod",
            isAdult = false,
            origin = "default",
        ),
    )

    // ==================== 7. 内置默认直播源 ====================
    val BUILTIN_LIVE_SOURCES: List<LiveSourceConfig> = listOf(
        LiveSourceConfig(
            key = "builtin_guovin",
            name = "Guovin (主力)",
            url = "https://${GitHubMirror.JSDELIVR_PRIMARY_HOST}/gh/Guovin/iptv-api@gd/output/result.m3u",
            origin = "default",
        ),
        LiveSourceConfig(
            key = "builtin_iptv_org",
            name = "iptv-org (国际)",
            url = "https://${GitHubMirror.JSDELIVR_PRIMARY_HOST}/gh/iptv-org/iptv@gh-pages/index.m3u",
            origin = "default",
        ),
    )
}
