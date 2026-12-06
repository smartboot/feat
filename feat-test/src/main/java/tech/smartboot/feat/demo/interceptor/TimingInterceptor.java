package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.interceptor.InvocationContext;
import tech.smartboot.feat.cloud.interceptor.MethodInterceptor;

/**
 * 注解绑定的计时拦截器:通过 {@link Timed} 上的 {@code @InterceptorBinding} 声明绑定,
 * 业务代码只标注 {@code @Timed} 即被拦截,不感知本类存在。
 */
@Bean
public class TimingInterceptor implements MethodInterceptor {

    @Override
    public Object intercept(InvocationContext context) throws Exception {
        long start = System.nanoTime();
        try {
            return context.proceed();
        } finally {
            System.out.println("timing: " + context.getMethod() + " cost " + (System.nanoTime() - start) + " ns");
        }
    }
}
