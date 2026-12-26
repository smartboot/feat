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
import tech.smartboot.feat.cloud.AsyncBodyReadUpgrade;
import tech.smartboot.feat.cloud.AsyncResponse;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.InterceptorMapping;
import tech.smartboot.feat.cloud.annotation.Param;
import tech.smartboot.feat.cloud.annotation.PathParam;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;
import tech.smartboot.feat.cloud.annotation.mcp.McpEndpoint;
import tech.smartboot.feat.cloud.aot.controller.JsonSerializer;
import tech.smartboot.feat.core.common.ByteTree;
import tech.smartboot.feat.core.common.FeatUtils;
import tech.smartboot.feat.core.common.HeaderValue;
import tech.smartboot.feat.core.common.exception.FeatException;
import tech.smartboot.feat.core.server.HttpRequest;
import tech.smartboot.feat.core.server.HttpResponse;
import tech.smartboot.feat.core.server.Session;
import tech.smartboot.feat.core.server.impl.HttpEndpoint;
import tech.smartboot.feat.router.Context;
import tech.smartboot.feat.router.RouterHandler;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * @author 三刀
 * @version v1.0 7/23/25
 */
public final class ControllerSerializer extends AbstractSerializer {
    private static final int RETURN_TYPE_VOID = 0;
    private static final int RETURN_TYPE_STRING = 1;
    private static final int RETURN_TYPE_OBJECT = 2;
    private static final int RETURN_TYPE_BYTE_ARRAY = 3;
    private static final int RETURN_TYPE_ROUTER_HANDLER = 4;
    private final Map<String, String> bytesCache = new HashMap<>();
    private final McpEndpointSerializer mcpEndpointSerializer;
    private final McpEndpointSerializer.McpServerOption mcpServerOption;
    private final OtlpConfig otlp;

    public ControllerSerializer(ProcessingEnvironment processingEnv, String config, Element element, String classSuffix) throws IOException {
        super(processingEnv, config, element, classSuffix);
        otlp = new OtlpConfig(processingEnv, config);
        McpEndpoint mcpEndpoint = element.getAnnotation(McpEndpoint.class);
        mcpServerOption = new McpEndpointSerializer.McpServerOption();
        if (mcpEndpoint != null) {
            mcpServerOption.init(mcpEndpoint);
        } else {
            mcpServerOption.isDefault = true;
            mcpServerOption.enable = !"false".equals(JSONPath.eval(config, "$.server.mcp.server.enable"));
        }
        mcpEndpointSerializer = new McpEndpointSerializer(processingEnv, mcpServerOption, element, getPrintWriter());
    }

    public boolean rootMcpEnable() {
        return mcpServerOption.isDefault && mcpServerOption.enable;
    }

    @Override
    public void serializeImport() {
        mcpEndpointSerializer.serializeImport();
        super.serializeImport();
        printWriter.println("import " + HeaderValue.class.getName() + ";");
        printWriter.println("import " + RouterHandler.class.getName() + ";");
        printWriter.println("import " + HttpEndpoint.class.getName() + ";");
        printWriter.println("import " + IOException.class.getName() + ";");
        printWriter.println("import " + AsyncBodyReadUpgrade.class.getName() + ";");
        printWriter.println("import " + FeatUtils.class.getName() + ";");
    }

    @Override
    public void serializeProperty() {
        super.serializeProperty();
        mcpEndpointSerializer.serializeProperty();
    }

    @Override
    public void serializeAutowired() {
        mcpEndpointSerializer.serializeAutowired();
        super.serializeAutowired();
    }

    @Override
    public void serializePostConstruct() {
        super.serializePostConstruct();
        mcpEndpointSerializer.serializePostConstruct();
    }

