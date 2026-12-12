import SwiftData
import SwiftUI
import UserNotifications

@main
struct BookkeeperApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
        .modelContainer(Storage.container)
        .onChange(of: scenePhase) { _, phase in
            // 打开 App 时把没识别完的补上
            if phase == .active { Task { await Recognizer.shared.processAll() } }
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        Notifier.registerCategories()
        return true
    }

    // App 在前台时也显示通知
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list]
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        let action = response.actionIdentifier
        if action == Notifier.undoAction, let ids = info["tx_ids"] as? [String] {
            await MainActor.run { Notifier.undo(txIds: ids) }
            return
        }
        guard let txId = info["tx_id"] as? String else { return }
        if action == Notifier.writeAction, let text = (response as? UNTextInputNotificationResponse)?.userText {
            await MainActor.run { Notifier.addItems(txId: txId, text: text) }
        } else if action.hasPrefix(Notifier.pickPrefix), let i = Int(action.dropFirst(Notifier.pickPrefix.count)),
                  let names = info["suggestions"] as? [String], i < names.count {
            await MainActor.run { Notifier.addItems(txId: txId, text: names[i]) }
        }
    }
}
