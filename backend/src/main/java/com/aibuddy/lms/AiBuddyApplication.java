package com.aibuddy.lms;

import java.util.Arrays;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class AiBuddyApplication {
    public static void main(String[] args) {
        if (args.length > 0 && "bootstrap-admin".equals(args[0])) {
            var bootstrap = new SpringApplication(AiBuddyApplication.class);
            bootstrap.setWebApplicationType(WebApplicationType.NONE);
            bootstrap.setAdditionalProfiles("bootstrap");
            SpringApplication.exit(bootstrap.run(Arrays.copyOfRange(args, 1, args.length)));
        } else {
            SpringApplication.run(AiBuddyApplication.class, args);
        }
    }
}
