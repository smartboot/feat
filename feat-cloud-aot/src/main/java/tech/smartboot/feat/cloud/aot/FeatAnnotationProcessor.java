/*
 *  Copyright (C) [2024] smartboot [zhengjunweimail@163.com]
 *
 *  企业用户未经smartboot组织特别许可，需遵循Apache-2.0开源协议合理合法使用本项目。
 *
 *   Enterprise users are required to use this project reasonably
 *   and legally in accordance with the Apache-2.0 open source agreement
 *  without special permission from the smartboot organization.
 */

package tech.smartboot.feat.cloud.aot;

import com.alibaba.fastjson2.JSONObject;
import org.apache.ibatis.annotations.Mapper;
import org.yaml.snakeyaml.Yaml;
import tech.smartboot.feat.cloud.AbstractCloudService;
import tech.smartboot.feat.cloud.CloudService;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Bean;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.mcp.McpEndpoint;
import tech.smartboot.feat.cloud.aot.license.LicenseLoader;
import tech.smartboot.feat.cloud.aot.serializer.BeanSerializer;
import tech.smartboot.feat.cloud.aot.serializer.CloudOptionsSerializer;
import tech.smartboot.feat.cloud.aot.serializer.ControllerSerializer;
import tech.smartboot.feat.cloud.aot.serializer.DefaultMcpServerSerializer;
import tech.smartboot.feat.cloud.aot.serializer.MapperSerializer;
import tech.smartboot.feat.cloud.aot.serializer.openapi.ApiDocSerializer;
import tech.smartboot.feat.core.common.FeatUtils;
import tech.smartboot.feat.core.common.exception.FeatException;
import tech.smartboot.feat.router.Router;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.tools.FileObject;
import javax.tools.StandardLocation;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// 该注解表示该处理器支持的 Java 源代码版本

/**
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0.0
 */
@SupportedSourceVersion(SourceVersion.RELEASE_8)
public class FeatAnnotationProcessor extends AbstractProcessor {

