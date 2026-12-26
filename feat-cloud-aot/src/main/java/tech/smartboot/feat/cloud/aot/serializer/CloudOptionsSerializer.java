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

import com.alibaba.fastjson2.JSONPath;
import io.github.smartboot.socket.Plugin;
import io.github.smartboot.socket.extension.plugins.SslPlugin;
import io.github.smartboot.socket.extension.ssl.factory.AutoServerSSLContextFactory;
import io.github.smartboot.socket.transport.AioSession;
import tech.smartboot.feat.cloud.AbstractCloudService;
import tech.smartboot.feat.cloud.ApplicationContext;
import tech.smartboot.feat.cloud.CloudService;
import tech.smartboot.feat.cloud.aot.Serializer;
import tech.smartboot.feat.cloud.aot.SerializerUtils;
import tech.smartboot.feat.cloud.aot.license.License;
import tech.smartboot.feat.cloud.aot.serializer.extension.DataSourceSerializer;
import tech.smartboot.feat.cloud.aot.serializer.extension.MybatisSerializer;
import tech.smartboot.feat.cloud.aot.serializer.extension.RedisunSerializer;
import tech.smartboot.feat.cloud.session.ClusterSessionManager;
import tech.smartboot.feat.core.common.FeatUtils;
import tech.smartboot.feat.core.common.logging.Logger;
import tech.smartboot.feat.core.common.logging.LoggerFactory;
import tech.smartboot.feat.core.server.ServerOptions;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.Router;
import tech.smartboot.feat.router.session.LocalSessionManager;
import tech.smartboot.feat.router.session.SessionManager;

import javax.annotation.processing.ProcessingEnvironment;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.lang.reflect.Field;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * @author 三刀 zhengjunweimail@163.com
 * @version v1.0 5/27/25
 */
public final class CloudOptionsSerializer implements Serializer {
    private static final Logger logger = LoggerFactory.getLogger(CloudOptionsSerializer.class);
    public static final String BUILD_PACKAGE = "tech.smartboot.feat.build";
    private final String PACKAGE;
    private final String CLASS_NAME;
    private final String profileKey;
    private final boolean profileAware;
    private final String config;
    private final Set<String> availableTypes = new HashSet<>(Arrays.asList(String.class.getName(), int.class.getName()));

    private final PrintWriter printWriter;
    private final List<String> services;
    private final License license;
    private String modelName;
    private final boolean redisSession;
    private final OtlpConfig otlp;

    /**
     * 扩展点
     */
    private final List<Serializer> extensions = new ArrayList<>();

    public CloudOptionsSerializer(ProcessingEnvironment processingEnv, String config, List<String> services, License license, String profileKey, String classSuffix, boolean profileAware) throws Throwable {
        this.config = config;
        this.otlp = new OtlpConfig(processingEnv, config);
        this.services = services;
        this.license = license;
        this.profileKey = profileKey == null ? "" : profileKey;
        this.profileAware = profileAware;
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMddHHmmss");
        String date = sdf.format(new Date());
        PACKAGE = BUILD_PACKAGE + ".v" + date;
        CLASS_NAME = "FeatApplication" + (classSuffix == null ? "" : classSuffix);

        //清理feat.yaml文件
//        deleteFeatYamlFile(processingEnv);


        File f = new File(processingEnv.getFiler().getResource(StandardLocation.SOURCE_OUTPUT, "", className() + ".java").toUri()).getParentFile();
        if (f != null) {
            f = f.getParentFile();
            if (f.exists()) {
                f = f.getParentFile();
                if (f.exists()) {
                    f = f.getParentFile();
                    if (f != null) {
                        modelName = f.getName();
                    }
                }
            }
        }

        JavaFileObject javaFileObject = processingEnv.getFiler().createSourceFile(packageName() + "." + className());
        Writer writer = javaFileObject.openWriter();
        printWriter = new PrintWriter(writer);


        redisSession = "redis".equals(JSONPath.eval(config, "$.server.session['store-type']"));

        if (JSONPath.eval(config, "$.feat.redis") != null) {
            extensions.add(new RedisunSerializer(processingEnv, config, printWriter));
        }

        if (JSONPath.eval(config, "$.feat.mybatis") != null) {
            extensions.add(new MybatisSerializer(processingEnv, config, printWriter));
        }

        if (JSONPath.eval(config, "$.feat.datasource") != null) {
            extensions.add(new DataSourceSerializer(processingEnv, config, printWriter));
        }
    }

//    private static void deleteFeatYamlFile(ProcessingEnvironment processingEnv) throws IOException {
//        File buildDir;
//        buildDir = new File(processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", "feat.yml").toUri());
//        if (buildDir.exists()) {
//            buildDir.delete();
//        }
//        buildDir = new File(processingEnv.getFiler().getResource(StandardLocation.CLASS_OUTPUT, "", "feat.yaml").toUri());
//        if (buildDir.exists()) {
//            buildDir.delete();
//        }
//    }

