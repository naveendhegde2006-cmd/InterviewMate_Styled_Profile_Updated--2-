package com.interviewmate;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final JdbcTemplate db;
    private final JwtService jwt;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthController(JdbcTemplate db, JwtService jwt) { this.db = db; this.jwt = jwt; }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody Map<String, String> b) {
        String name = b.get("name"), email = b.get("email"), pw = b.get("password");
        if (blank(name) || blank(email) || pw == null || pw.length() < 6)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name, email and a 6+ char password required");
        if (!db.queryForList("SELECT 1 FROM users WHERE email=?", email).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Email already registered");
        long id = Db.insert(db, "INSERT INTO users(name,email,password) VALUES(?,?,?)", name, email, encoder.encode(pw));
        return Map.of("token", jwt.sign(id), "name", name);
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, String> b) {
        var rows = db.queryForList("SELECT * FROM users WHERE email=?", b.get("email"));
        if (rows.isEmpty() || !encoder.matches(String.valueOf(b.get("password")), (String) rows.get(0).get("password")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid credentials");
        var u = rows.get(0);
        return Map.of("token", jwt.sign(((Number) u.get("id")).longValue()), "name", u.get("name"));
    }
}
