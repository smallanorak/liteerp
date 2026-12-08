package com.liteerp.faq;

/**
 * 敏感词判定入口。
 *
 * <p>抽成接口是为了让护栏本身可测：{@link FaqGuard} 不直接依赖数据库服务，
 * 单测传一个 lambda 就能覆盖"命中/豁免/放行"三条分支。</p>
 */
public interface WordChecker {

    /** 判定位置：输入侧决定答不答，输出侧决定能不能给用户看。 */
    enum Scope {
        INPUT, OUTPUT
    }

    /**
     * 一条命中。
     *
     * @param word     归一化后的词；只用于日志哈希，不要写进审计原文
     * @param category SENSITIVE / OFF_TOPIC / AD / PRIVACY
     * @param action   BLOCK / WARN / ALLOW / MASK
     * @param reply    命中话术，空表示用类别默认；MASK 不使用
     */
    record Hit(String word, String category, String action, String reply) {

        public boolean blocked() {
            return "BLOCK".equalsIgnoreCase(action);
        }

        /** 显式豁免：命中即跳过整个敏感词判定，包括内置词。 */
        public boolean exempt() {
            return "ALLOW".equalsIgnoreCase(action);
        }

        /** 观察词：只记日志不拦人，用来先摸清误杀范围再决定是否升级为 BLOCK。 */
        public boolean warned() {
            return "WARN".equalsIgnoreCase(action);
        }

        /** 脱敏词：输出侧替换为固定掩码，其他位置按观察词处理。 */
        public boolean masked() {
            return "MASK".equalsIgnoreCase(action);
        }
    }

    /**
     * 判定一段已归一化的文本。
     *
     * @param normalizedText 调用方已做过去空白、去符号、转小写
     * @param channel        接入通道；null 表示不限通道
     * @param scope          输入侧 / 输出侧
     * @return 最强的一条命中；没有命中返回 null
     */
    Hit check(String normalizedText, String channel, Scope scope);

    /**
     * 输出侧的全部脱敏命中。
     *
     * <p>默认实现返回空，保证老的 lambda/测试替身仍可编译；真实实现由
     * {@link CsSensitiveWordService} 提供。命中按词长倒序，避免短词先替换把长词切碎。</p>
     */
    default java.util.List<Hit> maskHits(String normalizedText, String channel) {
        return java.util.List.of();
    }

    /** 当前通道是否存在启用的脱敏词；流式链路据此决定要不要按句缓冲。 */
    default boolean hasMask(String channel) {
        return false;
    }

    /** 当前通道最长脱敏词长度；流式切块时用它保留回看窗口，避免词被切在两块之间。 */
    default int maxMaskLength(String channel) {
        return 0;
    }
}
