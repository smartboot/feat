package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.interceptor.InvocationContext;
import tech.smartboot.feat.cloud.interceptor.MethodInterceptor;

@Bean
public class Interceptor1 implements MethodInterceptor {

    public Object intercept(InvocationContext chain) throws Exception {
        System.out.println("interceptor1 begin");
        try {
            return chain.proceed();
        } finally {
            System.out.println("interceptor1 end");
        }
    }

}
