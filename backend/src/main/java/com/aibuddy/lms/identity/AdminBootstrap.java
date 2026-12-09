package com.aibuddy.lms.identity;

import java.util.Arrays;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("bootstrap")
@ConditionalOnNotWebApplication
class AdminBootstrap implements ApplicationRunner {
    private record Admin(@NotBlank @Size(max = 120) String name,
                         @NotBlank @Size(max = 254) @Email String email) {}

    private final IdentityService identities;
    private final Validator validator;

    AdminBootstrap(IdentityService identities, Validator validator) {
        this.identities = identities;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        var console = System.console();
        if (console == null) {
            throw new IllegalStateException("Admin bootstrap requires an interactive terminal.");
        }
        String name = console.readLine("Administrator name: ");
        String email = console.readLine("Administrator email: ");
        if (email == null || !validator.validate(new Admin(name, IdentityRules.email(email))).isEmpty()) {
            throw new IllegalArgumentException("Enter a valid administrator name and email.");
        }
        char[] password = console.readPassword("Administrator password: ");
        if (password == null) {
            throw new IllegalArgumentException("No password was provided.");
        }
        try {
            identities.bootstrap(name, IdentityRules.email(email), new String(password));
            console.printf("Administrator bootstrap completed.%n");
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
