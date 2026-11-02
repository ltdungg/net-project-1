package vn.netfashion.commerce.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.mail")
public record MailProperties(
    boolean enabled,
    String from,
    String replyTo
) {
    public MailProperties {
        if (from == null || from.isBlank()) from = "NÉT Fashion <no-reply@netfashion.local>";
        if (replyTo == null || replyTo.isBlank()) replyTo = "hello@netfashion.vn";
    }
}
