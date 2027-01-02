import SwiftUI

/// App 內「模型管理頁」：讀取遠端 `models.json`，提供一鍵背景下載、暫停／斷點續傳、刪除與 Pro 權限提示
struct ModelManagerView: View {
    @ObservedObject var downloadManager: ModelDownloadManager
    @ObservedObject var store: StoreManager
    let onRequestPaywall: (String) -> Void

    @State private var pendingHighRamModel: RemoteModelDescriptor?

    private var deviceDisplayRamGb: Int {
        max(4, Int(DeviceMemoryProfile.current.physicalRamGB.rounded(.up)))
    }

    private var deviceRamTierGb: Int {
        let gb = DeviceMemoryProfile.current.physicalRamGB
        if gb >= 10.5 { return 12 }
        if gb >= 7.0 { return 8 }
        return 6
    }

    private func ramTierLabel(_ minRamGb: Int) -> String {
        minRamGb >= 12 ? "12GB+ RAM" : "\(minRamGb)GB RAM"
    }

    var body: some View {
        List {
            Section {
                HStack(spacing: 10) {
                    Image(systemName: "checkmark.shield.fill")
                        .foregroundColor(Theme.okDot)
                    VStack(alignment: .leading, spacing: 3) {
                        Text("model.bundled_title")
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(Theme.textPrimary)
                        Text("model.bundled_desc")
                            .font(.caption)
                            .foregroundColor(Theme.textSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.vertical, 4)
                .listRowBackground(Theme.card)
            } header: {
                Text("model.section_bundled")
                    .textCase(nil)
            }

            Section {
                Text("model.device_ram_banner \(deviceDisplayRamGb)")
                    .font(.caption)
                    .foregroundColor(Theme.accent)
                    .fixedSize(horizontal: false, vertical: true)
                    .listRowBackground(Color(hex: 0x101929))

                if let notice = downloadManager.catalogNotice {
                    Text(notice)
                        .font(.caption)
                        .foregroundColor(Theme.textSecondary)
                        .listRowBackground(Theme.card)
                }

                ForEach(downloadManager.catalog) { item in
                    remoteModelRow(item)
                }
            } header: {
                HStack {
                    Text("model.section_remote")
                        .textCase(nil)
                    Spacer()
                    if downloadManager.isRefreshingCatalog {
                        ProgressView()
                            .scaleEffect(0.75)
                            .tint(Theme.accent)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(Text("model.manager_title"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button {
                    Task { await downloadManager.fetchRemoteCatalog() }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .disabled(downloadManager.isRefreshingCatalog)
            }
        }
        .task {
            await downloadManager.fetchRemoteCatalog()
        }
        .alert(
            Text("model.ram_warning_title"),
            isPresented: Binding(
                get: { pendingHighRamModel != nil },
                set: { if !$0 { pendingHighRamModel = nil } }
            ),
            presenting: pendingHighRamModel
        ) { warnModel in
            Button(role: .cancel) {
                pendingHighRamModel = nil
            } label: {
                Text("model.ram_warning_cancel")
            }
            Button {
                let target = warnModel
                pendingHighRamModel = nil
                downloadManager.startOrResumeDownload(target)
            } label: {
                Text("model.ram_warning_continue")
            }
        } message: { warnModel in
            Text("model.ram_warning_body \(warnModel.name) \(ramTierLabel(warnModel.effectiveMinRamGb)) \(deviceDisplayRamGb)")
        }
    }

    private func remoteModelRow(_ item: RemoteModelDescriptor) -> some View {
        let status = downloadManager.statuses[item.id] ?? .idle
        let lockedByPro = item.requiresPro && !store.isPro
        let sizeMB = item.sizeBytes / (1024 * 1024)
        let reqRamGb = item.effectiveMinRamGb
        let isFitDevice = reqRamGb > 0 && reqRamGb == deviceRamTierGb
        let exceedsRam = reqRamGb > deviceRamTierGb

        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(item.name)
                            .font(.subheadline.weight(.semibold))
                            .foregroundColor(Theme.textPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                        if item.requiresPro {
                            Text(verbatim: "PRO")
                                .font(.caption2.weight(.bold))
                                .foregroundColor(Theme.warning)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 1.5)
                                .background(Capsule().fill(Theme.warning.opacity(0.18)))
                        }
                    }
                    if reqRamGb > 0 {
                        HStack(spacing: 6) {
                            Text(verbatim: ramTierLabel(reqRamGb))
                                .font(.caption2.weight(.semibold))
                                .foregroundColor(Theme.textPrimary)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(RoundedRectangle(cornerRadius: 5, style: .continuous).fill(Theme.control))
                            if isFitDevice {
                                Text("model.fit_device_badge")
                                    .font(.caption2.weight(.bold))
                                    .foregroundColor(Theme.okText)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(RoundedRectangle(cornerRadius: 5, style: .continuous).fill(Theme.okBackground))
                            } else if exceedsRam {
                                Text("model.ram_caution_badge")
                                    .font(.caption2.weight(.bold))
                                    .foregroundColor(Theme.warning)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(RoundedRectangle(cornerRadius: 5, style: .continuous).fill(Theme.warning.opacity(0.18)))
                            }
                        }
                    }
                    Text("\(item.summary) · ~\(sizeMB) MB")
                        .font(.caption)
                        .foregroundColor(Theme.textSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Spacer(minLength: 6)

                actionControl(item: item, status: status, lockedByPro: lockedByPro, exceedsRam: exceedsRam)
            }

            statusDetail(item: item, status: status)
        }
        .padding(.vertical, 4)
        .listRowBackground(Theme.card)
    }

    @ViewBuilder
    private func actionControl(
        item: RemoteModelDescriptor,
        status: ModelDownloadStatus,
        lockedByPro: Bool,
        exceedsRam: Bool
    ) -> some View {
        switch status {
        case .installed:
            HStack(spacing: 8) {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(Theme.okDot)
                Button(role: .destructive) {
                    downloadManager.deleteInstalledModel(item)
                } label: {
                    Image(systemName: "trash")
                        .font(.footnote)
                        .foregroundColor(Theme.textSecondary)
                }
                .buttonStyle(.borderless)
            }

        case .downloading:
            Button {
                downloadManager.pauseDownload(modelId: item.id)
            } label: {
                Image(systemName: "pause.circle.fill")
                    .font(.title3)
                    .foregroundColor(Theme.accent)
            }
            .buttonStyle(.borderless)

        case .verifying:
            ProgressView()
                .tint(Theme.accent)

        case .paused, .idle, .failed:
            Button {
                if lockedByPro {
                    onRequestPaywall(String(
                        localized: "paywall.trigger_pro_model",
                        defaultValue: "此為 Pro 專屬高精準模型，升級一次買斷即可下載使用。"
                    ))
                } else if exceedsRam && !status.isPaused {
                    pendingHighRamModel = item
                } else {
                    downloadManager.startOrResumeDownload(item)
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: lockedByPro ? "lock.fill" : (status.isPaused ? "play.fill" : "icloud.and.arrow.down"))
                        .font(.caption)
                    Text(lockedByPro ? "model.unlock" : (status.isPaused ? "model.resume" : "model.download"))
                        .font(.caption.weight(.bold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                .foregroundColor(lockedByPro ? Theme.warning : Theme.onAccent)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Capsule().fill(lockedByPro ? Theme.warning.opacity(0.18) : Theme.accent))
            }
            .buttonStyle(.borderless)
        }
    }

    @ViewBuilder
    private func statusDetail(item: RemoteModelDescriptor, status: ModelDownloadStatus) -> some View {
        switch status {
        case .downloading(let done, let total):
            let effTotal = total > 0 ? total : item.sizeBytes
            let doneMB = done / (1024 * 1024)
            let totMB = max(1, effTotal / (1024 * 1024))
            let pct = Int(status.progress * 100)
            VStack(alignment: .leading, spacing: 4) {
                ProgressView(value: status.progress)
                    .tint(Theme.accent)
                Text("\(pct)% (\(doneMB) MB / \(totMB) MB)")
                    .font(.caption2)
                    .foregroundColor(Theme.accent)
            }

        case .paused(let done, let total):
            let effTotal = total > 0 ? total : item.sizeBytes
            let doneMB = done / (1024 * 1024)
            let totMB = max(1, effTotal / (1024 * 1024))
            Text("model.paused_detail \(doneMB) \(totMB)")
                .font(.caption2)
                .foregroundColor(Theme.warning)

        case .verifying(let message):
            Text(message)
                .font(.caption2)
                .foregroundColor(Theme.accent)

        case .failed(let message):
            Text(message)
                .font(.caption2)
                .foregroundColor(Color(hex: 0xFCA5A5))

        default:
            EmptyView()
        }
    }
}

private extension ModelDownloadStatus {
    var isPaused: Bool {
        if case .paused = self { return true }
        return false
    }
}