    @Override
    public void serializeRouter() throws IOException {
        Controller controller = element.getAnnotation(Controller.class);
        if (otlp.dynamicTraces) {
            // Capture once when routes are registered; do not look up a Bean per request.
            printWriter.println("\t\tfinal boolean featOtlpTraceEnabled = ((" + OtlpConfig.TYPE
                    + ") applicationContext.getBean(\"" + OtlpConfig.BEAN + "\")).isTracingEnabled();");
        }
        //遍历所有方法,获得RequestMapping注解
        String basePath = controller.value();
        if (!FeatUtils.startsWith(basePath, "/")) {
            basePath = "/" + basePath;
        }
        for (Element se : element.getEnclosedElements()) {
            RequestMapping requestMapping = se.getAnnotation(RequestMapping.class);
            if (requestMapping != null) {
                String requestURL = requestMapping.value();
                if (basePath.endsWith("/") && requestURL.startsWith("/")) {
                    requestURL = basePath + requestURL.substring(1);
                } else if (basePath.endsWith("/") && !requestURL.startsWith("/") || !basePath.endsWith("/") && requestURL.startsWith("/") || requestURL.isEmpty()) {
                    requestURL = basePath + requestURL;
                } else {
                    requestURL = basePath + "/" + requestURL;
                }
                // 将路径参数格式从 "{param}" 转换为 ":param" 格式,该特性不在feat core中实现，保持底层的简洁、高效
                // 例如: 将 /user/{id}/ 转换为 /user/:id/
                requestURL = requestURL.replace("/{", "/:").replace("}/", "/");
                // 处理路径末尾的参数情况，如 /user/{id} 转换为 /user/:id
                if (requestURL.endsWith("}")) {
                    requestURL = requestURL.substring(0, requestURL.length() - 1);
                }

                if (FeatUtils.isBlank(requestURL)) {
                    throw new FeatException("the value of RequestMapping on " + element.getSimpleName() + "@" + se.getSimpleName() + " is not allowed to be empty.");
                }

                StringBuilder routeMethods = new StringBuilder(", new String[]{");
                for (RequestMethod httpMethod : requestMapping.method()) {
                    routeMethods.append("\"").append(httpMethod.name()).append("\", ");
                }
                if (requestMapping.method().length > 0) {
                    routeMethods.setCharAt(routeMethods.length() - 2, '}');
                    routeMethods.setLength(routeMethods.length() - 1);
                } else {
                    routeMethods.setLength(0);
                }

                TypeMirror returnType = ((ExecutableElement) se).getReturnType();
                int returnTypeInt = -1;
                if (returnType.toString().equals("void")) {
                    returnTypeInt = RETURN_TYPE_VOID;
                } else if (String.class.getName().equals(returnType.toString())) {
                    returnTypeInt = RETURN_TYPE_STRING;
                } else if ("byte[]".equals(returnType.toString())) {
                    returnTypeInt = RETURN_TYPE_BYTE_ARRAY;
                } else if (RouterHandler.class.getName().equals(returnType.toString())) {
                    returnTypeInt = RETURN_TYPE_ROUTER_HANDLER;
                } else {
                    returnTypeInt = RETURN_TYPE_OBJECT;
                }

//                printWriter.println("\t\tif (applicationContext.getOptions().devMode()) {");
                printWriter.println("\t\tprintRouter(\"" + requestURL + "\", \"" + element.getSimpleName() + "\", \"" + se.getSimpleName() + "\");");
//                printWriter.println("\t\t}");
                if (!requestURL.contains(":") && !requestURL.contains("*") && requestURL.length() < ByteTree.MAX_DEPTH) {
                    printWriter.println("\t\tapplicationContext.getOptions().getUriByteTree().addNode(\"" + requestURL + "\");");
                }
                if (returnTypeInt == RETURN_TYPE_ROUTER_HANDLER) {
                    serializeRouterHandlerRoute(se, requestURL, routeMethods.toString());
                    continue;
                }
                boolean async = returnTypeInt == RETURN_TYPE_OBJECT && AsyncResponse.class.getName().equals(returnType.toString());
                String wrapper = otlp.enabled
                        ? "((" + OtlpConfig.TYPE + ") applicationContext.getBean(\"" + OtlpConfig.BEAN
                        + "\")).instrument(\"" + requestURL + "\", " + async + ", " : "";
                if (async) {
                    printWriter.println("\t\trouter.route(\"" + requestURL + "\"" + routeMethods + ", " + wrapper + "new " + RouterHandler.class.getName() + "()  {");
                    printWriter.println("\t\t\t@Override");
                    printWriter.println("\t\t\tpublic void handle(" + Context.class.getName() + " ctx) throws Throwable {");
                    printWriter.println();
                    printWriter.println("\t\t\t}");
                    printWriter.println();
                    printWriter.println("\t\t\t@Override");
                    printWriter.println("\t\t\tpublic void handle(" + Context.class.getName() + " ctx, " + CompletableFuture.class.getName() + "<Void> completableFuture) throws Throwable {");
                } else {
                    printWriter.println("\t\trouter.route(\"" + requestURL + "\"" + routeMethods + ", " + wrapper + "new RouterHandler() {");
                    printWriter.println("\t\t\t@Override");
                    printWriter.println("\t\t\tpublic void handle(" + Context.class.getName() + " ctx) throws Throwable {");
                }

                boolean hasBody = false;

                boolean first = true;
                StringBuilder newParams = new StringBuilder();
                StringBuilder params = new StringBuilder();
                int i = 0;
                VariableElement structParam = null;
                for (VariableElement param : ((ExecutableElement) se).getParameters()) {
                    if (first) {
                        first = false;
                    } else {
                        params.append(", ");
                    }
                    final String paramType = param.asType().toString();
                    if (paramType.equals(HttpRequest.class.getName())) {
                        params.append("ctx.Request");
                    } else if (paramType.equals(HttpResponse.class.getName())) {
                        params.append("ctx.Response");
                    } else if (paramType.equals(Session.class.getName())) {
                        params.append("ctx.session()");
                    } else if (paramType.equals(Context.class.getName())) {
                        params.append("ctx");
                    } else if (param.getAnnotation(PathParam.class) != null) {
                        PathParam pathParam = param.getAnnotation(PathParam.class);
                        if (paramType.equals(String.class.getName())) {
                            params.append("ctx.pathParam(\"").append(pathParam.value()).append("\")");
                        } else if (paramType.equals(Integer.class.getName()) || paramType.equals(int.class.getName())) {
                            params.append("FeatUtils.toInt(ctx.pathParam(\"").append(pathParam.value()).append("\"), 0)");
                        } else if (paramType.equals(Long.class.getName()) || paramType.equals(long.class.getName())) {
                            params.append("FeatUtils.toLong(ctx.pathParam(\"").append(pathParam.value()).append("\"), 0)");
                        } else {
                            throw new FeatException(paramType + " is unSupport for @PathParam now!");
                        }
                    } else if (structParam != null) {
                        throw new FeatException("使用方式不当," + structParam + "不能与" + param + "同时使用");
                    } else {
                        Param paramAnnotation = param.getAnnotation(Param.class);
                        // json 直接转结构体对象，先只支持List
                        if (paramAnnotation == null) {
                            if (i > 0) {
                                throw new FeatException("使用方式不当," + param + "不能与@Param同时使用");
                            }
                            if (paramType.startsWith(List.class.getName())) {
                                int start = paramType.indexOf("<");
                                int end = paramType.indexOf(">");
                                String str = paramType.substring(start + 1, end);
                                newParams.append("\t\t\t\t").append(paramType).append(" param").append(i).append(" = toJsonArray(ctx.Request).toList(").append(str).append(".class);");
                            } else if (!paramType.startsWith("java.")) {
                                newParams.append("\t\t\t\tJSONObject jsonObject = getParams(ctx.Request);\n");
                                newParams.append("\t\t\t\t").append(paramType).append(" param").append(i).append(" = jsonObject.to(").append(paramType).append(".class);");
                            } else {
                                throw new FeatException("the param of " + element.getSimpleName() + "@" + se.getSimpleName() + " is not allowed to be empty.");
                            }
                            params.append("param").append(i);
                            structParam = param;
                            hasBody = true;
                            continue;
                        }
                        if (i == 0) {
                            hasBody = true;
                            newParams.append("\t\t\t\tJSONObject jsonObject = getParams(ctx.Request);\n");
                        }
                        newParams.append("\t\t\t\t");
                        String paramName = paramAnnotation.value();
                        if (FeatUtils.isBlank(paramName)) {
                            paramName = param.getSimpleName().toString();
                        }
                        if (paramType.startsWith(List.class.getName())) {
                            String type = paramType.substring(paramType.indexOf("<") + 1, paramType.indexOf(">"));
                            newParams.append(paramType).append(" param").append(i).append(" = jsonObject.getList(\"").append(paramName).append("\", ").append(type).append(".class);");
                        } else {
                            newParams.append(paramType).append(" param").append(i).append(" = jsonObject.getObject(\"").append(paramName).append("\", ").append(paramType).append(".class);");
                        }
                        params.append("param").append(i);
                        i++;
                    }
//                                printWriter.println("req.getParam(\"" + param.getSimpleName() + "\")");
                }
                if (newParams.length() > 0) {
                    printWriter.println(newParams);
                }

                switch (returnTypeInt) {
                    case RETURN_TYPE_VOID:
                        printWriter.print("\t\t\t\tbean." + se.getSimpleName() + "(");
                        break;
                    case RETURN_TYPE_STRING:
                        printWriter.print("\t\t\t\tString rst = bean." + se.getSimpleName() + "(");
                        break;
                    case RETURN_TYPE_BYTE_ARRAY:
                        printWriter.print("\t\t\t\tbyte[] bytes = bean." + se.getSimpleName() + "(");
                        break;
                    case RETURN_TYPE_OBJECT:
                        printWriter.print("\t\t\t\t" + returnType + " rst = bean." + se.getSimpleName() + "(");
                        break;
                    default:
                        throw new RuntimeException("不支持的返回类型");
                }
                printWriter.append(params).println(");");
                boolean gzip = controller.gzip();
                int gzipThreshold = controller.gzipThreshold();
                if (Boolean.parseBoolean(getFeatYamlValue("$.server.gzip"))) {
                    gzip = true;
                    gzipThreshold = FeatUtils.toInt(getFeatYamlValue("$.server.gzipThreshold"), gzipThreshold);
                }
                switch (returnTypeInt) {
                    case RETURN_TYPE_VOID:
                        break;
                    case RETURN_TYPE_STRING:
                        printWriter.println("\t\t\t\tbyte[] bytes = rst.getBytes(UTF_8); ");
                    case RETURN_TYPE_BYTE_ARRAY:
                        if (gzip) {
                            printWriter.println("\t\t\t\tif(bytes.length > " + gzipThreshold + ") {");
                            printWriter.println("\t\t\t\t\tbytes = " + FeatUtils.class.getName() + ".gzip(bytes);");
                            printWriter.println("\t\t\t\t\tctx.Response.setHeader(\"Content-Encoding\", \"gzip\");");
                            printWriter.println("\t\t\t\t}");
                        }
                        printWriter.println("\t\t\t\tctx.Response.setContentLength(bytes.length);");
                        printWriter.println("\t\t\t\tctx.Response.write(bytes);");
                        break;
                    case RETURN_TYPE_OBJECT:
                        if (AsyncResponse.class.getName().equals(returnType.toString())) {
                            if (otlp.dynamicTraces) {
                                printWriter.println("\t\t\t\tif (featOtlpTraceEnabled) {");
                            }
                            if (otlp.traces) {
                                printWriter.println("\t\t\t\t" + AsyncResponse.class.getName()
                                        + " featOtlpResponse = new " + AsyncResponse.class.getName() + "();");
                                printWriter.println("\t\t\t\t" + CompletableFuture.class.getName()
                                        + "<Void> featOtlpSerialized = new " + CompletableFuture.class.getName() + "<>();");
                                serializeAsyncResponse("featOtlpResponse", "featOtlpSerialized", gzip, gzipThreshold);
                                printWriter.println("\t\t\t\t" + OtlpConfig.TYPE + ".bindAsyncCompletion(rst.getFuture(), "
                                        + "featOtlpResponse.getFuture(), featOtlpSerialized, completableFuture);");
                            }
                            if (otlp.dynamicTraces) {
                                printWriter.println("\t\t\t\t} else {");
                            }
                            if (!otlp.traces || otlp.dynamicTraces) {
                                serializeAsyncResponse("rst", "completableFuture", gzip, gzipThreshold);
                            }
                            if (otlp.dynamicTraces) {
                                printWriter.println("\t\t\t\t}");
                            }
                        } else if (int.class.getName().equals(returnType.toString())) {
                            printWriter.println("\t\t\t\twriteInt(ctx.Response.getOutputStream(), rst);");
                        } else if (boolean.class.getName().equals(returnType.toString())) {
                            printWriter.println("\t\t\t\tctx.Response.setContentType(HeaderValue.ContentType.APPLICATION_JSON);");
                            printWriter.println("\t\t\t\tif (rst) {");
                            printWriter.println("\t\t\t\tctx.Response.setContentLength(4);");
                            printWriter.println("\t\t\t\t} else {");
                            printWriter.println("\t\t\t\tctx.Response.setContentLength(5);");
                            printWriter.println("\t\t\t\t}");
                            printWriter.println("\t\t\t\twriteBool(ctx.Response.getOutputStream(), rst);");
                        } else {
                            printWriter.println("\t\t\t\tjava.io.ByteArrayOutputStream os = getOutputStream();");
                            JsonSerializer jsonSerializer = new JsonSerializer(printWriter);
                            jsonSerializer.serialize(returnType, "rst", 0, null);
                            bytesCache.putAll(jsonSerializer.getByteCache());
                            printWriter.println("\t\t\t\tctx.Response.setContentType(HeaderValue.ContentType.APPLICATION_JSON);");
                            if (gzip) {
                                printWriter.println("\t\t\t\tbyte[] bytes = os.toByteArray();");
                                printWriter.println("\t\t\t\tif (bytes.length > " + gzipThreshold + ") {");
                                printWriter.println("\t\t\t\t\tbytes = " + FeatUtils.class.getName() + ".gzip(bytes);");
                                printWriter.println("\t\t\t\t\tctx.Response.setHeader(\"Content-Encoding\", \"gzip\");");
                                printWriter.println("\t\t\t\t}");
                                printWriter.println("\t\t\t\tctx.Response.setContentLength(bytes.length);");
                                printWriter.println("\t\t\t\tctx.Response.write(bytes);");
                            } else {
                                printWriter.println("\t\t\t\tctx.Response.setContentLength(os.size());");
                                printWriter.println("\t\t\t\tos.writeTo(ctx.Response.getOutputStream());");
                            }
                        }

//                            System.out.println("typeMirror:" + stringBuilder);
//                            printWriter.println("        byte[] bytes=JSON.toJSONBytes(rst); ");
//                            printWriter.println("        ctx.Response.setContentLength(bytes.length);");
//                            printWriter.println("        ctx.Response.write(bytes);");
                        break;
//                        case RETURN_TYPE_OBJECT:
//                            writeJsonObject(writer,returnType);
//                            printWriter.println("        byte[] bytes=JSON.toJSONBytes(rst); ");
//                            printWriter.println("        ctx.Response.setContentLength(bytes.length);");
//                            printWriter.println("        ctx.Response.write(bytes);");
//                            break;
                    default:
                        throw new RuntimeException("不支持的返回类型");
                }
                printWriter.println("\t\t\t}");

                if (hasBody) {
                    printWriter.println("\t\t\t@Override");
                    printWriter.println("\t\t\tpublic void onHeaderComplete(HttpEndpoint request) throws IOException {");
                    printWriter.println("\t\t\t\tbodyAsyncRead(request);");
                    printWriter.println("\t\t\t}");
                }
                printWriter.println(otlp.enabled ? "\t\t}));" : "\t\t});");
            }
        }

        if (mcpServerOption.enable) {
            mcpEndpointSerializer.serializeRouter();
        }
        addInterceptor();
    }

