# 📦 Order Service

> Saga 패턴과 Outbox 패턴 기반의 분산 주문 처리 서비스 (포트 8050)

## 목차

1. [하는 일](#-하는-일)
2. [주문 흐름](#-주문-흐름)
3. [Saga](#-saga)
4. [Outbox](#-outbox)
5. [조회 캐시](#-조회-캐시)
6. [동시성 제어](#-동시성-제어)
7. [스케줄러](#-스케줄러)
8. [패키지 구조](#-패키지-구조)
9. [API](#-api)
10. [테스트](#-테스트)
11. [상세 문서](#-상세-문서)

---

## 📌 하는 일

- 주문 접수, 생성, 결제 반영, 취소, 환불, 구매확정
- 포인트(user-service)와 재고(timedeal-service)를 묶는 분산 트랜잭션 조율과 실패 시 되돌리기
- 결제하지 않은 주문 자동 취소, 결제 7일 뒤 자동 구매확정
- 주문 상세 2단계 캐시, 판매자 주문 집계

| 분류 | 기술 |
|---|---|
| 기본 | Java 21, Spring Boot 3.5.8, Spring Data JPA, PostgreSQL, Flyway |
| 메시지 | Spring Kafka |
| 캐시 | Caffeine(L1), Redis(L2) |
| 배치 | Spring Batch (자동 구매확정) |
| 서비스 호출 | OpenFeign (user, timedeal, queue, payment) |
| 모니터링 | Micrometer, Prometheus, Zipkin |

---

## 🔄 주문 흐름

전체 그림은 [주문 생성 플로우차트](../docs/image/flowchart.svg)에 있습니다.

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant O as order-service
    participant U as user-service
    participant K as Kafka
    participant T as timedeal-service

    C->>O: POST /orders (X-Queue-Token)
    O->>O: 대기열 토큰 · 타임딜 · 구매 제한 검증
    O->>U: 포인트 사용 (Feign)
    U-->>O: USE_PENDING
    O->>O: Saga 단계 + Outbox 이벤트 저장 (한 트랜잭션)
    O-->>C: sagaId, PROCESSING
    Note over O,K: OutboxEventScheduler가 5초마다 발행
    O->>K: stock.reservation.requested
    K->>T: 재고 예약
    T->>K: stock.reserved
    K->>O: 주문 생성 (PENDING), Saga COMPLETED
    C->>O: GET /orders/saga/{sagaId}
    O-->>C: COMPLETED, orderId
```

### 주문 상태

```mermaid
stateDiagram-v2
    [*] --> PENDING: 재고 예약 완료
    PENDING --> PAID: 결제 완료
    PENDING --> CANCELLED: 사용자 취소 · 15분 미결제
    PAID --> REFUNDED: 환불
    PAID --> PURCHASE_CONFIRMED: 직접 확정 · 7일 뒤 자동
```

| 일어난 일 | 함께 처리하는 것 |
|---|---|
| 결제 완료 (`payment.completed` 수신) | 예약 확정, `stock.confirm.requested`, `order.paid` |
| 취소 | 예약 해제, `stock.restore.requested`, `point.use.cancel.requested`, `order.cancelled` |
| 환불 | payment-service에 결제 취소 요청(Feign) 후 `stock.restore.requested`, `point.refund.requested`, `order.refunded` |
| 구매확정 | `point.earn.requested`(1% 적립), `order.purchase.confirmed` |

포인트로 전액을 낸 주문(0원)은 결제창 없이 바로 `PAID`가 됩니다. 이미 취소된 주문에 결제가 들어오면 그 결제를 취소합니다.

---

## 🧭 Saga

`OrderCreationSagaOrchestrator`가 순서대로 진행하고, `SagaStateService`가 단계마다 따로 커밋합니다. 다른 서비스를 부르는 동안에는 트랜잭션을 열어 두지 않습니다.

| 순서 | 단계 | 하는 일 | 실패하면 |
|---|---|---|---|
| 1 | `VALIDATE_STOCK` | 대기열 토큰, 타임딜 진행 여부, 주문 항목, 구매 제한, 포인트 한도 검증 | 되돌릴 것 없음 |
| 2 | `USE_POINT` | 포인트 사용 (Feign). 쓰기 전에 "쓰는 중"으로 먼저 기록 | 포인트 사용 취소 |
| 3 | `REQUEST_STOCK_RESERVATION` | Outbox에 재고 예약 요청 저장 후 응답 | 재고 복원 + 포인트 사용 취소 |
| 4 | `CREATE_ORDER` | `stock.reserved`를 받으면 구매 제한을 다시 확인하고 주문 생성 | 재고 복원 + 포인트 사용 취소 |

- 결과를 확인하지 못한 단계도 되돌리기를 요청합니다. 받는 쪽은 되돌릴 것이 없으면 무시합니다.
- 실패 처리한 뒤 늦게 재고가 예약되면 그 재고를 다시 돌려줍니다.
- 10분 넘게 끝나지 않은 Saga는 `SagaRecoveryScheduler`가 되돌립니다.

---

## 📮 Outbox

DB 저장과 Kafka 발행을 한 번에 묶을 수 없어서, 이벤트를 같은 트랜잭션으로 `p_outbox_event`에 저장하고 스케줄러가 발행합니다.

```sql
SELECT * FROM order_schema.p_outbox_event
WHERE status = 'PENDING'
ORDER BY created_at ASC
LIMIT :limit
FOR UPDATE SKIP LOCKED
```

- 이미 잠긴 행은 건너뛰므로 여러 서버가 동시에 실행해도 같은 이벤트를 함께 집지 않습니다.
- 발행에 실패하면 `FAILED`로 남기고, 1시간이 지난 것을 10분마다 다시 시도합니다 (최대 3회).
- 적어도 한 번은 보내는 방식(At-Least-Once)이라 같은 메시지가 두 번 갈 수 있고, 받는 쪽에서 한 번만 반영합니다.

---

## ⚡ 조회 캐시

| 순서 | 저장소 | 유지 시간 | 특징 |
|---|---|---|---|
| L1 | Caffeine | 5분 | 서버 메모리, 최대 500건 |
| L2 | Redis | 1시간 | 모든 서버가 공유 |
| 원본 | PostgreSQL | — | 조회 후 L1·L2에 저장 |

주문 상태가 바뀌면 `OrderEventConsumer`가 `order.*` 이벤트를 받아 캐시를 갱신합니다.

---

## 🔒 동시성 제어

| 대상 | 방법 |
|---|---|
| 주문 상태 변경 | 주문 행을 `PESSIMISTIC_WRITE`로 잠그고 상태를 다시 확인 |
| Saga 진행 | Saga 행을 `PESSIMISTIC_WRITE`로 잠금 |
| 1인 구매 제한 | 사용자·타임딜 단위로 잠근 뒤 주문 수량을 다시 합산 |
| Outbox 발행 | `FOR UPDATE SKIP LOCKED` |
| 재고 (timedeal-service) | 타임딜·재고 행을 잠그고 확인 후 차감 |
| 포인트 (user-service) | 사용자별 Redisson 락 |

---

## ⏰ 스케줄러

| 작업 | 주기 | 하는 일 |
|---|---|---|
| Outbox 발행 | 5초 | `PENDING` 이벤트를 100개씩 Kafka로 발행 |
| Outbox 재시도 | 10분 | 1시간 지난 `FAILED` 이벤트 재시도 (최대 3회) |
| Outbox 정리 | 매일 0시 | 발행한 지 7일 지난 이벤트 삭제 |
| 미결제 주문 취소 | 1분 | 15분 지난 `PENDING` 주문 취소 (`ORDER_PENDING_TIMEOUT_MINUTES`) |
| Saga 복구 | 1분 | 10분 넘게 끝나지 않은 Saga 되돌리기 |
| 자동 구매확정 | 매시 정각 | 결제 7일 지난 주문 확정 (Spring Batch, 100건씩) |
| 캐시 채우기 | 시작 시 + 6시간 | 최근 24시간 / 6시간 주문 캐싱 |
| 캐시 정리 | 매일 2시 | 7일 지난 주문 캐시 삭제 |

---

## 📁 패키지 구조

DDD + Hexagonal Architecture (Ports & Adapters) + CQRS 기반의 패키지 구조입니다.

```
com.rushcrew.order_service/
│
├── domain/                          # 순수 비즈니스 로직 (외부 의존 없음)
│   ├── model/
│   │   ├── order/                   # Order Aggregate (Order, OrderItem, OrderHistory, OrderReservation)
│   │   └── saga/                    # SagaInstance, SagaStep
│   ├── vo/                          # Value Objects (OrderAmount, ProductSnapshot, ShippingInfo)
│   ├── enums/                       # OrderStatus, SagaStatus, SagaStepName 등
│   └── common/                      # BaseEntity
│
├── application/                     # Use Case 정의 및 조율
│   ├── command/
│   │   ├── usecase/                 # Input Port (CreateOrderUseCase 등) ← Controller가 호출
│   │   ├── service/                 # UseCase 구현체 (CreateOrderService 등)
│   │   ├── mapper/                  # Command → Domain 변환
│   │   └── dto/command/, result/    # Command/Result DTO
│   ├── query/
│   │   ├── usecase/                 # Input Port (GetOrderDetailUseCase 등)
│   │   ├── service/                 # OrderQueryService, OrderSagaQueryService
│   │   └── dto/                     # OrderDetailDto, OrderListDto 등
│   ├── saga/
│   │   ├── orchestrator/            # OrderCreationSagaOrchestrator
│   │   ├── step/                    # Saga 단계별 로직 (ValidateStock, UsePoint 등)
│   │   ├── handler/                 # Kafka 이벤트 수신 후 Saga 진행
│   │   ├── service/                 # SagaStateService(단계별 커밋), SagaRecoveryService
│   │   └── dto/                     # SagaContext, SagaStepResult 등
│   ├── validator/                   # 도메인 검증 (OrderItemValidator, PurchaseLimitValidator 등)
│   └── port/                        # Output Port 인터페이스 (모두 통합)
│       ├── out/                     # OrderCommandPort, OrderQueryPort, OrderCachePort,
│       │                            # SagaInstancePort, SagaQueryPort, OutboxPort,
│       │                            # PaymentPort, PointPort, QueuePort, StockEventPort,
│       │                            # TimeDealStockPort, MetricsPort 등
│       └── dto/                     # Port 공유 DTO (OutboxEvent, TimeDealInfo 등)
│
├── infrastructure/                  # 기술 구현체 (Port 구현, 외부 연동)
│   ├── persistence/                 # DB 관련 - 도메인 개념 기준으로 구성
│   │   ├── order/                   # OrderCommandAdapter, OrderQueryAdapter, OrderJpaRepository
│   │   ├── saga/                    # SagaInstanceAdapter, SagaQueryAdapter, SagaInstanceJpaRepository
│   │   └── outbox/                  # OutboxAdapter, OutboxEventEntity, OutboxEventJpaRepository
│   ├── cache/                       # OrderQueryCacheAdapter (L1+L2), NoOpOrderCacheAdapter (test)
│   ├── client/                      # 외부 서비스 클라이언트 - 서비스별로 묶음
│   │   ├── payment/                 # PaymentFeignClient, PaymentAdapter, dto/
│   │   ├── point/                   # PointFeignClient, PointAdapter, dto/
│   │   ├── queue/                   # QueueFeignClient, QueueAdapter
│   │   └── timedeal/                # TimeDealStockFeignClient, TimeDealStockAdapter, dto/
│   ├── messaging/
│   │   ├── consumer/                # OrderEventConsumer, SagaEventConsumer, PaymentEventConsumer
│   │   ├── publisher/               # StockEventPublisher, PointEventPublisher, QueueEventPublisher
│   │   └── event/                   # Kafka 이벤트 DTO (StockReservedEvent 등)
│   ├── batch/                       # Spring Batch
│   │   ├── config/                  # BatchConfig
│   │   └── job/                     # AutoConfirmPurchaseBatchJob
│   ├── scheduler/                   # 스케줄러 클래스 5개
│   │   ├── OutboxEventScheduler     # 5초마다 PENDING 이벤트 발행
│   │   ├── PendingOrderTimeoutScheduler  # 1분마다 15분 지난 미결제 주문 자동 취소
│   │   ├── SagaRecoveryScheduler    # 1분마다 10분 넘게 멈춘 Saga 복구
│   │   ├── CacheWarmingScheduler    # 6시간마다 캐시 워밍
│   │   └── AutoConfirmScheduler     # 매시간 자동 구매확정 배치 실행
│   ├── monitoring/                  # CustomMetrics, OutboxMetrics (Micrometer)
│   └── config/                      # KafkaConfig, RedisConfig, LocalCacheConfig 등
│
├── presentation/                    # 진입점
│   ├── api/
│   │   ├── command/                 # OrderCommandController
│   │   ├── query/                   # OrderQueryController, OrderSagaQueryController
│   │   └── batch/                   # BatchController
│   ├── dto/request/, response/      # HTTP 요청/응답 DTO
│   └── mapper/                      # Request → Command 변환
│
└── global/                          # 서비스 전역 설정
    ├── advice/                      # OrderErrorCode, SagaErrorCode
    ├── security/                    # SecurityConfig, AuthorizationFilter, UserDetailsImpl
    └── util/                        # RoleChecker
```

### 레이어별 의존 방향

```
Presentation → Application ← Infrastructure
                   ↓
                 Domain
```

- **Domain**: 외부 의존 없음. 순수 비즈니스 로직만 포함
- **Application**: Domain을 사용하고, Port 인터페이스로 Infrastructure를 추상화
  - `usecase/` = Input Port (Controller가 호출하는 진입점)
  - `port/out/` = Output Port (DB, 캐시, 외부 서비스 등의 추상화)
- **Infrastructure**: Application의 Port를 구현. 기술 세부사항 담당
- **Presentation**: Application의 UseCase를 호출. HTTP 요청/응답 처리

---

## 📡 API

게이트웨이(`http://localhost:8080`)로 호출하고 `Authorization: Bearer {토큰}`이 필요합니다. 응답은 공통 형식의 `data` 안에 들어 있습니다.

| 기능 | 메서드 | 경로 |
|---|---|---|
| 주문 접수 | POST | `/api/v1/orders` |
| 접수 결과 확인 | GET | `/api/v1/orders/saga/{sagaId}` |
| 주문 목록 | GET | `/api/v1/orders?page=0&size=20` |
| 주문 상세 | GET | `/api/v1/orders/{orderId}` |
| 결제 요청 | POST | `/api/v1/orders/{orderId}/payment` |
| 배송지·사용 포인트 수정 (결제 전) | PUT | `/api/v1/orders/{orderId}` |
| 취소 (결제 전) | POST | `/api/v1/orders/{orderId}/cancel` |
| 환불 (결제 후) | POST | `/api/v1/orders/{orderId}/refund` |
| 구매확정 | POST | `/api/v1/orders/{orderId}/confirm` |
| 판매자 주문 집계 | GET | `/api/v1/orders/seller/me/summary` |

### 주문 접수 예시

```http
POST /api/v1/orders
Authorization: Bearer {토큰}
X-Queue-Token: {대기열 토큰}
Content-Type: application/json

{
  "timeDealId": "uuid",
  "productId": "uuid",
  "orderItems": [{ "timeDealStockId": "uuid", "quantity": 2 }],
  "pointUsed": 1000,
  "shippingInfo": {
    "recipientName": "홍길동",
    "recipientPhone": "01012345678",
    "zipCode": "12345",
    "addressBase": "서울특별시 강남구 테헤란로 123",
    "addressDetail": "4층 401호",
    "deliveryMessage": "문 앞에 놓아주세요"
  }
}
```

응답의 `data`:

```json
{ "sagaId": "uuid", "status": "PROCESSING" }
```

주문 번호는 `GET /api/v1/orders/saga/{sagaId}`의 `status`가 `COMPLETED`가 되면 `orderId`로 받습니다. `FAILED`면 `errorMessage`에 이유가 있습니다.

---

## 🧪 테스트

### 통합 테스트

Testcontainers로 PostgreSQL·Kafka 등을 띄워 22개 케이스(접수와 되돌리기, 결제 완료, 취소·환불, 시간 초과, 자동 구매확정)를 확인합니다.

```bash
./gradlew :order-service:test
```

### 부하 테스트 (2026년 1월, k6)

당시 코드로 측정한 결과이고, 그 뒤 바뀐 코드로 다시 측정하지는 않았습니다. 당시 자동 취소 시간은 5분이었습니다.

| 규모 | 성공률 | P95 응답시간 | 처리량 |
|---|---|---|---|
| 100명 | 73% (73건) | 2.51초 | 38.9 RPS |
| 1,000명 | 75.30% (753건) | 6.01초 | 154.19 RPS |

> 테스트 요청의 약 30%는 구매 제한(5개)을 넘기도록 일부러 많이 담은 주문입니다. 실패한 주문(100명 27건, 1,000명 247건)은 모두 이렇게 의도한 것이고, **정상 주문은 73건, 753건 전부 성공**했습니다.

성공한 753건(2,308개)은 재고와 포인트가 정확히 맞았고, 결제하지 않아 자동 취소된 뒤 재고 4,000개가 전부 복구됐습니다. P95는 목표였던 5초를 넘겼습니다.

<details>
<summary>1,000명 테스트 화면</summary>

**주문 753건 생성 → 자동 취소**

![주문 생성](docs/images/1000-test-order-1.png)
![자동 취소](docs/images/1000-test-order-2.png)

**재고 2,308개 예약 → 전부 복구**

![재고 예약](docs/images/1000-test-stock-1.png)
![재고 복구](docs/images/1000-test-stock-2.png)

**Kafka 메시지 수 (취소 전 → 취소 후)**

![취소 전](docs/images/1000-test-kafka-1.png)
![취소 후](docs/images/1000-test-kafka-2.png)

</details>

시연 영상: [100명](https://youtu.be/zYQMJPPH7uQ) · [1,000명](https://youtu.be/54cJzqk-PPM)

---

## 📚 상세 문서

- [시스템 구조](docs/md/ORDER_ARCHITECTURE.md) · [Saga 패턴](docs/md/SAGA_PATTERN.md) · [Outbox 패턴](docs/md/OUTBOX_PATTERN.md) · [스케줄러](docs/md/SCHEDULER.md) · [모니터링](docs/md/MONITORING_GUIDE.md)
- 부하 테스트: [실행 방법](docs/md/ORDER_FLOW_VALIDATION_TEST_GUIDE.md) · [요약](docs/md/ORDER_FLOW_VALIDATION_TEST_SUMMARY.md) · [상세 결과](docs/md/ORDER_FLOW_VALIDATION_TEST_RESULT.md) · [k6 스크립트](k6)

**작성자:** 차초희
