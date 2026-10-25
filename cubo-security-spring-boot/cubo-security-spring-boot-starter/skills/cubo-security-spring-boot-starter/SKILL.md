---
name: cubo-security-spring-boot-starter
description: Zeka Stack 安全基线组件: 统一放行名单(内置生态端点 + 分组配置 + 热更新入口)与 Spring Security 6 过滤链(CSRF 关闭/无状态/OPTIONS 放行), 与 domi-auth-spring-boot-starter 配合构成完整接入认证与放行治理。
license: mit
---

# Cubo Security Spring Boot Starter

## 适用场景

- 需要集中管理"哪些路径不需要登录即可访问"(放行名单), 而不是散落在各服务的私有配置。
- 需要统一的 HTTP 安全基线: 关闭 CSRF(JWT 无状态)、无状态会话、OPTIONS 预检放行。
- 与 `domi-auth-spring-boot-starter`(认证拦截)配套使用: 本组件治理放行与基线, 认证组件执行 Token 校验, 两者放行口径共享。

## 依赖方式

```xml
<dependency>
    <groupId>dev.dong4j</groupId>
    <artifactId>cubo-security-spring-boot-starter</artifactId>
</dependency>
```

版本由 `dev.dong4j:cubo-boot-dependencies` BOM 统一管理。不需要 Spring Security 过滤链时(仅用放行名单数据), 排除 `spring-security-web`/`spring-security-config` 两个传递依赖即可。

## 配置

前缀 `zeka-stack.security`, 支持组件开关 `zeka-stack.security.enabled=false` 禁用。

| 配置 | 类型 | 说明 |
| --- | --- | --- |
| `zeka-stack.security.ignore-url.global` | `Set<String>` | 全局放行路径(Ant 风格), 与内置端点合并 |
| `zeka-stack.security.ignore-url.<分组名>` | `Set<String>` | 自定义分组(如按服务名), 供网关等按需消费, 过滤链使用全量并集 |

内置放行端点(不可关闭, 与 Zeka 生态对齐): `/check`、`/error`、`/favicon.ico`、`/doc.html`、`/webjars/**`、`/v3/api-docs/**`、`/swagger-ui/**`、`/swagger-ui.html`、`/actuator/**`。

示例:

```yaml
zeka-stack:
  security:
    ignore-url:
      global:
        - /api/public/**
      dashboard:
        - /api/dashboard/bulletin/**
```

## 行为与扩展点

- `DynamicIgnoreUrl`(Bean): 放行名单持有者, `getAllIgnoreUrlList()` 全量并集, `getAllIgnoreUrlMap()` 分组视图; 提供 `refresh(Map)` 热更新入口。配置中心实现可用同类型 Bean 覆盖默认静态版本(默认注册带 `@ConditionalOnMissingBean`)。
- `SecurityFilterChain`(Bean): 默认透传模式——放行名单与 OPTIONS `permitAll`, 其余 `anyRequest().permitAll()`, 认证由 domi-auth 的 MVC 拦截器执行, 过滤链不重复拦截。业务可注册自己的 `SecurityFilterChain` Bean 覆盖(默认装配带 `@ConditionalOnMissingBean(SecurityFilterChain.class)`)。

## 与其他组件的选型对比

| 需求 | 选择 |
| --- | --- |
| 登录/Token 校验/当前用户 | `domi-auth-spring-boot-starter`(认证 SDK), 本组件不做认证 |
| 放行名单 + HTTP 基线治理 | 本组件 `cubo-security-spring-boot-starter` |
| 方法级 `@TokenRequired` 强制认证 | `cubo-rest-servlet-spring-boot-starter` 已内置, 与本组件无冲突 |

## 常见问题排查

| 现象 | 原因与处理 |
| --- | --- |
| 引入后所有请求 403 | 检查是否自行覆盖了 `SecurityFilterChain` 且未放行业务路径; 默认链是透传模式不会拦截 |
| 放行名单不生效 | 确认路径是 Ant 风格; `global` 键才会进全局合并, 其余键需消费分组视图; 修改配置需重启(热更新需覆盖 `DynamicIgnoreUrl` Bean) |
| 不想引入 Spring Security | 排除 `spring-security-web`/`spring-security-config`, 过滤链自动装配因 `@ConditionalOnClass` 不生效, 放行名单数据仍可用 |

## 已知边界

- 放行名单默认为本地静态配置, 无内置配置中心监听(Nacos 动态下发为规划能力)。
- 过滤链默认透传模式不做认证拦截; 若需在过滤链层强制认证, 请自行覆盖 `SecurityFilterChain`。
