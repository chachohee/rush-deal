# RushDeal 전체 흐름 테스트 가이드

관리자 / 판매자 / 사용자 시나리오로 회원가입 → 상품 등록 → 타임딜 운영 → 사용자 주문/결제까지 한 번에 검증하는 가이드입니다.

> **전제:** `./start-local.sh` 로 모든 서비스가 가동 중이어야 합니다. 게이트웨이 헬스체크가 200이 될 때까지 기다리세요.
> ```bash
> curl -s http://localhost:8080/actuator/health | jq .status
> ```

---

## 0. 한 번에 시드 데이터 만들기

```bash
./scripts/seed-test-data.sh
```

스크립트가 자동으로 다음을 생성합니다.

| 항목 | 내용 |
|------|------|
| 계정 | `master@rushdeal.com` / `seller@rushdeal.com` / `user@rushdeal.com` (비밀번호 공통 `pass1234!`) |
| 상품 | 5개 (이미지 포함, 사이즈 S/M/L 옵션) |
| 타임딜 | SCHEDULED 2, IN_PROGRESS 2, ENDED 1 |
| 재고 | 타임딜당 100개 |
| 대기열 정책 | 진행중·예정 타임딜 4개에 QueuePolicy 자동 등록 (대기열 진입 선결 조건) |
| 사용자 부가 데이터 | 포인트 100,000 P · 기본 배송지 |
| Queue Redis | 이전 실행 잔여 토큰 자동 정리 (FLUSHDB) |
| Elasticsearch | 인덱스 삭제 후 timedeal-service 재시작으로 재색인 |

> 스크립트는 멱등성을 가지지 않으니, 다시 실행하기 전에는 DB 를 초기화하거나 `docker-compose -f docker-compose-app.yml down -v` 로 볼륨까지 지워주세요.

---

## 1. 역할별 수동 흐름

### 1-A. 관리자 (MASTER)

```bash
# 회원가입 (이미 했다면 스킵). MASTER 로는 가입할 수 없으므로 USER 로 가입한 뒤 DB 에서 역할을 바꾼다
curl -X POST http://localhost:8080/api/v1/auth/signup \
  -H "Content-Type: application/json" \
  -d '{"email":"master@rushdeal.com","password":"pass1234!","name":"관리자","role":"USER"}'
docker exec rushdeal_postgres psql -U rushdeal -d rushdeal \
  -c "UPDATE user_schema.p_user SET role='MASTER' WHERE email='master@rushdeal.com';"

# 로그인 → accessToken 획득
MASTER=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"master@rushdeal.com","password":"pass1234!"}' | jq -r .accessToken)
```

권한: 상품/타임딜/재고/감사 로그/대기열 정책 모두 접근. UI 는 `/admin` 메뉴.

### 1-B. 판매자 (SELLER)

```bash
curl -X POST http://localhost:8080/api/v1/auth/signup \
  -H "Content-Type: application/json" \
  -d '{"email":"seller@rushdeal.com","password":"pass1234!","name":"판매자","role":"SELLER"}'

SELLER=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"seller@rushdeal.com","password":"pass1234!"}' | jq -r .accessToken)
```

#### 상품 등록 (이미지 선택)

```bash
# (선택) 이미지 업로드 — multipart, 반환된 imageUrl 을 다음 요청에 사용
IMG=$(curl -s -X POST http://localhost:8080/api/v1/products/images \
  -H "Authorization: Bearer $SELLER" \
  -F "file=@/path/to/photo.jpg" | jq -r .imageUrl)

curl -X POST http://localhost:8080/api/v1/products \
  -H "Authorization: Bearer $SELLER" \
  -H "Content-Type: application/json" \
  -d "{
    \"companyName\": \"러시딜브랜드\",
    \"productName\": \"기본 티셔츠\",
    \"description\": \"부드러운 면 100%\",
    \"price\": 29000,
    \"category\": \"CLOTHES\",
    \"imageUrl\": \"$IMG\",
    \"optionRequests\": [
      {\"size\":\"S\",\"color\":\"BLACK\"},
      {\"size\":\"M\",\"color\":\"BLACK\"},
      {\"size\":\"L\",\"color\":\"BLACK\"}
    ]
  }"
```

