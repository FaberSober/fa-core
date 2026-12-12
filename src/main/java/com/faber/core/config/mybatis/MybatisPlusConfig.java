package com.faber.core.config.mybatis;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.MybatisMapWrapperFactory;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DynamicTableNameInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.faber.core.config.mybatis.base.FaSqlInjector;
import com.faber.core.config.mybatis.handler.MysqlMetaObjectHandler;
import com.faber.core.config.mybatis.interceptor.FaTenantInterceptor;
import com.faber.core.config.mybatis.interceptor.OracleKeywordInnerInterceptor;
import com.faber.core.config.redis.FaRedisCache;
import com.faber.core.config.redis.interceptor.CacheInvalidationInterceptor;
import com.faber.core.constant.FaSetting;
import com.faber.core.context.BaseContextHandler;
import jakarta.annotation.Resource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.mapping.VendorDatabaseIdProvider;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Properties;

/**
 * Mybatis Plus Config
 *
 * @author xu.pengfei
 * @date 2022/11/28 11:41
 */
@Configuration
@MapperScan("com.faber.**.mapper")
public class MybatisPlusConfig {

    @Resource
    FaSetting faSetting;

    @Resource
    FaRedisCache caches;

    @Bean("mybatisSqlSession")
    public SqlSessionFactory sqlSessionFactory(DataSource dataSource, GlobalConfig globalConfig) throws Exception {
        MybatisSqlSessionFactoryBean sqlSessionFactory = new MybatisSqlSessionFactoryBean();
        /* 数据源 */
        sqlSessionFactory.setDataSource(dataSource);
        VendorDatabaseIdProvider databaseIdProvider = new VendorDatabaseIdProvider();
        Properties databaseIds = new Properties();
        databaseIds.setProperty("MySQL", "mysql");
        databaseIds.setProperty("Oracle", "oracle");
        databaseIds.setProperty("DM", "dm8");
        databaseIds.setProperty("PostgreSQL", "postgre");
        databaseIdProvider.setProperties(databaseIds);
        sqlSessionFactory.setDatabaseIdProvider(databaseIdProvider);
        /* xml扫描 */
        // classpath:/mapper/**/*.xml 只会扫描第一个 classpath 根目录
        // 多模块项目，使用classpath*:/mapper/**/*.xml，Spring 会扫描所有依赖 jar 包和模块的 classpath，子模块的 xml 也能加载到。
        sqlSessionFactory.setMapperLocations(
                new PathMatchingResourcePatternResolver().getResources("classpath*:/mapper/**/*.xml"));
        /* 扫描 typeHandler */
        // sqlSessionFactory.setTypeHandlersPackage("com.baomidou.mybatisplus.samples.mysql.type");
        MybatisConfiguration configuration = new MybatisConfiguration();
        Properties logicDeleteVariables = new Properties();
        logicDeleteVariables.setProperty("logicNotDeleted", globalConfig.getDbConfig().getLogicNotDeleteValue());
        logicDeleteVariables.setProperty("logicDeleted", globalConfig.getDbConfig().getLogicDeleteValue());
        configuration.setVariables(logicDeleteVariables);
        configuration.setJdbcTypeForNull(JdbcType.NULL);
        /* 驼峰转下划线 */
        configuration.setMapUnderscoreToCamelCase(true);
        MybatisPlusInterceptor mybatisPlusInterceptor = new MybatisPlusInterceptor();

        // 如果用了分页插件注意先 add TenantLineInnerInterceptor 再 add PaginationInnerInterceptor
        if (faSetting.isTenantEnabled()) {
            mybatisPlusInterceptor.addInnerInterceptor(new FaTenantInterceptor());
        }

        // 动态表名
        DynamicTableNameInnerInterceptor dynamicTableNameInnerInterceptor = new DynamicTableNameInnerInterceptor(
                (sql, tableName) -> {
                    boolean multi = faSetting.getDb() != null && faSetting.getDb().getMultiTables() != null
                            && faSetting.getDb().getMultiTables().contains(tableName.toLowerCase());
                    if (!multi) { // 不是多表名
                        return tableName;
                    }

                    String suffix = BaseContextHandler.getTableSuffix();
                    if (StrUtil.isEmpty(suffix)) {
                        return tableName;
                    }
                    return tableName + "_" + suffix;
                });
        mybatisPlusInterceptor.addInnerInterceptor(dynamicTableNameInnerInterceptor);

        PaginationInnerInterceptor paginationInterceptor = new PaginationInnerInterceptor();
        // paginationInterceptor.setDbType(DbType.POSTGRE_SQL); // 指定数据库
        // paginationInterceptor.setOptimizeJoin(true); // COUNT SQL 优化
        mybatisPlusInterceptor.addInnerInterceptor(paginationInterceptor);
        mybatisPlusInterceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        // 防全表更新与删除插件
        mybatisPlusInterceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        if (getDatabaseProductName(dataSource).contains("oracle")) {
            mybatisPlusInterceptor.addInnerInterceptor(new OracleKeywordInnerInterceptor());
        }

        sqlSessionFactory.setPlugins(mybatisPlusInterceptor, new CacheInvalidationInterceptor(caches));

        /* map 下划线转驼峰 */
        configuration.setObjectWrapperFactory(new MybatisMapWrapperFactory());
        sqlSessionFactory.setConfiguration(configuration);

        /* 自动填充插件 */
        globalConfig.setMetaObjectHandler(new MysqlMetaObjectHandler(faSetting));

        globalConfig.setSqlInjector(new FaSqlInjector());

        sqlSessionFactory.setGlobalConfig(globalConfig);
        return sqlSessionFactory.getObject();
    }

    @Bean
    public GlobalConfig globalConfig(DataSource dataSource) throws SQLException {
        GlobalConfig conf = new GlobalConfig();
        String databaseProductName = getDatabaseProductName(dataSource);
        if (databaseProductName.contains("mysql")) {
            conf.setDbConfig(new GlobalConfig.DbConfig()
                    .setColumnFormat("`%s`").setPropertyFormat("`%s`")
                    .setLogicNotDeleteValue("0").setLogicDeleteValue("1"));
        } else if (databaseProductName.startsWith("dm")) {
            conf.setDbConfig(new GlobalConfig.DbConfig()
                    .setColumnFormat("\"%s\"").setPropertyFormat("\"%s\"")
                    .setLogicNotDeleteValue("0").setLogicDeleteValue("1"));
        } else if (databaseProductName.contains("oracle")) {
            conf.setDbConfig(new GlobalConfig.DbConfig()
                    .setLogicNotDeleteValue("0").setLogicDeleteValue("1"));
        } else if (databaseProductName.contains("postgresql")) {
            conf.setDbConfig(new GlobalConfig.DbConfig()
                    .setLogicNotDeleteValue("false").setLogicDeleteValue("true"));
        }
        return conf;
    }

    private String getDatabaseProductName(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            String databaseProductName = connection.getMetaData().getDatabaseProductName();
            return databaseProductName == null ? "" : databaseProductName.toLowerCase(Locale.ROOT);
        }
    }

}
