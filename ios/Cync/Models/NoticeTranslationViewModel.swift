import SwiftUI

struct NoticeTranslationTarget: Equatable {
    enum Board: String {
        case school = "/api/notices/school"
        case council = "/api/notices/council"
        case app = "/api/app-notices"
    }

    let board: Board
    let id: Int
}

struct NoticeTranslationResponse: Decodable {
    enum Status: String, Decodable {
        case original = "ORIGINAL"
        case translated = "TRANSLATED"
        case unavailable = "UNAVAILABLE"
    }

    let id: Int
    let title: String
    let content: String?
    let translationStatus: Status
}

@MainActor
final class NoticeTranslationViewModel: ObservableObject {
    struct Request: Equatable {
        let target: NoticeTranslationTarget
        let originalTitle: String
        let originalContent: String
        let retry: Int
    }

    enum Phase {
        case loading
        case translated(NoticeTranslationResponse)
        case unavailable
        case failed
    }

    @Published private var selection: NoticeTranslationTarget?
    @Published private var retryCount = 0
    @Published private var result: (request: Request, phase: Phase)?
    private var activeRequest: Request?

    func selection(for target: NoticeTranslationTarget) -> Binding<Bool> {
        Binding(
            get: { self.selection == target },
            set: { showing in
                if showing {
                    self.selection = target
                } else {
                    self.showOriginal()
                }
            }
        )
    }

    func showOriginal() {
        selection = nil
        activeRequest = nil
        result = nil
    }

    func retry() {
        retryCount += 1
    }

    func request(for target: NoticeTranslationTarget?, title: String, content: String) -> Request? {
        guard let target, selection == target else { return nil }
        return Request(target: target, originalTitle: title, originalContent: content, retry: retryCount)
    }

    func phase(for request: Request?) -> Phase? {
        guard let request else { return nil }
        guard let result, result.request == request else { return .loading }
        return result.phase
    }

    func translation(for request: Request?) -> NoticeTranslationResponse? {
        guard case let .translated(response)? = phase(for: request) else { return nil }
        return response
    }

    func load(_ request: Request?) async {
        guard let request, !Task.isCancelled else { return }
        activeRequest = request

        do {
            let response = try await CyncAPI.fetchNoticeTranslation(for: request.target)
            guard !Task.isCancelled, activeRequest == request, selection == request.target else { return }
            guard response.id == request.target.id else { throw CyncAPIError.decoding }
            let phase: Phase = response.translationStatus == .translated ? .translated(response) : .unavailable
            result = (request, phase)
        } catch {
            guard !Task.isCancelled, activeRequest == request, selection == request.target else { return }
            result = (request, .failed)
        }
    }
}
