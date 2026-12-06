package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.interceptor.InterceptorBinding;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 触发 {@link TimingInterceptor} 的注解:声明在 Bean 的类或方法上,对应方法自动进入计时拦截链,
 * 无需通过 {@code @Interceptors} 点名拦截器实现类。
 */
@InterceptorBinding(TimingInterceptor.class)
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Timed {
}
