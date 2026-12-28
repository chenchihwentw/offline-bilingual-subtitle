import SwiftUI

/// 合規 Pro 一次買斷購買頁（Paywall）：
/// - 動態讀取 StoreKit 2 `displayPrice`（嚴禁寫死價格）
/// - 免費 vs Pro 功能對照表、顯眼的「恢復購買」按鈕、隱私權政策與使用條款連結
struct PaywallView: View {
    @ObservedObject var store: StoreManager
    let triggerHint: String?
    var onDebugResetDailyQuota: (() -> Void)? = nil
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    headerCard

                    if let triggerHint, !triggerHint.isEmpty, !store.isPro {
                        Text(triggerHint)
                            .font(.footnote)
                            .foregroundColor(Theme.warning)
                            .padding(12)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.warningBanner.background))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.warningBanner.border, lineWidth: 1))
                    }

                    comparisonTable

                    if let msg = store.statusMessage, !msg.isEmpty {
                        Text(msg)
                            .font(.footnote)
                            .foregroundColor(Theme.accent)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    purchaseActionSection

                    Button {
                        Task { await store.restorePurchases() }
                    } label: {
                        Text("paywall.restore_purchases")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(Theme.textPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.control))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.controlBorder, lineWidth: 1))
                    }
                    .disabled(store.isBusy)

                    HStack(spacing: 16) {
                        Link(destination: AppConfig.privacyPolicyURL) {
                            Text("paywall.privacy_policy")
                                .font(.footnote)
                                .foregroundColor(Theme.accent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        Text("·").foregroundColor(Theme.textTertiary)
                        Link(destination: AppConfig.termsOfUseURL) {
                            Text("paywall.terms_of_use")
                                .font(.footnote)
                                .foregroundColor(Theme.accent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 4)

                    #if DEBUG
                    Divider().overlay(Theme.divider)
                    Toggle(isOn: Binding(
                        get: { store.debugOverrideEnabled },
                        set: { store.setDebugProOverride($0) }
                    )) {
                        Text(verbatim: "Debug: Simulate Pro Unlocked")
                            .font(.footnote.weight(.medium))
                            .foregroundColor(Theme.warning)
                    }
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.card))
                    if let reset = onDebugResetDailyQuota {
                        Button {
                            reset()
                        } label: {
                            Text(verbatim: "Debug: Reset Daily 10-Min Quota")
                                .font(.footnote.weight(.medium))
                                .foregroundColor(Theme.warning)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Theme.card))
                        }
                    }
                    #endif
                }
                .padding(16)
            }
            .background(Theme.background.ignoresSafeArea())
            .navigationTitle(Text(store.isPro ? "paywall.pro_active_title" : "paywall.title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        dismiss()
                    } label: {
                        Text("common.close")
                    }
                }
            }
            .toolbarBackground(Theme.background, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .task {
                if store.proProduct == nil {
                    await store.loadProducts()
                }
            }
        }
        .preferredColorScheme(.dark)
        .tint(Theme.accent)
    }

    private var headerCard: some View {
        HStack(spacing: 12) {
            Image(systemName: store.isPro ? "checkmark.seal.fill" : "star.fill")
                .font(.system(size: 28))
                .foregroundColor(store.isPro ? Theme.okDot : Theme.warning)
            VStack(alignment: .leading, spacing: 4) {
                Text(store.isPro ? "paywall.pro_active_title" : "paywall.title")
                    .font(.headline)
                    .foregroundColor(Theme.textPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                Text("paywall.subtitle")
                    .font(.footnote)
                    .foregroundColor(Theme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.card))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))
    }

    private var comparisonTable: some View {
        VStack(spacing: 10) {
            HStack {
                Text("paywall.col_feature")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(Theme.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text("paywall.col_free")
                    .font(.caption.weight(.semibold))
                    .foregroundColor(Theme.textSecondary)
                    .frame(width: 72, alignment: .center)
                Text(verbatim: "Pro")
                    .font(.caption.weight(.bold))
                    .foregroundColor(Theme.accent)
                    .frame(width: 78, alignment: .center)
            }
            Divider().overlay(Theme.divider)
            comparisonRow(feature: "paywall.feat_duration", free: "paywall.val_5min", pro: "paywall.val_unlimited", highlight: true)
            comparisonRow(feature: "paywall.feat_basic_asr", free: "paywall.val_included", pro: "paywall.val_included", highlight: false)
            comparisonRow(feature: "paywall.feat_large_models", free: "paywall.val_included", pro: "paywall.val_included", highlight: false)
            comparisonRow(feature: "paywall.feat_export", free: "paywall.val_included", pro: "paywall.val_included", highlight: false)
            comparisonRow(feature: "paywall.feat_fullscreen_tts", free: "paywall.val_included", pro: "paywall.val_included", highlight: false)
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.card))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Theme.cardBorder, lineWidth: 1))
    }

    private func comparisonRow(
        feature: LocalizedStringKey,
        free: LocalizedStringKey,
        pro: LocalizedStringKey,
        highlight: Bool
    ) -> some View {
        HStack(spacing: 6) {
            Text(feature)
                .font(.footnote)
                .foregroundColor(Theme.textPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            Text(free)
                .font(.caption)
                .foregroundColor(Theme.textSecondary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .frame(width: 72, alignment: .center)
            Text(pro)
                .font(.caption.weight(.semibold))
                .foregroundColor(highlight ? Theme.accent : Theme.okText)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .frame(width: 78, alignment: .center)
        }
    }

    @ViewBuilder
    private var purchaseActionSection: some View {
        if store.isPro {
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(Theme.okDot)
                Text("paywall.pro_entitlement_active")
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(Theme.okText)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.okBackground))
        } else {
            Button {
                Task { await store.purchasePro() }
            } label: {
                HStack(spacing: 8) {
                    if store.isBusy {
                        ProgressView().tint(Theme.onAccent)
                    } else if let price = store.displayPrice {
                        Text("paywall.buy_button_with_price \(price)")
                            .font(.body.weight(.bold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    } else {
                        Text("paywall.buy_button")
                            .font(.body.weight(.bold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                    }
                }
                .foregroundColor(Theme.onAccent)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.accent))
            }
            .disabled(store.isBusy)
        }
    }
}
