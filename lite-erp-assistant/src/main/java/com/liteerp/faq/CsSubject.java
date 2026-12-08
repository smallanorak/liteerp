package com.liteerp.faq;

/**
 * 限流主体：站内登录用户与对外接入凭据分开计数。
 *
 * <p>以前日额度只按 {@code TenantContext} 里的 userId 计，对外 OpenAPI 没有登录用户，
 * 会全部落到 {@code USER:0} 这个桶里——等于所有外部调用共享一个人的额度。加上类型后，
 * 同一张表也能同时装用户与凭据，不用再开第二套计数器。</p>
 *
 * @param type 主体类型：USER / OPENAPI
 * @param id   用户 id 或凭据 id
 */
public record CsSubject(String type, long id) {

    public static final String USER = "USER";
    public static final String OPENAPI = "OPENAPI";

    public static CsSubject user(long userId) {
        return new CsSubject(USER, userId);
    }

    public static CsSubject openapi(long clientId) {
        return new CsSubject(OPENAPI, clientId);
    }

    public String key() {
        return type + ":" + id;
    }
}
