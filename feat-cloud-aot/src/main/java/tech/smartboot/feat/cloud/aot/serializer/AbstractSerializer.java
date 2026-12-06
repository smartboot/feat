/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.cloud.aot.serializer;

import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONPath;
import tech.smartboot.feat.ai.mcp.server.McpServer;
import tech.smartboot.feat.cloud.AbstractCloudService;
import tech.smartboot.feat.cloud.ApplicationContext;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.PostConstruct;
import tech.smartboot.feat.cloud.annotation.PreDestroy;
import tech.smartboot.feat.cloud.annotation.Value;
import tech.smartboot.feat.cloud.annotation.interceptor.InterceptorBinding;
import tech.smartboot.feat.cloud.annotation.interceptor.Interceptors;
import tech.smartboot.feat.cloud.aot.Serializer;
import tech.smartboot.feat.cloud.aot.value.FeatValueSerializer;
import tech.smartboot.feat.cloud.interceptor.InterceptorChain;
import tech.smartboot.feat.cloud.interceptor.InvocationContext;
import tech.smartboot.feat.cloud.interceptor.MethodInterceptor;
import tech.smartboot.feat.core.common.FeatUtils;
import tech.smartboot.feat.core.common.exception.FeatException;
import tech.smartboot.feat.router.Router;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @author 三刀
 * @version v1.0 7/23/25
 */
public abstract class AbstractSerializer implements Serializer {
    protected final String config;
    protected final PrintWriter printWriter;
    protected final Element element;
    private final String packageName;
    private final String className;
    protected ProcessingEnvironment processingEnv;

    /**
     * 拦截器扫描结果,由构造器 {@link #resolveInterceptors()} 填充,在三个生成阶段共享:
     * <ul>
     *     <li>{@link #serializeProperty()}: 声明链表字段;</li>
     *     <li>{@link #serializeLoadBean()}: 生成引用链表字段的匿名子类;</li>
     *     <li>{@link #serializeAutowired()}: 装配链表。</li>
     * </ul>
     * 链表装配必须放在 autowired 阶段:拦截器注册发生在拦截器 Bean 自己的 loadBean 中,
     * 而 {@code ApplicationContext.start()} 保证所有 loadBean 都先于任何 autowired 执行,
     * 因此装配不依赖任何 Bean 的加载顺序。
     */
    /**
     * 被拦截方法 -> 拦截器链字段名,按声明顺序。
     */
    private final Map<ExecutableElement, String> interceptorMapping = new LinkedHashMap<>();
    /**
     * 拦截器链字段名 -> 链中拦截器类列表。
     */
    private final Map<String, List<String>> interceptorGroups = new LinkedHashMap<>();
    /**
     * 当前被拦截方法的合成标识符索引,由 {@link #syntheticName(ExecutableElement)} 推进。
     * {@code Method} 局部变量与匿名子类重写方法的两段循环各自从 0 开始计数,
     * 后一段循环开始前需将本字段归零,保证两段为同一方法生成一致的标识符。
     */
    private int methodIndex = 0;
    /**
     * 注解类型名 -> 绑定拦截器类名的解析缓存(未绑定与不可解析的注解缓存为 null),
     * 由 {@link #resolveInterceptorBinding(String)} 填充。
     */
    private final Map<String, String> bindingCache = new HashMap<>();

    public AbstractSerializer(ProcessingEnvironment processingEnv, String config, Element element, String classSuffix) throws IOException {
        this.config = config;
        this.element = element;
        if (element.getEnclosingElement().getKind() != javax.lang.model.element.ElementKind.PACKAGE) {
            throw new FeatException("Compilation for class " + element.asType() + " is not supported: Feat beans must be top-level classes. Please move the nested class to its own source file.");
        }
        this.packageName = element.getEnclosingElement().asType().toString();
        if (FeatUtils.isBlank(packageName)) {
            throw new FeatException("Compilation for class " + element.getSimpleName() + " with an empty package is not supported. Please declare a valid package (e.g., 'com.example.service') for the class.");
        }
        String classSuffix1 = classSuffix == null ? "" : classSuffix;
        this.className = element.getSimpleName() + "CloudService" + classSuffix1;

        this.processingEnv = processingEnv;

        FileObject preFileObject = processingEnv.getFiler().getResource(StandardLocation.SOURCE_OUTPUT, packageName, className + ".java");
        File f = new File(preFileObject.toUri());
        if (f.exists()) {
            f.delete();
        }

        JavaFileObject javaFileObject = processingEnv.getFiler().createSourceFile(packageName + "." + className);
        Writer writer = javaFileObject.openWriter();
        printWriter = new PrintWriter(writer);

        resolveInterceptors();
    }


