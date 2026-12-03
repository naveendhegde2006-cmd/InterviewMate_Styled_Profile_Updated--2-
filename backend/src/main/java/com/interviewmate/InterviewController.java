package com.interviewmate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@RestController
@RequestMapping("/api/interviews")
@SuppressWarnings("unchecked")
public class InterviewController {
    private static final ObjectMapper M = new ObjectMapper();
    private final JdbcTemplate db;
    private final AiService ai;

    public InterviewController(JdbcTemplate db, AiService ai) { this.db = db; this.ai = ai; }

    // ---------- helpers ----------
    private static ResponseStatusException err(HttpStatus s, String m) { return new ResponseStatusException(s, m); }

    private Map<String, Object> owned(long id, long uid) {
        var r = db.queryForList("SELECT * FROM interviews WHERE id=? AND user_id=?", id, uid);
        if (r.isEmpty()) throw err(HttpStatus.NOT_FOUND, "Not found");
        return r.get(0);
    }

    /** First question (in order) that has no answer yet, or null when the interview is complete. */
    private Map<String, Object> nextQuestion(long id) {
        var r = db.queryForList("""
                SELECT q.id, q.topic, q.text, q.is_followup FROM questions q LEFT JOIN answers a ON a.question_id=q.id
                WHERE q.interview_id=? AND a.id IS NULL ORDER BY q.pos LIMIT 1""", id);
        return r.isEmpty() ? null : r.get(0);
    }

    private Map<String, Object> progress(long id) {
        long done = db.queryForObject("SELECT COUNT(*) FROM answers a JOIN questions q ON q.id=a.question_id WHERE q.interview_id=? AND q.is_followup=FALSE", Long.class, id);
        long total = db.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id=? AND is_followup=FALSE", Long.class, id);
        return Map.of("done", done, "total", total);
    }

    private static double weighted(JsonNode scores) {
        double t = 0;
        for (var e : AiService.WEIGHTS.entrySet()) t += scores.path(e.getKey()).asDouble(0) * e.getValue();
        return Math.round(t * 10) / 10.0;
    }

    // ---------- endpoints ----------
    @PostMapping
    public Map<String, Object> create(@RequestAttribute("uid") long uid, @RequestBody Map<String, Object> b) throws Exception {
        String role = (String) b.getOrDefault("role", "Java Developer");
        String exp = (String) b.getOrDefault("experience", "Fresher");
        String diff = (String) b.getOrDefault("difficulty", "Intermediate");
        List<String> topics = (List<String>) b.getOrDefault("topics", List.of());
        if (topics.isEmpty()) throw err(HttpStatus.BAD_REQUEST, "Select at least one topic");
        int count = Math.min(Math.max(((Number) b.getOrDefault("count", 5)).intValue(), 3), 15);

        JsonNode qs = ai.questions(role, exp, diff, topics, count);
        long id = Db.insert(db, "INSERT INTO interviews(user_id,role,experience,difficulty,topics) VALUES(?,?,?,?,?)",
                uid, role, exp, diff, M.writeValueAsString(topics));
        int pos = 0;
        for (JsonNode q : qs) {
            if (pos >= count) break;
            db.update("INSERT INTO questions(interview_id,topic,text,pos) VALUES(?,?,?,?)", id, q.path("topic").asText(), q.path("text").asText(), ++pos);
        }
        return Map.of("id", id, "question", nextQuestion(id), "progress", progress(id));
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestAttribute("uid") long uid) {
        return db.queryForList("SELECT id,role,experience,difficulty,topics,status,overall_score,created_at FROM interviews WHERE user_id=? ORDER BY id DESC", uid);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable long id, @RequestAttribute("uid") long uid) throws Exception {
        var iv = new LinkedHashMap<>(owned(id, uid));
        iv.put("topics", M.readTree((String) iv.get("topics")));
        iv.put("report", iv.get("report") == null ? null : M.readTree((String) iv.get("report")));
        var items = db.queryForList("""
                SELECT q.id, q.topic, q.text AS question, q.is_followup, a.text AS answer, a.scores, a.total, a.feedback, a.model_answer, a.missing
                FROM questions q LEFT JOIN answers a ON a.question_id=q.id WHERE q.interview_id=? ORDER BY q.pos""", id);
        for (var it : items) {
            for (String k : new String[]{"scores", "missing"})
                if (it.get(k) != null) it.put(k, M.readTree((String) it.get(k)));
        }
        iv.put("items", items);
        iv.put("question", "active".equals(iv.get("status")) ? nextQuestion(id) : null);
        iv.put("progress", progress(id));
        return iv;
    }

