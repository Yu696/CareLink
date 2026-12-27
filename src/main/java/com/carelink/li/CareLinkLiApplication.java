package com.carelink.li;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.carelink.li.mapper")
public class CareLinkLiApplication {

    public static void main(String[] args) {
        SpringApplication.run(CareLinkLiApplication.class, args);
    }
}
