package com.extream.demo.config;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.extream.stream.core.StatementCancelInterceptor;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;

/**
 * Physical isolation of OLTP pagination pool vs long-running 10M streaming export pool.
 *
 * <ul>
 *   <li>{@code primaryDataSource}: fast OLTP pool (ob_query_timeout=30s) serving pagination & COUNT.</li>
 *   <li>{@code exportDataSource}: dedicated streaming pool (ob_query_timeout=1h, net_write_timeout=600s,
 *       useCursorFetch=false) with {@link StatementCancelInterceptor} attached for instant abort.</li>
 * </ul>
 */
@Configuration
public class DualDataSourceConfig {

    @Bean
    @ConfigurationProperties(prefix = "app.datasource.primary")
    public HikariConfig primaryHikariConfig() {
        return new HikariConfig();
    }

    @Bean
    @ConfigurationProperties(prefix = "app.datasource.export")
    public HikariConfig exportHikariConfig() {
        return new HikariConfig();
    }

    @Bean("primaryDataSource")
    @Primary
    public DataSource primaryDataSource(@Qualifier("primaryHikariConfig") HikariConfig config) {
        if (config.getPoolName() == null) {
            config.setPoolName("ob-primary-oltp-pool");
        }
        return new HikariDataSource(config);
    }

    @Bean("exportDataSource")
    public DataSource exportDataSource(@Qualifier("exportHikariConfig") HikariConfig config) {
        if (config.getPoolName() == null) {
            config.setPoolName("ob-export-stream-pool");
        }
        return new HikariDataSource(config);
    }

    @Bean("primarySqlSessionFactory")
    @Primary
    public SqlSessionFactory primarySqlSessionFactory(@Qualifier("primaryDataSource") DataSource dataSource) throws Exception {
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(new PathMatchingResourcePatternResolver()
                .getResources("classpath*:mapper/primary/*.xml"));
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(cfg);
        return factory.getObject();
    }

    @Bean("primarySqlSessionTemplate")
    @Primary
    public SqlSessionTemplate primarySqlSessionTemplate(
            @Qualifier("primarySqlSessionFactory") SqlSessionFactory factory) {
        return new SqlSessionTemplate(factory);
    }

    @Bean("exportSqlSessionFactory")
    public SqlSessionFactory exportSqlSessionFactory(
            @Qualifier("exportDataSource") DataSource dataSource,
            StatementCancelInterceptor cancelInterceptor) throws Exception {
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setMapperLocations(new PathMatchingResourcePatternResolver()
                .getResources("classpath*:mapper/export/*.xml"));
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        // Disable local cache retention for streaming exports
        cfg.setCacheEnabled(false);
        factory.setConfiguration(cfg);
        factory.setPlugins(cancelInterceptor);
        return factory.getObject();
    }

    @Bean("exportSqlSessionTemplate")
    public SqlSessionTemplate exportSqlSessionTemplate(
            @Qualifier("exportSqlSessionFactory") SqlSessionFactory factory) {
        return new SqlSessionTemplate(factory);
    }

    @Configuration
    @MapperScan(basePackages = "com.extream.demo.mapper.primary", sqlSessionTemplateRef = "primarySqlSessionTemplate")
    static class PrimaryMapperScanConfig {}

    @Configuration
    @MapperScan(basePackages = "com.extream.demo.mapper.export", sqlSessionTemplateRef = "exportSqlSessionTemplate")
    static class ExportMapperScanConfig {}
}
