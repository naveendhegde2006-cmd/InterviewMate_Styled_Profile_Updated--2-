package com.interviewmate;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {
    private final JdbcTemplate db;
    public ProfileController(JdbcTemplate db) { this.db = db; }

    @GetMapping
    public Map<String, Object> get(HttpServletRequest request) {
        long uid = (long) request.getAttribute("uid");
        var rows = db.queryForList("SELECT id, name, email FROM users WHERE id=?", uid);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found");
        return rows.get(0);
    }

    @PutMapping
    public Map<String, Object> update(@RequestBody Map<String, String> body, HttpServletRequest request) {
        long uid = (long) request.getAttribute("uid");
        String name = body.get("name");
        String email = body.get("email");
        if (name == null || name.isBlank() || email == null || email.isBlank() || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid name and email address");
        if (!db.queryForList("SELECT id FROM users WHERE email=? AND id<>?", email.trim(), uid).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That email address is already in use");
        db.update("UPDATE users SET name=?, email=? WHERE id=?", name.trim(), email.trim().toLowerCase(), uid);
        return Map.of("id", uid, "name", name.trim(), "email", email.trim().toLowerCase());
    }
}
