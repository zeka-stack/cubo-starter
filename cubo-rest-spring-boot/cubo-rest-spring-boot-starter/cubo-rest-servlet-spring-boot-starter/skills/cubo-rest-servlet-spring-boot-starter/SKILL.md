---
name: cubo-rest-servlet-spring-boot-starter
description: 使用 Zeka Stack 统一 Web 接口 编写业务功能、选择 starter、配置和排查装配时使用。
license: MIT
---

# cubo-rest-servlet-spring-boot-starter

## 适用场景与组件定位

按应用类型选择 Servlet 或 Reactive，提供 REST 配置与异常处理。

当前入口 `cubo-rest-servlet-spring-boot-starter` 直接依赖：`cubo-rest-servlet`, `spring-boot-starter-web`, `spring-boot-starter-undertow`, `log4j-web`。底层实现通过 starter 传递引入，不重复手动拼装。

## 依赖方式

```xml
<dependency>
    <groupId>dev.dong4j</groupId>
    <artifactId>cubo-rest-servlet-spring-boot-starter</artifactId>
</dependency>
```

## 选型

| 入口 | 适用场景 |
| --- | --- |
| `cubo-rest-servlet-spring-boot-starter` | Servlet Web 服务 |
| `cubo-rest-reactive-spring-boot-starter` | WebFlux 服务，不混用 Servlet API |

## 使用方式与最佳实践

Servlet 业务 Controller 使用 `@RestControllerWrapper("/accounts")`，继承 `ServletController`，构造注入 Service，返回 DTO、集合、IPage 或 void，由 Advice 包装成 `Result<T>`。已有显式 `R.succeed()` 写法保持一致。失败使用 `BaseCodes.PARAM_VERIFY_ERROR` 等真实错误码，业务枚举实现 LowestExceptionAssert；不得引用不存在的 ResultCodeEnum。

自动包装要求包名符合 RestUtils 判定：默认包含 `dev.dong4j.zeka`，自定义根包通过 JVM `-DPARENT_PACKAGE_NAME=...` 并验证接口。原始文件下载用 `@OriginalResponse`。

Query/Form/DTO 继承 BaseQuery/BaseForm/BaseDTO；使用 Jakarta Validation 和 OpenAPI 注解，Controller 不直连 Mapper。

## 通用编码约束

使用构造器注入，统一错误码 `BaseCodes` / `LowestExceptionAssert`，不新建重复响应或工具类。新增类与关键方法说明业务约束，先查询真实方法签名再调用。配置以属性类和自动装配条件为准；只有带 `@ConditionalOnMissingBean` 的具体 Bean 才能按其条件覆盖，不能通过返回 null 禁用。

依赖版本由业务项目的 `cubo-boot-dependencies` BOM 管理，当前内容对应 3.0.0-SNAPSHOT；不同版本先核对 API。

## 配置规则

`zeka-stack.rest.enabled` 控制相应自动配置；read-timeout / write-timeout 默认 5000ms，connect-timeout 默认 3000ms；json.date-format 默认 yyyy-MM-dd HH:mm:ss，json.time-zone 来自 DEFAULT_TIME_ZONE（GMT+8），default-property-inclusion 为 non_null。

Servlet 的 `zeka-stack.rest.xss.enable-xss-filter` 默认 true；enable-global-cache-filter、enable-exception-filter 默认 true；enable-global-parameter-filter 默认 false。这些 Servlet 配置不应当作 WebFlux 的同等能力。

### Servlet CORS

框架 CORS 全环境默认关闭。需要由应用处理跨域时，显式设置 `zeka-stack.web.cors.enabled=true` 和 `allowed-origins`；`allow-credentials` 默认 false。来源按 scheme、host、port 精确匹配，不支持域名模式。

```yaml
zeka-stack:
  web:
    cors:
      enabled: true
      allowed-origins:
        - https://console.example.com
      allow-credentials: false
```

开启却未提供有效来源会阻止启动。携带凭据必须显式设置 `allow-credentials=true`，且来源不能包含 `*`；公开无凭据接口可显式选择 `allowed-origins: ["*"]`。原有任意请求头、方法与 18000 秒预检缓存策略保留，合法 OPTIONS 预检不执行后续业务。

业务自定义 `CorsFilter` 或 `FilterRegistrationBean<CorsFilter>` 优先，不额外注册框架过滤器，也不校验未使用的框架来源属性。若跨域已由网关或 Spring Security 处理，可保持此开关关闭。CORS 仅控制浏览器跨域读取，业务鉴权仍由应用负责。这是 Servlet 的配置，不为 WebFlux 注册 Servlet Filter；原先依赖开发环境自动跨域的应用需要补充显式配置。

## 自动装配与自定义

错误详情由 `zeka-stack.web.error.include-details` 控制，默认 false。只有显式 local/dev 加显式 true 才提供开发诊断；生产、测试、预演、默认和未知环境不能开启。环境识别支持 `prod,mysql` 及 `production`，冲突部署环境报错，原始 profiles 保留。内置异常响应不整包回显请求头或参数，业务错误码及原有 traceId 契约保留。手动构造 ErrorAttributes 时使用 `ConfigKit.isErrorDetailsEnabled(environment)` 计算诊断布尔值。

ServletGlobalExceptionAutoConfiguration 在 Servlet 类路径和 Web 类型满足时装配 ErrorAttributes、错误 Controller / Handler；对应 Bean 有缺失条件。RestTemplate 的默认 Bean 有 MissingBean 条件；HTTP 工厂和其他辅助 Bean 不都可直接替换。

Reactive 使用 WebfluxGlobalExceptionAutoConfiguration / WebFluxAutoConfiguration，装配对应 ErrorAttributes 与 ErrorWebExceptionHandler；不得注册 Servlet Advice / Filter 代替。

## 不要这样做

不虚构配置键、注解属性、方法和 Bean 覆盖条件；不把选型对照中的另一种技术栈当成本 starter 的能力；不通过新建基础设施绕过框架已有封装。返回的成功与异常结构必须与业务项目协议一致。修改后通过实际应用上下文或接口测试确认行为，静态扫描不能证明运行时装配成功。
