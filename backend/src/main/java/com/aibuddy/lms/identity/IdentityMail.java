package com.aibuddy.lms.identity;

import java.net.URI;
import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnWebApplication
class IdentityMail {
    private static final Logger LOG = LoggerFactory.getLogger(IdentityMail.class);
    private final TaskExecutor executor;
    private final JavaMailSender sender;
    private final URI origin;
    private final String from;

    IdentityMail(@Qualifier("identityMailExecutor") TaskExecutor executor, JavaMailSender sender,
                 @Value("${ai-buddy.identity.web-origin}") URI origin,
                 @Value("${ai-buddy.identity.from}") String from, Environment environment) {
        boolean local = environment.acceptsProfiles(Profiles.of("local"));
        boolean localHttp = local && "http".equals(origin.getScheme())
                && Set.of("127.0.0.1", "localhost").contains(origin.getHost() == null ? "" : origin.getHost());
        if ((!localHttp && !"https".equals(origin.getScheme())) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/")) || from.isBlank()) {
            throw new IllegalArgumentException("Configure the AI Buddy web origin and sender address.");
        }
        this.executor = executor;
        this.sender = sender;
        this.origin = origin;
        this.from = from;
    }

    @TransactionalEventListener
    void sendAfterCommit(IdentityService.IdentityEmail message) {
        queue(() -> send(message));
    }

    @TransactionalEventListener
    void sendAdminAfterCommit(IdentityService.AdminInvitationEmail event) {
        queue(() -> {
            URI link = origin.resolve("/activate-admin#token=" + event.rawToken());
            deliver(event.recipient(), "Activate your AI Buddy administrator account",
                    "Administrator email: " + event.recipient() + "\nTemporary password: " + event.temporaryPassword()
                    + "\n\nOpen this one-time link and choose a different password before signing in:\n" + link
                    + "\n\nThis invitation expires in " + IdentityStore.Purpose.INVITE.minutes + " minutes."
                    + "\nIf you did not expect this message, ignore it.");
        });
    }

    private void queue(Runnable delivery) {
        try {
            executor.execute(delivery);
        } catch (TaskRejectedException ex) {
            LOG.warn("Identity mail queue is full; use the resend flow.");
        }
    }

    private void send(IdentityService.IdentityEmail event) {
        URI link = origin.resolve(event.purpose().page + "#token=" + event.rawToken());
        deliver(event.recipient(), event.purpose().subject, "Open this one-time link in AI Buddy:\n" + link
                + "\n\nThis link expires in " + event.purpose().minutes + " minutes."
                + "\nIf you did not expect this message, ignore it.");
    }

    private void deliver(String recipient, String subject, String body) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        try {
            sender.send(message);
        } catch (MailException ex) {
            LOG.warn("Identity mail delivery failed; use the resend flow.");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication
    static class MailExecutor {
        @Bean
        ThreadPoolTaskExecutor identityMailExecutor() {
            var executor = new ThreadPoolTaskExecutor();
            executor.setCorePoolSize(2);
            executor.setMaxPoolSize(2);
            executor.setQueueCapacity(64);
            executor.setThreadNamePrefix("identity-mail-");
            executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
            return executor;
        }
    }
}