#### 타임딜 등록 (SCHEDULED 상태로 만들고 시간으로 자동 전환)

```bash
# 1시간 후 시작 / 24시간 후 종료
START=$(date -u -v+60M '+%Y-%m-%dT%H:%M:%SZ' 2>/dev/null || date -u -d '+60 minutes' '+%Y-%m-%dT%H:%M:%SZ')
END=$(date -u -v+1440M '+%Y-%m-%dT%H:%M:%SZ' 2>/dev/null || date -u -d '+1440 minutes' '+%Y-%m-%dT%H:%M:%SZ')

curl -X POST http://localhost:8080/api/v1/timedeals \
  -H "Authorization: Bearer $SELLER" \
  -H "Content-Type: application/json" \
  -d "{
    \"title\": \"기본 티셔츠 핫딜\",
    \"description\": \"한정 수량 30% 할인\",
    \"discountPrice\": 19000,
    \"limitQuantity\": 5,
    \"startAt\": \"$START\",
    \"endAt\": \"$END\",
    \"status\": \"SCHEDULED\",
    \"productId\": \"<위에서 받은 productId>\"
  }"
```

> 타임딜은 **시작 시각이 미래**여야만 등록할 수 있습니다 (`@Future` 검증). 즉시 IN_PROGRESS 인 타임딜을 만들어 테스트하려면 시드 스크립트가 하는 것처럼 DB 의 `start_at` / `status` 를 직접 수정해야 합니다.

#### 재고 등록 (현재 MASTER 권한 필요)

```bash
curl -X POST http://localhost:8080/api/v1/stocks \
  -H "Authorization: Bearer $MASTER" \
  -H "Content-Type: application/json" \
  -d '{"productId":"<타임딜 상품 ID>","totalStock":100}'
```

> `productId` 에는 상품 ID 가 아니라 **타임딜 상품 ID** 를 넣습니다. 타임딜 상세 응답의 `timeDealProdutResultList[].id` 이고, 옵션마다 하나씩 등록합니다.

#### 대기열 정책 등록 (대기열 진입 선결 조건 — MASTER 권한)

타임딜 상품에 QueuePolicy 가 없으면 대기열 진입 시 `NO_TIMEDEAL_PRODUCT` 오류가 발생합니다.

```bash
curl -X POST http://localhost:8080/api/v1/queue/policies \
  -H "Authorization: Bearer $MASTER" \
  -H "Content-Type: application/json" \
  -d '{
    "productId": "<상품 ID>",
    "dealName": "기본 티셔츠 정책",
    "status": "RUNNING",
    "startTime": "<타임딜 startAt>",
    "endTime": "<타임딜 endAt>",
    "maxCapacity": 1000,
    "limitSize": 50,
    "queueGap": 5,
    "ttl": 300
  }'
```

> 시드 스크립트(`./scripts/seed-test-data.sh`)를 사용하면 이 단계가 자동으로 처리됩니다.

#### 셀러 대시보드

브라우저: `http://localhost:3001/seller`
- 진행 중 / 예정 / 마감 타임딜 KPI 카운트
- 누적 / 7일 매출 · 주문 집계
- 재고 부족 알림 (10개 미만 자동 표시)
- 최근 등록 타임딜 · 상품 5개

### 1-C. 사용자 (USER)

```bash
curl -X POST http://localhost:8080/api/v1/auth/signup \
  -H "Content-Type: application/json" \
  -d '{"email":"user@rushdeal.com","password":"pass1234!","name":"사용자","role":"USER"}'

USER=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"user@rushdeal.com","password":"pass1234!"}' | jq -r .accessToken)
```

#### 배송지 등록

