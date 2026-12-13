package com.liteerp.faq;

import com.liteerp.common.context.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地话术库：常见问题在本地直接作答，不发远程请求。
 *
 * <p>为什么要有这一层：助手最高频的问题就那十来条（单子怎么开、报表在哪看、密码怎么改），
 * 每条都打到 FAQ Platform 既费平台额度，又让"平台抖一下"直接变成用户看到报错。
 * 本地命中率通常能吃掉一半以上的提问量，剩下的才值得用远程大模型/RAG 回答。</p>
 *
 * <p>话术分两部分：内置在代码里（{@link #BUILTIN}），保证新租户开箱可用；
 * 租户自定义的放 {@code sys_faq_phrase}，运营自己加，命中优先级高于内置。
 * 匹配是"问题包含关键词"，取命中关键词最长的那个，避免"报表"这种泛词抢走更具体的问题。</p>
 */
@Service
public class FaqLocalPhraseService {

    /**
     * 一条话术。keywords 用中英文逗号或顿号分隔。
     *
     * <p>{@code category} 只是运营分类标签，不参与匹配；{@code channelScope} 为空表示全通道生效，
     * 填了通道编码就只在该通道命中——同一句"怎么退款"在 openapi 与站内可以给不同口径。</p>
     */
    public record Phrase(String title, String keywords, String answer, String category, String channelScope) {

        public Phrase(String title, String keywords, String answer) {
            this(title, keywords, answer, "", "");
        }

        boolean appliesToChannel(String channel) {
            if (channelScope == null || channelScope.isBlank() || channel == null || channel.isBlank()) {
                return true;
            }
            return channelScope.trim().equalsIgnoreCase(channel.trim());
        }
    }

    /** 命中结果。 */
    public record LocalMatch(String title, String answer) {}

    /** 内置话术：全部按 LiteERP 现有菜单与按钮文案写，不编造不存在的功能。 */
    static final List<Phrase> BUILTIN = List.of(
            new Phrase("新增采购订单",
                    "新增采购订单,新建采购订单,采购订单在哪,采购订单怎么建,怎么下采购单,采购下单,开采购单",
                    "在「采购订单」页面点「新建采购订单」，选供应商和仓库，把物料、数量、单价填进明细行，"
                            + "保存后点「提交审批」（没配审批流就直接确认）。"),
            new Phrase("采购入库",
                    "采购入库,收货怎么操作,到货入库,入库单",
                    "已确认的采购订单上点「入库」即可生成采购入库单；也可以到「采购入库」页面新建一张，"
                            + "选订单带出明细，核对批次和数量后保存。"),
            new Phrase("销售出库",
                    "销售出库,怎么发货,发货怎么操作,出库单",
                    "在「销售订单」确认后点「出库」，或者到「销售出库」页面新建；"
                            + "出库保存即扣减库存并记一笔应收。"),
            new Phrase("库存查询",
                    "库存怎么查,查库存,库存余额,还剩多少,库存有多少",
                    "「库存余额」页面按仓库、物料筛选，看的是实时结存；要看某个物料怎么变成这个数的，"
                            + "到「出入库流水」按物料查询。"),
            new Phrase("经营报表与看板",
                    "经营报表,毛利怎么看,看板在哪,销售额怎么看,报表在哪",
                    "「经营看板」是当天/本月概览；「往来账 → 经营报表」有七个页签：今日、毛利排行、库存周转、"
                            + "采购价格趋势、月度趋势、库龄分析、按日毛利，右上角「导出当前表」只导当前页签。"),
            new Phrase("应收应付与对账",
                    "应收应付,怎么对账,对账单,欠款,核销",
                    "「应收应付」按客户/供应商看未结金额，点「收款」登记收款并核销到具体单据，"
                            + "「对账单」可直接打印；核销错了去「收付款单」点「反核销」。"),
            new Phrase("审批待办",
                    "审批在哪,待办,怎么审批,审批中心,我有什么要审",
                    "「审批中心 → 待我审批」里是等你处理的单据，可以「通过」或「驳回」；"
                            + "驳回分退回上一节点和打回整单两种，都要填原因。自己提交的单在「我发起的」里能看进度，审批中还能「撤回」。"),
            new Phrase("修改密码",
                    "改密码,修改密码,忘记密码,重置密码,密码忘了",
                    "密码由管理员在「系统设置 → 用户管理」里点「重置密码」处理（留空重置为 123456）；"
                            + "自己改密走手机端「我的 → 修改密码」，桌面端没有自助改密入口。"),
            new Phrase("接入智能助手",
                    "接入智能助手,appkey,appsecret,appid怎么填,助手怎么配,faq平台怎么接",
                    "凭据由运维在服务端配置（库里的 sys_faq_config 或环境变量），后台不再提供接入配置页；"
                            + "日常只需要在「系统设置 → 智能客服」里维护常用对话和敏感词。接入方法见 docs/FAQ-INTEGRATION.md。"),
            new Phrase("意见反馈",
                    "意见反馈,提建议,反馈bug,怎么反馈,找人工,人工客服",
                    "右侧悬浮栏点「意见反馈」就能提交问题和建议，我们会看到；"
                            + "这个助手背后没有人工坐席，复杂问题建议走反馈，附上单号和操作步骤。"),
            new Phrase("助手能力",
                    "你能做什么,你是谁,会什么,能帮我干什么,使用帮助",
                    "我是 LiteERP 内置的助手，能回答采购、销售、库存、往来账、审批和系统设置的操作问题。"
                            + "问的时候带上具体页面或单号，答案会更准。")
    );

    private static final long TENANT_CACHE_MS = 60_000L;

    private final JdbcTemplate jdbcTemplate;
    private final Map<Long, CachedPhrases> cache = new ConcurrentHashMap<>();

    public FaqLocalPhraseService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 匹配本地话术；没有命中返回空。 */
    public Optional<LocalMatch> match(String question) {
        return matchIn(tenantPhrases(), question, null);
    }

    /** 按通道匹配：只在该通道生效的话术才参与。 */
    public Optional<LocalMatch> match(String question, String channel) {
        return matchIn(tenantPhrases(), question, channel);
    }

    /**
     * 在给定话术集合 + 内置话术里匹配。
     *
     * <p>抽成包级静态方法是为了单测：匹配是纯函数，不该为了测它去搭一个数据库。</p>
     */
    static Optional<LocalMatch> matchIn(List<Phrase> extraPhrases, String question) {
        return matchIn(extraPhrases, question, null);
    }

    static Optional<LocalMatch> matchIn(List<Phrase> extraPhrases, String question, String channel) {
        if (question == null || question.isBlank()) {
            return Optional.empty();
        }
        String normalized = FaqGuard.normalize(question);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        List<Phrase> candidates = new ArrayList<>();
        if (extraPhrases != null) {
            candidates.addAll(extraPhrases);
        }
        candidates.addAll(BUILTIN);

        Phrase best = null;
        int bestLength = 0;
        for (Phrase phrase : candidates) {
            if (!phrase.appliesToChannel(channel)) {
                continue;
            }
            for (String keyword : splitKeywords(phrase.keywords())) {
                String normalizedKeyword = FaqGuard.normalize(keyword);
                // 单字关键词太容易误命中（"单"能命中一大片），至少两个字才参与匹配
                if (normalizedKeyword.length() < 2 || !normalized.contains(normalizedKeyword)) {
                    continue;
                }
                if (normalizedKeyword.length() > bestLength) {
                    best = phrase;
                    bestLength = normalizedKeyword.length();
                }
            }
        }
        return best == null ? Optional.empty() : Optional.of(new LocalMatch(best.title(), best.answer()));
    }

    /** 当前生效的话术条数，状态接口用。 */
    public int size() {
        return tenantPhrases().size() + BUILTIN.size();
    }

    /** 配置变更后清缓存。 */
    public void evict(Long tenantId) {
        if (tenantId != null) {
            cache.remove(tenantId);
        }
    }

    private List<Phrase> tenantPhrases() {
        long tenantId = TenantContext.getTenantId() == null ? 0L : TenantContext.getTenantId();
        CachedPhrases cached = cache.get(tenantId);
        long now = System.currentTimeMillis();
        if (cached != null && cached.expireAt() > now) {
            return cached.phrases();
        }
        List<Phrase> phrases = loadTenantPhrases(tenantId);
        cache.put(tenantId, new CachedPhrases(phrases, now + TENANT_CACHE_MS));
        return phrases;
    }

    private List<Phrase> loadTenantPhrases(long tenantId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT title, keywords, answer, category, channel_scope
                FROM sys_faq_phrase
                WHERE tenant_id = ? AND enabled = 1 AND deleted = 0
                ORDER BY sort_no, id
                """, tenantId);
        List<Phrase> phrases = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String keywords = row.get("keywords") == null ? null : String.valueOf(row.get("keywords"));
            String answer = row.get("answer") == null ? null : String.valueOf(row.get("answer"));
            if (keywords == null || keywords.isBlank() || answer == null || answer.isBlank()) {
                continue;
            }
            String title = row.get("title") == null ? "常见问题" : String.valueOf(row.get("title"));
            String category = row.get("category") == null ? "" : String.valueOf(row.get("category"));
            String channelScope = row.get("channel_scope") == null ? "" : String.valueOf(row.get("channel_scope"));
            phrases.add(new Phrase(title, keywords, answer, category, channelScope));
        }
        // 自定义话术排在前面，同长度关键词时优先用运营写的版本
        phrases.sort(Comparator.comparing(Phrase::title));
        return phrases;
    }

    private static List<String> splitKeywords(String keywords) {
        List<String> result = new ArrayList<>();
        if (keywords == null) {
            return result;
        }
        for (String part : keywords.split("[,，、;；]")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private record CachedPhrases(List<Phrase> phrases, long expireAt) {}
}
