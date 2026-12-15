package com.yimu.aps;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan(basePackages = "com.yimu.aps", annotationClass = Mapper.class)
public class YimuApsApplication {

    public static void main(String[] args) {
        SpringApplication.run(YimuApsApplication.class, args);
    }
}