```bash
curl -X POST http://localhost:8080/api/v1/users/me/addresses \
  -H "Authorization: Bearer $USER" \
  -H "Content-Type: application/json" \
  -d '{
    "recipientName":"사용자",
    "recipientPhone":"01012345678",
    "zipCode":"06234",
    "addressBase":"서울특별시 강남구 테헤란로 123",
    "addressDetail":"4층 401호",
    "deliveryMessage":"문 앞에 놓아주세요"
  }'
```

#### 포인트 충전

현재 외부 결제 충전 API 는 노출되어 있지 않습니다. 테스트 환경에서는 시드 스크립트가 DB 에 직접 적립합니다.

```sql
-- 포인트 잔액은 p_point_history 의 latest balance_after
INSERT INTO user_schema.p_point_history
  (id, user_id, type, amount, balance_after, created_at, confirmed_at)
VALUES
  (gen_random_uuid(), <userId>, 'EARN', 100000, 100000, NOW(), NOW());
```

---

## 2. 사용자 주문 & 결제 흐름

진행중 타임딜이 1개 이상 있다고 가정합니다 (시드 데이터로 자동 생성).

### 2-A. 브라우저 흐름 (권장)

1. `http://localhost:3001` 에서 `user@rushdeal.com` 로그인
2. 상단의 **TIMEDEAL** 클릭 → "진행중" 탭에서 카드 선택
3. 상세 페이지에서 **대기열 진입** 클릭
4. 순위가 "활성화 (ACTIVE)" 로 변경되면 수량 / 포인트 입력
5. **주문** 버튼 클릭 → 주문 접수 완료 (상태: `PENDING`)
6. 결제 페이지로 이동 → PortOne 결제창에서 카드 결제
7. 결제 완료 → PortOne 웹훅이 payment-service 에 전달 → 상태 `PAID` 로 전환
8. `/orders` 에서 주문 내역 / 상태 확인

> PortOne 샌드박스 환경에서는 테스트 카드 번호를 사용하면 실제 결제 없이 `PAID` 상태까지 검증할 수 있습니다.

### 2-B. API 흐름 (curl)

```bash
TIMEDEAL_ID=<진행중 타임딜 ID>
PRODUCT_ID=<해당 타임딜의 상품 ID>

# (1) 대기열 진입 → token 발급
TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/queues/enter \
  -H "Authorization: Bearer $USER" \
  -H "Content-Type: application/json" \
  -d "{\"productId\":\"$PRODUCT_ID\"}" | jq -r '.data.token')

# (2) 순위 조회 — status 가 ACTIVE 가 될 때까지 폴링 (스케줄러가 활성화)
curl -s "http://localhost:8080/api/v1/queues/rank?productId=$PRODUCT_ID" \
  -H "Authorization: Bearer $USER" \
  -H "X-Queue-Token: $TOKEN"

# (3) ACTIVE 상태가 되면 — TimeDealDetail 의 timeDealProdutResultList[0].stockId 가 timeDealStockId (재고를 등록해야 생김)
STOCK_ID=$(curl -s "http://localhost:8080/api/v1/timedeals/$TIMEDEAL_ID" \
  -H "Authorization: Bearer $USER" | jq -r '.timeDealProdutResultList[0].stockId')

# (4) 주문 생성 (포인트 19000 전액 사용 예시)
SAGA_ID=$(curl -s -X POST http://localhost:8080/api/v1/orders \
  -H "Authorization: Bearer $USER" \
  -H "Content-Type: application/json" \
  -H "X-Queue-Token: $TOKEN" \
  -d "{
    \"timeDealId\": \"$TIMEDEAL_ID\",
    \"productId\": \"$PRODUCT_ID\",
    \"orderItems\": [{\"timeDealStockId\":\"$STOCK_ID\",\"quantity\":1}],
    \"pointUsed\": 19000,
    \"shippingInfo\": {
      \"recipientName\":\"사용자\",
      \"recipientPhone\":\"01012345678\",
      \"zipCode\":\"06234\",
      \"addressBase\":\"서울특별시 강남구 테헤란로 123\",
      \"addressDetail\":\"4층 401호\",
      \"deliveryMessage\":\"문 앞에 놓아주세요\"
    }
  }" | jq -r '.data.sagaId')

# (5) 주문은 비동기로 처리된다. status 가 COMPLETED 가 되면 orderId 를 쓸 수 있다
curl -s "http://localhost:8080/api/v1/orders/saga/$SAGA_ID" \
  -H "Authorization: Bearer $USER" | jq '.data | {status, orderId, errorMessage}'
ORDER_ID=<위에서 받은 orderId>
```

