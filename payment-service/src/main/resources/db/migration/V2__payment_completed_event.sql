-- payment.completed 이벤트를 Kafka로 보냈는지 기록한다.
-- 결제는 저장됐는데 이벤트 발행만 실패한 건을 스케줄러가 다시 보낼 때 사용한다.
ALTER TABLE payment_schema.p_payment
    ADD COLUMN completed_event_sent_at timestamp(6) with time zone;

-- 이 컬럼이 생기기 전의 결제는 다시 보내지 않는다.
UPDATE payment_schema.p_payment SET completed_event_sent_at = now() WHERE status <> 'PENDING';

CREATE INDEX idx_payment_order_id ON payment_schema.p_payment (order_id);
