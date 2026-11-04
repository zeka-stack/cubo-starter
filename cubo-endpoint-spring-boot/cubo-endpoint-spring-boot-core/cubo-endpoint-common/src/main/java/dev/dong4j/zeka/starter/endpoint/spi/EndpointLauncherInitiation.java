package dev.dong4j.zeka.starter.endpoint.spi;

import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Map;

import dev.dong4j.zeka.kernel.common.constant.ConfigKey;
import dev.dong4j.zeka.kernel.common.start.LauncherInitiation;
import dev.dong4j.zeka.kernel.common.support.ChainMap;

/**
 * Endpoint 模块启动初始化抽象类
 * <p>
 * 该抽象类通过 SPI 机制自动加载 Endpoint 模块的默认配置，
 * 主要负责配置 Spring Boot Actuator 的相关参数，包括：
 * <p>
 * 1. 默认只暴露 health 管理端点
 * 2. 健康检查详细信息仅向已授权调用方显示
 * 3. 设置管理基础 URL 路径
 * 4. 配置 Git 信息显示模式
 * 所有环境使用相同的保守默认值，业务显式配置仍优先。
 * <p>
 * 不同的 Web 技术栈（Servlet/Reactive）通过继承该类来实现具体的配置。
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2020.01.27 11:12
 * @since 1.0.0
 */
public abstract class EndpointLauncherInitiation implements LauncherInitiation {

    /**
     * 设置默认属性配置
     * <p>
     * 为 Endpoint 模块设置 Spring Boot Actuator 的默认配置参数，
     * 包括启用管理端点、配置健康检查等。
     * 不根据 profile 自动扩大暴露范围，访问控制由业务安全配置或网关负责。
     *
     * @param env           配置环境对象
     * @param appName       应用名称
     * @param isLocalLaunch 是否本地启动
     * @return 默认配置属性映射
     * @since 1.0.0
     */
    @Override
    public Map<String, Object> setDefaultProperties(ConfigurableEnvironment env,
                                                    String appName,
                                                    boolean isLocalLaunch) {
        // 创建链式配置映射，初始容量为 4
        ChainMap map = ChainMap.build(4)
            // 额外端点必须由应用显式选择，默认不暴露 env、beans 等内部信息。
            .put(ConfigKey.ManagementConfigKey.EXPOSURE_INCLUDE, "health")
            // 不向匿名健康探测返回内部详情，不在组件内新增鉴权策略。
            .put(ConfigKey.ManagementConfigKey.HEALTH_DETAILS, "when-authorized")
            // 设置管理端点的基础 URL 路径
            .put(ConfigKey.ManagementConfigKey.BASE_URL, "/actuator")
            // 显式暴露 info 后也只提供基础版本信息，完整模式由应用选择。
            .put(ConfigKey.ManagementConfigKey.GIT_MODE, "simple");

        return map;
    }

    /**
     * 获取初始化器的优先级
     * <p>
     * 返回一个相对较高的优先级值，确保 Endpoint 配置
     * 在其他组件初始化之前被加载。
     *
     * @return 优先级值，数值越小优先级越高
     * @since 1.0.0
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 200;
    }

}
