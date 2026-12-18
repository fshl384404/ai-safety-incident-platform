package edu.course.aisafety;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
public class AiSafetyApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiSafetyApplication.class, args);
    }
}

