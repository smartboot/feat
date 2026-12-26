package tech.smartboot.feat.cloud.aot.serializer;

import com.alibaba.fastjson2.JSONPath;
import tech.smartboot.feat.cloud.aot.SerializerUtils;
import tech.smartboot.feat.core.common.exception.FeatException;

import javax.annotation.processing.ProcessingEnvironment;

/** AOT has no dependency on the optional Starter. A signal with a runtime
 * placeholder must be treated as potentially enabled during generation. */
final class OtlpConfig {
    static final String TYPE = "tech.smartboot.feat.otlp.OtlpRuntime";
    static final String BEAN = "otlpRuntime";
    private static final String PREFIX = "feat.observability.otlp.";
    final boolean enabled;
    final boolean traces;
    final boolean metrics;
    final boolean dynamicTraces;
    private final Object tracesValue;
    private final Object metricsValue;

    OtlpConfig(ProcessingEnvironment env, String config) {
        enabled = literalFlag(JSONPath.eval(config, "$.feat.observability.otlp.enabled"), "enabled", false);
        tracesValue = JSONPath.eval(config, "$.feat.observability.otlp.traces");
        metricsValue = JSONPath.eval(config, "$.feat.observability.otlp.metrics");
        dynamicTraces = enabled && placeholder(tracesValue, "traces");
        traces = enabled && (dynamicTraces || literalFlag(tracesValue, "traces", true));
        metrics = enabled && (placeholder(metricsValue, "metrics") || literalFlag(metricsValue, "metrics", false));
        if (!enabled) {
            return;
        }
        if (env.getElementUtils().getTypeElement(TYPE) == null) {
            throw new FeatException(PREFIX + "enabled requires feat-otlp-starter on the compile and runtime classpath");
        }
        if (literalFlag(JSONPath.eval(config, "$.feat.observability.otlp.logs"), "logs", false)) {
            throw new FeatException(PREFIX + "logs is not supported yet");
        }
        if (!traces && !metrics) {
            throw new FeatException("feat.observability.otlp requires traces or metrics");
        }
    }

    String tracesExpression() {
        return SerializerUtils.resolveBoolProperty(tracesValue == null ? true : tracesValue);
    }

    String metricsExpression() {
        return SerializerUtils.resolveBoolProperty(metricsValue == null ? false : metricsValue);
    }

    private static boolean literalFlag(Object value, String key, boolean fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean || (value instanceof String
                && ("true".equalsIgnoreCase((String) value) || "false".equalsIgnoreCase((String) value)))) {
            return Boolean.parseBoolean(value.toString());
        }
        throw new FeatException(PREFIX + key + " must be a YAML boolean (true or false)");
    }

    private static boolean placeholder(Object value, String key) {
        if (value instanceof String && ((String) value).startsWith("${")) {
            // Property names become Java string literals in SerializerUtils.
            // Validate their syntax and optional boolean default before code generation.
            if (!((String) value).matches("\\$\\{[A-Za-z0-9_.-]+(?::(?i:true|false))?\\}")) {
                throw new FeatException(PREFIX + key + " must use a valid boolean placeholder: ${name:true} or ${name:false}");
            }
            return true;
        }
        return false;
    }
}
