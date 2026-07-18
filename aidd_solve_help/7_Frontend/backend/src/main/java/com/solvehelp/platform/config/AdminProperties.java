package com.solvehelp.platform.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@ConfigurationProperties(prefix = "app.admin")
@Getter
@Setter
public class AdminProperties {

    /**
     * Телефоны, которым при старте и при регистрации выдаётся роль ADMIN.
     * Формат: +79230158888 или 79230158888.
     */
    private List<String> bootstrapPhones = new ArrayList<>(List.of("+79230158888"));

    /**
     * Email-аккаунты владельца: ADMIN + полная верификация (уровни 1–3) при старте и входе.
     */
    private List<String> bootstrapEmails = new ArrayList<>(List.of("mihailgybkin@mail.ru"));
}
