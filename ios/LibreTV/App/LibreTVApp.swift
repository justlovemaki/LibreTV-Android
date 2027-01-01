import SwiftUI

@main
struct LibreTVApp: App {
    #if os(iOS)
    @UIApplicationDelegateAdaptor(AppOrientationDelegate.self) private var appDelegate
    #endif
    @StateObject private var store = SettingsStore()
    @StateObject private var downloadManager = OfflineDownloadManager.shared
    @StateObject private var lanServer = LanConfigServer()
    @StateObject private var favoritesCoordinator = VodFavoritesCoordinator()

    var body: some Scene {
        WindowGroup {
            RootTabView()
                .environmentObject(store)
                .environmentObject(downloadManager)
                .environmentObject(lanServer)
                .environmentObject(favoritesCoordinator)
                .preferredColorScheme(store.config.darkTheme ? .dark : nil)
                .onAppear {
                    lanServer.attach(store: store)
                }
        }
    }
}
