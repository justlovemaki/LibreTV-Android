import Foundation

/// 全应用外部服务地址、公共镜像与内置默认源的单一维护入口（与 Android `AppEndpoints.kt` 完全同步）。
enum AppEndpoints {
    static let projectUserAgent = "LibreTV (+https://github.com/LibreSpark/LibreTV)"
    static let tvboxUserAgent = "okhttp/3.15"
    static let webUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
    static let desktopWebUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    enum Douban {
        static let webBase = "https://movie.douban.com"
        static let mobileBase = "https://m.douban.com"
        static let refererWeb = "\(webBase)/"
        static let refererMobile = "\(mobileBase)/"

        static let recommendBases: [String] = [
            webBase,
            "https://movie.douban.cmliussss.net",
            "https://movie.douban.cmliussss.com",
        ]

        static let rexxarBases: [String] = [
            "https://m.douban.cmliussss.net",
            "https://m.douban.cmliussss.com",
            mobileBase,
        ]

        static let imageMirrorHosts: [String] = [
            "img.doubanio.cmliussss.net",
            "img.doubanio.cmliussss.com",
        ]

        static let imageFallbackHost = "img3.doubanio.com"
    }

    enum HotList {
        static let apiBases: [String] = [
            "https://60s.crystelf.top",
            "https://60s.viki.moe",
        ]
    }

    enum Bangumi {
        static let calendarURLs: [String] = [
            "https://api.bgm.tv/calendar",
        ]
    }

    enum HongguoRank {
        static let baseURL = "https://hongguoduanju.com"
        static let referer = "\(baseURL)/"
    }

    enum HgRank {
        static let origins: [String] = [
            "https://huangguoai.com",
            "https://d2f1636icqru0f.cloudfront.net",
            "https://d2prlw64zv3q3a.cloudfront.net",
            "https://thu.yvpasnlo.cc",
            "https://pku.yixwiihcd.cc",
            "https://huangguodrama.io",
        ]
        static let imgAesKey = "f5d965df75336270"
        static let imgAesIv = "97b60394abc2fbe1"
        static let imgAesFragment = "hg_aes"
    }

    enum JavRanking {
        static let baseURL = "https://javranking.cc"
        static let manifestURL = "\(baseURL)/zh-hans/search-index-manifest.json"
        static let indexURL = "\(baseURL)/zh-hans/search-index.json"
        static let coverWebpPrefix = "https://static.javranking.cc/video/cover/"
    }

    enum JavBus {
        static let baseURL = "https://www.javbus.com"
        static let referer = "\(baseURL)/"
    }

    enum SearchSuggest {
        static let iqiyiPrefix = "https://suggest.video.iqiyi.com/?if=mobile&key="
        static let bilibiliPrefix = "https://s.search.bilibili.com/main/suggest?term="
    }

    enum GitHubMirror {
        static let rawProxyPrefix = "https://ghfast.top/"
        static let jsdelivrPrimaryHost = "cdn.jsdmirror.com"
        static let jsdelivrFallbackHosts: [String] = [
            "fastly.jsdelivr.net",
            "gcore.jsdelivr.net",
        ]
    }

    /// 内置 10 个三网直连 Apple CMS V10 点播源
    static let builtinVodSources: [SourceConfig] = [
        SourceConfig(key: "builtin_vod_huya", name: "虎牙", url: "https://www.huyaapi.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_guangsu", name: "光速", url: "https://api.guangsuapi.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_haohua", name: "豪华", url: "https://hhzyapi.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_uku", name: "U酷", url: "https://api.ukuapi88.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_jinying", name: "金庸", url: "https://jinyingzy.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_360", name: "360", url: "https://360zyzz.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_hongniu", name: "红牛", url: "https://www.hongniuzy3.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_dytt", name: "电影天堂", url: "https://api.dyttcj.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_dazhong", name: "大众", url: "https://cdn.dzzyapi.com/api.php/provide/vod", origin: "default"),
        SourceConfig(key: "builtin_vod_liangzi", name: "量子", url: "https://lzzyapi.com/api.php/provide/vod", origin: "default"),
    ]

    /// 内置默认 IPTV 直播源
    static let builtinLiveSources: [LiveSourceConfig] = [
        LiveSourceConfig(
            key: "builtin_guovin",
            name: "Guovin (主力)",
            url: "https://\(GitHubMirror.jsdelivrPrimaryHost)/gh/Guovin/iptv-api@gd/output/result.m3u",
            origin: "default"
        ),
        LiveSourceConfig(
            key: "builtin_iptv_org",
            name: "iptv-org (国际)",
            url: "https://\(GitHubMirror.jsdelivrPrimaryHost)/gh/iptv-org/iptv@gh-pages/index.m3u",
            origin: "default"
        ),
    ]
}