    public PrintWriter getPrintWriter() {
        return printWriter;
    }

    public void serializeImport() {
        printWriter.println("import " + AbstractCloudService.class.getName() + ";");
        printWriter.println("import " + ApplicationContext.class.getName() + ";");
        printWriter.println("import " + Router.class.getName() + ";");
        printWriter.println("import " + JSONObject.class.getName() + ";");
        printWriter.println("import " + InterceptorChain.class.getName() + ";");
        printWriter.println("import " + Arrays.class.getName() + ";");
        printWriter.println("import " + List.class.getName() + ";");
        printWriter.println("import " + MethodInterceptor.class.getName() + ";");
        printWriter.println("import " + InvocationContext.class.getName() + ";");
        printWriter.println("import " + Method.class.getName() + ";");
        printWriter.println("import com.alibaba.fastjson2.JSON;");
    }

    public void serializeProperty() {
        printWriter.println("\tprivate " + element.getSimpleName() + " bean;");
        for (String field : interceptorGroups.keySet()) {
            printWriter.println("\tprivate List<MethodInterceptor> " + field + ";");
        }
    }

    public void serializeLoadBean() {
        if (interceptorMapping.isEmpty()) {
            printWriter.println("\t\tbean = new " + element.getSimpleName() + "(); ");
        } else { // ① Method成员
            for (ExecutableElement method : interceptorMapping.keySet()) {
                serializeMethodInitializer(method);
            }

            printWriter.println("\t\tbean = new " + element.getSimpleName() + "() {");
            // 第二段循环为方法分配的标识符必须与第一段声明的局部变量同名,计数器重新归零
            methodIndex = 0;
            for (ExecutableElement method : interceptorMapping.keySet()) {
                serializeOverrideMethod(method, interceptorMapping.get(method));
            }


            printWriter.println("\t\t};");
        }

        // 实现了 MethodInterceptor 的 Bean 在实例化后注册为方法拦截器
        if (isMethodInterceptor()) {
            printWriter.println("\t\tapplicationContext.getInterceptors().put(" + element.getSimpleName() + ".class, bean);");
        }

        serializerValueSetter();
    }