    private void serializeAsyncResponse(String response, String completion, boolean gzip, int threshold) {
        if (gzip) {
            printWriter.println("\t\t\t\tgzipResponse(" + response + ", ctx, " + completion + ", " + threshold + ");");
        } else {
            printWriter.println("\t\t\t\tresponse(" + response + ", ctx, " + completion + ");");
        }
    }

    /**
     * 返回 {@link RouterHandler} 的控制器方法：工厂方法模式。
     * <p>
     * 生成的代码在路由注册阶段（autowired/postConstruct 之后）调用工厂方法一次，
     * 返回值直接注册进 Router。由此，注解路由也能拿到完整的连接生命周期：
     * onHeaderComplete/handle/onClose 直接派发到返回的实例（在途断开时
     * SESSION_CLOSED 回调 onClose）。
     * <p>
     * 工厂方法签名约束：无参数（编译期校验）；返回值必须是无状态单例，所有连接共享。
     */
    private void serializeRouterHandlerRoute(Element se, String requestURL, String routeMethods) {
        List<? extends VariableElement> parameters = ((ExecutableElement) se).getParameters();
        if (!parameters.isEmpty()) {
            throw new FeatException("the RouterHandler factory method " + element.getSimpleName() + "@" + se.getSimpleName() + " must have no parameters.");
        }
        printWriter.println("\t\trouter.route(\"" + requestURL + "\"" + routeMethods + ", bean." + se.getSimpleName() + "());");
    }

    private void addInterceptor() {
        for (Element se : element.getEnclosedElements()) {
            for (AnnotationMirror mirror : se.getAnnotationMirrors()) {
                if (!InterceptorMapping.class.getName().equals(mirror.getAnnotationType().toString())) {
                    continue;
                }
                String patterns = "";

                for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry : mirror.getElementValues().entrySet()) {
                    ExecutableElement k = entry.getKey();
                    AnnotationValue v = entry.getValue();
                    if ("value".equals(k.getSimpleName().toString())) {
                        patterns = v.getValue().toString();
                    }
                }
                printWriter.append("\t\trouter.addInterceptors(java.util.Arrays.asList(").append(patterns).append(")").append(", bean." + se.getSimpleName() + "()");
                printWriter.println(");");
            }
        }
    }

    @Override
    public void serializeBytePool() {
        if (!bytesCache.isEmpty()) {
            for (Map.Entry<String, String> entry : bytesCache.entrySet()) {
                printWriter.println("\t" + entry.getValue());
            }
        }
    }
}
