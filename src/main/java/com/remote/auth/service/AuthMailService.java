package com.remote.auth.service;

import jakarta.mail.MessagingException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Service
public class AuthMailService {

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final String senderAddress;
    private final String publicWebUrl;

    public AuthMailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${remodesk.mail.from:}") String senderAddress,
            @Value("${remodesk.public-web-url:}") String publicWebUrl
    ) {
        this.mailSenderProvider = mailSenderProvider;
        this.senderAddress = senderAddress;
        this.publicWebUrl = publicWebUrl;
    }

    public void sendVerificationEmail(String email, String token) {
        send(
                email,
                "RemoDesk — подтверждение электронной почты",
                "Подтвердите электронную почту",
                "Спасибо за регистрацию в RemoDesk! Перейдите по ссылке и введите пароль своего аккаунта на странице подтверждения RemoDesk, чтобы завершить регистрацию.",
                "Подтвердить электронную почту",
                buildLink("/verify-email", token),
                "Если вы не регистрировались в RemoDesk, проигнорируйте это письмо."
        );
    }

    public void sendPasswordResetEmail(String email, String token) {
        send(
                email,
                "RemoDesk — восстановление пароля",
                "Восстановление пароля",
                "Получен запрос на восстановление пароля вашего аккаунта RemoDesk. Перейдите по ссылке, чтобы установить новый пароль.",
                "Установить новый пароль",
                buildLink("/reset-password", token),
                "Если вы не запрашивали восстановление пароля, проигнорируйте это письмо."
        );
    }

    private String buildLink(String path, String token) {
        try {
            URI base = URI.create(publicWebUrl.strip());

            if (base.getHost() == null
                    || (!"http".equalsIgnoreCase(base.getScheme())
                    && !"https".equalsIgnoreCase(base.getScheme()))
                    || base.getUserInfo() != null
                    || base.getRawQuery() != null
                    || base.getRawFragment() != null
                    || (!base.getPath().isEmpty()
                    && !"/".equals(base.getPath()))) {
                throw new IllegalArgumentException();
            }

            return base.resolve(path).toASCIIString()
                    + "#token="
                    + URLEncoder.encode(token, StandardCharsets.UTF_8);

        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Public web URL is not configured correctly"
            );
        }
    }

    private void send(
            String recipient,
            String subject,
            String title,
            String description,
            String action,
            String link,
            String ignoreMessage
    ) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();

        if (mailSender == null || senderAddress.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery is not configured"
            );
        }

        String plainText = """
                RemoDesk

                %s

                %s

                %s:
                %s

                Ссылка действительна в течение 30 минут
                и может быть использована только один раз.

                %s

                Команда RemoDesk
                """.formatted(
                title,
                description,
                action,
                link,
                ignoreMessage
        );

        String safeLink = HtmlUtils.htmlEscape(link);

        String html = """
                <!DOCTYPE html>
                <html lang="ru">
                <head>
                    <meta charset="UTF-8">
                    <title>RemoDesk</title>
                </head>
                <body style="margin:0;padding:24px;background:#f1f5f9;font-family:Arial,sans-serif;color:#1e293b;">
                    <div style="max-width:560px;margin:0 auto;background:#ffffff;border:1px solid #e2e8f0;border-radius:16px;overflow:hidden;">
                        <div style="padding:28px;text-align:center;background:#2563eb;color:#ffffff;font-size:30px;font-weight:bold;">
                            RemoDesk
                        </div>
                        <div style="padding:32px;">
                            <h1 style="font-size:24px;margin:0 0 20px;">
                                %s
                            </h1>
                            <p style="font-size:16px;line-height:1.6;">
                                %s
                            </p>
                            <div style="text-align:center;margin:32px 0;">
                                <a href="%s"
                                   style="display:inline-block;background:#2563eb;color:#ffffff;padding:15px 24px;border-radius:8px;text-decoration:none;font-size:16px;font-weight:bold;">
                                    %s
                                </a>
                            </div>
                            <p style="font-size:14px;line-height:1.6;color:#64748b;">
                                Ссылка действительна в течение 30 минут и может быть использована только один раз.
                            </p>
                            <p style="font-size:13px;color:#64748b;">
                                Если кнопка не работает, откройте следующую ссылку:
                            </p>
                            <p style="font-size:13px;overflow-wrap:anywhere;word-break:break-all;">
                                <a href="%s" style="color:#2563eb;">%s</a>
                            </p>
                            <hr style="border:0;border-top:1px solid #e2e8f0;margin:24px 0;">
                            <p style="font-size:14px;line-height:1.6;color:#64748b;">
                                %s
                            </p>
                            <p style="font-size:14px;">
                                Команда RemoDesk
                            </p>
                        </div>
                    </div>
                </body>
                </html>
                """.formatted(
                HtmlUtils.htmlEscape(title),
                HtmlUtils.htmlEscape(description),
                safeLink,
                HtmlUtils.htmlEscape(action),
                safeLink,
                safeLink,
                HtmlUtils.htmlEscape(ignoreMessage)
        );

        try {
            var message = mailSender.createMimeMessage();

            MimeMessageHelper helper =
                    new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(senderAddress);
            helper.setTo(recipient);
            helper.setSubject(subject);
            helper.setText(plainText, html);

            mailSender.send(message);

        } catch (MessagingException | MailException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery failed"
            );
        }
    }
}
