---
name: cubo-mcp-server-spring-boot-starter
description: 在 Zeka Servlet 应用中显式发布已授权的业务查询为 MCP 工具时使用。
license: MIT
---

# 发布业务查询

在消费项目的 Zeka BOM 下引入 `dev.dong4j:cubo-mcp-server-spring-boot-starter`。通过 `zeka-stack.mcp.server.enabled=true` 启用无会话 Streamable HTTP 端点 `/mcp`；默认关闭。客户端连接此路径并提供业务系统认可的身份凭据。

在查询方法上使用 Spring AI 的 `@Tool`，把对象显式登记为带有 `@Qualifier("zekaMcpTools")` 的 `ToolCallbackProvider` Bean，例如 `MethodToolCallbackProvider.builder().toolObjects(queryTools).build()`。名称必须唯一。只登记对调用方公开的业务操作。

提供 Servlet 的 `CurrentUserService` 实现或启用 Zeka JWT 验签，再提供 `McpToolAccessPolicy` Bean，按用户、工具名和查询参数检查业务权限。握手、发现和调用均要求有效身份；授权策略在调用目标方法前执行。查询服务仍负责应用的数据范围。自动配置创建 HTTP 传输、同步服务及受认证过滤器保护的 MCP Servlet。服务端运行无需模型密钥。

对于需与 REST 响应逐字段对照的查询，在工具方法中注入并调用 `McpQueryResultMapper.toJson(value)`，以 `Result.data` 的约定序列化业务结果。
