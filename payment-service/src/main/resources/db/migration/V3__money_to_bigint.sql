-- 금액은 모두 원화(원 단위 정수)라서 상품·타임딜·포인트와 같은 bigint로 통일한다.
ALTER TABLE payment_schema.p_payment
    ALTER COLUMN amount TYPE bigint;

ALTER TABLE payment_schema.p_payment_transaction
    ALTER COLUMN cancel_amount TYPE bigint;
