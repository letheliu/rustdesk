package com.hhjc.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class HhjcApiApplication {
    public static void main(String[] args) {
        if (args.length > 0 && "admin".equals(args[0])) {
            System.exit(AdminCli.run(args, System.in, System.out));
        }
        SpringApplication.run(HhjcApiApplication.class, args);
    }
}