    private static final String SERVICE_FILE = "META-INF/services/" + CloudService.class.getName();
    private static final String GENERATED_NOTICE = " * Please do not modify the currently generated code, otherwise it will be overwritten!";
    private final Set<String> featAnnotations = new HashSet<>(Arrays.asList(
            Bean.class.getCanonicalName(), Autowired.class.getCanonicalName(), Controller.class.getCanonicalName(),
            Mapper.class.getCanonicalName(), McpEndpoint.class.getCanonicalName()));
    private final List<String> applicationClasses = new ArrayList<>();
    private final Set<String> generatedSources = new HashSet<>();
    private Throwable exception;
    private final Map<String, String> configs = new LinkedHashMap<>();
    private ApiDocSerializer apiDocSerializer;
    private boolean generated;

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        // Also receive the final round when the last Feat annotation was removed.
        // Do not claim other processors' annotations.
        return Collections.singleton("*");
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        try {
            if (roundEnv.processingOver()) {
                if (!roundEnv.errorRaised()) {
                    finishGeneration();
                }
                return false;
            }
            if (generated || annotations.stream().noneMatch(type -> featAnnotations.contains(type.getQualifiedName().toString()))) {
                return false;
            }

            for (Element element : roundEnv.getElementsAnnotatedWith(McpEndpoint.class)) {
                if (element.getAnnotation(Controller.class) == null) {
                    throw new FeatException("@McpEndpoint can only be used with @Controller!");
                }
            }

            configs.putAll(loadFeatConfigs(processingEnv));
            apiDocSerializer = new ApiDocSerializer(processingEnv);
            for (Map.Entry<String, String> entry : configs.entrySet()) {
                processProfile(roundEnv, entry.getKey(), entry.getValue());
            }
            if (exception != null) {
                throw exception;
            }
            generated = true;
        } catch (Throwable e) {
            e.printStackTrace();
            throw new FeatException("编译失败！请根据提示修复错误，或者联系开发者：https://gitee.com/smartboot/feat/issues", e);
        }
        return false;
    }

    private void finishGeneration() throws IOException {
        // Rewrite SPI only after all profiles were generated successfully. An empty
        // descriptor removes the last provider if there are no Feat annotations left.
        boolean removed = removeObsoleteSources();
        if (generated || removed) {
            FileObject serviceFile = processingEnv.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", SERVICE_FILE);
            try (PrintWriter writer = new PrintWriter(serviceFile.openWriter())) {
                applicationClasses.forEach(writer::println);
                if (writer.checkError()) {
                    throw new IOException("Unable to write " + SERVICE_FILE);
                }
            }
        }
    }

    /**
     * Maven manages stale class outputs. Only remove obsolete Feat-owned Java sources
     * in the last processing round, once all current generated types are known.
     * Never delete an existing source before asking Filer to create that same type.
     */
    private boolean removeObsoleteSources() throws IOException {
        FileObject marker = processingEnv.getFiler().getResource(StandardLocation.SOURCE_OUTPUT, "", "feat-aot-output");
        if (!"file".equals(marker.toUri().getScheme())) {
            return false;
        }
        Path root = Paths.get(marker.toUri()).getParent();
        if (!Files.isDirectory(root)) {
            return false;
        }
        List<Path> obsolete;
        try (Stream<Path> paths = Files.walk(root)) {
            obsolete = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> isGeneratedSourceName(path.getFileName().toString()))
                    .filter(path -> !generatedSources.contains(root.relativize(path).toString().replace(File.separatorChar, '/')))
                    .collect(Collectors.toList());
        }
        boolean removed = false;
        for (Path path : obsolete) {
            if (isFeatGeneratedSource(path)) {
                Files.delete(path);
                removed = true;
            }
        }
        return removed;
    }

    private boolean isGeneratedSourceName(String name) {
        return name.matches(".+CloudService[A-Za-z0-9]*\\.java")
                || name.matches("FeatApplication[A-Za-z0-9]*\\.java")
                || name.matches("FeatDefaultMcpServerAptLoader[A-Za-z0-9]*\\.java");
    }

    private boolean isFeatGeneratedSource(Path path) throws IOException {
        // Recognize the existing Feat header as well, so upgrading does not leave
        // old timestamped FeatApplication sources behind. Do not touch other processors' files.
        boolean notice = false;
        boolean copyright = false;
        // Header markers are ASCII. Tolerate a different application source encoding
        // rather than failing compilation while examining another processor's output.
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Files.newInputStream(path), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                notice |= GENERATED_NOTICE.equals(line);
                copyright |= line.startsWith(" * Copyright (c) 2022-") && line.endsWith(" smartboot.tech All Rights Reserved.");
                if (line.startsWith("public class ") && line.endsWith(" extends " + AbstractCloudService.class.getSimpleName() + " {")) {
                    return notice && copyright;
                }
                if (line.startsWith("public class ") || line.startsWith("public interface ")) {
                    return false;
                }
            }
        }
        return false;
    }

    private void processProfile(RoundEnvironment roundEnv, String env, String config) throws Throwable {
        String suffix = environmentSuffix(env);
        List<BeanUnit> services = new ArrayList<>();
        LicenseLoader licenseLoader = new LicenseLoader(config);

        for (Element element : roundEnv.getElementsAnnotatedWith(Bean.class)) {
            if (element.getKind() == ElementKind.CLASS) {
                try {
                    BeanSerializer serializer = new BeanSerializer(processingEnv, config, element, suffix);
                    services.add(new BeanUnit(createAptLoader(serializer), serializer.order()));
                } catch (Throwable e) {
                    exception = e;
                }
            }
        }

        boolean rootMcpEnable = false;
        for (Element element : roundEnv.getElementsAnnotatedWith(Controller.class)) {
            try {
//                if (element.getAnnotation(McpEndpoint.class) != null) {
//                    throw new FeatException("@Controller and @McpEndpoint cannot be used together!");
//                }
                ControllerSerializer serializer = new ControllerSerializer(processingEnv, config, element, suffix);
                if (serializer.rootMcpEnable()) {
                    rootMcpEnable = true;
                }
                services.add(new BeanUnit(createAptLoader(serializer), serializer.order()));
                // 收集 API 文档信息
                if (FeatUtils.isBlank(env)) {
                    apiDocSerializer.addController(element);
                }
            } catch (Throwable e) {
                exception = e;
            }
        }
        //
        if (rootMcpEnable) {
            try {
                services.add(new BeanUnit(createAptLoader(new DefaultMcpServerSerializer(processingEnv, suffix)), 0));
            } catch (Throwable e) {
                exception = e;
            }
        }

        for (Element element : roundEnv.getElementsAnnotatedWith(Mapper.class)) {
            try {
                MapperSerializer serializer = new MapperSerializer(processingEnv, config, element, suffix);
                services.add(new BeanUnit(createAptLoader(serializer), serializer.order()));
            } catch (Throwable e) {
                exception = e;
            }
        }

        services.sort(Comparator.comparingInt(o -> o.order));
        List<String> list = services.stream().map(beanUnit -> beanUnit.name).collect(Collectors.toList());
        String cloudApplicationClass = createAptLoader(new CloudOptionsSerializer(processingEnv, config, list, licenseLoader.getLicense(), env, suffix, configs.size() > 1));
        applicationClasses.add(cloudApplicationClass);
    }

    private String createAptLoader(Serializer serializer) throws IOException {
        String fullClassName = serializer.packageName() + "." + serializer.className();
        PrintWriter printWriter = serializer.getPrintWriter();
        if (FeatUtils.isNotBlank(serializer.packageName())) {
            printWriter.println("package " + serializer.packageName() + ";");
        }

        printWriter.println();
        serializer.serializeImport();
        printWriter.println();
        //添加版权注释
        printWriter.println("/**");
        printWriter.println(GENERATED_NOTICE);
        printWriter.println(" * Copyright (c) 2022-" + Year.now().getValue() + " smartboot.tech All Rights Reserved.");
        printWriter.println(" *");
        printWriter.println(" * @Description: " + serializer.className());
        printWriter.println(" * @Author: 三刀 zhengjunweimail@163.com");
        printWriter.println(" * @Date: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        printWriter.println(" */");
        printWriter.println("public class " + serializer.className() + " extends " + AbstractCloudService.class.getSimpleName() + " {");
        printWriter.println();
        serializer.serializeProperty();
        printWriter.println();

        printWriter.println("\tpublic void loadBean(ApplicationContext applicationContext) throws Throwable {");
        serializer.serializeLoadBean();
        printWriter.println("\t}");

        printWriter.println("\tpublic void loadMethodBean(ApplicationContext applicationContext) throws Throwable {");
        serializer.serializeLoadMethodBean();
        printWriter.println("\t}");

        printWriter.println();
        printWriter.println("\tpublic void autowired(ApplicationContext applicationContext) throws Throwable {");
        serializer.serializeAutowired();
        printWriter.println("\t}");
        printWriter.println();

        printWriter.println("\tpublic void router(ApplicationContext applicationContext, " + Router.class.getSimpleName() + " router) {");
        serializer.serializeRouter();
        printWriter.println("\t}");
        printWriter.println();
        serializer.serializeBytePool();

        printWriter.println();
        printWriter.println("\tpublic void destroy() throws Throwable {");
        serializer.serializeDestroy();
        printWriter.println("\t}");
        printWriter.println();
        printWriter.println("\tpublic void postConstruct(ApplicationContext applicationContext) throws Throwable {");
        serializer.serializePostConstruct();
        printWriter.println("\t}");
        printWriter.println("}");
        printWriter.close();
        if (printWriter.checkError()) {
            throw new IOException("Unable to write " + fullClassName);
        }
        generatedSources.add(fullClassName.replace('.', '/') + ".java");
        return fullClassName;
    }

    private Map<String, String> loadFeatConfigs(ProcessingEnvironment processingEnv) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        JSONObject defaultConfig = loadYamlConfig(processingEnv, Arrays.asList("feat.yml", "feat.yaml"));
        result.put("", defaultConfig.toJSONString());

        FileObject featYaml = processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", "feat.yml");
        File rootDir = new File(featYaml.toUri()).getParentFile();
        if (rootDir != null && rootDir.isDirectory()) {
            File[] files = rootDir.listFiles(file -> {
                String name = file.getName();
                return file.isFile() && name.matches("feat-[A-Za-z0-9]+\\.ya?ml");
            });
            if (files != null) {
                Arrays.sort(files, Comparator
                        .comparingInt((File file) -> file.getName().endsWith(".yml") ? 0 : 1)
                        .thenComparing(File::getName));
                for (File file : files) {
                    String env = parseEnv(file.getName());
                    if (FeatUtils.isBlank(env) || result.containsKey(env)) {
                        continue;
                    }
                    JSONObject config = mergeYamlConfig(defaultConfig, loadYamlConfig(file));
                    result.put(env, config.toJSONString());
                }
            }
        }
        return result;
    }

    private JSONObject mergeYamlConfig(JSONObject defaultConfig, JSONObject profileConfig) {
        JSONObject config = JSONObject.parseObject(defaultConfig.toJSONString());
        mergeYamlConfigInto(config, profileConfig);
        return config;
    }

    private void mergeYamlConfigInto(JSONObject config, JSONObject profileConfig) {
        if (profileConfig == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : profileConfig.entrySet()) {
            Object currentValue = config.get(entry.getKey());
            Object profileValue = entry.getValue();
            if (currentValue instanceof Map && profileValue instanceof Map) {
                JSONObject currentObject = currentValue instanceof JSONObject ? (JSONObject) currentValue : JSONObject.from(currentValue);
                JSONObject profileObject = profileValue instanceof JSONObject ? (JSONObject) profileValue : JSONObject.from(profileValue);
                mergeYamlConfigInto(currentObject, profileObject);
                config.put(entry.getKey(), currentObject);
            } else {
                config.put(entry.getKey(), profileValue);
            }
        }
    }

    private JSONObject loadYamlConfig(ProcessingEnvironment processingEnv, List<String> filenames) throws IOException {
        FileObject featYaml = null;
        for (String filename : filenames) {
            try {
                featYaml = processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", filename);
                if (featYaml != null && new File(featYaml.toUri()).isFile()) {
                    break;
                }
            } catch (IOException ignored) {
            }
            featYaml = null;
        }
        if (featYaml == null) {
            return new JSONObject();
        }

        Yaml yaml = new Yaml();
        try (java.io.InputStream inputStream = featYaml.openInputStream()) {
            Object data = yaml.load(inputStream);
            return data == null ? new JSONObject() : JSONObject.from(data);
        }
    }

    private JSONObject loadYamlConfig(File file) throws IOException {
        Yaml yaml = new Yaml();
        try (java.io.InputStream inputStream = new java.io.FileInputStream(file)) {
            Object data = yaml.load(inputStream);
            return data == null ? new JSONObject() : JSONObject.from(data);
        }
    }

    private String parseEnv(String filename) {
        if ("feat.yml".equals(filename) || "feat.yaml".equals(filename)) {
            return "";
        }
        if (filename.startsWith("feat-") && filename.endsWith(".yml")) {
            return filename.substring(5, filename.length() - 4);
        }
        if (filename.startsWith("feat-") && filename.endsWith(".yaml")) {
            return filename.substring(5, filename.length() - 5);
        }
        throw new FeatException("非法的 feat 配置文件名: " + filename);
    }

    private String environmentSuffix(String env) {
        if (FeatUtils.isBlank(env)) {
            return "";
        }
        return env.substring(0, 1).toUpperCase() + env.substring(1);
    }

    static class BeanUnit {
        String name;
        int order;

        public BeanUnit(String name, int order) {
            this.name = name;
            this.order = order;
        }
    }
}