주문이 만들어지면 상태는 `PENDING`(결제 대기)이고, 15분 안에 결제하지 않으면 자동으로 취소됩니다.

### 2-C. 결제 단계

```bash
# (6) 결제 준비 — 결제 금액과 portOnePaymentId 반환
#     포인트로 전액 결제하면 portOnePaymentId 가 null 이고 주문이 바로 PAID 가 된다
curl -s -X POST "http://localhost:8080/api/v1/orders/$ORDER_ID/payment" \
  -H "Authorization: Bearer $USER"

# (7) 브라우저의 PortOne 결제창에서 결제 완료 후 웹훅으로 자동 처리됨
#     API 직접 검증 시: portOnePaymentId 를 결제 완료 엔드포인트로 전달
curl -s -X POST "http://localhost:8080/api/v1/payments/complete" \
  -H "Authorization: Bearer $USER" \
  -H "Content-Type: application/json" \
  -d "{\"portOnePaymentId\":\"$PORT_ONE_PAYMENT_ID\"}"
```

결제 완료 후 주문 상태 확인:
```bash
curl -s "http://localhost:8080/api/v1/orders/$ORDER_ID" \
  -H "Authorization: Bearer $USER" | jq '.data.orderStatus'
# → "PAID"
```

> **PortOne 설정**: `.env` 의 `PORTONE_API_SECRET`, `PORTONE_STORE_ID`, `PORTONE_CHANNEL_KEY` 를 채워야 결제가 동작합니다. PortOne 콘솔에서 샌드박스(테스트) 채널을 등록하면 실제 결제 없이 검증할 수 있습니다.

### 2-D. 구매 확정

```bash
# (8) 사용자가 직접 확정 (또는 결제 후 7일 자동 확정)
curl -X POST "http://localhost:8080/api/v1/orders/$ORDER_ID/confirm" \
  -H "Authorization: Bearer $USER"
```

---

## 3. 시나리오별 검증 포인트

| 시나리오 | 확인 위치 |
|----------|-----------|
| 타임딜 상태 자동 전환 | `/timedeals` 에 진행중/예정/마감 카드 노출, 셀러 대시보드 KPI 카운트 |
| 검색 (Elasticsearch + nori) | `/search` 에서 한글 키워드 입력 → 토큰화된 결과 |
| 관심 등록 | 카드의 ♡ 클릭 → `/interested` 에서 확인 |
| 알림 | 종 아이콘 (WebSocket STOMP, 타임딜 시작 / 주문 상태 변경 등) |
| 재고 차감 | 셀러 대시보드 "재고 부족" 표, 또는 master 의 `/admin/stocks` |
| 셀러 매출 / 주문 집계 | `/seller` 대시보드의 누적 / 7일 카드 |
| 감사 로그 | master 의 `/admin/audits` |

---

## 4. 자주 부딪히는 함정

