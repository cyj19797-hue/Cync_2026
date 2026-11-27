import SwiftUI

struct NoticeTranslationStatusView: View {
    let phase: NoticeTranslationViewModel.Phase?
    let retry: () -> Void

    var body: some View {
        switch phase {
        case .loading:
            HStack(spacing: Spacing.xs) {
                ProgressView()
                    .accessibilityHidden(true)
                Text(.noticeTranslationLoading)
            }
            .font(.noticeDate)
            .foregroundStyle(Color.textSecondary)
        case .unavailable:
            retryMessage(.noticeNoTranslation)
        case .failed:
            retryMessage(.noticeTranslationFailed)
        case .translated, nil:
            EmptyView()
        }
    }

    private func retryMessage(_ message: LocalizedStringResource) -> some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text(message)
                .foregroundStyle(Color.textSecondary)
            Button(action: retry) {
                Text(.commonRetry)
                    .foregroundStyle(Color.accentStrong)
                    .frame(minHeight: 44)
            }
            .buttonStyle(.plain)
        }
        .font(.noticeDate)
    }
}
