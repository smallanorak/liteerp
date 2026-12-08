package com.liteerp.faq;

/**
 * 一条租户自定义敏感词。
 *
 * @param id          主键
 * @param word        归一化后的词（小写、去空白与符号），匹配用
 * @param displayWord 运营看到的原词
 * @param category    SENSITIVE / OFF_TOPIC / AD / PRIVACY
 * @param action      BLOCK / WARN / ALLOW / MASK
 * @param scope       INPUT / OUTPUT / BOTH
 * @param channelScope 逗号分隔的通道，空表示全部
 * @param reply       命中话术，空则按类别取默认；MASK 忽略此字段
 * @param enabled     是否启用
 * @param source      TENANT / IMPORT
 */
public record CsSensitiveWord(
        Long id,
        String word,
        String displayWord,
        String category,
        String action,
        String scope,
        String channelScope,
        String reply,
        boolean enabled,
        String source) {

    public static final String ACT_BLOCK = "BLOCK";
    public static final String ACT_WARN = "WARN";
    public static final String ACT_ALLOW = "ALLOW";
    /** 命中后把片段替换为 {@link #MASK_TOKEN}，不拒答。 */
    public static final String ACT_MASK = "MASK";
    public static final String MASK_TOKEN = "***";

    public static final String SCOPE_INPUT = "INPUT";
    public static final String SCOPE_OUTPUT = "OUTPUT";
    public static final String SCOPE_BOTH = "BOTH";

    public static final String CAT_SENSITIVE = "SENSITIVE";
    public static final String CAT_OFF_TOPIC = "OFF_TOPIC";
    public static final String CAT_AD = "AD";
    public static final String CAT_PRIVACY = "PRIVACY";

    /** 该词是否适用于指定判定位置。 */
    public boolean appliesTo(WordChecker.Scope target) {
        if (SCOPE_BOTH.equalsIgnoreCase(scope) || scope == null || scope.isBlank()) {
            return true;
        }
        return target == WordChecker.Scope.INPUT
                ? SCOPE_INPUT.equalsIgnoreCase(scope)
                : SCOPE_OUTPUT.equalsIgnoreCase(scope);
    }

    /** 该词是否适用于指定通道；channel 为 null 表示不限。 */
    public boolean appliesToChannel(String channel) {
        if (channel == null || channel.isBlank() || channelScope == null || channelScope.isBlank()) {
            return true;
        }
        for (String part : channelScope.split("[,，]")) {
            if (part.trim().equalsIgnoreCase(channel.trim())) {
                return true;
            }
        }
        return false;
    }

    /** 类别默认话术：运营没填 reply 时用它，避免把"拒答"写成一句冷冰冰的"不允许"。 */
    public String effectiveReply() {
        if (reply != null && !reply.isBlank()) {
            return reply.trim();
        }
        if (CAT_OFF_TOPIC.equalsIgnoreCase(category)) {
            return "我只回答 LiteERP 的使用问题，比如采购、销售、库存、往来账和系统设置。"
                    + "业务上有疑问可以走「意见反馈」留言。";
        }
        if (CAT_AD.equalsIgnoreCase(category)) {
            return "这里不处理推广和导流类内容。要反馈产品建议，可以走「意见反馈」。";
        }
        if (CAT_PRIVACY.equalsIgnoreCase(category)) {
            return "涉及他人隐私的信息我不能提供，请在系统里按权限查询。";
        }
        return "这个问题我不能回答。如果是系统使用上的问题，换个说法再问一次。";
    }
}
