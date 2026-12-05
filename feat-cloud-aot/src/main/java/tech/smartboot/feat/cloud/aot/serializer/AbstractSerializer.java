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
     * 扫描 {@code @Interceptors} 声明,提取被拦截方法及各方法对应的拦截器链,结果供三个生成阶段共享。
     */
    private void resolveInterceptors() {
        //提取包含拦截器的方法
        List<String> defaultInterceptors = getInterceptors(element);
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

            List<String> interceptorClasses;
            if (defaultInterceptors.isEmpty()) {
                interceptorClasses = getInterceptors(se);
            } else {
                interceptorClasses = new ArrayList<>();
                interceptorClasses.addAll(defaultInterceptors);
                interceptorClasses.addAll(getInterceptors(se));
            }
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
    }

    /**
     * 判断元素是否实现了 {@link MethodInterceptor}。
     */
    public static boolean isMethodInterceptor(ProcessingEnvironment processingEnv, Element element) {
        TypeMirror methodInterceptorType = processingEnv.getElementUtils().getTypeElement(MethodInterceptor.class.getName()).asType();
        return processingEnv.getTypeUtils().isAssignable(element.asType(), methodInterceptorType);
    }

    private boolean isMethodInterceptor() {
        return isMethodInterceptor(processingEnv, element);
    }

    private static List<String> getInterceptors(Element se) {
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
                        interceptorClasses.add(type.toString());
                    }
                }
            }
        }
        return interceptorClasses;
    }

    private void serializeMethodInitializer(ExecutableElement method) {
        printWriter.append("\t\t").append(Method.class.getSimpleName()).append(" ").append(method.getSimpleName()).append("Method").append(String.valueOf(method.hashCode())).append(" = ");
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

        // 注解
        printWriter.println("\t\t\t@Override");

        // 返回值
        String returnType = method.getReturnType().toString();

        // 方法签名
        printWriter.append("\t\t\tpublic ").append(returnType).append(" ").append(String.valueOf(method.getSimpleName())).append("(").append(methodDefine).println(") {");

        // TODO: Interceptors 调用链将在这里实现
        printWriter.append("\t\t\t\tInterceptorChain chain = new InterceptorChain(this, ").append(method.getSimpleName()).append("Method").append(String.valueOf(method.hashCode())).append(", new Object[]{").append(methodParams).println("}, " + interceptorsField + "){");
        printWriter.println("\t\t\t\t\t@Override");
        printWriter.println("\t\t\t\t\tpublic Object apply() throws Throwable {");

        printWriter.print("\t\t\t\t\t\t");
        if (!returnVoid) {
            printWriter.print("return ");
        }
        printWriter.append(method.getSimpleName()).append(String.valueOf(method.hashCode())).append("(").append(methodParams).println(");");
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
        printWriter.append("\t\t\tpublic ").append(returnType).append(" ").append(method.getSimpleName()).append(String.valueOf(method.hashCode())).append("(").append(methodDefine).println(") throws Throwable {");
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
