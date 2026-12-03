# Anissia Web

```sh
npm ci
npm run dev
npm run dev -- --mode prod-server-api
npm test
npm run build
npm run cf:preview
```

기본 개발 서버는 `localhost:5173`, [로컬 API](../anissia-core)는 `localhost:8001`이다. `prod-server-api` 모드는 운영 API를 사용한다. `/admin/`은 운영자 권한이 필요하며 `/schedule/{2026,2024,2015,2009}`에서 편성표를 본다.

빌드 결과는 `dist/`에 생성된다. 앱 JS·CSS는 각각 한 파일로 묶고 해시 자산은 1년 캐시한다. HTML과 SPA 대체 응답은 재검증한다. `cf:preview`는 Cloudflare Workers 정적 자산을 로컬에서 검증한다. 전송 압축은 Cloudflare가 처리한다.

편성표·자막 공개 조회는 매번 API를 호출하며 DAT 인증을 보내지 않는다. 편성표 미리보기는 Vue로 표시하며 외부 iframe과 색상 코드를 지원한다.

빈 작품 위키는 작성 프롬프트를 제공한다. `public/llms.txt`가 [작성 규격](public/wiki-new.txt)을 안내하며 두 파일은 UTF-8 텍스트로 제공된다. 위키 권한·API·스키마 변경 시 규격도 갱신한다.
