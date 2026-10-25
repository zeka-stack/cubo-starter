package dev.dong4j.zeka.starter.security;

import dev.dong4j.zeka.starter.security.support.DynamicIgnoreUrl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 放行名单合并逻辑单元测试(对齐 fkh IgnoreUrlConfigTest 的覆盖点).
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
class DynamicIgnoreUrlTest {

    @DisplayName("内置端点始终在全局名单, 与自定义放行合并")
    @Test
    void testDefaultAndCustomMerged() {
        Map<String, Set<String>> config = new LinkedHashMap<>();
        config.put("global", new LinkedHashSet<>(Set.of("/api/public/**")));
        config.put("dashboard", new LinkedHashSet<>(Set.of("/api/dashboard/bulletin/**")));

        DynamicIgnoreUrl url = new DynamicIgnoreUrl(config);
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/check"));
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/doc.html"));
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/actuator/**"));
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/api/public/**"));
        // 分组路径并入全量集合并保留分组视图
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/api/dashboard/bulletin/**"));
        Assertions.assertTrue(url.getAllIgnoreUrlMap().get("dashboard").contains("/api/dashboard/bulletin/**"));
    }

    @DisplayName("空配置仅含内置名单, global 分组恒存在")
    @Test
    void testEmptyConfig() {
        DynamicIgnoreUrl url = new DynamicIgnoreUrl(null);
        Assertions.assertEquals(DynamicIgnoreUrl.DEFAULT_SKIP_URL.size(),
            url.getAllIgnoreUrlList().size());
        Assertions.assertTrue(url.getAllIgnoreUrlMap().containsKey(DynamicIgnoreUrl.GLOBAL_KEY));
    }

    @DisplayName("refresh 线程安全重建: 旧自定义项被清除, 新配置生效")
    @Test
    void testRefreshReplaces() {
        Map<String, Set<String>> first = new LinkedHashMap<>();
        first.put("global", new LinkedHashSet<>(Set.of("/old/**")));
        DynamicIgnoreUrl url = new DynamicIgnoreUrl(first);
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/old/**"));

        Map<String, Set<String>> second = new LinkedHashMap<>();
        second.put("global", new LinkedHashSet<>(Set.of("/new/**")));
        url.refresh(second);

        Assertions.assertFalse(url.getAllIgnoreUrlList().contains("/old/**"), "刷新后旧自定义项应清除");
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/new/**"));
        Assertions.assertTrue(url.getAllIgnoreUrlList().contains("/check"), "内置端点不受刷新影响");
    }
}
