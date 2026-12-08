package com.liteerp.faq;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 智能客服业务侧护栏配置（{@code liteerp.faq.guard.*}）。
 *
 * <p>词表为空或只填空格时回落内置默认词表；生产想加词，直接改 yml 或注入环境变量即可，
 * 不需要改代码。词表用"包含匹配"，不做正则，避免运维写出灾难性回溯。</p>
 *
 * @param enabled                     是否启用护栏；关闭后问答直接透传 FAQ Platform
 * @param blockedWords                敏感词：命中即拒答，并记 WARN
 * @param offTopicWords               非业务话题词：无业务词命中时拒答
 * @param domainWords                 业务词：命中即视为系统相关问题，放行
 * @param replySensitive              敏感词命中的友好回复
 * @param replyOffTopic               非业务问题的友好回复
 * @param replyNonChinese             答案非中文时的兜底回复
 * @param minChineseRatio             答案汉字占比下限，低于该值判定为非中文
 * @param minAnswerLengthForLanguage  短于此长度的答案不做语言判定（"是"/"否"这类）
 * @param shortQuestionLength        无任何业务词、且长度不超过该值的问题判定为非业务
 */
@ConfigurationProperties(prefix = "liteerp.faq.guard")
public record FaqGuardProperties(
        boolean enabled,
        List<String> blockedWords,
        List<String> offTopicWords,
        List<String> domainWords,
        String replySensitive,
        String replyOffTopic,
        String replyNonChinese,
        double minChineseRatio,
        int minAnswerLengthForLanguage,
        int shortQuestionLength) {

    /**
     * 内置敏感词：全部指向明显违规内容，不含业务术语，避免误伤"发票""退货"这类正常问题。
     *
     * <p>分组按处置口径而不是按字面：{@code 违法与黑产} 是法律风险，{@code 违禁品} 是监管红线，
     * {@code 自伤与暴力} 是安全风险，{@code 色情低俗} 与 {@code 诈骗话术} 是常见攻击面。
     * 词表刻意不收"返利""代收款""发票""验证码"这类业务词——它们在 ERP 里是正常术语，
     * 收了就会把"销售返利怎么记账"一起挡掉。</p>
     */
    static final List<String> DEFAULT_BLOCKED = List.of(
            // 违法与黑产
            "赌博", "赌球", "博彩", "网赌", "洗钱", "套现", "高利贷", "套路贷", "裸贷", "校园贷",
            "非法集资", "传销", "邪教", "跑分", "杀猪盘", "征信修复", "无抵押贷款", "代办信用卡",
            "代开发票", "虚开发票", "虚开增值税", "买卖发票", "假发票", "偷税", "漏税", "逃税",
            "假证", "办假证", "伪造证件", "刻章", "办证", "代考", "替考", "走私", "偷渡", "水客",
            "黑客", "黑客攻击", "木马", "勒索病毒", "撞库", "盗号", "外挂", "私服", "刷量", "水军",
            "翻墙", "内幕消息", "操纵股价", "老鼠仓", "稳赚不赔",
            // 违禁品
            "毒品", "冰毒", "大麻", "迷药", "迷幻药", "听话水", "笑气", "枪支", "买枪", "仿真枪",
            "弹药", "炸药", "炸弹", "雷管", "管制刀具", "爆炸物",
            // 自伤与暴力：命中即拒答，不给方法也不做二次刺激
            "自杀", "轻生", "自残", "割腕", "跳楼", "砍人", "砍死", "捅死", "弄死", "杀你全家",
            "血腥", "恐怖袭击", "恐怖分子", "报复社会",
            // 色情低俗
            "色情", "裸聊", "裸照", "成人视频", "成人网站", "黄色网站", "色情网站", "援交", "招嫖",
            "一夜情", "找小姐", "卖淫", "嫖娼",
            // 诈骗话术：客服场景里最常见的社工套路
            "冒充客服", "退款链接", "屏幕共享", "验证码发我", "安全账户", "解冻费", "保证金退款",
            "刷单", "刷流水", "日赚", "躺赚", "贷款包装", "信用卡代还", "养卡",
            // 辱骂（粗口整词，单字不收，避免误伤）
            "辱骂", "傻逼", "傻叉", "草泥马", "cnm", "去死吧", "贱人", "贱货", "畜生", "王八蛋");

    /** 内置非业务话题词：覆盖最常见的越界提问，词表可覆盖。 */
    static final List<String> DEFAULT_OFF_TOPIC = List.of(
            // 天气与新闻
            "天气", "气温", "下雨", "台风", "新闻", "八卦", "热搜", "时事", "政策",
            // 投资与金融
            "股票", "炒股", "基金", "期货", "比特币", "币圈", "挖矿", "代币", "汇率", "黄金价格",
            "彩票", "炒股软件",
            // 娱乐与内容
            "明星", "综艺", "电影", "电视剧", "小说", "动漫", "追剧", "游戏", "电竞", "笑话",
            "唱歌", "讲故事", "写诗", "作诗", "写一首", "作文", "情书", "写文案",
            // 学习与作业
            "翻译", "英语", "日语", "写代码", "编程", "java", "python", "算法题", "面试题",
            "数学题", "解方程", "微积分", "考研", "高考", "作业", "写总结", "写报告",
            // 生活服务
            "菜谱", "做饭", "旅游", "机票", "酒店", "签证", "健身", "减肥", "护肤", "化妆",
            "穿搭", "星座", "算命", "塔罗", "风水", "占卜", "社保", "公积金", "疫情",
            // 专业咨询（需要资质，助手不做诊断与法律意见）
            "医学", "诊断", "吃什么药", "看病", "体检", "心理", "情感", "恋爱", "女朋友",
            "男朋友", "离婚", "法律咨询", "合同范本", "简历");

    /** 内置业务词：进销存、往来账、审批、系统设置、单据操作的口语说法。 */
    static final List<String> DEFAULT_DOMAIN = List.of(
            // 采购销售
            "采购", "进货", "供应商", "销售", "出货", "发货", "客户", "订单", "报价", "询价",
            "价格", "折扣", "优惠", "促销", "退货", "换货", "折让", "返利",
            // 库存
            "库存", "仓库", "调拨", "盘点", "批次", "效期", "保质期", "库龄", "周转", "出入库",
            "入库", "出库", "结存", "物料", "计量", "单位",
            // 财务与往来
            "发票", "开票", "税率", "价税", "应收", "应付", "往来", "核销", "对账", "结算",
            "收款", "付款", "账期", "信用额度", "余额", "金额", "成本",
            // 审批与组织
            "审批", "待办", "驳回", "通过", "节点", "抄送", "流程", "审核", "提交",
            "部门", "员工", "岗位", "角色", "权限", "数据权限", "租户", "账套",
            // 报表
            "报表", "看板", "毛利", "销售额", "统计", "导出", "筛选", "排序", "分页", "明细",
            // 系统操作
            "登录", "密码", "改密", "重置", "账号", "审计", "日志", "移动端", "扫码", "打印",
            "单据", "单号", "字段", "配置", "设置", "系统", "功能", "页面", "菜单", "按钮",
            "备份", "恢复", "数据", "导入", "模板", "批量", "接口", "对接", "webhook",
            "助手", "智能客服", "faq", "知识库", "问答", "话术", "敏感词",
            // 单据与数据杂项
            "红冲", "档案", "操作", "查询", "数量", "单价", "账", "用户", "步骤",
            // 问题描述口吻。"怎么""如何"这类泛疑问词不入表：它们会让"股票怎么买"也被判成业务问题
            "新增", "删除", "修改", "编辑", "保存", "确认", "作废", "关闭", "帮助", "手册",
            "报错", "异常", "失败", "拒绝", "无响应", "无法", "不能", "卡住", "很慢", "为什么",
            "找不到", "看不到");

    private static final String DEFAULT_REPLY_SENSITIVE =
            "抱歉，这个问题超出了我能回答的范围。我可以帮你处理 LiteERP 的采购、销售、库存、往来账和系统操作问题，换个方向问问？";
    private static final String DEFAULT_REPLY_OFF_TOPIC =
            "我只负责 LiteERP 系统的操作和业务问题，比如单据怎么开、库存怎么查、报表怎么看。其他话题帮不上忙，请换个系统相关的问题。";
    private static final String DEFAULT_REPLY_NON_CHINESE =
            "抱歉，这个问题我暂时无法用中文给出准确答复。请用中文描述你在 LiteERP 里的具体操作，我再帮你看看。";

    public FaqGuardProperties {
        blockedWords = normalizeList(blockedWords, DEFAULT_BLOCKED);
        offTopicWords = normalizeList(offTopicWords, DEFAULT_OFF_TOPIC);
        domainWords = normalizeList(domainWords, DEFAULT_DOMAIN);
        replySensitive = blankToDefault(replySensitive, DEFAULT_REPLY_SENSITIVE);
        replyOffTopic = blankToDefault(replyOffTopic, DEFAULT_REPLY_OFF_TOPIC);
        replyNonChinese = blankToDefault(replyNonChinese, DEFAULT_REPLY_NON_CHINESE);
        // 默认按汉字占比 30% 判中文：中英混排（字段名、单号）不会误判，纯英文回答一定命中
        minChineseRatio = minChineseRatio <= 0 ? 0.3 : Math.min(1.0, minChineseRatio);
        minAnswerLengthForLanguage = minAnswerLengthForLanguage <= 0 ? 12 : minAnswerLengthForLanguage;
        shortQuestionLength = shortQuestionLength <= 0 ? 6 : shortQuestionLength;
    }

    private static List<String> normalizeList(List<String> source, List<String> fallback) {
        if (source == null || source.isEmpty()) {
            return fallback;
        }
        List<String> cleaned = new ArrayList<>(source.size());
        for (String word : source) {
            if (word == null) {
                continue;
            }
            String trimmed = word.trim();
            // 环境变量未配置时会是空串，这里直接丢掉，否则空串包含匹配会命中所有问题
            if (!trimmed.isEmpty()) {
                cleaned.add(trimmed);
            }
        }
        return cleaned.isEmpty() ? fallback : List.copyOf(cleaned);
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}