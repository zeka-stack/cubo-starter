---
published: 2022.04.04
---

# REST API

当前内容对照 3.0.0-SNAPSHOT 源码维护。业务优先采用框架的基类与组件，不复制基础设施实现。

## 组件定位

按应用类型选择 Servlet 或 Reactive，提供 REST 配置与异常处理。

当前入口 `cubo-rest-servlet-spring-boot-starter` 直接依赖：`cubo-rest-servlet`, `spring-boot-starter-web`, `spring-boot-starter-undertow`, `log4j-web`。底层实现通过 starter 传递引入，不重复手动拼装。


## Starter 选型

- [cubo-rest-reactive-spring-boot-starter](https://zekastack.dong4j.site/docs/skills/cubo-rest-reactive-spring-boot-starter/SKILL.md)：独立的依赖、选型和编码约定。
- [cubo-rest-servlet-spring-boot-starter](https://zekastack.dong4j.site/docs/skills/cubo-rest-servlet-spring-boot-starter/SKILL.md)：独立的依赖、选型和编码约定。

Servlet 与 Reactive 分别选对应 starter；下述业务写法为 Servlet，WebFlux 不使用 ServletController / Advice / Filter。

## 推荐业务写法

Servlet 业务 Controller 使用 `@RestControllerWrapper("/accounts")`，继承 `ServletController`，构造注入 Service，返回 DTO、集合、IPage 或 void，由 Advice 包装成 `Result<T>`。已有显式 `R.succeed()` 写法保持一致。失败使用 `BaseCodes.PARAM_VERIFY_ERROR` 等真实错误码，业务枚举实现 LowestExceptionAssert；不得引用不存在的 ResultCodeEnum。

自动包装要求包名符合 RestUtils 判定：默认包含 `dev.dong4j.zeka`，自定义根包通过 JVM `-DPARENT_PACKAGE_NAME=...` 并验证接口。原始文件下载用 `@OriginalResponse`。

Query/Form/DTO 继承 BaseQuery/BaseForm/BaseDTO；使用 Jakarta Validation 和 OpenAPI 注解，Controller 不直连 Mapper。


## 配置与真实默认值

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

### Servlet 请求体缓存上限

`zeka-stack.web.enable-global-cache-filter` 默认 true，`zeka-stack.web.max-cached-body-size` 默认 `1MB`（1 MiB，1,048,576 字节）。需要缓存的请求体超限时直接返回 HTTP 413，不执行后续业务；没有 Content-Length 或声明长度偏小时也检查实际读取量，最多读取上限加一个探测字节。

```yaml
zeka-stack:
  web:
    max-cached-body-size: 1MB
    ignore-cache-request-url: /large-import/**
```

容量必须为 1 到 2,147,483,646 字节，可使用 `B`、`KB`、`MB` 单位；无效配置会阻止启动。大 JSON 接口应调整容量或使用现有 Ant 路径排除配置。

multipart 和 `application/x-www-form-urlencoded` 请求不预读正文，交由 Servlet 容器解析；文件上传限制仍由容器的 multipart 配置控制。缓存关闭或路径排除后，参数注入和 XSS 过滤器不会重新创建正文缓存。XSS 的 JSON 正文清洗只作用于已缓存请求，请求头和参数清洗仍生效；身份参数始终来自可信身份服务。

缓存请求支持重复读取，字符串按需解码，不再常驻保存正文的字符串副本。这里限制的是请求体缓存，不改变响应缓存策略。手动创建 `ServletGlobalCacheFilter` 或 `CacheRequestEnhanceWrapper` 的原有构造器也采用 1 MiB 默认上限；使用自定义配置时可调用带字节数参数的构造器。

直接扩展包装器的调用方需注意：`CacheRequestEnhanceWrapper` 的正文字符串通过 `getBodyString()` 获取，不再保留 protected `bodyString` 字段；`XssHttpServletRequestWrapper` 改为普通 `HttpServletRequestWrapper` 装饰器，不再继承缓存包装器。


### Servlet 错误分发

Boot 3 的错误属性使用 Jakarta Servlet 标准键。标准容器错误保留原始 HTTP 404/405/500 状态，支持 `server.error.path` 自定义路径；`Accept: text/html` 仍按组件约定返回 JSON。缺少错误属性时回退到 500 和当前请求 URI，不依赖可选的全局异常处理器存在。

生产环境继续返回通用错误信息。显式开发诊断启用后，Servlet 错误消息是否输出仍受 `server.error.include-message` 控制；过滤器主动转发的框架异常继续交给原有 MVC advice 处理。

### 错误诊断开关

`zeka-stack.web.error.include-details` 默认 false，Servlet 与 Reactive 共用该策略。只有显式激活 `local` 或 `dev` 且开关为 true 时返回开发诊断；生产、测试、预演、默认或未知环境即使设为 true 也不会开启。支持 `prod,mysql` 等环境加功能 profiles，以及 `production` 别名；多个不同部署环境同时激活时报错，原始 Spring profiles 保留。

```yaml
spring:
  profiles:
    active: dev
zeka-stack:
  web:
    error:
      include-details: true
```

内置异常响应不再整包回显请求头和参数，Reactive 错误消息中的路径也不包含查询串。业务错误码、公开业务消息及原有 traceId 能力保持；Reactive 保留 `S.G-` 错误码前缀和原有 HTTP 200 响应约定。关闭响应详情后，服务端仍记录原始异常用于诊断。

手动构造 ErrorAttributes 时，诊断布尔值应使用 `ConfigKit.isErrorDetailsEnabled(environment)` 计算；自动配置使用所属应用上下文计算，不依赖全局 ConfigKit 初始化顺序。常规 MVC advice 沿用框架 ConfigKit 的初始化生命周期。

这是兼容性变化：原先开发环境自动返回详情的调用方需要显式开启。开发诊断不是自动清洗业务消息或异常正文的机制；业务方仍需控制其主动写入公开错误消息的内容。

## 自动配置与扩展

ServletGlobalExceptionAutoConfiguration 在 Servlet 类路径和 Web 类型满足时装配 ErrorAttributes、错误 Controller / Handler；对应 Bean 有缺失条件。RestTemplate 的默认 Bean 有 MissingBean 条件；HTTP 工厂和其他辅助 Bean 不都可直接替换。

Reactive 使用 WebfluxGlobalExceptionAutoConfiguration / WebFluxAutoConfiguration，装配对应 ErrorAttributes 与 ErrorWebExceptionHandler；不得注册 Servlet Advice / Filter 代替。


## 验证要求

变更后验证实际应用上下文、接口与依赖版本。文档中的示例不是完整业务授权或运行可靠性保证；配置存在不代表所有环境均装配相同能力。框架工程规范维护在根目录 arch.md，可通过 zeka arch / zeka demo 离线查询。

## 深入阅读

- [detail-api-version-control](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-api-version-control.html)
- [detail-design](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-design.html)
- [detail-okhttp-connection-pool-configuration](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-okhttp-connection-pool-configuration.html)
- [detail-parameter-validation](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-parameter-validation.html)
- [detail-spring-boot-3-upgrade](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-spring-boot-3-upgrade.html)
- [detail-unified-exception-handler](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-unified-exception-handler.html)
- [detail-unified-response-wrapper](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-unified-response-wrapper.html)
- [detail-xss-protection](https://zekastack.dong4j.site/docs/cubo-starter/cubo-rest-spring-boot/detail-xss-protection.html)
