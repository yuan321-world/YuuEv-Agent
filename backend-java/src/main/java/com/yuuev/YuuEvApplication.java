package com.yuuev;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@MapperScan("com.yuuev.mapper")
@ConfigurationPropertiesScan
public class YuuEvApplication {

    public static void main(String[] args) {
        SpringApplication.run(YuuEvApplication.class, args);
    }
}
