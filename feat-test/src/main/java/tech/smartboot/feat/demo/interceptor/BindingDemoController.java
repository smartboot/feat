package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.interceptor.Interceptors;

/**
 * 注解绑定拦截示例:
 * <ul>
 *     <li>{@code /binding/timed}:仅声明 {@code @Timed},链为 TimingInterceptor;</li>
 *     <li>{@code /binding/composed}:{@code @Timed} 与 {@code @Interceptors} 组合,
 *     链为 TimingInterceptor(绑定,外层) -> Interceptor1(声明,内层);同时调用普通 Bean
 *     {@link BindingDemoBean#work()} 验证普通 Bean 的注解绑定拦截。</li>
 * </ul>
 */
@Controller("binding")
public class BindingDemoController {

    @Autowired
    private BindingDemoBean bindingDemoBean;

    @Timed
    @RequestMapping("/timed")
    public String timed() {
        return "timed";
    }

    @Timed
    @Interceptors(Interceptor1.class)
    @RequestMapping("/composed")
    public String composed() {
        return "composed:" + bindingDemoBean.work();
    }
}
