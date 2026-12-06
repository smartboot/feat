package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.interceptor.Interceptors;

/**
 * 抽象父类模板模式验证:拦截逻辑在父类 BaseAuditInterceptor 中声明。
 */
@Controller("audit")
public class AuditController {

    @RequestMapping("/test1")
    @Interceptors(TagAuditInterceptor.class)
    public String test1() {
        return "audit-ok";
    }

    /**
     * 自调用验证:内部调用 this.test1() 是否进入拦截链。
     */
    @RequestMapping("/self")
    @Interceptors(TagAuditInterceptor.class)
    public String self() {
        return this.test1();
    }
}
