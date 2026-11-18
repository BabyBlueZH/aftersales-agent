package dev.aftersales.config;

import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfiguration {
    @Bean
    SecurityFilterChain applicationSecurity(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/support/**").hasRole("SUPPORT")
                        .requestMatchers("/api/orders/**", "/api/tickets/**", "/api/assistant/**").hasRole("CUSTOMER")
                        .anyRequest().authenticated())
                .formLogin(Customizer.withDefaults())
                .build();
    }

    @Bean
    InMemoryUserDetailsManager users(Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("demo"))) {
            return new InMemoryUserDetailsManager();
        }
        var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        var demoPassword = environment.getRequiredProperty("AFTERSALES_DEMO_PASSWORD");
        if (demoPassword.length() < 12 || demoPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("AFTERSALES_DEMO_PASSWORD must be at least 12 characters and at most 72 UTF-8 bytes");
        }
        var hash = encoder.encode(demoPassword);
        return new InMemoryUserDetailsManager(
                User.withUsername("customer-a").password(hash).roles("CUSTOMER").build(),
                User.withUsername("customer-b").password(hash).roles("CUSTOMER").build(),
                User.withUsername("support").password(hash).roles("SUPPORT").build());
    }
}
