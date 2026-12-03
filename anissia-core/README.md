# Anissia Core

JDK 25 · Kotlin · MariaDB · Elasticsearch(`analysis-nori`) · [DAT](https://dat.saro.me/svc/docker-saro-lab-dat-cms)

## 실행

```sh
./gradlew bootRun --args='--spring.profiles.active=local'
./gradlew build
java -jar build/libs/anissia-core-1.0.jar --spring.profiles.active=prod
```

프로필은 `local`, `dev`, `prod`를 지원한다. 로컬 API는 8001번 포트를 사용한다. DB 설정은 `application-local.yml`과 `../.local/anissia.properties`를 참고한다.

MariaDB 예시

```sh
docker run -d --name mariadb -p 3306:3306 \
  -e MARIADB_ROOT_PASSWORD=root -e MARIADB_DATABASE=anissia_rocks \
  -e MARIADB_USER=anissia -e MARIADB_PASSWORD=anissia \
  -v mariadb-data:/var/lib/mysql mariadb
```

Elasticsearch는 운영과 같은 메이저 버전에 `bin/elasticsearch-plugin install analysis-nori`를 적용한다. 기존 인덱스는 배포 전 매핑을 추가하고 재색인한다.
