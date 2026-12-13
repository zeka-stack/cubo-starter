package dev.dong4j.zeka.starter.security.enums;

import dev.dong4j.zeka.kernel.common.assertion.LowestExceptionAssert;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 安全组件错误码(48xx).
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @since 1.0.0
 */
@Getter
@AllArgsConstructor
public enum SecurityCodes implements LowestExceptionAssert {
    /** 放行名单配置错误 */
    IGNORE_URL_ERROR(4800, "安全放行名单配置错误");

    /** 业务错误码 */
    private final Integer code;

    /** 错误描述 */
    private final String message;
}
