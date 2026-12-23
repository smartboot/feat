package com.example.tasks;

import tech.smartboot.feat.cloud.FeatCloud;
import tech.smartboot.feat.cloud.annotation.Bean;

@Bean
public class Bootstrap {
    public static void main(String[] args) {
        FeatCloud.cloudServer().listen(18089);
    }
}