    /**
     * 扫描 {@code @Interceptors} 声明与注解绑定,提取被拦截方法及各方法对应的拦截器链,结果供三个生成阶段共享。
     * <p>
     * 一个方法的最终拦截器链按以下顺序合成(绑定拦截器在同层级先于显式声明执行):
     * 类上注解绑定的拦截器、类上 {@code @Interceptors} 声明的拦截器、方法上注解绑定的拦截器、
     * 方法上 {@code @Interceptors} 声明的拦截器。绑定命中的拦截器若已因其他来源进入该方法
     * 的链,不重复添加;显式声明之间的重复保持原有语义。
     * </p>
     */
    private void resolveInterceptors() {
        //提取包含拦截器的方法
        List<String> defaultInterceptors = new ArrayList<>();
        collectBoundInterceptors(element, defaultInterceptors);
        defaultInterceptors.addAll(getInterceptors(element));
        int interceptorsIndex = 0;
        Map<String, String> keyToField = new HashMap<>();
        for (Element se : element.getEnclosedElements()) {
            if (!(se instanceof ExecutableElement)) {
                continue;
            }
            //排除 final 和 static 方法
            if (se.getModifiers().contains(Modifier.FINAL) || se.getModifiers().contains(Modifier.STATIC)) {
                continue;
            }
            if (!se.getModifiers().contains(Modifier.PUBLIC)) {
                continue;
            }
            //排除构造方法
            if (se.getSimpleName().toString().equals("<init>")) {
                continue;
            }

            List<String> interceptorClasses = new ArrayList<>();
            interceptorClasses.addAll(defaultInterceptors);
            collectBoundInterceptors(se, interceptorClasses);
            interceptorClasses.addAll(getInterceptors(se));
            if (interceptorClasses.isEmpty()) {
                continue;
            }
            // 生成唯一Key
            String key = String.join(",", interceptorClasses);
            String field = keyToField.get(key);
            if (field == null) {
                field = "interceptors_" + interceptorsIndex++;
                interceptorGroups.put(field, interceptorClasses);
                keyToField.put(key, field);
            }
            interceptorMapping.put((ExecutableElement) se, field);
        }
        // 拦截通过生成匿名子类实现,final 类无法被继承:提前在编译期暴露,
        // 避免生成的代码在 javac 阶段以难以定位的错误失败
        if (!interceptorMapping.isEmpty() && element.getModifiers().contains(Modifier.FINAL)) {
            throw new FeatException("class " + element.asType() + " 是 final 类,无法被拦截:@Interceptors 通过生成子类实现方法拦截,请移除该类的 final 修饰符");
        }
    }

    /**
     * 判断元素是否实现了 {@link MethodInterceptor}。
     */
    public static boolean isMethodInterceptor(ProcessingEnvironment processingEnv, Element element) {
        return isMethodInterceptor(processingEnv, element.asType());
    }

    /**
     * 判断类型是否实现了 {@link MethodInterceptor}。
     */
    public static boolean isMethodInterceptor(ProcessingEnvironment processingEnv, TypeMirror type) {
        TypeMirror methodInterceptorType = processingEnv.getElementUtils().getTypeElement(MethodInterceptor.class.getName()).asType();
        return processingEnv.getTypeUtils().isAssignable(type, methodInterceptorType);
    }

    private boolean isMethodInterceptor() {
        return isMethodInterceptor(processingEnv, element);
    }

