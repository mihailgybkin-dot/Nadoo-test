package com.solvehelp.platform.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    // CORS — в SecurityConfig. Файлы — UploadController (владелец/админ).
}
