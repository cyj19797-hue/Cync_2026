# Cync

SwiftUI iOS 앱과 Spring Boot 백엔드로 구성된 모노레포입니다.

## 구조

```
Cync/
├── ios/          # iOS 앱 (SwiftUI)
├── backend/      # Spring Boot API 서버
├── docs/         # API · 아키텍처 문서
├── .gitignore
└── README.md
```

## 빠른 시작

### 백엔드 테스트 및 빌드

```bash
cd backend
./gradlew test bootJar
```

Windows에서는 `.\gradlew.bat test bootJar`를 실행하세요.

### iOS

1. Xcode에서 `ios/Cync.xcodeproj` 열기
2. 시뮬레이터 또는 실기기에서 Run

## 문서

- [아키텍처](docs/architecture.md)
- [API](docs/API.md)
- [공지 AI 번역 및 본문 정리 설정](docs/NOTICE_TRANSLATION.md)

## 환경 변수

백엔드 환경 변수는 [설정 예시](backend/.env.example)를 참고해 실행 환경에 지정하세요.
