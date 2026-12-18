-- 재고를 만들 때 product_id에 상품 ID가 아니라 타임딜 상품(p_time_deal_product)의 ID를 넣고 있었다.
-- 이미 저장된 값을 실제 상품 ID로 바로잡는다.
UPDATE time_deal_schema.p_time_deal_stock s
SET product_id = p.product_id
FROM time_deal_schema.p_time_deal_product p
WHERE p.id = s.time_deal_product_id
  AND s.product_id <> p.product_id;
