package dev.dong4j.zeka.starter.openapi.autoconfigure.knife4j;

import com.baomidou.mybatisplus.core.metadata.IPage;
import dev.dong4j.zeka.kernel.common.api.Result;
import dev.dong4j.zeka.kernel.common.mybatis.support.Page;
import dev.dong4j.zeka.kernel.web.jackson.MappingApiJackson2HttpMessageConverter;
import dev.dong4j.zeka.starter.rest.advice.ResponseWrapperAdvice;
import dev.dong4j.zeka.starter.rest.annotation.OriginalResponse;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.converter.ResolvedSchema;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.lang.reflect.Type;
import java.util.LinkedHashSet;
import java.util.List;
import org.springdoc.core.models.MethodAttributes;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.service.GenericResponseService;
import org.springdoc.core.service.OperationService;
import org.springdoc.core.utils.PropertyResolverUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;

/**
 * 将自动推断的分页成功响应描述为 Result.data 中的具体分页对象。
 * 保留 Springdoc 收集的状态码、参数、示例和非 JSON 表示；组件引用属于当前生成的文档。
 * @author zeka.stack.team
 */
final class ZekaPageResponseService extends GenericResponseService {
    /** 决定当前文档使用的 Schema 方言。 */
    private final SpringDocConfigProperties config;
    /** 惰性读取实际的 Advice，兼容仅安装 OpenAPI 的应用。 */
    private final ObjectProvider<ResponseWrapperAdvice> wrappers;

    ZekaPageResponseService(OperationService operations, SpringDocConfigProperties config, PropertyResolverUtils resolver,
                            ObjectProvider<ResponseWrapperAdvice> wrappers) {
        super(operations, config, resolver);
        this.config = config;
        this.wrappers = wrappers;
    }

    @Override
    public ApiResponses build(Components components, HandlerMethod handler, Operation operation, MethodAttributes attributes) {
        ApiResponse declared = operation.getResponses() == null ? null : operation.getResponses().get("200");
        boolean explicitSchema = declared != null && (declared.getContent() != null || declared.get$ref() != null);
        ApiResponses responses = super.build(components, handler, operation, attributes);
        MethodParameter method = handler.getReturnType();
        Class<?> raw = method.getParameterType();
        if ((raw != IPage.class && raw != Page.class) || handler.hasMethodAnnotation(OriginalResponse.class)
            || explicitSchema || !attributes.isNoApiResponseDoc() || attributes.isMethodOverloaded()
            || wrappers.stream().noneMatch(advice -> advice.supports(method, MappingApiJackson2HttpMessageConverter.class))) {
            return responses;
        }
        ApiResponse success = responses.get("200");
        if (success != null && success.getContent() != null) {
            success.getContent().forEach((mime, content) -> {
                if (content.getSchema() != null && (MediaType.ALL_VALUE.equals(mime)
                    || MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(mime)))) {
                    ResolvableType row = ResolvableType.forMethodParameter(method).as(IPage.class).getGeneric(0);
                    Type page = ResolvableType.forClassWithGenerics(Page.class, row).getType();
                    Schema<?> data = inlineModel(page, components, attributes);
                    Schema<?> limit = data.getProperties().get("maxLimit");
                    if (limit != null) {
                        // 框架的可选分页上限在 JSON 中显式输出 null。
                        if (config.isOpenapi31()) {
                            limit.setTypes(new LinkedHashSet<>(List.of("integer", "null")));
                        } else {
                            limit.setNullable(true);
                        }
                    }
                    Schema<?> envelope = inlineModel(Result.class, components, attributes);
                    envelope.addProperty(Result.DATA, data);
                    content.setSchema(envelope);
                }
            });
        }
        return responses;
    }

    /**
     * 分页类有固定 Schema 名，内联本方法的泛型实例，避免不同 DTO 的 records 相互覆盖。
     * @param type 当前方法的模型类型
     * @param components 当前文档中的引用模型
     * @param attributes Springdoc 解析的视图信息
     * @return 可直接挂在响应上的模型
     */
    private Schema<?> inlineModel(Type type, Components components, MethodAttributes attributes) {
        ResolvedSchema model = ModelConverters.getInstance(config.isOpenapi31()).resolveAsResolvedSchema(
            new AnnotatedType(type).jsonViewAnnotation(attributes.getJsonViewAnnotation()).resolveAsRef(false));
        model.referencedSchemas.forEach((name, schema) -> {
            if (!name.equals(model.schema.getName()) && (components.getSchemas() == null || !components.getSchemas().containsKey(name))) {
                components.addSchemas(name, schema);
            }
        });
        return model.schema;
    }
}