    private List<String> getInterceptors(Element se) {
        List<String> interceptorClasses = new ArrayList<>();
        for (AnnotationMirror mirror : se.getAnnotationMirrors()) {
            if (Interceptors.class.getName().equals(mirror.getAnnotationType().toString())) {
                for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                        : mirror.getElementValues().entrySet()) {

                    if (!"value".contentEquals(entry.getKey().getSimpleName())) {
                        continue;
                    }

                    @SuppressWarnings("unchecked")
                    List<? extends AnnotationValue> values =
                            (List<? extends AnnotationValue>) entry.getValue().getValue();

                    for (AnnotationValue value : values) {
                        TypeMirror type = (TypeMirror) value.getValue();
                        // 编译期校验引用类型实现了 MethodInterceptor,让笔误在编译阶段暴露;
                        // 是否声明为 Bean 属于跨模块信息,仍由启动期装配阶段校验
                        if (!isMethodInterceptor(processingEnv, type)) {
                            throw new FeatException("@Interceptors 引用的类 " + type + " 未实现 tech.smartboot.feat.cloud.interceptor.MethodInterceptor 接口:请让该类实现接口,并通过 @Bean 或 @Controller 声明");
                        }
                        interceptorClasses.add(type.toString());
                    }
                }
            }
        }
        return interceptorClasses;
    }

    /**
     * 收集元素上注解绑定命中的拦截器:遍历元素声明的注解,注解类型上声明了
     * {@code @InterceptorBinding} 的,将绑定拦截器加入 interceptors。
     * 已在列表中的不重复添加;注解类型不可解析或未声明绑定的忽略。
     */
    private void collectBoundInterceptors(Element e, List<String> interceptors) {
        for (AnnotationMirror mirror : e.getAnnotationMirrors()) {
            String bound = resolveInterceptorBinding(mirror.getAnnotationType().toString());
            if (bound != null && !interceptors.contains(bound)) {
                interceptors.add(bound);
            }
        }
    }

    /**
     * 读取注解类型声明上的 {@code @InterceptorBinding} 元注解,返回绑定的拦截器类名;
     * 注解不可解析或未声明绑定时返回 null。结果缓存于 {@link #bindingCache}。
     *
     * @throws FeatException 绑定的拦截器未实现 MethodInterceptor 接口时抛出
     */
    private String resolveInterceptorBinding(String annotationType) {
        if (bindingCache.containsKey(annotationType)) {
            return bindingCache.get(annotationType);
        }
        String interceptor = null;
        TypeElement annotationElement = processingEnv.getElementUtils().getTypeElement(annotationType);
        if (annotationElement != null) {
            for (AnnotationMirror mirror : annotationElement.getAnnotationMirrors()) {
                if (!InterceptorBinding.class.getName().equals(mirror.getAnnotationType().toString())) {
                    continue;
                }
                for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                        : mirror.getElementValues().entrySet()) {
                    if (!"value".contentEquals(entry.getKey().getSimpleName())) {
                        continue;
                    }
                    TypeMirror interceptorType = (TypeMirror) entry.getValue().getValue();
                    // 绑定拦截器编译期校验接口实现,是否声明为 Bean 属于跨模块信息,
                    // 仍由启动期装配阶段校验
                    if (!isMethodInterceptor(processingEnv, interceptorType)) {
                        throw new FeatException("@InterceptorBinding 绑定的拦截器 " + interceptorType + " 未实现 tech.smartboot.feat.cloud.interceptor.MethodInterceptor 接口:请让该类实现接口,并通过 @Bean 或 @Controller 声明");
                    }
                    interceptor = interceptorType.toString();
                }
            }
        }
        bindingCache.put(annotationType, interceptor);
        return interceptor;
    }

    /**
     * 生成被拦截方法在生成代码中的合成标识符(如 {@code test1$0}),并推进 {@link #methodIndex}。
     * <p>
     * 索引由生成循环按 {@link #interceptorMapping} 的迭代顺序累加,同名重载方法因此获得不同标识符;
     * 标识符只依赖声明顺序,不依赖 {@code Element#hashCode()} 这类规范未定义的实现细节,
     * 同一源码生成的代码完全可重现。
     * </p>
     */
    private String syntheticName(ExecutableElement method) {
        return method.getSimpleName() + "$" + methodIndex++;
    }

    private void serializeMethodInitializer(ExecutableElement method) {
        printWriter.append("\t\t").append(Method.class.getSimpleName()).append(" ").append(syntheticName(method)).append("Method").append(" = ");
        printWriter.print(element.getSimpleName());
        printWriter.print(".class.getDeclaredMethod(\"");
        printWriter.print(method.getSimpleName());
        printWriter.print("\"");

        for (VariableElement parameter : method.getParameters()) {
            printWriter.print(", ");
            printWriter.print(getClassLiteral(parameter.asType().toString()));
        }

        printWriter.println(");");

    }

    private String getClassLiteral(String type) {
        switch (type) {
            case "byte":
            case "short":
            case "int":
            case "long":
            case "float":
            case "double":
            case "boolean":
            case "char":
            case "void":
                return type + ".class";
            default:
                return type + ".class";
        }
    }

    private void serializeOverrideMethod(ExecutableElement method, String interceptorsField) {
        boolean returnVoid = "void".equals(method.getReturnType().toString());
        StringBuilder methodDefine = new StringBuilder();
        StringBuilder methodParams = new StringBuilder();
        boolean first = true;
        for (VariableElement param : method.getParameters()) {
            if (!first) {
                methodDefine.append(", ");
                methodParams.append(", ");
            }
            first = false;
            methodDefine.append(param.asType()).append(" ").append(param.getSimpleName());
            methodParams.append(param.getSimpleName());
        }
        // 一个方法只分配一次合成标识符,后续生成点复用,避免计数器重复自增
        String name = syntheticName(method);

        // 注解
        printWriter.println("\t\t\t@Override");

        // 返回值
        String returnType = method.getReturnType().toString();

        // 方法签名
        printWriter.append("\t\t\tpublic ").append(returnType).append(" ").append(String.valueOf(method.getSimpleName())).append("(").append(methodDefine).println(") {");

        // TODO: Interceptors 调用链将在这里实现
        printWriter.append("\t\t\t\tInterceptorChain chain = new InterceptorChain(this, ").append(name).append("Method").append(", new Object[]{").append(methodParams).println("}, " + interceptorsField + "){");
        printWriter.println("\t\t\t\t\t@Override");
        printWriter.println("\t\t\t\t\tpublic Object apply() throws Throwable {");

        printWriter.print("\t\t\t\t\t\t");
        if (!returnVoid) {
            printWriter.print("return ");
        }
        printWriter.append(name).append("(").append(methodParams).println(");");
        if (returnVoid) {
            printWriter.println("\t\t\t\t\t\treturn null;");
        }
        printWriter.println("\t\t\t\t\t}");
        printWriter.println("\t\t\t\t};");

        // 调用 proceed
        if (returnVoid) {
            printWriter.println("\t\t\t\tchain.proceed();");
        } else {
            printWriter.println("\t\t\t\treturn (" + method.getReturnType() + ")chain.proceed();");
        }


        printWriter.println("\t\t\t}");
        printWriter.println();

        //生成 supper 方法。
        printWriter.append("\t\t\tpublic ").append(returnType).append(" ").append(name).append("(").append(methodDefine).println(") throws Throwable {");
        printWriter.print("\t\t\t\t");
        if (!returnVoid) {
            printWriter.print("return ");
        }
        printWriter.append("super.").append(method.getSimpleName()).append("(").append(methodParams).println(");");
        printWriter.println("\t\t\t}");
    }

    @Override
    public void serializeLoadMethodBean() {
        //初始化通过方法实例化的bean
        for (Element se : element.getEnclosedElements()) {
            for (AnnotationMirror mirror : se.getAnnotationMirrors()) {
                if (!Bean.class.getName().equals(mirror.getAnnotationType().toString())) {
                    continue;
                }
                printWriter.print("\t\tapplicationContext.addBean(\"" + se.getSimpleName() + "\", bean." + se.getSimpleName() + "(");
                boolean first = true;
                for (VariableElement param : ((ExecutableElement) se).getParameters()) {
                    if (first) {
                        first = false;
                    } else {
                        printWriter.print(", ");
                    }
                    printWriter.print("loadBean(\"" + param.getSimpleName() + "\", applicationContext)");
                }
                printWriter.println("));");
            }
        }
    }

    public void serializeAutowired() {
        // autowired 阶段装配拦截器链:此时所有 Bean 的 loadBean 均已完成,
        // getInterceptor 对拦截器的查询不依赖任何 service 的加载顺序
        for (Map.Entry<String, List<String>> entry : interceptorGroups.entrySet()) {
            printWriter.append("\t\t").append(entry.getKey()).append(" = Arrays.asList(");
            List<String> interceptorClasses = entry.getValue();
            for (int i = 0; i < interceptorClasses.size(); i++) {
                if (i > 0) {
                    printWriter.append(", ");
                }
                printWriter.append("applicationContext.getInterceptor(")
                        .append(interceptorClasses.get(i))
                        .append(".class)");
            }
            printWriter.println(");");
        }

        List<Element> autowiredFields = new ArrayList<>();
        for (Element field : element.getEnclosedElements()) {
            if (field.getAnnotation(Autowired.class) == null) {
                continue;
            }
            //McpServer特殊处理
            if (field.asType().toString().equals(McpServer.class.getName())) {
                continue;
            }
            autowiredFields.add(field);
        }
        for (Element field : autowiredFields) {
            String name = field.getSimpleName().toString();
            name = name.substring(0, 1).toUpperCase() + name.substring(1);

            //判断是否存在setter方法
            boolean hasSetter = false;
            for (Element se : element.getEnclosedElements()) {
                if (!("set" + name).equals(se.getSimpleName().toString())) {
                    continue;
                }
                List<? extends VariableElement> list = ((ExecutableElement) se).getParameters();
                if (list.size() != 1) {
                    continue;
                }
                VariableElement param = list.get(0);
                if (!param.asType().toString().equals(field.asType().toString())) {
                    continue;
                }
                hasSetter = true;
            }
            if (hasSetter) {
                printWriter.append("\t\tbean.set").append(name).append("(loadBean(\"").append(field.getSimpleName()).append("\", applicationContext));\n");
            } else {
                printWriter.append("\t\treflectAutowired(bean, \"").append(String.valueOf(field.getSimpleName())).append("\", loadBean(\"").append(field.getSimpleName().toString()).append("\", applicationContext));\n");
            }
        }
    }

    public void serializerValueSetter() {
        element.getEnclosedElements().stream().filter(e -> e.getAnnotation(Value.class) != null).forEach(field -> {

            Value value = field.getAnnotation(Value.class);
            String paramName = value.value();
            String defaultValue = null;
            if (FeatUtils.isBlank(paramName)) {
                paramName = "$." + field.getSimpleName();
            } else if (FeatUtils.startsWith(paramName, "${") && FeatUtils.endsWith(paramName, "}")) {
                paramName = paramName.substring(2, paramName.length() - 1);
                int index = paramName.indexOf(":");
                if (index != -1) {
                    defaultValue = paramName.substring(index + 1);
                    paramName = paramName.substring(0, index);
                }
                StringBuilder sb = new StringBuilder("$");
                for (String s : paramName.split("\\.")) {
                    sb.append("['").append(s).append("']");
                }
                paramName = sb.toString();
            } else {
                throw new FeatException("the value of Value on " + field.getEnclosingElement().getSimpleName() + "@" + field.getSimpleName() + " is not allowed to be empty.");
            }
            Object paramValue = JSONPath.eval(config, paramName);
            if (defaultValue == null && paramValue == null) {
                return;
            }
            paramValue = paramValue == null ? defaultValue : paramValue;

            String name = field.getSimpleName().toString();

            //判断是否存在setter方法
            boolean hasSetter = false;
            name = name.substring(0, 1).toUpperCase() + name.substring(1);
            for (Element se : field.getEnclosingElement().getEnclosedElements()) {
                if (!("set" + name).equals(se.getSimpleName().toString())) {
                    continue;
                }
                List<? extends VariableElement> list = ((ExecutableElement) se).getParameters();
                if (list.size() != 1) {
                    continue;
                }
                VariableElement param = list.get(0);
                if (!param.asType().toString().equals(field.asType().toString())) {
                    continue;
                }
                hasSetter = true;
            }
            if (!hasSetter) {
                System.err.println("compiler err: no setter method for field[ " + field.getSimpleName() + " ] in class[ " + field.getEnclosingElement() + " ]");
                throw new FeatException("compiler err: no setter method for field[ " + field.getSimpleName() + " ] in class[ " + field.getEnclosingElement() + " ]");
            }
            printWriter.append("\t\tbean.set").append(name).append("(").append(FeatValueSerializer.serialize(field, paramValue)).append(");\n");
        });
    }

    public void serializePostConstruct() {
        for (Element se : element.getEnclosedElements()) {
            if (se.getAnnotation(PostConstruct.class) != null) {
                printWriter.println("\t\tbean." + se.getSimpleName() + "();");
            }
        }
    }

    public void serializeDestroy() {
        for (Element se : element.getEnclosedElements()) {
            if (se.getAnnotation(PreDestroy.class) != null) {
                printWriter.println("\t\tbean." + se.getSimpleName() + "();");
            }
        }
    }

    public String packageName() {
        return packageName;
    }

    public String className() {
        return className;
    }

    protected String getFeatYamlValue(String name) {
        Object val = JSONPath.eval(config, name);
        return val == null ? "" : val.toString();
    }
}
