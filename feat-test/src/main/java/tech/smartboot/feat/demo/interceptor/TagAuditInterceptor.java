package tech.smartboot.feat.demo.interceptor;

import tech.smartboot.feat.cloud.annotation.Bean;

@Bean
public class TagAuditInterceptor extends BaseAuditInterceptor {

    @Override
    protected String tag() {
        return "tag";
    }
}
