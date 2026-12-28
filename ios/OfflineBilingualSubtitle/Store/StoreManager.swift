import Foundation
import StoreKit

/// StoreKit 2 一次買斷 Pro 內購管理器（Non-Consumable）：
/// - 動態載入 App Store 商品與在地化 `displayPrice`（嚴禁寫死價格）
/// - 啟動時檢查 `Transaction.currentEntitlements` 並全程監聽 `Transaction.updates`
/// - 支援購買與「恢復購買（AppStore.sync()）」
/// - Debug 建置提供本機 Free / Pro 測試切換開關（Release 自動移除）
@MainActor
final class StoreManager: ObservableObject {
    static let shared = StoreManager()

    private enum StorageKey {
        static let cachedPro = "store_cached_pro_entitlement"
        static let debugProOverride = "store_debug_pro_override"
    }

    @Published private(set) var proProduct: Product?
    @Published private(set) var isPro: Bool = false
    @Published private(set) var isBusy: Bool = false
    @Published private(set) var statusMessage: String?
    @Published private(set) var debugOverrideEnabled: Bool = false

    private let defaults = UserDefaults.standard
    private var updatesTask: Task<Void, Never>?

    var displayPrice: String? {
        proProduct?.displayPrice
    }

    private init() {
        #if DEBUG
        debugOverrideEnabled = defaults.bool(forKey: StorageKey.debugProOverride)
        #endif
        isPro = effectiveProStatus(storePurchased: defaults.bool(forKey: StorageKey.cachedPro))

        updatesTask = listenForTransactionUpdates()
        Task {
            await loadProducts()
            await refreshEntitlements()
        }
    }

    deinit {
        updatesTask?.cancel()
    }

    private func effectiveProStatus(storePurchased: Bool) -> Bool {
        #if DEBUG
        if debugOverrideEnabled { return true }
        #endif
        return storePurchased
    }

    func loadProducts() async {
        do {
            let products = try await Product.products(for: [AppConfig.proProductId])
            proProduct = products.first(where: { $0.id == AppConfig.proProductId })
        } catch {
            // 離線或尚未配置 StoreKit 檔案時保持 nil，不崩潰
        }
    }

    func refreshEntitlements() async {
        var foundPro = false
        for await verification in Transaction.currentEntitlements {
            if case .verified(let transaction) = verification,
               transaction.productID == AppConfig.proProductId,
               transaction.revocationDate == nil {
                foundPro = true
            }
        }
        defaults.set(foundPro, forKey: StorageKey.cachedPro)
        isPro = effectiveProStatus(storePurchased: foundPro)
    }

    func purchasePro() async {
        if proProduct == nil {
            await loadProducts()
        }
        guard let product = proProduct else {
            statusMessage = String(localized: "paywall.store_unavailable", defaultValue: "目前無法取得商店商品資訊，請稍後再試。")
            return
        }

        isBusy = true
        statusMessage = nil
        defer { isBusy = false }

        do {
            let result = try await product.purchase()
            switch result {
            case .success(let verification):
                switch verification {
                case .verified(let transaction):
                    await transaction.finish()
                    defaults.set(true, forKey: StorageKey.cachedPro)
                    isPro = true
                    statusMessage = String(localized: "paywall.purchase_success", defaultValue: "感謝支持！已解鎖 Pro 完整功能。")
                case .unverified:
                    statusMessage = String(localized: "paywall.purchase_unverified", defaultValue: "無法驗證購買憑證，請稍後再試。")
                }
            case .userCancelled:
                break
            case .pending:
                statusMessage = String(localized: "paywall.purchase_pending", defaultValue: "購買待核准中，完成後將自動解鎖。")
            @unknown default:
                break
            }
        } catch {
            statusMessage = error.localizedDescription
        }
    }

    func restorePurchases() async {
        isBusy = true
        statusMessage = nil
        defer { isBusy = false }

        do {
            try await AppStore.sync()
            await refreshEntitlements()
            if isPro {
                statusMessage = String(localized: "paywall.restore_success", defaultValue: "已成功恢復 Pro 授權！")
            } else {
                statusMessage = String(localized: "paywall.restore_empty", defaultValue: "此 Apple 帳號尚未查到 Pro 購買紀錄。")
            }
        } catch {
            statusMessage = error.localizedDescription
        }
    }

    func clearStatusMessage() {
        statusMessage = nil
    }

    #if DEBUG
    func setDebugProOverride(_ enabled: Bool) {
        debugOverrideEnabled = enabled
        defaults.set(enabled, forKey: StorageKey.debugProOverride)
        isPro = effectiveProStatus(storePurchased: defaults.bool(forKey: StorageKey.cachedPro))
        statusMessage = enabled ? "Debug: Pro ON" : "Debug: Free Mode"
    }
    #endif

    private func listenForTransactionUpdates() -> Task<Void, Never> {
        Task.detached(priority: .background) { [weak self] in
            for await verification in Transaction.updates {
                guard case .verified(let transaction) = verification else { continue }
                await transaction.finish()
                if transaction.productID == AppConfig.proProductId {
                    let valid = transaction.revocationDate == nil
                    await MainActor.run {
                        guard let self else { return }
                        self.defaults.set(valid, forKey: StorageKey.cachedPro)
                        self.isPro = self.effectiveProStatus(storePurchased: valid)
                    }
                }
            }
        }
    }
}