    public static void main(String[] args) throws Exception {
        // 1. 生成密钥对（同上）
        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("EC");
        keyGen.initialize(256);
        KeyPair keyPair = keyGen.generateKeyPair();
        PrivateKey privateKey = keyPair.getPrivate();
        //公钥转成字符串
        String publicKeyString = Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
//        System.out.println("Public Key: " + publicKeyString);

        // 2. 要签名的数据
        String data = "smartboot开源组织";
        byte[] dataBytes = data.getBytes();

        // 3. 签名
        Signature ecdsaSign = Signature.getInstance("SHA256withECDSA");
        ecdsaSign.initSign(privateKey);
        ecdsaSign.update(dataBytes);
        byte[] signature = ecdsaSign.sign();

//        System.out.println("Signature: " + Base64.getEncoder().encodeToString(signature));

        // 4. 验签
        Signature ecdsaVerify = Signature.getInstance("SHA256withECDSA");
        // 公钥初始化publicKeyString
        PublicKey publicKey = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyString)));
        ecdsaVerify.initVerify(publicKey);
        ecdsaVerify.update(dataBytes);
        boolean isVerified = ecdsaVerify.verify(signature);
        System.out.println("Signature verified: " + isVerified); // 应输出 true

        String licenseNum = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + "000001";
        System.out.println("feat-users配置:");
        System.out.println("\tnum: " + licenseNum);
        System.out.println("\tname: " + data);
        System.out.println("\tlicense: " + Base64.getEncoder().encodeToString(signature));

        System.out.println("feat.yml配置:");
        System.out.println("\tlicense: " + licenseNum + "_" + publicKeyString);

    }


    @Override
    public PrintWriter getPrintWriter() {
        return printWriter;
    }

    @Override
    public String packageName() {
        return PACKAGE;
    }

    @Override
    public String className() {
        return CLASS_NAME;
    }

    public void serializeImport() {
        printWriter.println("import " + AbstractCloudService.class.getName() + ";");
        printWriter.println("import " + ApplicationContext.class.getName() + ";");
        printWriter.println("import " + Router.class.getName() + ";");
        printWriter.println("import " + CloudService.class.getName() + ";");
        printWriter.println("import " + FeatUtils.class.getName() + ";");
        printWriter.println("import " + List.class.getName() + ";");
        printWriter.println("import " + SessionManager.class.getName() + ";");
        if (redisSession) {
            printWriter.println("import " + ClusterSessionManager.class.getName() + ";");
        } else {
            printWriter.println("import " + LocalSessionManager.class.getName() + ";");
        }
        printWriter.println("import " + ArrayList.class.getName() + ";");
        for (String service : services) {
            printWriter.println("import " + service + ";");
        }
        if (isAutoSSL()) {
            printWriter.println("import " + SslPlugin.class.getName() + ";");
            printWriter.println("import " + AutoServerSSLContextFactory.class.getName() + ";");
        }
        if (license == null) {
            printWriter.println("import " + AioSession.class.getName() + ";");
            printWriter.println("import " + HttpEndpoint.class.getName() + ";");
            printWriter.println("import " + Plugin.class.getName() + ";");
        }

        extensions.forEach(Serializer::serializeImport);
    }

    @Override
    public void serializeProperty() {
        printWriter.append("\tpublic static final String license_num = ");
        printWriter.println(license == null ? "null;" : "\"" + license.getNum() + "\";");
        printWriter.append("\tpublic static final String license_name = ");
        printWriter.println(license == null ? "null;" : "\"" + license.getName() + "\";");
        printWriter.append("\tprivate static final String profiles_active = ");
        printWriter.println("\"" + profileKey + "\";");

        printWriter.println();

        if (license == null) {
            printWriter.println("\tstatic {");
            printWriter.println("\t\tSystem.out.println(\"\\u001B[33m感谢使用 Feat Cloud！本项目开源免费，持续发展离不开社区支持。\\u001B[0m\");");
            printWriter.println("\t\tSystem.out.println(\"\\u001B[33m欢迎赞助助力项目成长：https://smartboot.tech/feat/sponsors/\\u001B[0m\");");
            printWriter.println("\t}");
            printWriter.println();
        }

        printWriter.println("\tprivate List<" + CloudService.class.getSimpleName() + "> services = new " + ArrayList.class.getSimpleName() + "(" + services.size() + ");");
        extensions.forEach(Serializer::serializeProperty);
        if (otlp.enabled) {
            printWriter.println("\tprivate " + OtlpConfig.TYPE + " featOtlpRuntime;");
        }
    }

    @Override
    public void serializeLoadBean() {
        if (profileAware) {
            printWriter.println("\t\tif (!acceptProfile(profiles_active)) {");
            printWriter.println("\t\t\treturn;");
            printWriter.println("\t\t}");
        }
        if (otlp.enabled) {
            // OtlpRuntime is a @Bean("otlpRuntime") class. Its signal switches are
            // @Value-injected fields; because the class lives in the optional Starter jar
            // the annotation processor cannot see them, so we emit the same assignment the
            // @Value code generator would: resolve each property from the merged profile
            // config (or system property / environment variable) through the setters.
            printWriter.println("\t\tfeatOtlpRuntime = new " + OtlpConfig.TYPE + "();");
            printWriter.println("\t\tfeatOtlpRuntime.setTraces(" + resolveOtlpFlag(otlp.tracesValue, true) + ");");
            printWriter.println("\t\tfeatOtlpRuntime.setMetrics(" + resolveOtlpFlag(otlp.metricsValue, false) + ");");
            printWriter.println("\t\tapplicationContext.addBean(\"" + OtlpConfig.BEAN + "\", featOtlpRuntime);");
        }
        for (Field field : ServerOptions.class.getDeclaredFields()) {
            Class<?> type = field.getType();
            if (type.isArray()) {
                type = type.getComponentType();
            }
            if (!availableTypes.contains(type.getName())) {
                continue;
            }
            Object obj = JSONPath.eval(config, "$.server." + field.getName());
            if (obj == null) {
                continue;
            }
            if (field.getType() == int.class) {
                printWriter.println("\t\tapplicationContext.getOptions()." + field.getName() + "(" + SerializerUtils.resolveIntProperty(obj) + ");");
            } else {
                printWriter.println("\t\tapplicationContext.getOptions()." + field.getName() + "(" + SerializerUtils.resolveStringProperty(obj.toString()) + ");");
            }
        }

        //特殊的配置
        if (isAutoSSL()) {
            printWriter.println("\t\tapplicationContext.getOptions().addPlugin(new SslPlugin<>(new AutoServerSSLContextFactory()));");
        }

        for (String service : services) {
            String simpleClass = service.substring(service.lastIndexOf(".") + 1);
            printWriter.println("\t\tif (acceptService(applicationContext, \"" + service + "\")) {");
            printWriter.append("\t\t\t").append(CloudService.class.getSimpleName()).append(" service = new ").append(simpleClass).println("();");
            printWriter.println("\t\t\tservice.loadBean(applicationContext);");
            printWriter.println("\t\t\tservices.add(service);");
            printWriter.println("\t\t}");
        }

        extensions.forEach(serializer -> {
            printWriter.println("\t\t{");
            serializer.serializeLoadBean();
            printWriter.println("\t\t}");
        });
    }

    private boolean isAutoSSL() {
        Object obj = JSONPath.eval(config, "$.server.autoSSL");
        return obj == Boolean.TRUE || "true".equals(obj);
    }

    /**
     * Emit the expression that resolves one OTLP signal flag, mirroring what the
     * {@code @Value} generator does for a boolean field: a YAML literal is baked in at
     * compile time, while a {@code ${}} placeholder is resolved at startup through
     * {@code resolveBoolProperty} (system property, then environment variable).
     */
    private String resolveOtlpFlag(Object value, boolean fallback) {
        if (value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof String) {
            String text = (String) value;
            if (text.startsWith("${") && text.endsWith("}")) {
                return SerializerUtils.resolveBoolProperty(text);
            }
            return String.valueOf(Boolean.parseBoolean(text));
        }
        // Missing from the merged profile config: fall back to the per-signal default.
        return String.valueOf(fallback);
    }

    @Override
    public void serializeLoadMethodBean() {
        printWriter.println("\t\tfor (CloudService service : services) {");
        printWriter.println("\t\t\tservice.loadMethodBean(applicationContext);");
        printWriter.println("\t\t}");
    }

    @Override
    public void serializeAutowired() {
        printWriter.println("\t\tfor (CloudService service : services) {");
        printWriter.println("\t\t\tservice.autowired(applicationContext);");
        printWriter.println("\t\t}");
    }

    @Override
    public void serializeRouter() throws IOException {
        Object obj = JSONPath.eval(config, "$.server.session.timeout");
        if (redisSession) {
            printWriter.println("\t\tRedisun redisun = applicationContext.getBean(\"redisun\");");
            printWriter.println("\t\tSessionManager manager=new ClusterSessionManager(redisun);");
        } else {
            printWriter.println("\t\tSessionManager manager=new LocalSessionManager();");
        }
        if (obj != null) {
            printWriter.println("\t\tmanager.getOptions().setTimeout(" + obj + ");");
        }
        printWriter.println("\t\trouter.setSessionManager(manager);");

        printWriter.println("\t\tfor (CloudService service : services) {");
        printWriter.println("\t\t\tservice.router(applicationContext, router);");
        printWriter.println("\t\t}");

        // license 为 null 时，添加拦截器打印请求日志
        if (license == null) {
            printWriter.println("\t\t");
            printWriter.println("\t\tapplicationContext.getOptions().addPlugin(new Plugin<HttpEndpoint>() {");
            printWriter.println("\t\t\t@Override");
            printWriter.println("\t\t\tpublic boolean preProcess(AioSession session, HttpEndpoint httpEndpoint) {");
            printWriter.println("\t\t\t\tSystem.out.println(httpEndpoint.getMethod() + \" \" + httpEndpoint.getUri() + \" - [成为赞助商解锁Feat Cloud：https://smartboot.tech/feat/sponsors/ ]\");");
            printWriter.println("\t\t\t\treturn true;");
            printWriter.println("\t\t\t}");
            printWriter.println("\t\t});");
        }
    }

    @Override
    public void serializePostConstruct() {
        printWriter.println("\t\tfor (CloudService service : services) {");
        printWriter.println("\t\t\tservice.postConstruct(applicationContext);");
        printWriter.println("\t\t}");
        if (otlp.enabled) {
            // OtlpRuntime lives in the optional Starter jar, so the annotation processor
            // cannot see its @PostConstruct method. Invoke the lifecycle callback
            // explicitly; this runs before serializeRouter(), so the SDK is ready before
            // the first request is routed.
            printWriter.println("\t\tif (featOtlpRuntime != null) {");
            printWriter.println("\t\t\tfeatOtlpRuntime.start();");
            printWriter.println("\t\t}");
        }
    }

    @Override
    public void serializeDestroy() {
        printWriter.println("\t\ttry {");
        printWriter.println("\t\t\tfor (CloudService service : services) {");
        printWriter.println("\t\t\t\tservice.destroy();");
        printWriter.println("\t\t\t}");
        printWriter.println("\t\t} finally {");
        if (otlp.enabled) {
            printWriter.println("\t\t\ttry {");
        }
        extensions.forEach(Serializer::serializeDestroy);
        if (otlp.enabled) {
            printWriter.println("\t\t\t} finally {");
            printWriter.println("\t\t\t\t// Close the OtlpRuntime bean last: the SDK must stay alive while other services shut down.");
            printWriter.println("\t\t\t\tif (featOtlpRuntime != null) featOtlpRuntime.close();");
            printWriter.println("\t\t\t}");
        }
        printWriter.println("\t\t}");
    }
}
