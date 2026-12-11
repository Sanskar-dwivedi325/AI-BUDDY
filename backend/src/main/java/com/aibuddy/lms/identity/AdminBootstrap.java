package com.aibuddy.lms.identity;

import java.util.Arrays;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.beans.factory.annotation.Value;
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
    private final String defaultEmail;

    AdminBootstrap(IdentityService identities, Validator validator,
                   @Value("${AI_BUDDY_OWNER_EMAIL:}") String defaultEmail) {
        this.identities = identities;
        this.validator = validator;
        this.defaultEmail = defaultEmail;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        var console = System.console();
        if (console == null) {
            throw new IllegalStateException("Admin bootstrap requires an interactive terminal.");
        }
        boolean transfer = arguments.containsOption("transfer-owner");
        String name = transfer ? "Owner" : console.readLine("Administrator name: ");
        String email = defaultEmail.isBlank()
                ? console.readLine("Owner email: ")
                : console.readLine("Owner email [%s]: ", defaultEmail);
        if (email != null && email.isBlank() && !defaultEmail.isBlank()) email = defaultEmail;
        if (email == null || !validator.validate(new Admin(name, IdentityRules.email(email))).isEmpty()) {
            throw new IllegalArgumentException("Enter a valid administrator name and email.");
        }
        char[] password = console.readPassword(transfer ? "Current owner password: " : "New owner password: ");
        if (password == null) {
            throw new IllegalArgumentException("No password was provided.");
        }
        try {
            if (transfer) {
                identities.transferOwner(IdentityRules.email(email), new String(password));
                console.printf("Administrator ownership updated.%n");
            } else {
                identities.bootstrap(name, IdentityRules.email(email), new String(password));
                console.printf("Administrator bootstrap completed.%n");
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
