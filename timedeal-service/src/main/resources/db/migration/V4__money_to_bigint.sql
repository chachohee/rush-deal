-- 금액은 모두 원화(원 단위 정수)라서 상품·타임딜·포인트와 같은 bigint로 통일한다.
ALTER TABLE time_deal_schema.p_time_deal_stock
    ALTER COLUMN original_price TYPE bigint;
