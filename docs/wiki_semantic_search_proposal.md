# 애니메이션 위키 의미 검색

`/anime/list/{page}?q=…`는 제목·원제가 첫 키워드 결과와 일치하면 기존 순서를 유지한다. 제목 일치가 없는 자연어 검색은 Nori와 벡터 kNN 결과를 RRF로 결합한다. `searchMode: semantic`인 결과는 `semanticExcerpt`를 제공한다. `#장르`, `@자막제작자`, `/완결` 필터는 두 검색에 적용한다.

## 색인과 검색

- Spring AI `EmbeddingModel`에서 로컬 ONNX INT8 `multilingual-e5-small`을 사용한다. 모델·토크나이저는 리비전을 고정하고 시작 시 체크섬을 확인한다. `query: `·`passage: ` 접두사, 마스크 평균 풀링과 L2 정규화를 적용한다.
- 현재 위키의 본문·각주·이미지 설명을 제목·원제·장르와 함께 문단/문장 단위로 나눈다. 접두사를 포함해 청크당 최대 224토큰, 겹침 최대 24토큰이다. 템플릿 본문과 과거 리비전은 초기 범위에서 제외한다.
- Elasticsearch 문서 하나에 작품의 청크를 저장한다. `chunks.embedding`은 384차원 float `dense_vector`, `cosine`, `int8_hnsw`다. kNN은 작품마다 가장 잘 맞는 청크를 선택한다.
- kNN 후보 200개에서 유사도 0.84 이상의 작품을 최대 16개 가져온다. 최고 점수와 0.012 이내인 최대 8개를 키워드 상위 50개와 결합한다. 결과를 최대 60초 캐시하고 후보 내에서 페이지를 나눈다.
- 변경·삭제는 영속 대기열로 동기화한다. 전체갱신은 동일 입력·모델의 벡터를 재사용하고 초기화는 전부 다시 계산한다. 모델·토크나이저·전처리 변경 시 새 색인을 검증한 뒤 읽기 별칭과 질의 모델을 함께 전환한다.
- 질의는 한 번에 하나씩 처리하며 대기열은 최대 4건이다. 포화·실패 또는 900ms 초과 시 키워드 검색을 사용한다.

## 배포와 복구

1. MariaDB, Elasticsearch 색인·별칭, 위키 파일, JAR을 백업한다. [마이그레이션 SQL](../anissia-core/data/wiki-semantic-search.sql)로 `wiki_semantic_sync`와 `wiki_semantic_state`를 추가한다.
2. `ANISSIA_SEARCH_SEMANTIC_ENABLED=true`, `ANISSIA_SEARCH_SEMANTIC_BACKFILL=true`, `ANISSIA_SEARCH_SEMANTIC_EMBEDDING_DIR`로 초기 색인을 등록한다. 재시작해도 대기열은 이어진다.
3. 대기·실패 작업이 0이고 MariaDB의 대상 수와 Elasticsearch 부모 문서 수가 일치하면 읽기 별칭 `anissia_wiki_semantic`을 `anissia_wiki_semantic_v1`에 연결한다. 쓰기 별칭은 `anissia_wiki_semantic_write`다.
4. 운영기록의 `/검색엔진 전체갱신`과 `/검색엔진 초기화`로 재색인한다. 진행과 완료는 운영기록에서 확인한다.
5. 읽기 별칭을 제거하면 캐시 만료 후 키워드 검색으로 복귀한다. 배포를 복구할 때는 백업 JAR로 교체하고 의미 검색 systemd 설정을 제거한다.

2026-11-22에 위키 3,569개·청크 15,128개를 색인했다. 작품 ID·리비전을 대조했고 공개 API의 자연어 검색·발췌문·완결 필터·페이지 이동을 확인했다.

## 후속 평가

한국어 질의 50~100개로 키워드·벡터·결합 검색을 비교한다. E5 FP32/INT8과 벡터 양자화의 영향을 각각 Recall@10·nDCG@10으로 측정한다. 초기 색인과 검색이 겹칠 때의 p50/p95, RSS, 스왑, 대기열 및 재시도도 확인한다. 모델 비교 후보는 다국어 MiniLM과 BGE-m3-ko다.
