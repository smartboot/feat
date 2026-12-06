package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Bean;

/**
 * 普通 Bean 的注解绑定拦截示例:仅声明 {@code @Timed},无任何 {@code @Interceptors}。
 */
@Bean
public class BindingDemoBean {

    @Timed
    public String work() {
        return "work";
    }
}
