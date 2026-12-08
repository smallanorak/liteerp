package com.liteerp.faq;

/**
 * 当前请求的限流主体。
 *
 * <p>站内请求不设置，门禁按 {@code TenantContext} 的 userId 走；对外 OpenAPI 由
 * 控制器校验凭据后设置，请求结束必须 {@link #clear()}，否则线程被复用时会把
 * 上一个租户的凭据主体带给下一个请求。</p>
 */
public final class CsSubjectContext {

    private static final ThreadLocal<CsSubject> CURRENT = new ThreadLocal<>();

    private CsSubjectContext() {
    }

    public static void set(CsSubject subject) {
        if (subject == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(subject);
        }
    }

    public static CsSubject get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
