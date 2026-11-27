# iOS (Cync)

SwiftUI 기반 iOS 클라이언트입니다. 앱의 메인 화면은 Spring Boot REST API를 사용합니다.

## Open

macOS에서 프로젝트를 엽니다.

```bash
open ios/Cync.xcodeproj
```

Xcode에서 Signing Team을 설정한 뒤 Run 하세요.

## Notes

- 시뮬레이터와 실기기는 기본으로 Azure 백엔드에 연결합니다.
- 다른 백엔드에서 테스트하려면 `CyncAPI.swift`의 `baseURL`을 테스트 서버 주소로 변경합니다.
- ATS에서 로컬 네트워크 HTTP를 허용합니다.
