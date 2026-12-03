package com.remote.auth.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthMailService {

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final String senderAddress;

    public AuthMailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${remodesk.mail.from:}") String senderAddress
    ) {
        this.mailSenderProvider = mailSenderProvider;
        this.senderAddress = senderAddress;
    }

    public void sendVerificationEmail(String email, String token) {
        send(
                email,
                "RemoDesk — подтверждение электронной почты",
                """
                Добро пожаловать в RemoDesk!

                Для подтверждения электронной почты используйте следующий токен:

                %s

                Токен действителен в течение 30 минут.

                Если вы не регистрировались в RemoDesk, проигнорируйте это письмо.

                Команда RemoDesk
                """.formatted(token)
        );
    }

    public void sendPasswordResetEmail(String email, String token) {
        send(
                email,
                "RemoDesk — восстановление пароля",
                """
                Получен запрос на восстановление пароля вашего аккаунта RemoDesk.

                Токен восстановления:

                %s

                Токен действителен в течение 30 минут и может быть использован только один раз.

                Если вы не запрашивали восстановление пароля, проигнорируйте это письмо.

                Команда RemoDesk
                """.formatted(token)
        );
    }

    private void send(String recipient, String subject, String text) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();

        if (mailSender == null || senderAddress.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery is not configured"
            );
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(senderAddress);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(text);

        try {
            mailSender.send(message);
        } catch (MailException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery failed"
            );
        }
    }
}