package com.liteerp.faq;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 围栏判定：时段、角色、出厂值。纯逻辑，不碰数据库。 */
class CsFenceTest {

    @Test
    void 未配时段时全天放行() {
        CsFence fence = CsFence.defaults(CsFence.WEB_WIDGET);
        assertThat(fence.hasServiceWindow()).isFalse();
        assertThat(fence.withinServiceWindow(LocalTime.of(3, 0))).isTrue();
    }

    @Test
    void 普通时段按左闭右开判定() {
        CsFence fence = new CsFence("WEB_WIDGET", true, true, "", "09:00", "18:00",
                20, 300, 0, true, true, true, null);
        assertThat(fence.withinServiceWindow(LocalTime.of(8, 59))).isFalse();
        assertThat(fence.withinServiceWindow(LocalTime.of(9, 0))).isTrue();
        assertThat(fence.withinServiceWindow(LocalTime.of(17, 59))).isTrue();
        assertThat(fence.withinServiceWindow(LocalTime.of(18, 0))).isFalse();
    }

    @Test
    void 跨零点时段两边都算在服务中() {
        CsFence fence = new CsFence("WEB_WIDGET", true, true, "", "22:00", "02:00",
                20, 300, 0, true, true, true, null);
        assertThat(fence.withinServiceWindow(LocalTime.of(23, 30))).isTrue();
        assertThat(fence.withinServiceWindow(LocalTime.of(1, 0))).isTrue();
        assertThat(fence.withinServiceWindow(LocalTime.of(12, 0))).isFalse();
    }

    @Test
    void 时段写坏时按不限处理而不是全站关停() {
        CsFence fence = new CsFence("WEB_WIDGET", true, true, "", "25:00", "18:00",
                20, 300, 0, true, true, true, null);
        assertThat(fence.withinServiceWindow(LocalTime.NOON)).isTrue();
    }

    @Test
    void 角色白名单为空表示不限() {
        CsFence fence = CsFence.defaults(CsFence.MOBILE_WEB);
        assertThat(fence.roleAllowed(List.of("ROLE_PURCHASER"))).isTrue();
        assertThat(fence.roleAllowed(List.of())).isTrue();
    }

    @Test
    void 角色白名单按ROLE前缀比对() {
        CsFence fence = new CsFence("WEB_WIDGET", true, true, "ADMIN,DEPT_MANAGER", null, null,
                20, 300, 0, true, true, true, null);
        assertThat(fence.roleAllowed(List.of("ROLE_ADMIN"))).isTrue();
        assertThat(fence.roleAllowed(List.of("ROLE_PURCHASER"))).isFalse();
        assertThat(fence.roleAllowed(List.of())).isFalse();
    }

    @Test
    void 出厂值不限制会话轮次() {
        assertThat(CsFence.defaults(CsFence.WEB_WIDGET).maxRounds()).isZero();
        assertThat(CsFence.defaults(CsFence.WEB_WIDGET).userPerMinute()).isEqualTo(20);
        assertThat(CsFence.defaults(CsFence.WEB_WIDGET).userPerDay()).isEqualTo(300);
    }

    @Test
    void 对外通道出厂关闭站内通道出厂开放() {
        assertThat(CsFence.defaults(CsFence.OPENAPI).enabled()).isFalse();
        assertThat(CsFence.defaults(CsFence.WEB_WIDGET).enabled()).isTrue();
        assertThat(CsFence.defaults(CsFence.MOBILE_WEB).enabled()).isTrue();
    }
}
