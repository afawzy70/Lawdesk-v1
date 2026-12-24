package com.lawdesk.security;

import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wraps the application's data source so an administrator's override reaches the database (LD-076). */
@Configuration
class OverrideDataSourceConfig {

    @Bean
    static BeanPostProcessor overrideAwareDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource && !(bean instanceof OverrideAwareDataSource)
                        && "dataSource".equals(beanName)) {
                    return new OverrideAwareDataSource(dataSource);
                }
                return bean;
            }
        };
    }
}
