package com.liteerp.faq;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 本地话术匹配：命中、优先取更具体的关键词、租户自定义优先。 */
class FaqLocalPhraseTest {

    @Test
    void 命中内置话术返回对应答案() {
        var match = FaqLocalPhraseService.matchIn(List.of(), "库存怎么查？");
        assertTrue(match.isPresent());
        assertEquals("库存查询", match.get().title());
        assertTrue(match.get().answer().contains("库存余额"));
    }

    @Test
    void 更长的关键词优先_不会被泛词抢走() {
        // "报表"是泛词，"经营报表"更长，应该命中报表那条而不是别的
        var match = FaqLocalPhraseService.matchIn(List.of(), "经营报表在哪里看毛利");
        assertTrue(match.isPresent());
        assertEquals("经营报表与看板", match.get().title());
    }

    @Test
    void 租户自定义话术优先于内置() {
        var custom = List.of(new FaqLocalPhraseService.Phrase(
                "自定义采购流程", "怎么新建采购订单",
                "我们公司要求先走询价，再建采购订单。"));
        var match = FaqLocalPhraseService.matchIn(custom, "怎么新建采购订单");
        assertTrue(match.isPresent());
        assertEquals("自定义采购流程", match.get().title());
    }

    @Test
    void 无关问题不命中_留给远程或降级() {
        assertFalse(FaqLocalPhraseService.matchIn(List.of(), "帮我写一首关于春天的诗").isPresent());
        assertFalse(FaqLocalPhraseService.matchIn(List.of(), "你好").isPresent());
    }

    @Test
    void 关键词带空格或标点也能命中() {
        var match = FaqLocalPhraseService.matchIn(List.of(), "采 购 订 单 怎 么 建");
        assertTrue(match.isPresent());
    }

    @Test
    void 单字关键词不参与匹配_避免误命中() {
        var custom = List.of(new FaqLocalPhraseService.Phrase("泛词", "单", "不该被这条命中"));
        assertFalse(FaqLocalPhraseService.matchIn(custom, "我想看单据").isPresent());
    }

    @Test
    void 话术按通道生效_别的通道不命中() {
        var custom = List.of(new FaqLocalPhraseService.Phrase(
                "站内退款口径", "怎么退款",
                "站内订单在「销售退货」里发起，审核通过后原路退回。", "售后", "WEB_WIDGET"));
        assertTrue(FaqLocalPhraseService.matchIn(custom, "怎么退款", "WEB_WIDGET").isPresent());
        assertFalse(FaqLocalPhraseService.matchIn(custom, "怎么退款", "OPENAPI").isPresent());
    }

    @Test
    void 话术通道留空表示全通道() {
        var custom = List.of(new FaqLocalPhraseService.Phrase(
                "通用退款口径", "怎么退款", "在「销售退货」里发起。", "售后", ""));
        assertTrue(FaqLocalPhraseService.matchIn(custom, "怎么退款", "MOBILE_WEB").isPresent());
    }
}
