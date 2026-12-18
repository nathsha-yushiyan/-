package com.machining.aps;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan(basePackages = "com.machining.aps", annotationClass = Mapper.class)
public class MachiningApsApplication {

    public static void main(String[] args) {
        SpringApplication.run(MachiningApsApplication.class, args);
    }
}
