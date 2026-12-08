package com.liteerp.faq;

import java.time.LocalTime;
import java.util.List;

/**
 * 一个接入通道的围栏配置。
 *
 * <p>"通道"指助手的接入面：站内悬浮窗、移动端 H5、对外 OpenAPI。围栏是这一面上
 * 的一组边界条件——启停、登录要求、角色、服务时段、频次与轮次、能不能走远程。
 * 逐条判定、逐条短路，命中哪一条就返回对应话术，不再往下走。</p>
 *
 * @param channel       通道标识：WEB_WIDGET / MOBILE_WEB / OPENAPI
 * @param enabled       通道是否开放
 * @param requireLogin  是否必须登录（对外 OpenAPI 走令牌，不靠登录态）
 * @param allowedRoles  角色白名单，逗号分隔的 code（如 ADMIN,PURCHASER），空表示不限
 * @param serviceFrom   服务开始时间，"HH:mm"，空表示不限
 * @param serviceTo     服务结束时间，"HH:mm"，跨零点按次日处理
 * @param userPerMinute 单用户每分钟提问上限，0 表示不限
 * @param userPerDay    单用户每日提问上限，0 表示不限
 * @param maxRounds     单会话最大轮次，0 表示不限
 * @param allowRemote   是否允许发远程请求；关闭后只走本地话术与降级话术
 * @param allowStream   是否允许流式回答
 * @param allowFeedback 是否允许提交评价
 * @param fenceReply    围栏命中时的统一话术，空则按原因取默认话术
 */
public record CsFence(
        String channel,
        boolean enabled,
        boolean requireLogin,
        String allowedRoles,
        String serviceFrom,
        String serviceTo,
        int userPerMinute,
        int userPerDay,
        int maxRounds,
        boolean allowRemote,
        boolean allowStream,
        boolean allowFeedback,
        String fenceReply) {

    public static final String WEB_WIDGET = "WEB_WIDGET";
    public static final String MOBILE_WEB = "MOBILE_WEB";
    public static final String OPENAPI = "OPENAPI";

    /** 本批开放的通道；OPENAPI 只保留围栏位，接口令牌下批再做。 */
    public static final List<String> CHANNELS = List.of(WEB_WIDGET, MOBILE_WEB, OPENAPI);

    public static final String DEFAULT_FENCE_REPLY =
            "智能客服这会儿不可用。急事可以走「意见反馈」留言，或者在「系统设置」里联系管理员。";

    public CsFence {
        channel = channel == null ? WEB_WIDGET : channel.trim().toUpperCase();
        allowedRoles = allowedRoles == null ? "" : allowedRoles.trim();
        serviceFrom = blankToNull(serviceFrom);
        serviceTo = blankToNull(serviceTo);
        userPerMinute = Math.max(0, userPerMinute);
        userPerDay = Math.max(0, userPerDay);
        maxRounds = Math.max(0, maxRounds);
        fenceReply = (fenceReply == null || fenceReply.isBlank()) ? DEFAULT_FENCE_REPLY : fenceReply.trim();
    }

    /**
     * 新通道的出厂值：站内与移动端开、要登录、不限角色、7×24、每分钟 20 次、每天 300 次、单会话不限轮次。
     *
     * <p>OPENAPI 默认关：对外面的口子不能"默认打开等人来发现"，要开的租户自己去围栏页打开。</p>
     */
    public static CsFence defaults(String channel) {
        String code = channel == null || channel.isBlank() ? WEB_WIDGET : channel.trim().toUpperCase();
        boolean open = !OPENAPI.equals(code);
        return new CsFence(code, open, true, "", null, null, 20, 300, 0, true, true, true, null);
    }

    /** 是否配了服务时段。 */
    public boolean hasServiceWindow() {
        return serviceFrom != null && serviceTo != null;
    }

    /**
     * 当前时刻是否在服务时段内。
     *
     * <p>跨零点（如 22:00~02:00）按"当日 22 点之后 + 次日 2 点之前"处理，
     * 否则夜班场景要么写不了，要么得写两行。</p>
     */
    public boolean withinServiceWindow(LocalTime now) {
        if (!hasServiceWindow()) {
            return true;
        }
        LocalTime from;
        LocalTime to;
        try {
            from = LocalTime.parse(serviceFrom);
            to = LocalTime.parse(serviceTo);
        } catch (RuntimeException ex) {
            // 配置写坏了不放行也不拒绝，按不限处理：宁可开，不要因为一个格式错误全站关掉
            return true;
        }
        if (!from.equals(to) && from.isBefore(to)) {
            return !now.isBefore(from) && now.isBefore(to);
        }
        // 跨零点，或起止相同（视为全天）
        return !now.isBefore(from) || now.isBefore(to);
    }

    /** 角色白名单判定；空名单表示不限。roles 传入的是权限框架里的 ROLE_XXX。 */
    public boolean roleAllowed(List<String> roles) {
        if (allowedRoles.isEmpty()) {
            return true;
        }
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        for (String allowed : allowedRoles.split("[,，]")) {
            String code = allowed.trim();
            if (code.isEmpty()) {
                continue;
            }
            for (String role : roles) {
                if (role != null && role.equals("ROLE_" + code)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