    @PostMapping("/{id}/answer")
    public Map<String, Object> answer(@PathVariable long id, @RequestAttribute("uid") long uid, @RequestBody Map<String, Object> b) throws Exception {
        var iv = owned(id, uid);
        if (!"active".equals(iv.get("status"))) throw err(HttpStatus.NOT_FOUND, "Interview not active");
        long qid = ((Number) b.get("questionId")).longValue();
        String text = (String) b.getOrDefault("text", "");
        String mode = (String) b.getOrDefault("inputMode", "text");

        var qr = db.queryForList("SELECT * FROM questions WHERE id=? AND interview_id=?", qid, id);
        if (qr.isEmpty()) throw err(HttpStatus.BAD_REQUEST, "Bad question");
        if (!db.queryForList("SELECT 1 FROM answers WHERE question_id=?", qid).isEmpty()) throw err(HttpStatus.BAD_REQUEST, "Already answered");
        var q = qr.get(0);

        JsonNode ev = ai.evaluate((String) iv.get("role"), (String) iv.get("experience"), (String) iv.get("difficulty"),
                (String) q.get("topic"), (String) q.get("text"), text);
        double total = weighted(ev.path("scores"));
        db.update("INSERT INTO answers(question_id,text,input_mode,scores,total,feedback,model_answer,missing) VALUES(?,?,?,?,?,?,?,?)",
                qid, text, mode, ev.path("scores").toString(), total, ev.path("feedback").asText(), ev.path("model_answer").asText(),
                ev.has("missing") ? ev.get("missing").toString() : "[]");

        // one follow-up max, only for weak answers to a main question
        JsonNode fu = ev.path("followup");
        boolean isFollowup = Boolean.TRUE.equals(q.get("is_followup"));
        if (!isFollowup && total < 7 && fu.isTextual() && !fu.asText().isBlank()) {
            db.update("INSERT INTO questions(interview_id,topic,text,pos,is_followup,parent_id) VALUES(?,?,?,?,TRUE,?)",
                    id, q.get("topic"), fu.asText(), ((Number) q.get("pos")).doubleValue() + 0.5, qid);
        }
        ((ObjectNode) ev).put("total", total);
        var out = new LinkedHashMap<String, Object>();
        out.put("evaluation", ev);
        out.put("next", nextQuestion(id));
        out.put("progress", progress(id));
        return out;
    }

    @PostMapping("/{id}/finish")
    public Map<String, Object> finish(@PathVariable long id, @RequestAttribute("uid") long uid) throws Exception {
        var iv = owned(id, uid);
        var rows = db.queryForList("SELECT q.topic, a.total FROM answers a JOIN questions q ON q.id=a.question_id WHERE q.interview_id=?", id);
        if (rows.isEmpty()) throw err(HttpStatus.BAD_REQUEST, "No answers yet");

        Map<String, List<Double>> by = new LinkedHashMap<>();
        for (var r : rows) by.computeIfAbsent((String) r.get("topic"), k -> new ArrayList<>()).add(((Number) r.get("total")).doubleValue());

        List<Map<String, Object>> topics = new ArrayList<>();
        List<String> strong = new ArrayList<>(), weak = new ArrayList<>();
        by.forEach((t, v) -> {
            double avg = Math.round(v.stream().mapToDouble(d -> d).average().orElse(0) * 10) / 10.0;
            topics.add(Map.of("topic", t, "avg", avg));
            if (avg >= 7) strong.add(t); else if (avg < 6) weak.add(t);
        });
        double overall = Math.round(rows.stream().mapToDouble(r -> ((Number) r.get("total")).doubleValue()).average().orElse(0) * 100) / 10.0;

        JsonNode advice = ai.report((String) iv.get("role"), (String) iv.get("experience"), topics);
        var report = new LinkedHashMap<String, Object>();
        report.put("overall", overall);
        report.put("topics", topics);
        report.put("strong", strong);
        report.put("weak", weak);
        report.put("suggestions", advice.path("suggestions"));
        report.put("next_questions", advice.path("next_questions"));
        db.update("UPDATE interviews SET status='done', overall_score=?, report=? WHERE id=?", overall, M.writeValueAsString(report), id);
        return report;
    }
}