1. **타임딜 등록 시 `startAt` 검증 오류**: `@Future` 가 적용되어 있어 현재 시각 이후만 허용. 즉시 활성화는 DB 수정으로만 가능합니다.
2. **대기열 진입 `NO_TIMEDEAL_PRODUCT`**: 타임딜 상품에 QueuePolicy 가 없으면 발생합니다. 시드 스크립트가 자동 등록하지만 수동 테스트 시 MASTER 토큰으로 `/api/v1/queue/policies` 에 정책을 먼저 등록하세요.
3. **결제 실패 (400 / 500)**: `.env` 의 `PORTONE_API_SECRET`, `PORTONE_STORE_ID`, `PORTONE_CHANNEL_KEY` 가 비어 있으면 실패합니다. PortOne 콘솔에서 샌드박스 채널을 등록하고 키를 채워야 합니다.
4. **WebSocket 503**: API Gateway 가 spring-webflux 가 아닌 spring-web 의존성을 받으면 충돌 발생. 현재 빌드는 Netty 로 통일되어 있고, 변경 시 회귀에 주의.
5. **검색 결과 비어 있음**: Elasticsearch 데이터는 타임딜 인덱서가 채웁니다. 컨테이너 재시작 후에는 인덱스가 비어 있을 수 있으니 `/api/v1/timedeals` 가 응답하는지 먼저 확인하고, timedeal-service 를 재시작하면 부트스트랩 재색인이 실행됩니다.
6. **사용자에 포인트 없음**: 위 SQL 로 직접 적립하거나 시드 스크립트 사용.
7. **`USER_ALREADY_IN_WAITING_QUEUE`**: 이전 테스트의 대기열 토큰이 Redis 에 남아 있는 경우입니다. 시드 스크립트가 실행 시 FLUSHDB 로 정리하며, 수동 정리 시 `docker exec rushdeal_queue_redis redis-cli FLUSHDB`.

---

## 5. 자동화 통합 테스트 실행

수동 흐름과 별개로, 각 서비스에는 Testcontainers 기반 통합 테스트가 준비되어 있습니다. **실행 중인 Docker 서비스와 무관하게** 독립 컨테이너를 띄워 검증하므로, 로컬 서비스를 내리지 않아도 됩니다.

> **M1/M2 MacBook Air 8 GB 등 메모리가 부족한 환경**에서도 `docker-compose-app.yml` 없이 이 명령만으로 전체 검증이 가능합니다. 자세한 시스템 요구사항은 [LOCAL_SETUP.md](../LOCAL_SETUP.md) 참고.

```bash
./gradlew clean test --max-workers=1 --continue
```

| 옵션 | 이유 |
|---|---|
| `clean` | 이전 캐시로 인한 UP-TO-DATE 스킵 방지 |
| `--max-workers=1` | 서비스별 Kafka Testcontainer 병렬 기동 시 OOM 방지 — 반드시 지정 |
| `--continue` | 한 서비스 실패 시에도 나머지 서비스 계속 실행 |

### 예상 결과

```
BUILD SUCCESSFUL
55 actionable tasks: 55 executed
```

20개 테스트 클래스, 110개 케이스 전부 통과 (약 6분 소요). 전체 목록은 `README.md` → `🧪 테스트 자동화` 섹션 참고.

### 특정 서비스만 재실행

```bash
# 예: order-service 단독 재실행
./gradlew :order-service:test --rerun-tasks
```

---

## 6. 정리 방법

테스트 종류에 따라 정리 범위가 다릅니다. 자세한 내용은 [LOCAL_SETUP.md — 테스트 후 초기화](../LOCAL_SETUP.md#테스트-후-초기화) 참고.

| 케이스 | 정리 방법 |
|---|---|
| 자동화 통합 테스트 후 | 불필요 (Testcontainers 자동 정리) |
| 수동 테스트 후 Redis만 초기화 | `docker exec rushdeal_queue_redis redis-cli FLUSHDB` 외 1줄 |
| 전체 리셋 (DB 포함) | `docker-compose -f docker-compose-app.yml down -v && ./start-local.sh` |

```bash
# 서비스만 중지 (데이터 보존)
./stop-local.sh

# 데이터까지 완전 초기화
docker-compose -f docker-compose-app.yml down -v
```

다시 시작 후 `./scripts/seed-test-data.sh` 만 돌리면 위 흐름을 그대로 재현할 수 있습니다.
