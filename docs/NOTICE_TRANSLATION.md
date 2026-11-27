# 공지 AI 번역

학교·학생회·Cync 공지 상세에서 **AI 번역**을 누르면 제목과 본문을 영어로 번역합니다. 로그인한 사용자의 상세 요청에서만 번역을 요청합니다. 목록과 공지 팝업에는 원문이 표시됩니다.

## 백엔드 활성화

1. 운영 MySQL에 [번역 캐시 테이블 SQL](../backend/src/main/resources/db/migration/V1__create_notice_translation.sql)을 적용합니다.
2. 백엔드 실행 환경에 `AI_TRANSLATION_ENABLED=true`, `CYNC_TRANSLATION_PROVIDER=gemini`, `GEMINI_API_KEY`를 설정합니다. Azure App Service에서는 백엔드의 환경 변수에 추가합니다.
3. 백엔드를 배포하고 재시작한 뒤 앱의 공지 상세에서 **AI 번역**을 선택합니다.

| 환경 변수 | 기본값 | 역할 |
| --- | --- | --- |
| `AI_TRANSLATION_ENABLED` | `false` | 새 번역 활성화 |
| `CYNC_TRANSLATION_PROVIDER` | `openai` | 사용할 번역 제공처 `gemini` 또는 `openai` |
| `GEMINI_API_KEY` | 빈 값 | 백엔드 비밀 설정에 보관하는 Gemini 키 |
| `GEMINI_TRANSLATION_MODEL` | `gemini-3.5-flash-lite` | 서버에서 호출할 Gemini 모델 |
| `OPENAI_API_KEY` | 빈 값 | OpenAI 선택 시 사용하는 백엔드 키 |
| `OPENAI_TRANSLATION_MODEL` | `gpt-4.1-mini` | 서버에서 호출할 OpenAI 모델 |
| `AI_TRANSLATION_TIMEOUT_MS` | `20000` | 번역 요청 제한 시간 |
| `AI_TRANSLATION_MAX_OUTPUT_TOKENS` | `4096` | 요청당 최대 출력 토큰 |

Spring Boot는 `.env` 파일을 자동으로 읽지 않습니다. 새 번역을 생성할 때 설정한 제공처에 공지 제목과 본문을 보내며 API 사용료가 발생할 수 있습니다. [Gemini API 요금](https://ai.google.dev/gemini-api/docs/pricing) · [OpenAI API 요금](https://openai.com/api/pricing/)

## 상세 API

| 공지 | 영어 번역 요청 |
| --- | --- |
| 학교 | `GET /api/notices/school/{id}?lang=en` |
| 학생회 | `GET /api/notices/council/{id}?lang=en` |
| Cync | `GET /api/app-notices/{id}?lang=en` |

위 요청에는 로그인 토큰이 필요합니다. 공통 응답에는 `id`, `title`, `content`, `originalTitle`, `originalContent`, `language`, `translationStatus`가 포함됩니다. `lang=ko`는 원문을 반환합니다. 학생회 상세에서 `lang`을 생략하면 사진과 작성자 정보가 포함된 기존 응답을 반환합니다.

번역 성공 상태는 `TRANSLATED`입니다. 번역이 꺼져 있거나 요청에 실패하면 `UNAVAILABLE`과 함께 원문을 반환합니다. 본문이 비어 있는 공지와 한국어 요청은 `ORIGINAL`을 반환합니다. 앱은 번역을 기다리는 동안 원문을 계속 보여주며 실패 시 재시도할 수 있습니다.

성공한 번역은 공지 종류, ID, 언어와 원문 해시를 기준으로 캐시합니다. 제목이나 본문을 수정하면 다음 번역 요청에서 새 원문으로 번역합니다. 번역 API 호출을 끈 뒤에도 원문과 일치하는 캐시를 사용할 수 있습니다.

## 학과 공지 본문 정리

3시간 주기의 학과 공지 크롤러는 새 공지의 줄바꿈과 문단을 Gemini로 정리할 수 있습니다. 단어 순서와 숫자, 날짜, URL 등 공백을 제외한 내용이 원문과 일치할 때만 정리본을 저장합니다. 앱은 기존 `content` 필드에서 정리본을 받으며, 정리 결과가 없으면 수집한 원문을 받습니다.

1. `SHOW COLUMNS FROM school_notice LIKE 'formatted_content';`로 컬럼을 확인합니다. 컬럼이 없으면 [본문 정리 컬럼 SQL](../backend/src/main/resources/db/migration/V2__add_school_notice_formatted_content.sql)을 적용합니다.
2. 백엔드 환경에 `AI_NOTICE_FORMATTING_ENABLED=true`와 `GEMINI_API_KEY`를 설정하고 배포합니다. 번역용 Gemini 키를 공유합니다.
3. 새 공지는 다음 크롤링에서 처리됩니다. 기존 공지도 정리하려면 관리자가 `POST /api/notices/school/backfill-content`를 실행합니다. 원문이 그대로인 기존 정리본은 재사용합니다. 수동 크롤링인 `POST /api/notices/school/crawl`도 관리자 권한이 필요합니다.

본문 정리는 기본적으로 꺼져 있습니다. `GEMINI_NOTICE_FORMAT_MODEL`의 기본값은 `gemini-3.5-flash-lite`이고, `AI_NOTICE_FORMAT_TIMEOUT_MS`의 기본값은 `15000`입니다.
