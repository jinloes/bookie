package com.bookie.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

  @Value("${cors.allowed-origins}")
  private String allowedOrigins;

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    // OAuth 2.0 form_post delivers the callback from Microsoft's sign-in origin (or an opaque
    // "null" origin after redirects); without a dedicated mapping before /api/**, Spring's
    // DefaultCorsProcessor rejects the POST with 403 Invalid CORS request.
    registry
        .addMapping(CrossOriginWriteFilter.OUTLOOK_CALLBACK_PATH)
        .allowedOrigins("*")
        .allowedMethods("GET", "POST");
    registry
        .addMapping("/api/**")
        .allowedOrigins(allowedOrigins.split(","))
        .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
        .allowedHeaders("Content-Type", "Authorization", "X-Request-Id");
  }
}
