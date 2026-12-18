package com.rushcrew.user_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rushcrew.common.exception.BusinessException;
import com.rushcrew.user_service.point.application.PointService;
import com.rushcrew.user_service.point.application.command.CreatePendingPointCommand;
import com.rushcrew.user_service.point.application.command.RefundPointCommand;
import com.rushcrew.user_service.point.application.command.UsePointCommand;
import com.rushcrew.user_service.user.application.ShippingAddressService;
import com.rushcrew.user_service.user.application.UserService;
import com.rushcrew.user_service.user.application.command.CreateShippingAddressCommand;
import com.rushcrew.user_service.user.application.command.UserCreateCommand;
import com.rushcrew.user_service.user.application.command.UserUpdateCommand;
import com.rushcrew.user_service.user.application.result.ShippingAddressResult;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PointAndAddressIntegrationTest extends IntegrationTestBase {

    private static final AtomicInteger USER_SEQ = new AtomicInteger(900_000);

    @Autowired PointService pointService;
    @Autowired ShippingAddressService addressService;
    @Autowired UserService userService;
    @Autowired JdbcTemplate jdbc;

    private long userWithPoints(long amount) {
        long userId = USER_SEQ.incrementAndGet();
        jdbc.update("INSERT INTO user_schema.p_point_history"
            + " (id, user_id, type, amount, balance_after, created_at, confirmed_at)"
            + " VALUES (gen_random_uuid(), ?, 'EARN', ?, ?, now() - interval '1 day', now() - interval '1 day')",
            userId, amount, amount);
        return userId;
    }

    private String id() {
        return UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("환불 이벤트가 두 번 와도 사용한 포인트는 한 번만 돌려준다")
    void refund_isIdempotent() {
        long userId = userWithPoints(1000);
        String order = id();
        String saga = id();
        pointService.usePoints(new UsePointCommand(userId, order, 300L, saga));
        assertThat(pointService.getBalance(userId)).isEqualTo(700);

        pointService.refundUsedPoints(new RefundPointCommand(userId, order, saga));
        pointService.refundUsedPoints(new RefundPointCommand(userId, order, saga));

        assertThat(pointService.getBalance(userId)).isEqualTo(1000);
    }

    @Test
    @DisplayName("취소가 먼저 처리된 주문은 늦게 온 포인트 사용 요청을 거절한다")
    void lateUse_afterCancel_isRejected() {
        long userId = userWithPoints(1000);
        String order = id();
        String saga = id();

        pointService.refundUsedPoints(new RefundPointCommand(userId, order, saga));

        assertThatThrownBy(() ->
            pointService.usePoints(new UsePointCommand(userId, order, 300L, saga)))
            .isInstanceOf(BusinessException.class);
        assertThat(pointService.getBalance(userId)).isEqualTo(1000);
    }

    @Test
    @DisplayName("동시에 여러 주문이 포인트를 써도 잔액만큼만 쓰인다")
    void concurrentUse_neverOverspends() throws Exception {
        long userId = userWithPoints(500);
        AtomicInteger success = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            for (int i = 0; i < 10; i++) {
                pool.submit(() -> {
                    start.await();
                    pointService.usePoints(new UsePointCommand(userId, id(), 100L, id()));
                    return success.incrementAndGet();
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(success.get()).isEqualTo(5);
        assertThat(pointService.getBalance(userId)).isZero();
    }

    @Test
    @DisplayName("적립은 결제 금액의 1%이고, 이벤트가 중복돼도 한 번만 쌓이며 7일 뒤 확정된다")
    void earn_isOnePercent_once_andConfirmedAfterSevenDays() {
        long userId = userWithPoints(1000);
        String order = id();
        String saga = id();
        pointService.createPendingPoint(new CreatePendingPointCommand(userId, order, 29_999L, saga));
        pointService.createPendingPoint(new CreatePendingPointCommand(userId, order, 29_999L, saga));
        assertThat(pointService.getBalance(userId)).isEqualTo(1000);

        jdbc.update("UPDATE user_schema.p_point_history SET created_at = now() - interval '8 days'"
            + " WHERE user_id = ? AND type = 'EARN_PENDING'", userId);
        pointService.confirmExpiredPendingPoints();
        pointService.confirmExpiredPendingPoints();

        assertThat(pointService.getBalance(userId)).isEqualTo(1299);
    }

    private ShippingAddressResult address(long userId) {
        return addressService.createAddress(new CreateShippingAddressCommand(
            userId, "받는이", "01000000000", "06234", "주소", "상세", null));
    }

    private Long defaultAddressId(long userId) {
        return jdbc.queryForObject("SELECT address_id FROM user_schema.p_shipping_address"
            + " WHERE user_id = ? AND is_default AND deleted_at IS NULL", Long.class, userId);
    }

    @Test
    @DisplayName("이미 기본인 배송지를 다시 기본으로 지정해도 기본 배송지가 사라지지 않는다")
    void setDefault_twice_keepsDefault() {
        long userId = USER_SEQ.incrementAndGet();
        Long first = address(userId).addressId();
        Long second = address(userId).addressId();

        addressService.setDefault(userId, first);
        assertThat(defaultAddressId(userId)).isEqualTo(first);
        addressService.setDefault(userId, second);
        assertThat(defaultAddressId(userId)).isEqualTo(second);

        addressService.deleteAddress(userId, second);
        assertThat(defaultAddressId(userId)).isEqualTo(first);
        assertThatThrownBy(() -> addressService.setDefault(userId, second))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("이름만 바꿔도 오류가 나지 않고 비밀번호는 유지된다")
    void updateUser_nameOnly() {
        Long userId = userService.createUser(
            new UserCreateCommand(id() + "@test.com", "pass1234!", "이전", "USER")).userId();
        String before = jdbc.queryForObject(
            "SELECT password FROM user_schema.p_user WHERE user_id = ?", String.class, userId);

        userService.updateUser(new UserUpdateCommand(userId, "새이름", null));

        assertThat(userService.getUser(userId).name()).isEqualTo("새이름");
        assertThat(jdbc.queryForObject(
            "SELECT password FROM user_schema.p_user WHERE user_id = ?", String.class, userId))
            .isEqualTo(before);
    }
}
