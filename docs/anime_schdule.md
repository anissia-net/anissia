# 애니메이션 편성표 API

기본 URL은 `https://api.anissia.net`이다. 성공 응답은 `{"code":"ok","data":[...]}`다. 날짜·시각은 Asia/Seoul(+09:00) 기준이며 브라우저에서 CORS로 직접 요청할 수 있다.

## 편성표

`GET /anime/schedule/{week}` · `0~6` 일~토, `7` 기타, `8` 신작.

| 필드 | 형식 | 설명 |
| --- | --- | --- |
| `animeNo` | 정수 | 작품 번호. 자막 조회에 사용 |
| `status` | 문자열 | `ON` 방영, `OFF` 결방 |
| `time` | 문자열 | `0~6`은 `HH:mm`, `7~8`은 `yyyy-MM-dd`. `yyyy-MM-99`는 월까지, `yyyy-99-99`는 연도만 표시 권장. 공백은 N/A |
| `subject`, `originalSubject` | 문자열 | 제목·원제. 원제는 비어 있을 수 있음 |
| `genres` | 문자열 | 쉼표로 구분한 장르 |
| `startDate`, `endDate` | 문자열 | 시작·종료일. 비어 있을 수 있음. 요일 편성표에서 시작일 ≥ 오늘이면 `[MM/DD]`, 종료일 ≤ 오늘이면 `[完]` 표시 권장 |
| `website` | 문자열 | 공식 사이트. 비어 있을 수 있음 |
| `captionCount` | 정수 | 자막 참여자 수. 약 5분 캐시되므로 최신 정보는 자막 API 사용 |

## 자막

`GET /anime/caption/animeNo/{animeNo}`

| 필드 | 형식 | 설명 |
| --- | --- | --- |
| `episode` | 문자열 | 회차. 소수 한 자리 가능, `0`은 단편 |
| `updDt` | 문자열 | 등록 시각 `yyyy-MM-dd HH:mm:ss` |
| `website` | 문자열 | 자막 링크. 공백이면 준비 중 |
| `name` | 문자열 | 자막 제작자 |

```js
const res = await fetch('https://api.anissia.net/anime/schedule/0');
const { code, data, message } = await res.json();
if (!res.ok || code !== 'ok') throw new Error(message || code);
data.forEach(({ time, subject }) => console.log(time, subject));
```
