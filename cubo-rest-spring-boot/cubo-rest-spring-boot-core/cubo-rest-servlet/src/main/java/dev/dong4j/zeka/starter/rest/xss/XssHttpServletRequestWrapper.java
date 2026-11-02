package dev.dong4j.zeka.starter.rest.xss;

import com.google.common.collect.Sets;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.Arrays;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import dev.dong4j.zeka.kernel.common.constant.BasicConstant;
import dev.dong4j.zeka.kernel.common.util.Charsets;
import dev.dong4j.zeka.kernel.common.util.StringUtils;
import dev.dong4j.zeka.kernel.common.util.WebUtils;
import dev.dong4j.zeka.kernel.web.support.CacheRequestEnhanceWrapper;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import lombok.extern.slf4j.Slf4j;

/**
 * <p>Description: xss 过滤处理, 在 cache request 的基础上对 xss 进行处理 </p>
 *
 * @author dong4j
 * @version 1.0.0
 * @email "mailto:dong4j@gmail.com"
 * @date 2020.01.11 17:00
 * @since 1.0.0
 */
@Slf4j
public class XssHttpServletRequestWrapper extends HttpServletRequestWrapper {
    /** html过滤 */
    private static final HtmlFilter HTML_FILTER = new HtmlFilter();

    /** SQL_KEY */
    private static final String SQL_KEY = "and|exec|insert|select|delete|update|count|*|%|chr|mid|master|truncate|char|declare|;|or|-|+";
    /** NOT_ALLOWED_KEY_WORDS */
    private static final Set<String> NOT_ALLOWED_KEY_WORDS = Sets.newHashSet();
    /** REPLACED_STRING */
    private static final String REPLACED_STRING = "INVALID";

    static {
        String[] keyStr = SQL_KEY.split("\\|");
        NOT_ALLOWED_KEY_WORDS.addAll(Arrays.asList(keyStr));
    }

    /**
     * Instantiates a new Xss http servlet request wrapper.
     *
     * @param request the request
     * @since 1.0.0
     */
    XssHttpServletRequestWrapper(HttpServletRequest request) {
        super(request);
    }

    /**
     * Gets input stream *
     *
     * @return the input stream
     * @since 1.0.0
     */
    @Override
    @SuppressWarnings("checkstyle:ReturnCount")
    public ServletInputStream getInputStream() throws IOException {

        // 为空,直接返回
        if (null == super.getHeader(HttpHeaders.CONTENT_TYPE)) {
            return super.getInputStream();
        }

        // 非 json 类型,直接返回
        String subtype = MediaType.valueOf(super.getHeader(HttpHeaders.CONTENT_TYPE)).getSubtype();
        if (!BasicConstant.JSON.equals(subtype) && !subtype.endsWith("+json")) {
            return super.getInputStream();
        }

        CacheRequestEnhanceWrapper cached = org.springframework.web.util.WebUtils.getNativeRequest(
            (HttpServletRequest) getRequest(), CacheRequestEnhanceWrapper.class);
        // 未启用缓存或已排除的请求只处理参数/请求头，不重新读取无界正文。
        if (cached == null) {
            return super.getInputStream();
        }
        // 为空,直接返回
        String requestStr = cached.getBodyString();
        if (StringUtils.isBlank(requestStr)) {
            return super.getInputStream();
        }

        requestStr = xssEncode(requestStr);

        return WebUtils.getCacheInputStream(requestStr.getBytes(Charsets.UTF_8));
    }

    /** Reader 与输入流使用同一清洗路径，避免字符读取绕过处理或采用平台编码。 */
    @Override
    public BufferedReader getReader() throws IOException {
        String encoding = getCharacterEncoding();
        return new BufferedReader(new InputStreamReader(getInputStream(), encoding == null ? "UTF-8" : encoding));
    }

    /**
     * Gets header *
     *
     * @param name name
     * @return the header
     * @since 1.0.0
     */
    @Override
    public String getHeader(String name) {
        String value = super.getHeader(xssEncode(name));
        if (StringUtils.isNotBlank(value)) {
            value = xssEncode(value);
        }
        return value;
    }

    /**
     * Gets parameter *
     *
     * @param name name
     * @return the parameter
     * @since 1.0.0
     */
    @Override
    public String getParameter(String name) {
        String value = super.getParameter(xssEncode(name));
        if (StringUtils.isNotBlank(value)) {
            value = xssEncode(value);
        }
        return value;
    }

    /**
     * Get parameter values string [ ]
     *
     * @param name name
     * @return the string [ ]
     * @since 1.0.0
     */
    @Override
    public String[] getParameterValues(String name) {
        String[] parameters = super.getParameterValues(name);
        if (parameters == null || parameters.length == 0) {
            return null;
        }

        String[] sanitized = parameters.clone();
        for (int i = 0; i < sanitized.length; i++) {
            sanitized[i] = xssEncode(sanitized[i]);
        }
        return sanitized;
    }

    /**
     * Gets parameter map *
     *
     * @return the parameter map
     * @since 1.0.0
     */
    @Override
    public Map<String, String[]> getParameterMap() {
        Map<String, String[]> map = new LinkedHashMap<>();
        Map<String, String[]> parameters = super.getParameterMap();
        for (String key : parameters.keySet()) {
            String[] values = parameters.get(key).clone();
            for (int i = 0; i < values.length; i++) {
                values[i] = xssEncode(values[i]);
            }
            map.put(key, values);
        }
        return map;
    }

    /**
     * Xss encode string
     *
     * @param input input
     * @return the string
     * @since 1.0.0
     */
    private static String xssEncode(String input) {
        return HTML_FILTER.filter(cleanSqlKeyWords(input));
    }

    /**
     * sql 注入过滤
     *
     * @param value value
     * @return the string
     * @since 1.0.0
     */
    private static String cleanSqlKeyWords(String value) {
        String paramValue = value;

        for (String keyword : NOT_ALLOWED_KEY_WORDS) {
            boolean lengthMatched = paramValue.length() > keyword.length() + 4;
            boolean containsMatched = paramValue.contains(" " + keyword)
                                      || paramValue.contains(keyword + " ")
                                      || paramValue.contains(" " + keyword + " ");

            if (lengthMatched && containsMatched) {
                paramValue = StringUtils.replace(paramValue, keyword, REPLACED_STRING);
            }
        }
        return paramValue;
    }

}
