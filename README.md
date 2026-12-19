# ⏰ Rush Deal

> 트래픽 집중 상황을 고려한 MSA 기반 타임딜 이커머스 플랫폼

![rushdeal.png](rushdeal.png)

## 목차

- [프로젝트 소개](#-프로젝트-소개)
- [프로젝트 목표](#-프로젝트-목표)
- [로컬 실행 방법](#-로컬-실행-방법)
- [주요 기능](#-주요-기능)
- [팀원 및 역할](#-팀원-및-역할)
- [기술 스택](#-기술-스택)
- [DDD 구조](#-ddd-구조-bounded-context--aggregate)
- [시스템 아키텍처](#-시스템-아키텍처)
- [주문 생성 플로우차트](#-주문-생성-플로우차트)
- [ERD](#-erd)
- [성능 검증](#-성능-검증)
- [테스트 자동화](#-테스트-자동화)
- [모니터링 대시보드](#-모니터링-대시보드)
- [프로젝트 구조](#-프로젝트-구조)

---

## 📌 프로젝트 소개

한정된 시간과 수량 안에서 주문이 집중되는 타임딜 커머스 환경의 MSA(Microservices Architecture) 기반 이커머스 플랫폼입니다.

트래픽 집중 상황에서 발생할 수 있는 **동시성·정합성·서비스 병목 문제**를 해결하기 위해 동시성 제어, 비동기 이벤트 기반 서비스 연동, Redis·Kafka·Elasticsearch·모니터링 도구를 활용한 트래픽 처리 구조를 설계하고 구현했습니다.

화면은 별도 저장소 [rush-deal-web](https://github.com/chachohee/rush-deal-web)에 있습니다.

![타임딜 목록 화면](https://raw.githubusercontent.com/chachohee/rush-deal-web/main/docs/images/timedeals.jpg)

---

## 🚩 프로젝트 목표

### 대규모 트래픽 대응
- MSA 기반 서비스 분리로 독립적 확장성 확보
- Redis Sorted Set 대기열과 Kafka 비동기 이벤트로 트래픽 집중 구간 안정화
- 재고는 DB 행 잠금, 포인트는 Redisson 분산 락으로 동시 요청을 순서대로 처리

### 검색·알림 등 사용자 경험 강화
- Elasticsearch(nori 형태소 분석)로 한국어 타임딜 검색 + 자동완성
- WebSocket/STOMP 기반 실시간 알림 + Kafka fanout으로 도메인 이벤트 → 사용자 알림 변환
- 관심 등록한 타임딜의 시작·종료 임박·품절 알림

### 배포 및 운영
- Docker 기반 서비스별 실행 환경 통일
- `docker-compose-app.yml` 단일 파일로 전체 인프라·앱·모니터링 일괄 실행
- Flyway로 명시적 DB 마이그레이션 관리 (silent schema drift 방지)
- 팀 프로젝트 당시 GitHub Actions + AWS ECS로 배포 (현재는 배포하지 않고 로컬에서 실행)

### 모니터링 시스템 구축
- Prometheus + Grafana 대시보드 3종 (서비스 헬스/Kafka/비즈니스 지표)
- Zipkin을 통한 분산 트레이싱 및 병목 지점 분석

---

## ▶️ 로컬 실행 방법

자세한 내용은 [LOCAL_SETUP.md](LOCAL_SETUP.md)를 참고하세요.

**사전 준비:** Docker Desktop, Java 21 (Amazon Corretto 21), `.env` 파일

```bash
./start-local.sh
```

단일 진입점: `http://localhost:8080`

| 기능 | 메서드 | 경로 |
|------|--------|------|
| 회원가입 | POST | `/api/v1/auth/signup` |
| 로그인 | POST | `/api/v1/auth/login` |
| 상품 조회 | GET | `/api/v1/products/**` |
| 상품 이미지 업로드 | POST | `/api/v1/products/images` (multipart) |
| 타임딜 목록·상세 | GET | `/api/v1/timedeals/**` |
| 타임딜 검색 | GET | `/api/v1/timedeals/search?q=...` |
| 타임딜 검색 자동완성 | GET | `/api/v1/timedeals/search/suggest?q=...` |
| 관심 등록/해제/조회 | POST/DELETE/GET | `/api/v1/timedeals/{id}/interest` |
| 내 관심 타임딜 | GET | `/api/v1/timedeals/me/interested` |
| 주문 접수 | POST | `/api/v1/orders` (`X-Queue-Token` 헤더 필요) |
| 주문 접수 결과 확인 | GET | `/api/v1/orders/saga/{sagaId}` |
| 주문 목록·상세 | GET | `/api/v1/orders/**` |
| 주문 결제·취소·환불·구매확정 | POST | `/api/v1/orders/{id}/payment`, `/cancel`, `/refund`, `/confirm` |
| 셀러 주문 요약 | GET | `/api/v1/orders/seller/me/summary` |
| 결제 완료 확인·웹훅 | POST | `/api/v1/payments/complete`, `/webhook` |
| 대기열 진입·순위 조회 | POST/GET | `/api/v1/queues/**` |
| 대기열 정책 관리 (관리자) | GET/POST/PATCH/DELETE | `/api/v1/queue/policies` |
| 알림 목록·읽음 | GET/PATCH | `/api/v1/notifications/**` |
| 알림 WebSocket(STOMP) | WS | `/api/v1/notifications/ws` |
| 관리자 감사 로그 | GET | `/api/v1/users/audit-logs` |
| 배송지 관리 | GET/POST/PUT/PATCH/DELETE | `/api/v1/users/me/addresses/**` |
| 포인트 잔액 | GET | `/api/v1/points/balance` |
| 셀러 저재고 목록 | GET | `/api/v1/stocks/seller/me/low` |

---

## 🔑 주요 기능

### Saga·Outbox 패턴 기반 주문
- 주문 서비스가 검증 → 포인트 사용 → 재고 예약 → 주문 생성을 순서대로 진행하는 **Orchestration Saga**. 중간에 실패하면 사용한 포인트와 예약한 재고를 되돌림
- 단계마다 따로 커밋해, 서버가 중간에 멈춰도 10분 뒤 복구 스케줄러가 이어서 되돌림
- **Outbox 패턴**: 이벤트를 주문 DB에 함께 저장하고 5초마다 Kafka로 발행. `FOR UPDATE SKIP LOCKED`로 여러 서버가 같은 이벤트를 동시에 집지 않음
- 같은 메시지가 두 번 와도 재고·포인트·결제는 한 번만 반영
- 1인 구매 제한은 접수할 때와 주문을 만들 때(잠금을 걸고) 두 번 확인
- 15분 안에 결제하지 않은 주문은 자동 취소하고 재고·포인트를 되돌림

### Redis Sorted Set 기반 대기열
- 상품별 대기열과 활성열을 Sorted Set으로 관리. 인원 확인과 등록을 Lua 스크립트 하나로 처리해 동시에 들어와도 정원을 넘지 않음
- 1초마다 정책(최대 인원, 한 번에 들일 인원, 간격)에 맞춰 입장. 서버가 여러 대여도 상품별 Redisson 락으로 한 곳에서만 실행
- 사용자별 키로 **1인 1토큰** 유지, 일시정지(PAUSED)하면 새 입장을 막음

### 타임딜과 재고
- 주문이 들어오면 타임딜과 재고 행을 잠그고(`SELECT ... FOR UPDATE`) 확인·차감해 초과 판매를 막음. `@Version`은 추가 안전장치
- 재고를 `가능 → 예약 → 판매`로 나누고 모든 변동을 `p_stock_log`에 기록
- 시작·종료 시각을 Redis Sorted Set에 예약해 1초마다 확인하고, 놓친 타임딜은 30초마다 DB 기준으로 다시 처리
- 품절되면 판매를 멈추고, 취소로 재고가 돌아오면 다시 판매

### 주문 조회 캐시
- 명령과 조회를 나눈 CQRS 구조. 주문 상세는 Caffeine(L1, 5분) → Redis(L2, 1시간) → DB 순서로 조회
- 주문 상태가 바뀌면 Kafka 이벤트를 받아 캐시를 갱신

### PortOne 결제
- 결제창이 끝나면 PortOne에 실제 결제 여부와 금액을 다시 확인한 뒤 완료 처리. 같은 주문이 두 번 결제되면 나중 결제를 자동 취소
- 결제 완료 이벤트를 Kafka로 보내지 못하면 30초마다 다시 보냄
- 포인트로 전액을 낸 주문은 결제창 없이 완료
- 환불하면 PortOne 결제를 취소하고 재고와 포인트를 되돌림 (구매확정 전까지)

### 포인트
- 잔액을 바꾸는 작업은 사용자별 **Redisson 분산 락** 안에서 커밋까지 끝냄
- 구매확정하면 결제 금액의 1%를 적립 대기로 쌓고 7일 뒤 확정. 구매확정은 직접 하거나 결제 7일 뒤 Spring Batch가 자동 처리

### Elasticsearch 기반 한국어 타임딜 검색
- nori 형태소 분석기로 타임딜·상품·회사·카테고리 통합 검색
- 필드별 가중치 (제목 2.0 > 상품명 1.5 > 회사명 1.2 > 카테고리 1.0 > 설명 0.8) + `<mark>` 하이라이트
- completion suggester로 자동완성
- 타임딜이 바뀌면 Spring 이벤트를 받아 색인을 갱신하고, 앱이 시작될 때 전체를 다시 색인

### 실시간 알림
- 독립 `notification-service`가 Kafka 이벤트를 받아 알림을 저장하고 WebSocket(STOMP)으로 전송
- 주문 접수·결제·취소·구매확정, 타임딜 시작·종료 임박(10분 전)·품절, 계정 정지·해제·권한 변경 알림
- 타임딜 알림은 관심 등록한 사용자에게, 시작·품절은 판매자에게도 전송
- 연결할 때 JWT를 확인하고, 다른 사용자의 알림은 구독할 수 없음

### 판매자·관리자
- 판매자: 이미지 업로드(MinIO, S3 호환), 본인 상품·타임딜 관리, 매출·주문 집계, 재고 부족 목록
- 관리자: 회원 정지·해제·권한 변경·삭제, 타임딜 강제 종료, 대기열 정책 관리
- 관리자가 회원에게 한 작업은 `p_admin_audit_log`에 누가·언제·무엇을·누구에게 했는지 기록

---

## 🧑‍🤝‍🧑 팀원 및 역할

| 이름 | 담당 업무 |
|------|-----------|
| [변영재 (팀장)](https://github.com/bbangjae) | 인증 및 인가, 사용자, 포인트 |
| [김민수](https://github.com/Doritosch) | 결제, 모니터링 |
| [민송경](https://github.com/miiiiiin) | 대기열, 배포 |
| [유민아](https://github.com/minahYu) | 상품, 타임딜, 재고 |
| [차초희](https://github.com/chachohee) | 주문, 검색·알림·관심·감사로그·테스트 자동화·Flyway·모니터링 대시보드 |

---

## 🛠 기술 스택

### Back-End
| 분류 | 기술 |
|------|------|
| Language | Java 21 |
| Framework | Spring Boot 3.5.8, Spring Security, Spring WebSocket(STOMP) |
| Data | Spring Data JPA, Spring Data Redis, Spring Data Elasticsearch, QueryDSL, PostgreSQL 16 |
| Search | Elasticsearch 8.18 + analysis-nori |
| Migration | Flyway |
| Batch | Spring Batch |
| Messaging | Spring Kafka |
| Service Discovery | Spring Cloud Eureka, Spring Cloud Gateway |
| Cache · Lock | Caffeine, Redis 7, Redisson |
| External API | OpenFeign, PortOne |
| Object Storage | MinIO (S3 호환) |
| Resilience | Resilience4j (Circuit Breaker, Retry — 인증 서비스가 회원 서비스를 호출할 때) |
| Test | JUnit 5, Testcontainers (Postgres / Kafka / Redis / Elasticsearch), Awaitility |

### Front-End ([rush-deal-web](https://github.com/chachohee/rush-deal-web))
| 분류 | 기술 |
|------|------|
| Framework | Next.js 16, React 19, TypeScript |
| Styling | Tailwind CSS |
| State / Data | Zustand (persist), TanStack Query |
| Forms | React Hook Form + Zod |
| Realtime | @stomp/stompjs (WebSocket) |
| Payment | @portone/browser-sdk |

### Infrastructure
| 분류 | 기술 |
|------|------|
| Cloud (팀 프로젝트 당시) | AWS ECS (Fargate), RDS (PostgreSQL), ElastiCache (Redis), MSK (Kafka), ECR |
| Container | Docker, Docker Compose |
| CI/CD (팀 프로젝트 당시) | GitHub Actions, AWS CodeDeploy |

### Monitoring
| 분류 | 기술 |
|------|------|
| Metrics | Prometheus, Grafana (대시보드 3종: 서비스 헬스 / Kafka / 비즈니스 지표) |
| Tracing | Zipkin |
| Kafka UI | Kafka UI (provectuslabs) |

---

## 🧩 DDD 구조 (Bounded Context · Aggregate)

각 서비스는 독립된 Bounded Context이고, 다른 서비스의 DB를 직접 보지 않고 이벤트(Kafka)와 API(Feign)로만 통신합니다. ★는 Aggregate Root입니다.

![ddd](docs/image/ddd.svg)

| Bounded Context | Aggregate Root | 하위 Entity | 주요 Value Object |
|----------------|----------------|-------------|--------------|
| **Auth** | RefreshToken *(Redis)* | — | TokenId, UserId, TokenExpiry |
| **User** | User | — | — |
| **User** | ShippingAddress | — | — |
| **User** | PointHistory | — | Point, UserId, OrderId, SagaId |
| **User** | AdminAuditLog | — | — |
| **Product** | Product | ProductOption | SellerId, ProductInfo, Price, Category |
| **TimeDeal** | TimeDeal | TimeDealProduct | TimeDealInfo, Price, Period, LimitQuantity |
| **TimeDeal** | TimeDealStock | StockLog | StockCounts, ProductItemIds, Quantity |
| **TimeDeal** | InterestedDeal | — | — |
| **Order** | Order | OrderItem, OrderReservation, OrderHistory | OrderAmount, ShippingInfo, ProductSnapshot |
| **Order** | SagaInstance | SagaStep | — |
| **Payment** | Payment | PaymentTransaction | Amount, Card, Cancel |
| **Queue** | QueuePolicy | — | TimePeriod, TrafficSetting |
| **Queue** | QueueToken *(Redis)* | — | TokenId |
| **Notification** | Notification | — | — |

---

## 🏗 시스템 아키텍처

로컬에서 `docker-compose-app.yml`로 실행하는 구성입니다.

![architecture](docs/image/architecture.svg)

---

## 🔁 주문 생성 플로우차트

![flowchart](docs/image/flowchart.svg)

| 단계 | 설명 |
|------|------|
| **접수** | 대기열 토큰·타임딜·구매 제한을 확인하고 포인트를 사용한 뒤 `sagaId`를 바로 응답. 웹은 이 값으로 결과를 확인 |
| **재고 예약** | Outbox → Kafka → timedeal-service가 행을 잠그고 예약 |
| **주문 생성** | 예약되면 주문을 `PENDING`으로 생성. 실패하면 포인트·재고를 되돌림 |
| **결제** | 결제 완료 이벤트를 받아 주문을 `PAID`로 바꾸고 재고를 판매 확정. 15분 안에 결제하지 않으면 자동 취소 |
| **환불** | `PAID`일 때만 가능. 결제 취소 후 재고·포인트를 되돌림 |
| **구매확정** | 직접 확정하거나 결제 7일 뒤 자동 확정. 1% 적립 |

---

## 🗄 ERD

서비스별 독립 스키마로 분리되어 있으며, 서비스 간 DB 직접 참조는 없습니다. 스키마 변경은 **Flyway 마이그레이션 파일**(`src/main/resources/db/migration/V*__*.sql`)로 명시적으로 관리됩니다. 아래 그림은 이 파일들에서 뽑은 것으로, 공통 열(`created_by`, `updated_by`, `deleted_by`, `deleted_at`)과 Spring Batch 테이블은 뺐습니다.

금액은 원화만 다루므로 모든 서비스에서 `Long` / `bigint`로 통일하고, 나눗셈이 필요한 할인율만 `BigDecimal`로 계산합니다.

![erd](docs/image/rushdeal_erd.svg)

| 스키마 | 테이블 | 설명 |
|--------|--------|------|
| `user_schema` | p_user, p_point_history, p_shipping_address, **p_admin_audit_log** | 사용자, 포인트, 배송지, 관리자 감사 로그 |
| `product_schema` | p_product, p_product_option | 상품 및 옵션 |
| `time_deal_schema` | p_time_deal, p_time_deal_product, p_time_deal_stock, p_stock_log, **p_interested_deal** | 타임딜, 재고, 재고 이력, 관심 등록 |
| `order_schema` | p_order, p_order_item, p_order_reservation, p_order_history, p_saga_instance, p_saga_step, p_outbox_event | 주문, Saga, Outbox (+ Spring Batch 테이블) |
| `payment_schema` | p_payment, p_payment_transaction | 결제, 결제 트랜잭션 |
| `queue_schema` | p_queue_policy | 대기열 정책 (토큰은 Redis 전용) |
| `notification_schema` | **p_notification** | 사용자 알림 (Kafka fanout 결과) |
| — (인증) | — | 토큰은 Redis에만 저장 (DB 없음) |
| Elasticsearch `timedeal` index | — | 타임딜 검색용 비정규화 문서 |

---

## 📊 성능 검증

팀 프로젝트 당시(2026년 1월) k6로 측정한 결과입니다. 그 뒤 주문·재고 코드가 바뀌었고 다시 측정하지는 않았습니다. 당시 자동 취소 시간은 5분이었고 지금은 15분입니다.

### 동시 주문 부하 테스트

| 테스트 규모 | 성공률 | P95 응답시간 | 처리량 | 데이터 정합성 |
|------------|--------|------------|--------|--------------|
| **100명** | 73% (73건) | 2.51초 | 38.9 RPS | 100% ✅ |
| **1,000명** | 75.30% (753건) | 6.01초 | 154.19 RPS | 100% ✅ |

> 테스트 요청의 약 30%는 구매 제한(5개)을 넘기도록 일부러 많이 담은 주문입니다. 실패한 주문(100명 27건, 1,000명 247건)은 모두 이렇게 의도한 것이고, **정상 주문은 73건, 753건 전부 성공**했습니다.

### 핵심 검증 결과

- ✅ **1,000명 동시 주문**: 정상 주문 753건 전부 성공, 제한을 넘긴 247건은 모두 차단, 시스템 오류 0건
- ✅ **큐 시스템**: 1,000명 토큰 발급 100% 성공 (P95 1.38초)
- ✅ **스케일업**: 100명(38.9 RPS) → 1,000명(154.19 RPS), 처리량 4배 향상
- ✅ **자동 취소**: 결제하지 않은 753건이 모두 취소되고 재고·포인트가 전부 복구

실행 기록은 [k6 출력](order-service/k6/outputs)과 [테스트 결과 문서](order-service/docs/md/ORDER_FLOW_VALIDATION_TEST_RESULT.md)에 있습니다.

### 시연 영상

- [100명 동시 주문 테스트](https://youtu.be/zYQMJPPH7uQ)
- [1,000명 동시 주문 테스트](https://youtu.be/54cJzqk-PPM)

---

## 🧪 테스트 자동화

핵심 비즈니스 흐름을 보호하기 위해 **Testcontainers 기반 통합 테스트**를 작성했습니다. 외부 의존성(Postgres, Kafka, Redis, Elasticsearch)을 실제로 띄워 운영 환경과 동일하게 검증합니다.

### 실행

```bash
./gradlew clean test --max-workers=1 --continue
```

> `--max-workers=1`은 필수입니다. 서비스별 테스트가 병렬로 실행되면 여러 Kafka Testcontainer가 동시에 기동되어 OOM으로 컨테이너 시작에 실패할 수 있습니다.

### 테스트 목록 (20개 클래스 · 110개 케이스)

| 서비스 | 테스트 클래스 | 테스트 수 | 검증 영역 |
|---|---|---:|---|
| api-gateway | ApiGatewayApplicationTests | 1 | 컨텍스트 로드 |
| api-gateway | JwtAuthenticationFilterTest | 12 | 토큰 검증, 공개·내부 경로 구분, 위조 헤더 제거 |
| auth-service | AuthServiceApplicationTests | 1 | 컨텍스트 로드 |
| auth-service | TokenLifecycleIntegrationTest | 6 | 토큰 재발급·로그아웃·전체 로그아웃, MASTER 가입 거부 |
| discovery-service | DiscoveryServiceApplicationTests | 1 | 컨텍스트 로드 |
| notification-service | KafkaEventIntegrationTest | 5 | order.* / user.account.event / timedeal.*.notify Kafka fanout |
| notification-service | RestApiIntegrationTest | 4 | 알림 조회·읽음 처리 REST API |
| notification-service | WebSocketSecurityIntegrationTest | 1 | 다른 사용자 알림 구독 차단 |
| order-service | OrderApplicationTests | 1 | 컨텍스트 로드 |
| order-service | OrderDomainIntegrationTest | 7 | Order 상태 전이, Outbox 이벤트, 환불 조건, Spring Batch 자동 구매확정 |
| order-service | OrderFlowIntegrationTest | 14 | 주문 Saga·보상, 결제 완료, 취소·환불, 결제 시간 초과 |
| payment-service | PaymentDomainIntegrationTest | 6 | 결제 생성·완료·실패·중복 방지, finalAmount 검증 |
| payment-service | PaymentFlowIntegrationTest | 9 | 결제 준비·완료·웹훅·취소, 이벤트 재전송 |
| product-service | ProductLifecycleIntegrationTest | 9 | 상품 등록·수정·비활성화·삭제·옵션 관리, 비활성 상품 노출 범위 |
| queue-service | QueuePolicyIntegrationTest | 4 | 중복 활성 정책 거부, STOPPED upsert, time-deal-end 수신 시 STOPPED 전환 |
| queue-service | QueueServiceIntegrationTest | 6 | 대기열 진입·순번·입장, 일시정지, 토큰 소유자 확인 |
| timedeal-service | InterestedDealIntegrationTest | 5 | 관심 등록 idempotent, findUserIdsByTimeDealId, 참조 무결성 |
| timedeal-service | StockFlowIntegrationTest | 9 | 재고 예약·확정·복원, 판매자 권한 |
| user-service | AdminActionIntegrationTest | 3 | block·unblock·changeRole이 audit log + Kafka 이벤트 + DB 상태를 한 트랜잭션으로 |
| user-service | PointAndAddressIntegrationTest | 6 | 포인트 적립·사용·환불 중복 처리, 기본 배송지 |
| **합계** | | **110** | |

추가 효과로, Flyway 베이스라인의 `NotificationType` 체크 제약이 enum 추가분을 누락한 **silent drift를 자동 발견**하여 마이그레이션을 추가하는 계기가 됐습니다.

---

## 📊 모니터링 대시보드

`http://localhost:3000` (Grafana, 기본 계정 `.env`의 `GRAFANA_ADMIN_*`)로 접근. 자동 프로비저닝된 대시보드 3종:

1. **RushDeal — 서비스 헬스 & JVM**: 서비스 가용성 / HTTP 처리율·에러율 / 응답시간 p95·p99 / JVM 힙·GC / Hikari 커넥션
2. **RushDeal — Kafka 메시징**: 컨슈머 처리율·lag / 프로듀서 송신·에러 / @KafkaListener 처리 시간·실패
3. **RushDeal — 비즈니스 지표**: 가입·주문·검색·관심 등록 분당 / 검색 p95 / 알림 fanout 처리율 / 주문·결제 토픽 처리율 / 5xx·4xx 합계

Prometheus 수집 대상: 11개 (api-gateway, discovery-service, auth/user/order/payment/product/queue/timedeal/notification-service, prometheus 자체).

---

## 📂 프로젝트 구조

```
rush-deal/
├── api-gateway/          # 요청 라우팅, JWT 인증, 하위 서비스 헤더 전파 (X-User-Id/Role)
├── discovery-service/    # 서비스 디스커버리 (Eureka)
├── auth-service/         # 인증, JWT 발급·갱신·블랙리스트
├── user-service/         # 사용자 관리, 포인트, 관리자 감사 로그
├── product-service/      # 상품 및 옵션 관리
├── timedeal-service/     # 타임딜 생성·관리, 재고 제어, ES 검색, 관심 등록
├── order-service/        # 주문 처리, Saga 오케스트레이션, Outbox
├── payment-service/      # 결제 (PortOne 연동)
├── queue-service/        # Redis 대기열 토큰 발급·관리
├── notification-service/ # 알림 Kafka fanout + WebSocket 푸시
├── monitoring/           # Prometheus 설정 + Grafana 대시보드 3종
├── docs/                 # 아키텍처·DDD·ERD·플로우차트 그림(image/)과 원본(*.mmd), 테스트 가이드
├── scripts/              # 테스트 시드 스크립트(seed-test-data.sh) 및 DB 스키마 초기화
├── docker-compose-app.yml   # 로컬 전체 실행 (인프라 + 앱 + 모니터링)
├── Dockerfile.local         # 로컬 빌드용 (JAR 복사)
├── Dockerfile.elasticsearch # nori plugin 포함한 ES 이미지
├── start-local.sh           # 로컬 전체 실행 스크립트
├── stop-local.sh            # 로컬 전체 종료 스크립트
└── LOCAL_SETUP.md           # 로컬 실행 가이드
```
