-- 금액은 모두 원화(원 단위 정수)라서 상품·타임딜·포인트와 같은 bigint로 통일한다.
ALTER TABLE order_schema.p_order
    ALTER COLUMN total_amount TYPE bigint,
    ALTER COLUMN final_amount TYPE bigint;

ALTER TABLE order_schema.p_order_item
    ALTER COLUMN unit_price TYPE bigint,
    ALTER COLUMN discount_price TYPE bigint,
    ALTER COLUMN subtotal TYPE bigint;
