package tech.smartboot.feat.cloud.aot.serializer;

import com.alibaba.fastjson2.JSONPath;
import tech.smartboot.feat.core.common.exception.FeatException;

import javax.annotation.processing.ProcessingEnvironment;

/** Compile-time flags only; AOT deliberately has no dependency on the optional Starter. */
final class OtlpConfig {
    static final String TYPE = "tech.smartboot.feat.otlp.OtlpRuntime";
    static final String BEAN = "__feat_otlp_runtime";
    final boolean enabled;
    final boolean traces;
    final boolean metrics;

    OtlpConfig(ProcessingEnvironment env, String config) {
        enabled = flag(JSONPath.eval(config, "$.feat.observability.otlp.enabled"), "enabled", false);
        traces = enabled && flag(JSONPath.eval(config, "$.feat.observability.otlp.traces"), "traces", true);
        metrics = enabled && flag(JSONPath.eval(config, "$.feat.observability.otlp.metrics"), "metrics", false);
        if (!enabled) {
            return;
        }
        if (env.getElementUtils().getTypeElement(TYPE) == null) {
            throw new FeatException("feat.observability.otlp.enabled requires feat-otlp-starter on the compile and runtime classpath");
        }
        if (flag(JSONPath.eval(config, "$.feat.observability.otlp.logs"), "logs", false)) {
            throw new FeatException("feat.observability.otlp.logs is not supported yet");
        }
        if (!traces && !metrics) {
            throw new FeatException("feat.observability.otlp requires traces or metrics");
        }
    }

    private static boolean flag(Object value, String key, boolean fallback) {
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Boolean)) {
            throw new FeatException("feat.observability.otlp." + key + " must be a YAML boolean");
        }
        return (Boolean) value;
    }
}
