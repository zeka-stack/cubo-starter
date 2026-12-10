package dev.dong4j.zeka.starter.mcp;

import dev.dong4j.zeka.kernel.auth.CurrentUser;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

/**
 * 消费方在这里复用业务查询权限；身份来自当前 HTTP 请求的 CurrentUserService。
 * @author zeka.stack.team
 */
@FunctionalInterface
public interface McpToolAccessPolicy {
    /**
     * 在执行已登记工具之前检查当前用户和请求参数。
     * @param user 当前请求的已认证用户
     * @param call 工具名称和调用参数
     * @return 当前用户是否可执行这次查询
     */
    boolean mayCall(CurrentUser user, CallToolRequest call);
}
