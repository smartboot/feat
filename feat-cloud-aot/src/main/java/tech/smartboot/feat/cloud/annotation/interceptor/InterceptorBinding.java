package tech.smartboot.feat.cloud.annotation.interceptor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import tech.smartboot.feat.cloud.interceptor.MethodInterceptor;

/**
 * 声明注解拦截器绑定:标注在触发注解(自定义注解类型)上,声明本注解与拦截器的对应关系。
 * <p>
 * Bean 的类或方法声明了被绑定的注解时,Feat AOT 在编译期自动将该拦截器加入方法调用链,
 * 业务代码无需通过
 * {@link Interceptors @Interceptors}
 * 点名拦截器实现类。这是声明式横切能力(如 {@code @Transactional} 事务)的绑定基础:
 * 注解表达业务意图,拦截器负责实现,两者解耦。
 * </p>
 *
 * <h2>示例</h2>
 * <pre>{@code
 * // 触发注解:绑定计时拦截器
 * @InterceptorBinding(TimingInterceptor.class)
 * @Documented
 * @Retention(RetentionPolicy.RUNTIME)
 * @Target({ElementType.TYPE, ElementType.METHOD})
 * public @interface Timed {
 * }
 *
 * // 拦截器:普通 @Bean,无需任何绑定声明
 * @Bean
 * public class TimingInterceptor implements MethodInterceptor {
 *     public Object intercept(InvocationContext context) throws Exception {
 *         long start = System.nanoTime();
 *         try {
 *             return context.proceed();
 *         } finally {
 *             System.out.println(context.getMethod() + " cost " + (System.nanoTime() - start) + " ns");
 *         }
 *     }
 * }
 *
 * // 业务类:声明注解即被拦截,不引用拦截器类
 * @Bean
 * public class OrderService {
 *     @Timed
 *     public String createOrder() {
 *         return "created";
 *     }
 * }
 * }</pre>
 *
 * <h2>链合成顺序</h2>
 * <p>
 * 一个方法的最终拦截器链按以下顺序合成(绑定拦截器在同层级先于显式声明执行):
 * </p>
 * <ol>
 *     <li>类上注解绑定的拦截器(按注解声明顺序)</li>
 *     <li>类上 {@code @Interceptors} 声明的拦截器</li>
 *     <li>方法上注解绑定的拦截器(按注解声明顺序)</li>
 *     <li>方法上 {@code @Interceptors} 声明的拦截器</li>
 * </ol>
 * <p>
 * 绑定命中的拦截器如果已因其他来源进入该方法的链,不会重复添加;显式声明之间的重复保持
 * {@code @Interceptors} 原有语义。
 * </p>
 *
 * <h2>使用约束</h2>
 * <ul>
 *     <li>只能标注在注解类型上,且每种触发注解只能声明一个绑定拦截器。</li>
 *     <li>绑定的拦截器必须实现 {@link MethodInterceptor},否则编译期报错;
 *     同时必须通过 {@code @Bean} 或 {@code @Controller} 声明,否则应用启动时拦截器链装配失败。</li>
 *     <li>触发注解须声明在 Bean 类本身(或其方法)上,父类与接口上声明或继承的注解不参与绑定。</li>
 *     <li>触发注解自身的 Retention 可按需选择:注解的使用与绑定声明都在编译期读取,纯标记注解
 *     可用 {@code SOURCE};注解携带属性且拦截器需要在运行时通过反射读取(如事务注解的
 *     rollbackFor、propagation)时须用 {@code RUNTIME}。</li>
 *     <li>本注解使用 {@code RUNTIME} 保留:触发注解位于依赖 jar 中时,其 class 文件内的
 *     绑定声明必须可被业务模块的编译期读取。跨模块使用时,提供触发注解与拦截器的模块先经
 *     Feat AOT 编译,业务模块再编译即可命中绑定。</li>
 * </ul>
 *
 * @see Interceptors
 * @see MethodInterceptor
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.ANNOTATION_TYPE)
public @interface InterceptorBinding {

    /**
     * 绑定的拦截器类型。
     * <p>
     * 触发注解出现在 Bean 的类或方法上时,该拦截器加入对应方法的拦截器链。
     * </p>
     *
     * @return 拦截器类型
     */
    Class<? extends MethodInterceptor> value();
}
