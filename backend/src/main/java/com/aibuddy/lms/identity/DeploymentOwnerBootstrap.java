package com.aibuddy.lms.identity;

import jakarta.validation.Validator;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Opt-in startup provisioning for an installation with no owner. Never rotates an existing credential. */
@Component
@ConditionalOnWebApplication
@ConditionalOnProperty(name = "AI_BUDDY_BOOTSTRAP_OWNER", havingValue = "true")
class DeploymentOwnerBootstrap implements ApplicationRunner {
    private final IdentityService identities;
    private final Validator validator;
    private final Environment environment;

    DeploymentOwnerBootstrap(IdentityService identities, Validator validator, Environment environment) {
        this.identities = identities;
        this.validator = validator;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        var owner = new AdminBootstrap.Admin(environment.getProperty("AI_BUDDY_OWNER_NAME", "").strip(),
                IdentityRules.email(environment.getProperty("AI_BUDDY_OWNER_EMAIL", "")));
        String password = environment.getProperty("AI_BUDDY_OWNER_PASSWORD", "");
        if (!validator.validate(owner).isEmpty() || password.isBlank()) {
            throw new IllegalStateException("Configure the deployment owner name, email and password in the secret store.");
        }
        try {
            identities.bootstrap(owner.name(), owner.email(), password);
        } catch (IdentityProblem failure) {
            if (!"BOOTSTRAP_COMPLETE".equals(failure.code())) throw failure;
        }
    }
}
