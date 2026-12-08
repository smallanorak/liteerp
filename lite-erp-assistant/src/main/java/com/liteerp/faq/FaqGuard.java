package com.liteerp.faq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智能客服业务侧护栏：敏感词拦截、主题收敛、中文约束。
 *
 * <p>为什么放在业务侧而不是 FAQ 平台：只有业务系统知道"什么问题算自己范围内"，
 * 词表和话术也归业务系统维护；平台侧过滤器面向多租户，改一次影响所有接入方。</p>
 *
 * <p>三类判定，顺序固定：
 * <ol>
 *   <li>敏感词命中 → 拒答（优先级最高，只有显式 ALLOW 能豁免）；</li>
 *   <li>命中业务词 → 放行（先判业务词，避免"采购合同范本"这类混合问题被误杀）；</li>
 *   <li>命中非业务词，或问题短到无法承载业务语义 → 拒答。</li>
 * </ol>
 * 都不命中且不像闲聊的问题放行，交给 FAQ Platform 的阈值和兜底判断，
 * 避免白名单过窄把"张三那笔账还没结"这类口语问题全挡掉。</p>
 *
 * <p>词表有三层：内置词（{@link FaqGuardProperties}，升级不丢）、租户自定义词
 * （{@link CsSensitiveWordService}，落库可改）、显式豁免（动作 ALLOW）。豁免会连内置词
 * 一起跳过——运营明确说过"这个词在本租户没问题"，就不该再被内置词表二次拦下。</p>
 */
public final class FaqGuard {

    private static final Logger log = LoggerFactory.getLogger(FaqGuard.class);

    /** 判定结果。 */
    public enum Verdict {
        /** 放行。 */
        ALLOW,
        /** 命中敏感词。 */
        SENSITIVE,
        /** 与系统业务无关。 */
        OFF_TOPIC,
        /** 答案不是中文。 */
        NON_CHINESE
    }

    /**
     * 判定结果与配套回复。
     *
     * @param verdict 结论
     * @param reply   拒答时给用户的友好回复；放行时为 null
     */
    public record GuardResult(Verdict verdict, String reply) {

        public boolean allowed() {
            return verdict == Verdict.ALLOW;
        }

        static GuardResult allow() {
            return new GuardResult(Verdict.ALLOW, null);
        }
    }

    /**
     * 输出侧过滤结果。
     *
     * @param allowed 是否可继续下发
     * @param text    过滤后的文本；allowed=false 时保留原答案，调用方不应下发
     * @param reply   拒答话术
     * @param verdict 结论
     */
    public record AnswerDecision(boolean allowed, String text, String reply, Verdict verdict) {

        static AnswerDecision allow(String text) {
            return new AnswerDecision(true, text, null, Verdict.ALLOW);
        }

        static AnswerDecision deny(Verdict verdict, String reply) {
            return new AnswerDecision(false, null, reply, verdict);
        }
    }

    private final FaqGuardProperties props;
    private final WordChecker words;

    /** 只有内置词表时用这个：单测与老代码路径都走它。 */
    public FaqGuard(FaqGuardProperties props) {
        this(props, null);
    }

    /**
     * @param words 租户自定义词；传 null 表示只判内置词
     */
    public FaqGuard(FaqGuardProperties props, WordChecker words) {
        this.props = props;
        this.words = words;
    }

    /** 输入侧：判断问题能不能答。 */
    public GuardResult checkQuestion(String question) {
        return checkQuestion(question, null);
    }

    /**
     * 输入侧，带通道：租户可以配"这个词只在某个通道拦"。
     *
     * @param channel 接入通道，null 表示不限
     */
    public GuardResult checkQuestion(String question, String channel) {
        if (!props.enabled() || question == null || question.isBlank()) {
            return GuardResult.allow();
        }
        String text = normalize(question);
        boolean exempt = false;
        if (words != null) {
            WordChecker.Hit hit = words.check(text, channel, WordChecker.Scope.INPUT);
            if (hit != null) {
                if (hit.blocked()) {
                    return new GuardResult(Verdict.SENSITIVE, hit.reply());
                }
                if (hit.warned()) {
                    // WARN 的价值全在这条日志：先看一周误杀量，再决定要不要升级成 BLOCK
                    log.info("[cs] 命中观察词 category={} channel={}", hit.category(), channel);
                }
                if (hit.masked()) {
                    // 输入侧没有"脱敏"语义，按观察词处理：记日志，不拦也不改问题
                    log.info("[cs] 输入命中脱敏词，按观察处理 category={} channel={}", hit.category(), channel);
                }
                exempt = hit.exempt();
            }
        }
        if (!exempt && containsAny(text, props.blockedWords())) {
            return new GuardResult(Verdict.SENSITIVE, props.replySensitive());
        }
        if (containsAny(text, props.domainWords())) {
            return GuardResult.allow();
        }
        if (containsAny(text, props.offTopicWords())) {
            return new GuardResult(Verdict.OFF_TOPIC, props.replyOffTopic());
        }
        // 没有任何业务词，且短到承载不了业务语义（"你好""在吗""帮我看看"），按非业务处理
        if (stripNoise(question).length() <= props.shortQuestionLength()) {
            return new GuardResult(Verdict.OFF_TOPIC, props.replyOffTopic());
        }
        return GuardResult.allow();
    }

    /** 输出侧：判断答案能不能给用户看。 */
    public GuardResult checkAnswer(String answer) {
        return checkAnswer(answer, null);
    }

