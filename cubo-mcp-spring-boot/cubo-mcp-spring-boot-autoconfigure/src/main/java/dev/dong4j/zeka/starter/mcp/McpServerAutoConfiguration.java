package dev.dong4j.zeka.starter.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.starter.rest.support.CurrentUserService;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport;
import jakarta.servlet.Filter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;

/**
 * 无会话 HTTP MCP 入口。只有业务方标记为 zekaMcpTools 的工具集合会对外发布。
 * @author zeka.stack.team
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "zeka-stack.mcp.server.enabled", havingValue = "true")
public class McpServerAutoConfiguration {
    /** 身份只在单次传输上下文内传递，避免依赖执行工具时的线程。 */
    private static final String USER = CurrentUser.class.getName();

    /**
     * 复用业务序列化设置，使同一 DTO 在两个入口的空值保持一致。
     * @param mapper 应用 Jackson 配置
     * @return 业务结果转换器
     */
    @Bean
    McpQueryResultMapper zekaMcpQueryResults(ObjectMapper mapper) {
        return new McpQueryResultMapper(mapper);
    }

    /** 将单次请求中的可信身份交给 SDK 调用上下文。 */
    @Bean
    HttpServletStatelessServerTransport zekaMcpTransport() {
        return HttpServletStatelessServerTransport.builder().jsonMapper(McpJsonMapper.getDefault())
            .messageEndpoint("/mcp")
            .contextExtractor(request -> McpTransportContext.create(Map.of(USER, request.getAttribute(USER))))
            .build();
    }

    /**
     * SDK 负责握手、发现和参数描述，业务策略负责逐次授权。
     * @param transport 无会话传输
     * @param providers 消费方登记的工具
     * @param policy 业务授权策略
     * @return 业务 MCP 服务
     */
    @Bean(destroyMethod = "close")
    McpStatelessSyncServer zekaMcpServer(HttpServletStatelessServerTransport transport,
                                        @Qualifier("zekaMcpTools") List<ToolCallbackProvider> providers,
                                        McpToolAccessPolicy policy) {
        List<SyncToolSpecification> tools = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (ToolCallbackProvider provider : providers) {
            for (ToolCallback callback : provider.getToolCallbacks()) {
                SyncToolSpecification spec = McpToolUtils.toStatelessSyncToolSpecification(callback, null);
                if (!names.add(spec.tool().name())) {
                    throw new IllegalStateException("Duplicate MCP tool: " + spec.tool().name());
                }
                tools.add(new SyncToolSpecification(spec.tool(), (context, call) -> {
                    CurrentUser user = (CurrentUser) context.get(USER);
                    if (user == null || !policy.mayCall(user, call)) {
                        return McpSchema.CallToolResult.builder().isError(true).addTextContent("Forbidden").build();
                    }
                    return spec.callHandler().apply(context, call);
                }));
            }
        }
        return McpServer.sync(transport).serverInfo("zeka-business", "1.0")
            .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build()).tools(tools).build();
    }

    /**
     * 让 SDK 直接处理 JSON-RPC，独立于业务响应包装和空值序列化。
     * @param transport 业务 MCP 传输
     * @return 对应单个服务端路径的 Servlet
     */
    @Bean
    ServletRegistrationBean<HttpServletStatelessServerTransport> zekaMcpServlet(HttpServletStatelessServerTransport transport) {
        return new ServletRegistrationBean<>(transport, "/mcp");
    }

    /**
     * 将身份检查绑定到 MCP Servlet；凭据通过已有业务身份服务解析。
     * @param servlet 当前业务 MCP 入口
     * @param identities 业务身份服务
     * @return 仅针对该 Servlet 的认证过滤器
     */
    @Bean
    FilterRegistrationBean<Filter> zekaMcpAuthentication(ServletRegistrationBean<HttpServletStatelessServerTransport> servlet,
                                                         ObjectProvider<CurrentUserService> identities) {
        Filter filter = (request, response, chain) -> {
            CurrentUser user = identities.getObject().getCurrentUser((HttpServletRequest) request);
            if (user == null) {
                ((HttpServletResponse) response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            request.setAttribute(USER, user);
            chain.doFilter(request, response);
        };
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter, servlet);
        registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
        return registration;
    }
}
