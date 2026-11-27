//
//  CyncAPI.swift
//  Cync
//
//  Networking layer for the endpoints documented in `docs/API.md`
//  ("Cync API 명세 업데이트 (2026-08-22)") — the Spring Boot backend deployed
//  on Azure, now the same one under `backend/` in this repo
//  (`com.sejong.sjc_app`, superseding the older NestJS scaffold that used
//  to live there).
//
//  Every endpoint here needs `Authorization: Bearer <accessToken>`.
//  `login(studentId:password:)` below calls `backend/.../AuthController`'s
//  `POST /api/auth/login` (not yet in `docs/API.md`) and saves the token
//  via `KeychainTokenStore.save`; every other call fails (401/403) until
//  that's happened.
//

import Foundation

enum CyncAPIError: LocalizedError {
    case unauthorized
    case badStatus(Int)
    case decoding

    var errorDescription: String? {
        switch self {
        case .unauthorized:
            return String(appLocalized: .apiUnauthorized)
        case .badStatus(let code):
            return String(appLocalized: .apiServerError(code))
        case .decoding:
            return String(appLocalized: .apiDecoding)
        }
    }
}

/// Minimal Keychain-backed store for the login access token — matches the
/// `KeychainHelper.load("accessToken")` assumption `docs/API.md` makes.
/// `login(studentId:password:persistToken:)` saves here only when
/// "자동 로그인" is checked.
enum KeychainTokenStore {
    private static let account = "accessToken"
    private static let service = "com.cync.app"

    static func load() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func save(_ token: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
        var attributes = query
        attributes[kSecValueData as String] = Data(token.utf8)
        SecItemAdd(attributes as CFDictionary, nil)
    }

    static func clear() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }
}

enum CyncAPI {
    static let baseURL = URL(string: "https://cync-backend.azurewebsites.net")!

    static var accessToken: String? = KeychainTokenStore.load()

    static func logout() {
        KeychainTokenStore.clear()
        accessToken = nil
    }

