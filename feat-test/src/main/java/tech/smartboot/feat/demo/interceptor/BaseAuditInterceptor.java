package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.interceptor.InvocationContext;
import tech.smartboot.feat.cloud.interceptor.MethodInterceptor;

/**
 * 抽象父类模板模式:intercept 声明在父类,子类注册为 Bean。
 */
public abstract class BaseAuditInterceptor implements MethodInterceptor {

    @Override
    public Object intercept(InvocationContext chain) throws Exception {
        System.out.println("audit[" + tag() + "] begin");
        try {
            return chain.proceed();
        } finally {
            System.out.println("audit[" + tag() + "] end");
        }
    }

    protected abstract String tag();
}
