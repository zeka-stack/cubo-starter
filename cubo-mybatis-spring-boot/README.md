---
published: 2022.04.11
---

# 数据访问

当前内容对照 3.0.0-SNAPSHOT 源码维护。业务优先采用框架的基类与组件，不复制基础设施实现。

## 组件定位

关系数据库 CRUD、分页、字段填充和 MyBatis 增强。

当前入口 `cubo-mybatis-spring-boot-starter` 直接依赖：`cubo-mybatis-spring-boot-autoconfigure`, `cubo-mybatis-spring-boot-core`, `mybatis-plus-spring-boot3-starter`, `druid-spring-boot-3-starter`。底层实现通过 starter 传递引入，不重复手动拼装。


## Starter 选型

- [cubo-mybatis-spring-boot-starter](https://zekastack.dong4j.site/docs/skills/cubo-mybatis-spring-boot-starter/SKILL.md)：独立的依赖、选型和编码约定。

## 推荐业务写法

依赖 MyBatis Plus、Druid 与框架自动配置。DAO 用 `dev.dong4j.zeka.starter.mybatis.base.BaseDao<PO>`，Service 接口用 `BaseService<PO>`，实现用 `BaseServiceImpl<Mapper, PO>`。不要在新业务另建裸 BaseMapper / ServiceImpl 体系。

```java
import dev.dong4j.zeka.starter.mybatis.base.BaseDao;
import org.apache.ibatis.annotations.Mapper;
/** Account 是本业务 PO，复用框架增强 DAO。 */
@Mapper
public interface AccountMapper extends BaseDao<Account> { }
```

PO 依表结构选 BasePO（id）、BaseWithTimePO（id + 时间）、BaseWithLogicPO（id + deleted）、BaseExtendPO（id + 时间 + deleted）。BaseWithTimePO 不含 deleted；不要重复定义继承字段，不给 PO 加 SuperBuilder。Form/DTO/Query 使用 kernel.common.base 基类。

转换用 MapStruct ExtendConverter 的 f2p/p2d；事务放在 Service public 方法，必要时 rollbackFor=Exception.class。普通新增用 insert，业务明确忽略冲突才用 insertIgnore（MySQL 风格）。分页参数和排序白名单由服务端控制，XML 用 #{} 参数绑定。


## 配置与真实默认值

`zeka-stack.mybatis.single-page-limit` 默认 -1（无限制，应按业务设上限），enable-log/sql-format 默认 false，`performmax-time` 默认 1000，max-length 默认 1000。注意真实拼写是 performmax-time，不是 perform-max-time。

`enable-sql-explain-interceptor` 默认 true，全环境启用 `BlockAttackInnerInterceptor`，阻止遗漏 WHERE 的 UPDATE/DELETE。整表维护可显式设置 `zeka-stack.mybatis.enable-sql-explain-interceptor=false`；它仅关闭框架默认 Bean，业务自行注册的拦截器仍会加入执行链。带业务条件的更新、删除不受影响，但条件写错或范围过大仍需业务保证。此保护仅覆盖经过该 MyBatis Plus 拦截链的 SQL，不覆盖原生 JDBC、数据库脚本或 TRUNCATE。

`enable-illegal-sql-interceptor` 仍默认 false，且受非生产 Profile 约束。`enable-sensitive` 是自动配置条件常量，默认启用敏感字段拦截；sensitive-key 通过受控配置提供，不把源码默认值当生产密钥。

### Druid Boot 3 接入与默认策略

BOM 将 `druid-spring-boot-3-starter` 和核心 `druid` 对齐为 1.2.27，自动配置包改为 `com.alibaba.druid.spring.boot3.autoconfigure`，监控 Servlet 使用 Jakarta。直接引用旧 Boot 2 自动配置类的业务代码需要同步迁移。

正式 Launcher 的默认属性启用 Spring 管理的 stat、wall、slf4j 过滤器；Wall 默认拒绝多语句，普通单语句 SQL 可正常执行。业务原生属性 `spring.datasource.druid.filter.wall.config.multi-statement-allow=true` 可显式放行。已有 `spring.datasource.druid.filters` 简写仍保留，业务配置优先于 Launcher 默认值。

监控页面 `spring.datasource.druid.stat-view-servlet.enabled` 默认 false，不再提供固定登录账号或密码；页面关闭时去广告过滤器也不注册。SQL 统计和 WebStatFilter 的采集沿用既有默认，与页面暴露分别控制。显式开启页面后，认证、allow/deny 或网关访问控制由业务配置决定，开启开关本身不保证页面受保护。

```yaml
spring:
  datasource:
    druid:
      filter:
        wall:
          enabled: true
          config:
            multi-statement-allow: false
      stat-view-servlet:
        enabled: false
```

业务 `DataSource`、`WallConfig`、`WallFilter` Bean 优先；自定义数据源不会被框架替换或强行注入 Druid 过滤器。`filter.wall.enabled=false` 关闭默认 WallFilter，但显式 filters 中的 wall 或业务自行注册的 WallFilter 仍由业务控制。不要依赖原来自动暴露的监控页面或固定凭据。


## 自动配置与扩展

PaginationInnerInterceptor（缺少同类型 Bean）、MybatisPlusInterceptor、MybatisSqlInjector、敏感字段加解密拦截器、MetaHandlerChain 与时间填充链。BlockAttack 全环境默认开启，同类型业务 Bean 优先；非法 SQL 拦截器仍需非生产 Profile 和显式开关。

按具体 MissingBean 类型或名称定制，不重复注册多套 MyBatis Plus 拦截器。时间填充通过基类和 TimeMetaObjectHandler；租户字段填充不等于完整租户数据隔离。

`TenantIdMetaObjectHandler` 的 debug 日志只记录填充操作和当前租户 ID，不序列化实体或输出其他字段。插入时仍以当前上下文覆盖 tenantId；无上下文不填充，上下文缺少租户 ID 时使用 -1，更新时不改变归属。


## 验证要求

变更后验证实际应用上下文、接口与依赖版本。文档中的示例不是完整业务授权或运行可靠性保证；配置存在不代表所有环境均装配相同能力。框架工程规范维护在根目录 arch.md，可通过 zeka arch / zeka demo 离线查询。

## 深入阅读

- [detail-jdbc-driver-check](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-jdbc-driver-check.html)
- [detail-metadata-auto-fill](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-metadata-auto-fill.html)
- [detail-mybatis-plugin-jdk17-classcast-and-jpms-fix](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-mybatis-plugin-jdk17-classcast-and-jpms-fix.html)
- [detail-performance-monitoring](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-performance-monitoring.html)
- [detail-sensitive-field-encryption](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-sensitive-field-encryption.html)
- [detail-spring-boot3-compatibility](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-spring-boot3-compatibility.html)
- [detail-sql-interceptors](https://zekastack.dong4j.site/docs/cubo-starter/cubo-mybatis-spring-boot/detail-sql-interceptors.html)
