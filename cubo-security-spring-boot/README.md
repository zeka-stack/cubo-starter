---
published: 2026.10.25
---

# 安全基线组件

提供统一放行名单与 HTTP 安全基线（Spring Security 6 过滤链）。定位是"哪些路径免登录 + 标准 Web 安全配置"的集中治理，与 `domi-auth-spring-boot-starter`（认证校验）配合使用：本组件不校验令牌。

业务服务不要自建放行名单 `Set<String>` 或自行注册 `SecurityFilterChain`；直接配置 `zeka-stack.security.ignore-url`，认证 SDK 会读取本组件的 `DynamicIgnoreUrl` 合并排除路径，保证两条链放行口径一致。

## 依赖

```xml
<dependency>
    <groupId>dev.dong4j</groupId>
    <artifactId>cubo-security-spring-boot-starter</artifactId>
</dependency>
```

版本由 `cubo-boot-dependencies` BOM 管理。只想使用放行名单数据（不启用 Security 过滤链）时，排除 `spring-security-web` / `spring-security-config` 两个传递依赖，过滤链装配因 `@ConditionalOnClass` 自动失效。

## 配置

```yaml
zeka-stack:
  security:
    enabled: true
    ignore-url:
      global:
        - /api/public/**
      dashboard:
        - /api/dashboard/bulletin/**
```

`global` 键为全局放行（Ant 风格），其余键为自定义分组（如按服务名），供网关等场景按 `DynamicIgnoreUrl#getAllIgnoreUrlMap()` 分组消费；过滤链使用全量并集 `getAllIgnoreUrlList()`。内置放行端点（`/check`、`/doc.html`、`/webjars/**`、`/v3/api-docs/**`、`/swagger-ui/**`、`/actuator/**` 等）不可配置移除。

## 在业务中复用

```java
import dev.dong4j.zeka.starter.security.support.DynamicIgnoreUrl;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;

/** 放行名单的只读消费示例。 */
@Service
@AllArgsConstructor
public class SecurityUrlConsumer {
    private final DynamicIgnoreUrl dynamicIgnoreUrl;

    /** 判断路径是否放行(名单为 Ant 风格, 精确匹配需自行处理通配)。 */
    public boolean isGlobalSkip(String path) {
        return dynamicIgnoreUrl.getAllIgnoreUrlList().contains(path);
    }
}
```

覆盖 `DynamicIgnoreUrl` Bean（默认注册带 `@ConditionalOnMissingBean`）可实现配置中心热更新：监听到配置变更后调用 `refresh(Map<String, Set<String>>)` 即线程安全重建名单。

## 与 fkh-security-spring-boot 的差异

本组件是 fkh 同名组件的演进，关键取舍：

- 去掉 Nacos 强依赖与三个 Refresh 事件处理器：zeka 一期无注册/配置中心环境，热更新收敛为 `DynamicIgnoreUrl#refresh` 扩展点，Nacos 实现待 eiko-nacos 落地后以覆盖 Bean 方式接入。
- 去掉自维护的 Ant/Regex 匹配器 fork：Spring Security 6 原生支持 Ant 风格 `requestMatchers`。
- 去掉独立 `SecurityException` 体系：错误码 `SecurityCodes` 直接实现 zeka 统一的 `LowestExceptionAssert`。
- `signing-key` 不在本组件配置：验签密钥归属认证组件（`zeka-stack.auth.signing-key`）。
- `WebSecurityConfigurerAdapter`（已废弃）重写为 Security 6 `SecurityFilterChain` lambda DSL，默认透传模式（放行名单 + OPTIONS 放行 + 其余 permitAll），认证由 domi-auth 的 MVC 拦截器执行，避免无认证机制时请求被过滤链误杀。

组件使用说明与排查指引见 starter 内 `skills/cubo-security-spring-boot-starter/SKILL.md`。
