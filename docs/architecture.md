# 아키텍처

```mermaid
flowchart LR
    App[SwiftUI iOS 앱] -->|REST API| Backend[Spring Boot 백엔드]
    Backend -->|공지 및 번역 캐시| DB[(Azure MySQL)]
    Backend -->|공지 번역 및 본문 정리| Gemini[Gemini API]
```

## 공지 처리

- Spring Boot 백엔드는 3시간마다 학과 공지를 수집해 MySQL에 저장합니다. 본문 정리가 활성화된 경우 Gemini가 줄바꿈과 문단을 정리하며, 백엔드는 수집한 본문과 정리본을 각각 보관합니다.
- iOS 앱은 백엔드에서 공지 목록과 상세 정보를 조회합니다. 사용자가 **AI 번역**을 누르면 백엔드가 먼저 MySQL의 번역 캐시를 확인하고, 번역이 필요하면 설정된 AI API를 호출합니다.
- 운영 백엔드는 Azure App Service에 배포합니다. [공지 AI 번역 및 본문 정리 설정](NOTICE_TRANSLATION.md)
