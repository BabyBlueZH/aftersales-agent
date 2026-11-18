package dev.aftersales.config;

import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    @GetMapping("/api/session")
    SessionView currentSession(Authentication authentication, CsrfToken csrf) {
        return new SessionView(authentication.getName(),
                authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList(),
                csrf.getHeaderName(), csrf.getToken());
    }

    record SessionView(String username, List<String> authorities, String csrfHeader, String csrfToken) {}
}
