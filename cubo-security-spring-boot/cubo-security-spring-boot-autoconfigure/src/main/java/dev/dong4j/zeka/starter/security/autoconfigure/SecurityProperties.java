package dev.dong4j.zeka.starter.security.autoconfigure;

import dev.dong4j.zeka.kernel.autoconfigure.ZekaProperties;
import dev.dong4j.zeka.kernel.common.constant.ConfigKey;
import dev.dong4j.zeka.starter.security.support.DynamicIgnoreUrl;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 安全组件配置.
 *
 * <p>ignore-url 的 global 键为全局放行; 其余键为自定义分组(如按服务名),
 * 分组视图供网关等场景按需消费, 本组件过滤链使用全量并集.</p>
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
@Setter
@Getter
@ConfigurationProperties(prefix = SecurityProperties.PREFIX)
public class SecurityProperties extends ZekaProperties {

    /** 配置前缀 */
    public static final String PREFIX = ConfigKey.PREFIX + "security";

    /** 分组放行名单(global 键为全局, 与内置 Zeka 端点合并) */
    private Map<String, Set<String>> ignoreUrl = new LinkedHashMap<>();

    /**
     * 便捷方法: 追加全局放行路径.
     *
     * @param paths 路径(Ant 风格)
     * @return this
     */
    public SecurityProperties addGlobal(String... paths) {
        this.ignoreUrl.computeIfAbsent(DynamicIgnoreUrl.GLOBAL_KEY, k -> new LinkedHashSet<>())
            .addAll(java.util.Arrays.asList(paths));
        return this;
    }
}
