package dev.dong4j.zeka.starter.mybatis.autoconfigure;

import com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure;
import com.alibaba.druid.spring.boot3.autoconfigure.properties.DruidStatProperties;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.web.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Druid Jakarta 监控回归：通过随机本地 HTTP 端口验证默认关闭、业务认证和访问控制。 */
class DruidMonitoringRegressionTest {
    /** 页面关闭时辅助脚本过滤器也必须关闭，不能留下可独立访问的 Druid 资源。 */
    @Test
    void defaultMonitoringAndHelperResourcesAreUnavailable() throws Exception {
        try (var context = new AnnotationConfigServletWebServerApplicationContext()) {
            configure(context, Map.of());
            context.refresh();
            assertThat(context.containsBean("statViewServletRegistrationBean")).isFalse();
            assertThat(context.containsBean("removeDruidAdFilterRegistrationBean")).isFalse();
            DruidStatProperties.StatViewServlet properties = context.getBean(DruidStatProperties.class).getStatViewServlet();
            assertThat(properties.getLoginUsername()).isNull();
            assertThat(properties.getLoginPassword()).isNull();
            HttpClient client = client();
            assertThat(get(client, context, "/druid/index.html").statusCode()).isEqualTo(404);
            assertThat(get(client, context, "/druid/js/common.js").statusCode()).isEqualTo(404);
        }
    }

    /** 显式开启后使用业务提供的凭据，真实 Servlet 会话认证成功才可访问监控页面。 */
    @Test
    void explicitMonitoringUsesBusinessCredentials() throws Exception {
        try (var context = new AnnotationConfigServletWebServerApplicationContext()) {
            configure(context, Map.of(
                "spring.datasource.druid.stat-view-servlet.enabled", "true",
                "spring.datasource.druid.stat-view-servlet.allow", "127.0.0.1",
                "spring.datasource.druid.stat-view-servlet.login-username", "regression-operator",
                "spring.datasource.druid.stat-view-servlet.login-password", "regression-password"));
            context.refresh();
            HttpClient client = client();
            HttpResponse<String> anonymous = get(client, context, "/druid/index.html");
            assertThat(anonymous.statusCode()).isEqualTo(302);
            assertThat(URI.create(anonymous.headers().firstValue("Location").orElseThrow()).getPath())
                .isEqualTo("/druid/login.html");
            assertThat(login(client, context, "wrong-password").body()).isEqualTo("error");
            assertThat(get(client, context, "/druid/index.html").statusCode()).isEqualTo(302);
            assertThat(login(client, context, "regression-password").body()).isEqualTo("success");
            HttpResponse<String> authenticated = get(client, context, "/druid/index.html");
            assertThat(authenticated.statusCode()).isEqualTo(200);
            assertThat(authenticated.body()).contains("Druid Stat");
            HttpResponse<String> script = get(client, context, "/druid/js/common.js");
            assertThat(script.statusCode()).isEqualTo(200);
            assertThat(script.headers().firstValue("Content-Type").orElse("")).startsWith("application/javascript");
        }
    }

    /** 显式 deny 应由原生 Jakarta Servlet 执行，不能在迁移时只保留属性而丢失访问控制。 */
    @Test
    void businessDenyRuleBlocksMonitoringAccess() throws Exception {
        try (var context = new AnnotationConfigServletWebServerApplicationContext()) {
            configure(context, Map.of("spring.datasource.druid.stat-view-servlet.enabled", "true",
                "spring.datasource.druid.stat-view-servlet.allow", "127.0.0.1",
                "spring.datasource.druid.stat-view-servlet.deny", "127.0.0.1"));
            context.refresh();
            assertThat(get(client(), context, "/druid/index.html").body())
                .contains("Sorry, you are not permitted to view this page.");
        }
    }

    /** 每个上下文有独立内存数据库和随机端口，只执行生产默认值路径，不读取业务配置。 */
    private static void configure(AnnotationConfigServletWebServerApplicationContext context, Map<String, Object> overrides) {
        context.getEnvironment().getPropertySources().addLast(new MapPropertySource(
            "druid-launcher-defaults", DruidConfigurationRegressionTest.launcherDefaults()));
        Map<String, Object> properties = new HashMap<>(Map.of(
            "server.port", "0", "server.address", "127.0.0.1",
            "spring.datasource.url", "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL",
            "spring.datasource.username", "sa", "spring.datasource.password", "",
            "spring.datasource.driver-class-name", "org.h2.Driver"));
        properties.putAll(overrides);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("druid-regression", properties));
        context.register(WebConfiguration.class);
    }

    /** 不自动跟随登录跳转，并用真实 Cookie 保留认证后的容器会话。 */
    private static HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
    }

    /** 普通请求通过容器真实映射进入 Druid Servlet 或 404 默认处理。 */
    private static HttpResponse<String> get(HttpClient client, AnnotationConfigServletWebServerApplicationContext context,
                                            String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(context, path)).timeout(Duration.ofSeconds(5)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }

    /** 仅使用人工测试凭据，不接触环境变量或业务密钥。 */
    private static HttpResponse<String> login(HttpClient client, AnnotationConfigServletWebServerApplicationContext context,
                                              String password) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(context, "/druid/submitLogin")).timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("loginUsername=regression-operator&loginPassword=" + password)).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    /** 从已启动容器读取端口，不占用用户约定端口。 */
    private static URI uri(AnnotationConfigServletWebServerApplicationContext context, String path) {
        return URI.create("http://127.0.0.1:" + context.getWebServer().getPort() + path);
    }

    /** 最小容器加原生 Boot 3 数据源入口，不引入业务扫描、外部数据库或启动监听器。 */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DataSourceAutoConfiguration.class,
        DruidAutoConfiguration.class, DruidDataSourceAutoConfigure.class})
    static class WebConfiguration {
    }
}
