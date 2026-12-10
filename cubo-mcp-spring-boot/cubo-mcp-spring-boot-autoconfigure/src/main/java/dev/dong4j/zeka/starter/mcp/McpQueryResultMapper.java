package dev.dong4j.zeka.starter.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.dong4j.zeka.kernel.common.api.R;
import dev.dong4j.zeka.kernel.common.api.Result;
import dev.dong4j.zeka.kernel.web.jackson.DefaultBeanSerializerModifier;

/**
 * 使用业务 ObjectMapper 和 Zeka HTTP 的空值约定生成工具结果，仅处理业务数据。
 * @author zeka.stack.team
 */
public final class McpQueryResultMapper {
    /** 与协议的 JSON-RPC 编解码器独立，保留应用注册的 Jackson 模块。 */
    private final ObjectMapper writer;

    McpQueryResultMapper(ObjectMapper applicationMapper) {
        this.writer = applicationMapper.copy();
        this.writer.setSerializerFactory(writer.getSerializerFactory().withSerializerModifier(new DefaultBeanSerializerModifier()));
    }

    /**
     * 固定业务结果的 JSON 结构，供工具回调传递给 MCP 客户端。
     * @param value 查询服务返回的数据
     * @return 与 Zeka HTTP 业务字段相同的 JSON
     */
    public JsonNode toJson(Object value) {
        // 以实际 Result.data 的声明类型写入，例如分页对象在这里没有根对象的多态类型标记。
        return writer.valueToTree(R.succeed(value)).required(Result.DATA);
    }
}
