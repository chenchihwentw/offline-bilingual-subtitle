import SwiftUI
import UIKit

/// 旅遊對話「全屏放大給對方看」視圖：
/// - 純黑高對比背景，超大譯文字體（56pt 起並支援 minimumScaleFactor(0.3) 自動縮放不截斷）
/// - 下方保留灰色原文對照
/// - 底部操作列：🔊 系統內建離線五語 TTS 朗讀 + 180° 平滑翻轉（平放桌面給對方正看）
/// - 進入期間保持螢幕常亮，離開恢復；點擊背景任意處或右上角 X 關閉
struct FullScreenTranslationView: View {
    let entry: SubtitleEntry
    let directionBadge: String
    @ObservedObject var tts: SpeechSynthesizerManager
    let onSpeak: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var isFlipped = false
    @State private var previousIdleTimerDisabled = false

    private var primaryText: String {
        entry.translation.isEmpty ? entry.source : entry.translation
    }

    private var secondaryText: String {
        entry.translation.isEmpty ? "" : entry.source
    }

    var body: some View {
        ZStack {
            Color.black
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture {
                    dismiss()
                }

            VStack(spacing: 20) {
                HStack {
                    Text(directionBadge)
                        .font(.footnote.weight(.semibold))
                        .foregroundColor(Theme.accent)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Capsule().fill(Color(hex: 0x1A2233)))

                    Spacer()

                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(.white)
                            .frame(width: 40, height: 40)
                            .background(Circle().fill(Color(hex: 0x1A2233)))
                    }
                    .accessibilityLabel(Text("common.close"))
                }

                Spacer(minLength: 12)

                VStack(spacing: 20) {
                    Text(primaryText)
                        .font(.system(size: 56, weight: .bold))
                        .foregroundColor(.white)
                        .multilineTextAlignment(.center)
                        .minimumScaleFactor(0.3)
                        .lineLimit(nil)
                        .frame(maxWidth: .infinity)

                    if !secondaryText.isEmpty {
                        Text(secondaryText)
                            .font(.system(size: 18, weight: .regular))
                            .foregroundColor(Color(hex: 0x94A3B8))
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.horizontal, 8)

                Spacer(minLength: 12)

                HStack(spacing: 14) {
                    Button {
                        if tts.isSpeaking {
                            tts.stop()
                        } else {
                            onSpeak()
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: tts.isSpeaking ? "stop.fill" : "speaker.wave.2.fill")
                                .font(.system(size: 17, weight: .semibold))
                            Text(tts.isSpeaking ? "fullscreen.stop_speak" : "fullscreen.speak")
                                .font(.body.weight(.bold))
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .foregroundColor(tts.isSpeaking ? .white : Theme.onAccent)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 13)
                        .background(Capsule().fill(tts.isSpeaking ? Color(hex: 0xDC2626) : Theme.accent))
                    }

                    Button {
                        withAnimation(.easeInOut(duration: 0.32)) {
                            isFlipped.toggle()
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "arrow.triangle.2.circlepath")
                                .font(.system(size: 16, weight: .semibold))
                            Text("fullscreen.flip")
                                .font(.body.weight(.semibold))
                                .lineLimit(1)
                                .minimumScaleFactor(0.75)
                        }
                        .foregroundColor(.white)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 13)
                        .background(Capsule().fill(Color(hex: 0x1A2233)))
                        .overlay(Capsule().stroke(Color(hex: 0x334155), lineWidth: 1))
                    }
                }
            }
            .padding(.horizontal, 22)
            .padding(.vertical, 28)
            .rotationEffect(.degrees(isFlipped ? 180 : 0))
            .animation(.easeInOut(duration: 0.32), value: isFlipped)
        }
        .statusBarHidden(true)
        .onAppear {
            previousIdleTimerDisabled = UIApplication.shared.isIdleTimerDisabled
            UIApplication.shared.isIdleTimerDisabled = true
        }
        .onDisappear {
            tts.stop()
            UIApplication.shared.isIdleTimerDisabled = previousIdleTimerDisabled
        }
    }
}
