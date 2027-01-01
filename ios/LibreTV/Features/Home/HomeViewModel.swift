import Foundation

enum HomeSourceBoard: String, Identifiable {
    case hotList = "hot-list"
    case douban = "douban"
    case bangumi = "bangumi"
    case hongguo = "hongguo"
    case hgRank = "hg-rank"
    case javRanking = "javranking"
    case javBus = "javbus"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .hotList: return "热榜"
        case .douban: return "豆瓣"
        case .bangumi: return "新番"
        case .hongguo: return "红果"
        case .hgRank: return "黄果"
        case .javRanking: return "JavRank"
        case .javBus: return "JavBus"
        }
    }

    var isAdultOnly: Bool {
        self == .hgRank || self == .javRanking || self == .javBus
    }

    static func visibleBoards(filterAdult: Bool) -> [HomeSourceBoard] {
        let base: [HomeSourceBoard] = [.hotList, .douban, .bangumi, .hongguo]
        return filterAdult ? base : (base + [.hgRank, .javRanking, .javBus])
    }
}

struct HomeSubOption: Identifiable, Hashable {
    let id: String
    let label: String
}

@MainActor
final class HomeViewModel: ObservableObject {
    @Published var activeBoard: HomeSourceBoard = .hotList
    @Published var items: [RecommendItem] = []
    @Published var bangumiDays: [BangumiCalendarDay] = []
    @Published var isLoading: Bool = false
    @Published var isLoadingMore: Bool = false
    @Published var hasMore: Bool = false
    @Published var errorMessage: String?

    // 各榜单子筛选状态
    @Published var hotListId: String = "douban_movie_weekly"
    @Published var doubanType: String = "movie"
    @Published var doubanTag: String = "热门"
    @Published var bangumiWeekday: Int = {
        let wd = Calendar.current.component(.weekday, from: Date())
        return wd == 1 ? 7 : wd - 1 // 1=周一 ... 7=周日
    }()
    @Published var hongguoSlug: String = "hot-drama"
    @Published var hgRankId: String = "hot"
    @Published var javRankTab: String = "all"
    @Published var javBusTab: String = "censored"

    private var currentPage = 1
    private let api = RecommendationApiClient()

    static let hotListOptions: [HomeSubOption] = [
        .init(id: "douban_movie_weekly", label: "豆瓣电影"),
        .init(id: "douban_tv_chinese", label: "华语剧集"),
        .init(id: "douban_tv_global", label: "全球剧集"),
        .init(id: "douban_show_chinese", label: "华语综艺"),
        .init(id: "baidu_teleplay", label: "百度热播"),
    ]

    static let hongguoOptions: [HomeSubOption] = [
        .init(id: "hot-drama", label: "热播总榜"),
        .init(id: "hot-real-drama", label: "真人短剧"),
        .init(id: "hot-comic-drama", label: "漫剧榜"),
        .init(id: "hot-ai-drama", label: "AI短剧"),
    ]

    static let hgOptions: [HomeSubOption] = [
        .init(id: "hot", label: "热播榜"),
        .init(id: "recommend", label: "推荐榜"),
        .init(id: "potential", label: "潜力榜"),
        .init(id: "videos_hot", label: "热门视频"),
        .init(id: "videos_new", label: "最新上线"),
    ]

    static let javRankOptions: [HomeSubOption] = [
        .init(id: "all", label: "总榜"),
        .init(id: "recent", label: "近12月"),
        .init(id: "censored", label: "有码"),
        .init(id: "uncensored", label: "无码"),
        .init(id: "fc2", label: "FC2"),
        .init(id: "western", label: "欧美"),
    ]

    static let javBusOptions: [HomeSubOption] = [
        .init(id: "censored", label: "有码最新"),
        .init(id: "uncensored", label: "无码最新"),
    ]

    static let weekdayLabels = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]

    func syncFilterAdult(_ filterAdult: Bool) {
        if filterAdult && activeBoard.isAdultOnly {
            activeBoard = .hotList
            Task { await loadCurrentBoard() }
        }
    }

    func selectBoard(_ board: HomeSourceBoard) async {
        activeBoard = board
        await loadCurrentBoard()
    }

    func loadCurrentBoard(fallbackProxyUrl: String = "") async {
        isLoading = true
        errorMessage = nil
        currentPage = 1
        hasMore = false
        defer { isLoading = false }

        do {
            switch activeBoard {
            case .hotList:
                items = try await api.fetchHotList(listId: hotListId, fallbackProxyUrl: fallbackProxyUrl)
            case .douban:
                doubanTag = DoubanCategories.normalizeTag(type: doubanType, tag: doubanTag)
                items = try await api.fetchDoubanRecommendations(type: doubanType, tag: doubanTag, pageStart: 0, limit: 30, fallbackProxyUrl: fallbackProxyUrl)
                hasMore = items.count >= 20
            case .bangumi:
                if bangumiDays.isEmpty {
                    bangumiDays = try await api.fetchBangumiCalendar(fallbackProxyUrl: fallbackProxyUrl)
                }
                items = bangumiDays.first(where: { $0.weekday == bangumiWeekday })?.items ?? bangumiDays.first?.items ?? []
            case .hongguo:
                items = try await api.fetchHongguoRankList(rankSlug: hongguoSlug, page: 1)
                hasMore = !items.isEmpty
            case .hgRank:
                items = try await api.fetchHgRankList(rankId: hgRankId, page: 1, pageSize: 20)
                hasMore = (hgRankId == "videos_hot" || hgRankId == "videos_new") && items.count >= 15
            case .javRanking:
                items = try await api.fetchJavRankingList(tabId: javRankTab, offset: 0, limit: 24)
                hasMore = items.count >= 24
            case .javBus:
                items = try await api.fetchJavBusList(tabId: javBusTab)
            }
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func loadMoreIfAvailable(fallbackProxyUrl: String = "") async {
        guard hasMore, !isLoading, !isLoadingMore else { return }
        isLoadingMore = true
        defer { isLoadingMore = false }

        do {
            let nextItems: [RecommendItem]
            switch activeBoard {
            case .douban:
                nextItems = try await api.fetchDoubanRecommendations(type: doubanType, tag: doubanTag, pageStart: items.count, limit: 30, fallbackProxyUrl: fallbackProxyUrl)
                hasMore = nextItems.count >= 20
            case .hongguo:
                let nextPage = currentPage + 1
                guard nextPage <= 5 else { hasMore = false; return }
                nextItems = try await api.fetchHongguoRankList(rankSlug: hongguoSlug, page: nextPage)
                currentPage = nextPage
                hasMore = nextPage < 5 && !nextItems.isEmpty
            case .hgRank:
                let nextPage = currentPage + 1
                nextItems = try await api.fetchHgRankList(rankId: hgRankId, page: nextPage, pageSize: 20)
                currentPage = nextPage
                hasMore = nextItems.count >= 15
            case .javRanking:
                nextItems = try await api.fetchJavRankingList(tabId: javRankTab, offset: items.count, limit: 24)
                hasMore = nextItems.count >= 24
            default:
                hasMore = false
                return
            }

            var seen = Set(items.map(\.id))
            for item in nextItems where seen.insert(item.id).inserted {
                items.append(item)
            }
        } catch {
            hasMore = false
        }
    }

    func selectBangumiWeekday(_ day: Int) {
        bangumiWeekday = day
        items = bangumiDays.first(where: { $0.weekday == day })?.items ?? []
    }
}
