package com.liteerp.faq;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 敏感词匹配的优先级、作用范围与通道隔离；匹配是纯函数，不依赖数据库。 */
class CsSensitiveWordServiceTest {

    private static CsSensitiveWord word(String word, String action, String scope, String channel) {
        return new CsSensitiveWord(1L, FaqGuard.normalize(word), word, CsSensitiveWord.CAT_SENSITIVE, action,
                scope, channel, null, true, "TENANT");
    }

    @Test
    void 黑名单命中返回对应动作与默认话术() {
        WordChecker.Hit hit = CsSensitiveWordService.hitIn(
                List.of(word("虚开发票", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH, "")),
                FaqGuard.normalize("采购单能不能虚 开发票"), null, WordChecker.Scope.INPUT);
        assertThat(hit).isNotNull();
        assertThat(hit.blocked()).isTrue();
        assertThat(hit.reply()).isNotBlank();
    }

    @Test
    void 豁免优先于拦截_否则豁免等于没配() {
        WordChecker.Hit hit = CsSensitiveWordService.hitIn(
                List.of(word("虚开发票", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH, ""),
                        word("虚开发票", CsSensitiveWord.ACT_ALLOW, CsSensitiveWord.SCOPE_BOTH, "")),
                FaqGuard.normalize("虚开发票怎么处理"), null, WordChecker.Scope.INPUT);
        assertThat(hit).isNotNull();
        assertThat(hit.exempt()).isTrue();
    }

    @Test
    void 拦截优先于提醒() {
        WordChecker.Hit hit = CsSensitiveWordService.hitIn(
                List.of(word("广告", CsSensitiveWord.ACT_WARN, CsSensitiveWord.SCOPE_BOTH, ""),
                        word("广告", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH, "")),
                "这里是广告", null, WordChecker.Scope.INPUT);
        assertThat(hit.blocked()).isTrue();
    }

    @Test
    void 只作用于输出侧的词不拦输入() {
        CsSensitiveWord outputOnly = word("内部价", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_OUTPUT, "");
        assertThat(CsSensitiveWordService.hitIn(List.of(outputOnly), "内部价是多少", null,
                WordChecker.Scope.INPUT)).isNull();
        assertThat(CsSensitiveWordService.hitIn(List.of(outputOnly), "内部价是多少", null,
                WordChecker.Scope.OUTPUT)).isNotNull();
    }

    @Test
    void 通道范围外的词不生效() {
        CsSensitiveWord webOnly = word("旧版菜单", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH,
                CsFence.WEB_WIDGET);
        assertThat(CsSensitiveWordService.hitIn(List.of(webOnly), "旧版菜单在哪", CsFence.MOBILE_WEB,
                WordChecker.Scope.INPUT)).isNull();
        assertThat(CsSensitiveWordService.hitIn(List.of(webOnly), "旧版菜单在哪", CsFence.WEB_WIDGET,
                WordChecker.Scope.INPUT)).isNotNull();
    }

    @Test
    void 停用的词不参与匹配() {
        CsSensitiveWord disabled = new CsSensitiveWord(2L, "测试词", "测试词", CsSensitiveWord.CAT_SENSITIVE,
                CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH, "", null, false, "TENANT");
        assertThat(CsSensitiveWordService.hitIn(List.of(disabled), "测试词", null,
                WordChecker.Scope.INPUT)).isNull();
    }

    @Test
    void 未命中返回空() {
        assertThat(CsSensitiveWordService.hitIn(List.of(word("虚开发票", CsSensitiveWord.ACT_BLOCK,
                CsSensitiveWord.SCOPE_BOTH, "")), "如何创建采购订单", null, WordChecker.Scope.INPUT)).isNull();
    }

    @Test
    void 全量检测返回所有命中而不是只给最强的一条() {
        var hits = CsSensitiveWordService.hitsIn(
                List.of(word("虚开发票", CsSensitiveWord.ACT_BLOCK, CsSensitiveWord.SCOPE_BOTH, ""),
                        word("内部价", CsSensitiveWord.ACT_WARN, CsSensitiveWord.SCOPE_BOTH, "")),
                "把内部价写进虚开发票里", null, WordChecker.Scope.INPUT);
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).blocked()).isTrue();
        assertThat(hits.get(1).action()).isEqualTo(CsSensitiveWord.ACT_WARN);
    }

    @Test
    void 脱敏命中按词长倒序_避免短词先替换() {
        CsSensitiveWord shortWord = new CsSensitiveWord(1L, "价格", "价格", CsSensitiveWord.CAT_SENSITIVE,
                CsSensitiveWord.ACT_MASK, CsSensitiveWord.SCOPE_BOTH, "", null, true, "TENANT");
        CsSensitiveWord longWord = new CsSensitiveWord(2L, "内部价格", "内部价格", CsSensitiveWord.CAT_SENSITIVE,
                CsSensitiveWord.ACT_MASK, CsSensitiveWord.SCOPE_BOTH, "", null, true, "TENANT");
        var hits = CsSensitiveWordService.maskIn(List.of(shortWord, longWord), "内部价格是多少", null);
        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).word()).isEqualTo("内部价格");
    }
}
