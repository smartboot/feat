package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.interceptor.Interceptors;

/**
 * 顺序验证:order=0 的目标 Bean 引用默认 order 的拦截器。
 * 拦截器 service 被强制排到最前(order=MIN_VALUE),loadBean 解析链时拦截器必须已注册。
 */
@Bean(order = 0)
@Interceptors(Interceptor1.class)
public class OrderZeroBean {

    public String hi() {
        return "hi";
    }
}