    private static func authorizedRequest(path: String, method: String, query: [String: String] = [:]) -> URLRequest {
        var components = URLComponents(url: baseURL.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty {
            components.queryItems = query.map { URLQueryItem(name: $0.key, value: $0.value) }
        }
        var request = URLRequest(url: components.url!)
        request.httpMethod = method
        if let accessToken {
            request.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        }
        return request
    }

    private static func formBody(_ params: [String: String]) -> Data {
        params
            .map { "\($0.key)=\($0.value.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")" }
            .joined(separator: "&")
            .data(using: .utf8)!
    }

    /// Every request in this file goes through here.
    private static func perform(_ request: URLRequest) async throws -> (Data, URLResponse) {
        try await URLSession.shared.data(for: request)
    }

    /// `multipart/form-data` body — only the 학생회공지 endpoints take it
    /// (`docs/API.md` §3); everything else is form-urlencoded.
    /// The image part is always a JPEG named `notice.jpg` — the server keeps
    /// the uploaded file name's extension when storing it.
    private static func setMultipartBody(_ request: inout URLRequest, fields: [String: String], image: Data?) {
        let boundary = "Boundary-\(UUID().uuidString)"
        request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")

        var body = Data()
        for (name, value) in fields.sorted(by: { $0.key < $1.key }) {
            body.append(Data("--\(boundary)\r\n".utf8))
            body.append(Data("Content-Disposition: form-data; name=\"\(name)\"\r\n\r\n".utf8))
            body.append(Data("\(value)\r\n".utf8))
        }
        if let image {
            body.append(Data("--\(boundary)\r\n".utf8))
            body.append(Data("Content-Disposition: form-data; name=\"image\"; filename=\"notice.jpg\"\r\n".utf8))
            body.append(Data("Content-Type: image/jpeg\r\n\r\n".utf8))
            body.append(image)
            body.append(Data("\r\n".utf8))
        }
        body.append(Data("--\(boundary)--\r\n".utf8))
        request.httpBody = body
    }

    private static func checkStatus(_ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse else { return }
        guard (200..<300).contains(http.statusCode) else {
            #if DEBUG
            print("[CyncAPI] \(http.statusCode) \(http.url?.path ?? "")")
            #endif
            if http.statusCode == 401 || http.statusCode == 403 {
                throw CyncAPIError.unauthorized
            }
            throw CyncAPIError.badStatus(http.statusCode)
        }
    }

    private static func send<T: Decodable>(_ request: URLRequest) async throws -> T {
        let (data, response) = try await perform(request)
        try checkStatus(response)
        do {
            return try JSONDecoder().decode(T.self, from: data)
        } catch {
            throw CyncAPIError.decoding
        }
    }

    private static func send(_ request: URLRequest) async throws {
        let (_, response) = try await perform(request)
        try checkStatus(response)
    }

    /// For endpoints that answer with plain text instead of JSON.
    private static func sendText(_ request: URLRequest) async throws -> String {
        let (data, response) = try await perform(request)
        try checkStatus(response)
        return String(data: data, encoding: .utf8) ?? ""
    }

    // MARK: - 0. 로그인

    /// `persistToken` is `LoginView`'s "자동 로그인" checkbox: `true` keeps
    /// the JWT in the Keychain so `SessionStore` can restore the session on
    /// next launch; `false` keeps it in memory only for this run.
    static func login(studentId: String, password: String, persistToken: Bool) async throws -> LoginResponse {
        var request = authorizedRequest(path: "/api/auth/login", method: "POST")
        request.httpBody = formBody(["id": studentId, "password": password])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let response: LoginResponse
        #if DEBUG
        if let mock = MockServer.loginResponse(studentId: studentId) {
            response = mock
        } else {
            response = try await send(request)
        }
        #else
        response = try await send(request)
        #endif
        if persistToken {
            KeychainTokenStore.save(response.accessToken)
        } else {
            KeychainTokenStore.clear()
        }
        accessToken = response.accessToken
        return response
    }

    /// Checks the account password by attempting a login with it — there's
    /// no dedicated verify endpoint. Leaves the stored session token alone
    /// (the new token in the response is discarded). Returns `false` for any
    /// HTTP error: the server answers a wrong password with 500, not 401, so
    /// it can't be told apart from other server errors. Network failures
    /// (no connection, timeout) still throw.
    static func verifyPassword(studentId: String, password: String) async throws -> Bool {
        var request = authorizedRequest(path: "/api/auth/login", method: "POST")
        request.httpBody = formBody(["id": studentId, "password": password])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let (_, response) = try await perform(request)
        guard let http = response as? HTTPURLResponse else { return false }
        return (200..<300).contains(http.statusCode)
    }

    // MARK: - 1. 닉네임 / 프로필 색상

    static func fetchMyProfile() async throws -> UserProfile {
        #if DEBUG
        if let mock = try MockServer.myProfileResponse() { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/me", method: "GET"))
    }

    /// Records agreement to the required terms; answers the profile with
    /// `termsAgreed == true`. Safe to call more than once.
    static func agreeToTerms() async throws -> UserProfile {
        #if DEBUG
        if let mock = try await MockServer.termsAgreementResponse() { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/me/terms-agreement", method: "POST"))
    }

    static func updateMyProfile(nickname: String, color: ProfileColor) async throws -> UserProfile {
        try await send(authorizedRequest(
            path: "/api/me/profile",
            method: "PUT",
            query: ["nickname": nickname, "profileColor": color.rawValue]
        ))
    }

    // MARK: - 2. 게시글 / 댓글

    static func fetchPosts() async throws -> [CommunityPost] {
        try await send(authorizedRequest(path: "/api/posts", method: "GET"))
    }

    /// One post — and the only call that bumps its view count (by 1 per
    /// call; the list doesn't count). Not called anywhere right now: the
    /// app doesn't use 조회수, so the detail screen shows the list's copy.
    /// Kept for when a single fresh post is needed.
    static func fetchPostDetail(id: Int) async throws -> CommunityPost {
        try await send(authorizedRequest(path: "/api/posts/\(id)", method: "GET"))
    }

    /// Toggles this user's like: likes it if they hadn't, unlikes it if
    /// they had. The server answers in plain text ("좋아요 완료" /
    /// "좋아요 취소") with no updated count — returns `true` when it's now
    /// liked. Fails for a banned user or a missing post.
    @discardableResult
    static func togglePostLike(id: Int) async throws -> Bool {
        let message = try await sendText(authorizedRequest(path: "/api/posts/\(id)/like", method: "POST"))
        return message.contains("완료")
    }

    static func createPost(title: String, content: String, isAnonymous: Bool) async throws -> CommunityPost {
        var request = authorizedRequest(path: "/api/posts", method: "POST")
        request.httpBody = formBody(["title": title, "content": content, "isAnonymous": String(isAnonymous)])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        return try await send(request)
    }

    /// Hard delete — the server removes the post's comments and likes with
    /// it. Allowed for the post's author or an ADMIN.
    static func deletePost(id: Int) async throws {
        try await send(authorizedRequest(path: "/api/posts/\(id)", method: "DELETE"))
    }

    static func fetchComments(postId: Int) async throws -> [Comment] {
        try await send(authorizedRequest(path: "/api/posts/\(postId)/comments", method: "GET"))
    }

    static func createComment(
        postId: Int,
        content: String,
        parentCommentId: Int? = nil,
        isAnonymous: Bool
    ) async throws -> Comment {
        var params = ["content": content, "isAnonymous": String(isAnonymous)]
        if let parentCommentId { params["parentCommentId"] = String(parentCommentId) }

        var request = authorizedRequest(path: "/api/posts/\(postId)/comments", method: "POST")
        request.httpBody = formBody(params)
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        return try await send(request)
    }

    /// Soft delete — the server keeps the row with `deleted = true` (so
    /// replies under it survive) and answers with a plain-text body.
    /// Allowed for the comment's author or an ADMIN.
    static func deleteComment(id: Int) async throws {
        try await send(authorizedRequest(path: "/api/comments/\(id)", method: "DELETE"))
    }

    /// One comment, for the admin report screen's preview. NOT on the
    /// server yet — `CommentController` has no single-comment GET (only
    /// `GET /api/posts/{postId}/comments`, and a report carries just the
    /// comment id). Fails (404/405) until the backend adds it; the report
    /// screen then shows "댓글 내용을 불러올 수 없어요".
    static func fetchComment(id: Int) async throws -> Comment {
        try await send(authorizedRequest(path: "/api/comments/\(id)", method: "GET"))
    }

    /// Moderator edit. NOT on the server yet — `CommentController` has no
    /// update endpoint; this follows the same shape as `PUT /api/posts/{id}`
    /// and fails (404/405) until the backend adds it.
    static func updateComment(id: Int, content: String) async throws -> Comment {
        var request = authorizedRequest(path: "/api/comments/\(id)", method: "PUT")
        request.httpBody = formBody(["content": content])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        return try await send(request)
    }

    // MARK: - 9. 신고

    /// One endpoint for both posts and comments — `targetType` says which.
    /// The server rejects a second report of the same target by the same
    /// user, and reports of already-deleted targets.
    private static func report(targetType: String, targetId: Int, reason: ReportReason) async throws {
        var request = authorizedRequest(path: "/api/reports", method: "POST")
        request.httpBody = formBody([
            "targetType": targetType,
            "targetId": String(targetId),
            "reason": reason.rawValue
        ])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        try await send(request)
    }

    static func reportComment(id: Int, reason: ReportReason) async throws {
        try await report(targetType: "COMMENT", targetId: id, reason: reason)
    }

    static func reportPost(id: Int, reason: ReportReason) async throws {
        try await report(targetType: "POST", targetId: id, reason: reason)
    }

    /// ADMIN only — reports not yet resolved, newest first. One row per
    /// report; the app groups them by target (`ReportGroup`).
    static func fetchPendingReports() async throws -> [Report] {
        try await send(authorizedRequest(path: "/api/reports/pending", method: "GET"))
    }

    /// ADMIN only — every report, pending and resolved, newest first.
    static func fetchAllReports() async throws -> [Report] {
        try await send(authorizedRequest(path: "/api/reports", method: "GET"))
    }

    /// ADMIN only — marks one report `RESOLVED`. Does nothing else: deleting
    /// or banning are separate calls the admin screen makes first.
    @discardableResult
    static func resolveReport(id: Int) async throws -> Report {
        try await send(authorizedRequest(path: "/api/reports/\(id)/resolve", method: "POST"))
    }

    // MARK: - 5. 활동 정지

    /// ADMIN only. `days == nil` bans permanently. A 학번 that never signed
    /// in to the app fails with 500 ("사용자를 찾을 수 없습니다").
    static func banUser(studentId: String, days: Int?, reason: String) async throws {
        var query = ["reason": reason]
        if let days { query["days"] = String(days) }
        try await send(authorizedRequest(path: "/api/admin/users/\(studentId)/ban", method: "POST", query: query))
    }

    /// ADMIN only. Same 500 as `banUser` for an unknown 학번.
    static func unbanUser(studentId: String) async throws {
        try await send(authorizedRequest(path: "/api/admin/users/\(studentId)/unban", method: "POST"))
    }

    // MARK: - 3. 학생회공지

    static func fetchCouncilNotices() async throws -> [CouncilNotice] {
        try await send(authorizedRequest(path: "/api/notices/council", method: "GET"))
    }

    /// ADMIN only. The author isn't typed on screen — it's the signed-in
    /// admin's `studentId`/`name` from `CurrentUserSession`. `image` is an
    /// already-shrunk JPEG (see `UploadImagePreparer` — the server rejects
    /// files over 1MB); nil leaves the part out and the server stores
    /// `imageUrl: null`. `eventDate`: `.none` sends no date (no event date),
    /// `.set` sends `eventStartDate` (+ `eventEndDate` for a period). A
    /// bad date range comes back as `badStatus(400)`.
    static func createCouncilNotice(
        title: String,
        content: String,
        image: Data?,
        eventDate: EventDateChange = .none
    ) async throws -> CouncilNotice {
        let dateFields = eventDate.formFields(allowsClear: false)
        #if DEBUG
        if MockServer.mocksCouncilCompose {
            return try MockServer.councilNoticeResponse(
                method: "POST", path: "/api/notices/council",
                fields: ["title": title, "content": content].merging(dateFields) { $1 },
                hasImage: image != nil
            )
        }
        #endif
        guard let profile = await CurrentUserSession.shared.profile else { throw CyncAPIError.unauthorized }
        var request = authorizedRequest(path: "/api/notices/council", method: "POST")
        setMultipartBody(
            &request,
            fields: ["title": title, "content": content, "authorId": profile.studentId, "authorName": profile.name]
                .merging(dateFields) { $1 },
            image: image
        )
        return try await send(request)
    }

    /// ADMIN only. `image` replaces the current one; nil keeps it — the
    /// server has no way to remove a notice's image. `eventDate`: `.none`
    /// keeps the current date, `.set` replaces it, `.clear` removes it.
    static func updateCouncilNotice(
        id: Int,
        title: String,
        content: String,
        image: Data?,
        eventDate: EventDateChange = .none
    ) async throws -> CouncilNotice {
        let fields = ["title": title, "content": content].merging(eventDate.formFields(allowsClear: true)) { $1 }
        #if DEBUG
        if MockServer.mocksCouncilCompose {
            return try MockServer.councilNoticeResponse(
                method: "PUT", path: "/api/notices/council/\(id)", fields: fields, hasImage: image != nil
            )
        }
        #endif
        var request = authorizedRequest(path: "/api/notices/council/\(id)", method: "PUT")
        setMultipartBody(&request, fields: fields, image: image)
        return try await send(request)
    }

    /// ADMIN only.
    static func deleteCouncilNotice(id: Int) async throws {
        try await send(authorizedRequest(path: "/api/notices/council/\(id)", method: "DELETE"))
    }

    // MARK: - 3b. 학과공지 (크롤링)

    static func fetchSchoolNotices() async throws -> [SchoolNotice] {
        try await send(authorizedRequest(path: "/api/notices/school", method: "GET"))
    }

    static func fetchNoticeTranslation(for target: NoticeTranslationTarget) async throws -> NoticeTranslationResponse {
        var request = authorizedRequest(
            path: "\(target.board.rawValue)/\(target.id)",
            method: "GET",
            query: ["lang": "en"]
        )
        // The backend allows up to 60 seconds for the translation provider.
        request.timeoutInterval = 75
        return try await send(request)
    }

    // MARK: - 4. 사물함

    /// Every locker. `mine` marks the caller's own; `currentUserId` comes
    /// only for an admin or for that own locker.
    static func fetchAllLockers() async throws -> [Locker] {
        #if DEBUG
        if let mock = MockServer.lockerResponse(path: "/api/lockers") { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/lockers", method: "GET"))
    }

    static func fetchAvailableLockers() async throws -> [Locker] {
        try await send(authorizedRequest(path: "/api/lockers/available", method: "GET"))
    }

    static func applyLocker(id: Int) async throws -> Locker {
        try await send(authorizedRequest(path: "/api/lockers/\(id)/apply", method: "POST"))
    }

    /// ADMIN only — every locker waiting for approval (`PENDING`).
    static func fetchPendingLockers() async throws -> [Locker] {
        #if DEBUG
        if let mock = MockServer.lockerResponse(path: "/api/lockers/pending") { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/lockers/pending", method: "GET"))
    }

    /// ADMIN only — every `IN_USE` locker (학번, 비밀번호, 배정일), by number.
    /// Not used by the admin screen yet: its 사용 중 tab filters the full
    /// list so the summary, tabs and map share one source.
    static func fetchInUseLockers() async throws -> [Locker] {
        #if DEBUG
        if let mock = MockServer.lockerResponse(path: "/api/lockers/in-use") { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/lockers/in-use", method: "GET"))
    }

    /// ADMIN only — 학기 말 전체 반납 preview (`confirm=false`): how many
    /// lockers it would touch. Changes nothing.
    static func previewReturnAll(includePending: Bool) async throws -> ReturnAllResult {
        try await returnAll(confirm: false, includePending: includePending)
    }

    /// ADMIN only — returns every `IN_USE` locker (and, with
    /// `includePending`, cancels every `PENDING` request). Can't be undone.
    static func executeReturnAll(includePending: Bool) async throws -> ReturnAllResult {
        try await returnAll(confirm: true, includePending: includePending)
    }

    private static func returnAll(confirm: Bool, includePending: Bool) async throws -> ReturnAllResult {
        #if DEBUG
        if let mock = MockServer.returnAllResponse(confirm: confirm, includePending: includePending) { return mock }
        #endif
        return try await send(authorizedRequest(
            path: "/api/lockers/return-all",
            method: "POST",
            query: ["confirm": String(confirm), "includePending": String(includePending)]
        ))
    }

    /// ADMIN only — `PENDING` → `IN_USE`; the student can now see the
    /// password. `assignedAt` becomes the approval time.
    static func approveLocker(id: Int) async throws -> Locker {
        try await send(authorizedRequest(path: "/api/lockers/\(id)/approve", method: "POST"))
    }

    /// ADMIN only — turns the request down; the locker goes back to
    /// `AVAILABLE` and the student has to apply again.
    static func rejectLocker(id: Int) async throws -> Locker {
        try await send(authorizedRequest(path: "/api/lockers/\(id)/reject", method: "POST"))
    }

    /// The student themself or an ADMIN — `IN_USE` → `AVAILABLE`. Nothing
    /// returns a locker automatically; it stays `IN_USE` until this.
    static func returnLocker(id: Int) async throws -> Locker {
        try await send(authorizedRequest(path: "/api/lockers/\(id)/return", method: "POST"))
    }

    /// The only statuses an admin may set directly — `IN_USE`/`PENDING`
    /// come from approve/apply, and the server rejects them here (500).
    enum AdminSettableLockerStatus: String {
        case broken = "BROKEN"
        case available = "AVAILABLE"
    }

    /// ADMIN only — mark a locker 고장 or back to 빈 칸.
    static func setLockerStatus(id: Int, status: AdminSettableLockerStatus) async throws -> Locker {
        try await send(authorizedRequest(
            path: "/api/lockers/\(id)/status",
            method: "PATCH",
            query: ["status": status.rawValue]
        ))
    }

    // MARK: - 8. 앱 공지사항

    /// Every Cync 공지, newest first. No login needed.
    static func fetchAppNotices() async throws -> [AppNotice] {
        try await send(authorizedRequest(path: "/api/app-notices", method: "GET"))
    }

    /// Cync 공지 flagged to pop up at app launch. No login needed. The
    /// server's order isn't newest-first — callers sort (see
    /// `AppNoticePopupController`). DEBUG builds launched with
    /// `-mockPopupNotices` get `MockServer`'s fixtures instead.
    static func fetchPopupNotices() async throws -> [AppNotice] {
        #if DEBUG
        if let mock = MockServer.popupNotices { return mock }
        #endif
        return try await send(authorizedRequest(path: "/api/app-notices/popup", method: "GET"))
    }

    /// ADMIN only.
    static func createAppNotice(title: String, content: String, isPopup: Bool) async throws -> AppNotice {
        var request = authorizedRequest(path: "/api/app-notices", method: "POST")
        request.httpBody = formBody(["title": title, "content": content, "isPopup": String(isPopup)])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        return try await send(request)
    }

    /// ADMIN only. Title, content and `isPopup` are all replaced — there's
    /// no popup-only endpoint, so turning the popup on/off re-sends the
    /// current title and content.
    static func updateAppNotice(id: Int, title: String, content: String, isPopup: Bool) async throws -> AppNotice {
        var request = authorizedRequest(path: "/api/app-notices/\(id)", method: "PUT")
        request.httpBody = formBody(["title": title, "content": content, "isPopup": String(isPopup)])
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        return try await send(request)
    }

    /// ADMIN only. Answers in plain text ("삭제 완료").
    static func deleteAppNotice(id: Int) async throws {
        try await send(authorizedRequest(path: "/api/app-notices/\(id)", method: "DELETE"))
    }

    // MARK: - 6. 학사일정

    static func fetchAcademicSchedules() async throws -> [AcademicSchedule] {
        try await send(authorizedRequest(path: "/api/academic-schedule", method: "GET"))
    }
}
