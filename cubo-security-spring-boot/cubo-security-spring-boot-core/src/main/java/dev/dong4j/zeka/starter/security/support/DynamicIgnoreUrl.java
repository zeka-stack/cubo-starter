package dev.dong4j.zeka.starter.security.support;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * 统一放行名单持有者(参照 fkh DynamicSecurityUrl 的演进).
 *
 * <p>名单来源两级合并: 内置 Zeka 生态默认端点 + 配置项
 * zeka-stack.security.ignore-url(global 全局 + 按服务名分组).
 * 提供 refresh 事件入口, 后续由 Nacos/配置中心实现热更新(本版本本地静态).
 * 该 Bean 同时供 domi-auth-spring-boot 的认证拦截器合并排除路径,
 * 保证安全链与认证链放行口径一致.</p>
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
@Slf4j
public class DynamicIgnoreUrl {

    /** 全局分组键 */
    public static final String GLOBAL_KEY = "global";

    /** Zeka 生态内置放行端点(监控/文档/错误页) */
    public static final Set<String> DEFAULT_SKIP_URL = Set.of(
        "/check", "/error", "/favicon.ico",
        "/doc.html", "/webjars/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html",
        "/actuator/**", "/umi/plugin/openapi");

    /** 合并后的全局放行名单(只读视图) */
    @Getter
    private final Set<String> allIgnoreUrlList = new CopyOnWriteArraySet<>();

    /** 按分组的放行名单(只读视图) */
    @Getter
    private final Map<String, Set<String>> allIgnoreUrlMap = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 以配置初始化并合并默认名单.
     *
     * @param ignoreUrl 配置的分组放行名单(global 键为全局)
     */
    public DynamicIgnoreUrl(Map<String, Set<String>> ignoreUrl) {
        this.refresh(ignoreUrl);
    }

    /**
     * 刷新名单(配置中心热更新入口, 线程安全).
     *
     * @param ignoreUrl 新的分组放行名单
     */
    public void refresh(Map<String, Set<String>> ignoreUrl) {
        Set<String> global = new LinkedHashSet<>(DEFAULT_SKIP_URL);
        this.allIgnoreUrlMap.clear();
        this.allIgnoreUrlList.clear();

        if (ignoreUrl != null && !ignoreUrl.isEmpty()) {
            Set<String> configuredGlobal = ignoreUrl.getOrDefault(GLOBAL_KEY, Set.of());
            global.addAll(configuredGlobal);
            ignoreUrl.forEach((key, value) -> {
                if (!GLOBAL_KEY.equals(key) && value != null && !value.isEmpty()) {
                    this.allIgnoreUrlMap.put(key, new LinkedHashSet<>(value));
                }
            });
        }
        this.allIgnoreUrlMap.put(GLOBAL_KEY, Collections.unmodifiableSet(global));
        this.allIgnoreUrlList.addAll(global);
        // 合并全部分组(放行取并集; 按服务隔离消费方可自行读取分组视图)
        this.allIgnoreUrlMap.values().forEach(this.allIgnoreUrlList::addAll);
        log.info("安全放行名单已加载: {}", this.allIgnoreUrlList);
    }
}
