package com.interviewmate;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.util.Map;
import java.util.Optional;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final JwtService jwt;
    public WebConfig(JwtService jwt) { this.jwt = jwt; }

    @Override public void addCorsMappings(CorsRegistry r) {
        r.addMapping("/api/**").allowedOrigins("*").allowedMethods("*").allowedHeaders("*");
    }

    /** JWT check for every /api/interviews endpoint; stores the user id in request attribute "uid". */
    @Override public void addInterceptors(InterceptorRegistry r) {
        r.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object h) throws Exception {
                if ("OPTIONS".equals(req.getMethod())) return true;
                try {
                    String token = Optional.ofNullable(req.getHeader("Authorization")).orElse("").replace("Bearer ", "");
                    req.setAttribute("uid", jwt.verify(token));
                    return true;
                } catch (Exception e) {
                    res.setStatus(401);
                    res.setContentType("application/json");
                    res.getWriter().write("{\"error\":\"Please log in\"}");
                    return false;
                }
            }
        }).addPathPatterns("/api/interviews", "/api/interviews/**", "/api/profile", "/api/profile/**");
    }
}

/** Returns errors as {"error": "..."} which is what the React client expects. */
@RestControllerAdvice
class Errors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> status(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("error", String.valueOf(e.getReason())));
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> other(Exception e) {
        e.printStackTrace();
        return ResponseEntity.status(500).body(Map.of("error", String.valueOf(e.getMessage())));
    }
}
