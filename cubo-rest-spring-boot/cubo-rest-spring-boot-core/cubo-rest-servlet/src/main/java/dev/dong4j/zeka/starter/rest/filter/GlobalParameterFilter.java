package dev.dong4j.zeka.starter.rest.filter;

import org.jetbrains.annotations.NotNull;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import dev.dong4j.zeka.kernel.auth.CurrentUser;
import dev.dong4j.zeka.kernel.common.exception.LowestException;
import dev.dong4j.zeka.kernel.web.support.CacheRequestEnhanceWrapper;
import dev.dong4j.zeka.starter.rest.support.CurrentUserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 全局身份参数注入过滤器，身份由应用配置的 CurrentUserService 验证。
 * <p>只有显式启用时才注册，保留参数不可由客户端覆盖。
 *
 * @author dong4j
 * @since 2.0.0
 */
public class GlobalParameterFilter extends OncePerRequestFilter {
    /** 与认证拦截器共用身份解析策略。 */
    private final CurrentUserService currentUserService;

    /** 无配置时不授予身份，保留手动创建过滤器的兼容入口。 */
    public GlobalParameterFilter() {
        this(new CurrentUserService() { });
    }

    /**
     * 使用业务提供或内置的可信身份服务。
     *
     * @param currentUserService 可信身份服务
     */
    public GlobalParameterFilter(CurrentUserService currentUserService) {
        this.currentUserService = Objects.requireNonNull(currentUserService);
    }

    /** 每个请求只解析一次身份，所有参数访问方式使用同一结果。 */
    @Override
    public void doFilterInternal(@NotNull HttpServletRequest request,
                                 @NotNull HttpServletResponse response,
                                 @NotNull FilterChain filterChain) throws ServletException, IOException {
        CurrentUser user = this.currentUserService.getCurrentUser(request);
        ContentCachingRequestWrapper cached = request instanceof CacheRequestEnhanceWrapper wrapper
            ? wrapper.getCachingRequestWrapper() : new ContentCachingRequestWrapper(request);
        filterChain.doFilter(new TokenRequestWrapper(cached, user), response);
    }

    /** 包装请求，防止通过 parameterMap 或单值读取绕过身份参数覆盖。 */
    private static class TokenRequestWrapper extends CacheRequestEnhanceWrapper {
        /** 当前用户参数名。 */
        private static final String CURRENT_USER_ID = "currentUserId";
        /** 当前租户参数名。 */
        private static final String CURRENT_TENANT_ID = "currentTenantId";
        /** 当前请求的可信身份。 */
        private final CurrentUser user;

        /**
         * 保存已验证身份，禁止从包装器内再次解码原始令牌。
         *
         * @param request 已缓存的请求
         * @param user 可信身份，可为空
         */
        TokenRequestWrapper(ContentCachingRequestWrapper request, CurrentUser user) {
            super(request);
            this.user = user;
        }

        /** 返回统一参数视图中的名称，不重复添加客户端已传入的保留名称。 */
        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.enumeration(this.getParameterMap().keySet());
        }

        /** 单值读取也必须走身份验证结果。 */
        @Override
        public String getParameter(String name) {
            String[] values = this.getParameterValues(name);
            return values == null || values.length == 0 ? null : values[0];
        }

        /** 无可信身份时拒绝读取保留字段，普通参数照常传递。 */
        @Override
        public String[] getParameterValues(String name) {
            if (CURRENT_USER_ID.equals(name) || CURRENT_TENANT_ID.equals(name)) {
                if (this.user == null) {
                    throw new LowestException("B.A-40001", "请求未授权");
                }
                Long value = CURRENT_USER_ID.equals(name) ? this.user.getId() : this.user.getTenantId();
                return value == null ? null : new String[] {String.valueOf(value)};
            }
            return super.getParameterValues(name);
        }

        /** 所有 Servlet 参数入口保持一致，匿名请求不接受客户端伪造的身份参数。 */
        @Override
        public Map<String, String[]> getParameterMap() {
            Map<String, String[]> parameters = new LinkedHashMap<>(super.getParameterMap());
            parameters.remove(CURRENT_USER_ID);
            parameters.remove(CURRENT_TENANT_ID);
            if (this.user != null) {
                if (this.user.getId() != null) {
                    parameters.put(CURRENT_USER_ID, this.getParameterValues(CURRENT_USER_ID));
                }
                if (this.user.getTenantId() != null) {
                    parameters.put(CURRENT_TENANT_ID, this.getParameterValues(CURRENT_TENANT_ID));
                }
            } else if (super.getParameterMap().containsKey(CURRENT_USER_ID)
                || super.getParameterMap().containsKey(CURRENT_TENANT_ID)) {
                throw new LowestException("B.A-40001", "请求未授权");
            }
            return Collections.unmodifiableMap(parameters);
        }
    }
}