    /** 输出侧，带通道。 */
    public GuardResult checkAnswer(String answer, String channel) {
        AnswerDecision decision = filterAnswer(answer, channel);
        return decision.allowed() ? GuardResult.allow() : new GuardResult(decision.verdict(), decision.reply());
    }

    /** 当前通道是否有需要脱敏的输出词；流式链路据此决定是否启用按句缓冲。 */
    public boolean hasMask(String channel) {
        return words != null && words.hasMask(channel);
    }

    /** 最长脱敏词长度，流式切块时保留回看窗口。 */
    public int maxMaskLength(String channel) {
        return words == null ? 0 : words.maxMaskLength(channel);
    }

    /**
     * 输出侧统一过滤：先判 BLOCK / ALLOW，再对剩余文本做 MASK 替换，最后做语言检查。
     *
     * <p>与 {@link #checkAnswer} 的区别是它返回改写后的文本。调用方必须用
     * {@code decision.text()} 下发，不能继续用原答案，否则脱敏等于没做。</p>
     */
    public AnswerDecision filterAnswer(String answer, String channel) {
        if (!props.enabled() || answer == null || answer.isBlank()) {
            return AnswerDecision.allow(answer);
        }
        String text = normalize(answer);
        boolean exempt = false;
        if (words != null) {
            WordChecker.Hit hit = words.check(text, channel, WordChecker.Scope.OUTPUT);
            if (hit != null) {
                if (hit.blocked()) {
                    return AnswerDecision.deny(Verdict.SENSITIVE, hit.reply());
                }
                exempt = hit.exempt();
            }
        }
        if (!exempt && containsAny(text, props.blockedWords())) {
            return AnswerDecision.deny(Verdict.SENSITIVE, props.replySensitive());
        }
        // ALLOW 命中时整体跳过，包括脱敏：运营已经明确说这个词在本租户正常
        String filtered = exempt ? answer : maskText(answer, channel);
        String plain = stripNoise(filtered);
        if (plain.length() >= props.minAnswerLengthForLanguage()
                && chineseRatio(plain) < props.minChineseRatio()) {
            return AnswerDecision.deny(Verdict.NON_CHINESE, props.replyNonChinese());
        }
        return AnswerDecision.allow(filtered);
    }

    /**
     * 替换所有命中的脱敏词。
     *
     * <p>优先按原文做"字符间允许空格/符号"的匹配，这样"内部价"和"内 部 价"都能替换；
     * 如果归一化命中了但原文没匹配到（例如中间插了别的字），退化为整句替换——
     * 宁可多遮一句，也不能把敏感片段漏出去。</p>
     */
    private String maskText(String answer, String channel) {
        if (words == null) {
            return answer;
        }
        List<WordChecker.Hit> masks = words.maskHits(normalize(answer), channel);
        String result = answer;
        for (WordChecker.Hit mask : masks) {
            result = maskWord(result, mask.word());
        }
        return result;
    }

    private static String maskWord(String text, String normalizedWord) {
        StringBuilder pattern = new StringBuilder();
        for (int i = 0; i < normalizedWord.length(); i++) {
            if (i > 0) {
                pattern.append("[\\s*\\-_·.]*");
            }
            pattern.append(Pattern.quote(String.valueOf(normalizedWord.charAt(i))));
        }
        Pattern compiled = Pattern.compile(pattern.toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        Matcher matcher = compiled.matcher(text);
        if (matcher.find()) {
            return matcher.replaceAll(Matcher.quoteReplacement(CsSensitiveWord.MASK_TOKEN));
        }
        return maskSentences(text, normalizedWord);
    }

    /** 原文找不到连续字符时的兜底：把包含该词的整句替换为掩码，保留句末标点。 */
    private static String maskSentences(String text, String normalizedWord) {
        String[] sentences = text.split("(?<=[。！？!?\\n])");
        StringBuilder out = new StringBuilder(text.length());
        for (String sentence : sentences) {
            if (sentence.isEmpty()) {
                continue;
            }
            if (!normalize(sentence).contains(normalizedWord)) {
                out.append(sentence);
                continue;
            }
            int end = sentence.length();
            while (end > 0 && isSentenceEnd(sentence.charAt(end - 1))) {
                end--;
            }
            out.append(CsSensitiveWord.MASK_TOKEN).append(sentence.substring(end));
        }
        return out.toString();
    }

    private static boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == '\n';
    }

    /** 归一化：去空白与常见分隔符、转小写，挡住"赌 博""赌*博"这类绕过。 */
    static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == '*' || c == '-' || c == '_' || c == '·' || c == '.') {
                continue;
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** 只去掉空白和标点，用于长度与汉字占比计算。 */
    static String stripNoise(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && !isPunctuation(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean isPunctuation(char c) {
        return switch (Character.getType(c)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                 Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                 Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                 Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    /** 汉字占比；纯数字/符号返回 0，交给调用方按长度门槛决定是否判非中文。 */
    static double chineseRatio(String text) {
        int han = 0;
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                continue;
            }
            total++;
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                han++;
            }
        }
        return total == 0 ? 0 : (double) han / total;
    }

    private static boolean containsAny(String text, List<String> words) {
        if (text.isEmpty() || words == null || words.isEmpty()) {
            return false;
        }
        for (String word : words) {
            if (!word.isEmpty() && text.contains(normalize(word))) {
                return true;
            }
        }
        return false;
    }
}
