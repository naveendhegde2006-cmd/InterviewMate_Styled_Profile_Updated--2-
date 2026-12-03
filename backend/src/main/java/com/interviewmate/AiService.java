
package com.interviewmate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    public static final Map<String, Double> WEIGHTS = Map.of(
            "technical", 0.35,
            "completeness", 0.25,
            "conceptual", 0.20,
            "relevance", 0.10,
            "communication", 0.10
    );

    private static final ObjectMapper M = new ObjectMapper();

    private final HttpClient http;

    @Value("${gemini.api-key:}")
    private String apiKey;

    @Value("${gemini.model:gemini-3.8-flash}")
    private String model;

    @Value("${gemini.timeout-seconds:35}")
    private int timeoutSeconds;

    public AiService() {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    // ---------- Gemini API with automatic retry ----------

    private JsonNode askJson(String system, String user, int maxOutputTokens) throws Exception {

        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "Gemini API key is missing. Set GEMINI_API_KEY in Windows environment variables."
            );
        }

        ObjectNode body = M.createObjectNode();

        ObjectNode systemInstruction = body.putObject("systemInstruction");

        systemInstruction.putArray("parts")
                .addObject()
                .put("text", system + "\nReturn only valid JSON. Do not use markdown fences.");

        ArrayNode contents = body.putArray("contents");

        ObjectNode userContent = contents.addObject();
        userContent.put("role", "user");

        userContent.putArray("parts")
                .addObject()
                .put("text", user);

        ObjectNode generationConfig = body.putObject("generationConfig");

        generationConfig.put("responseMimeType", "application/json");
        generationConfig.put("temperature", 0.3);
        generationConfig.put("maxOutputTokens", maxOutputTokens);

        String endpoint =
                "https://generativelanguage.googleapis.com/v1beta/models/"
                        + model + ":generateContent";

        String requestBody = M.writeValueAsString(body);

        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(Math.max(10, timeoutSeconds)))
                .header("x-goog-api-key", apiKey.trim())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

        HttpResponse<String> response = null;

        // Maximum three attempts
        for (int attempt = 1; attempt <= 3; attempt++) {

            response = http.send(
                    request,
                    HttpResponse.BodyHandlers.ofString()
            );

            int status = response.statusCode();

            // Successful response
            if (status >= 200 && status < 300) {
                break;
            }

            // Temporary errors that can be retried
            boolean retryable =
                    status == 429 ||
                    status == 500 ||
                    status == 502 ||
                    status == 503 ||
                    status == 504;

            if (retryable && attempt < 3) {

                long delay = attempt * 2000L;

                log.warn(
                        "Gemini HTTP {}. Retrying in {} ms. Attempt {}/3",
                        status, delay, attempt
                );

                Thread.sleep(delay);
                continue;
            }

            String detail = response.body();

            if (detail != null && detail.length() > 900) {
                detail = detail.substring(0, 900);
            }

            throw new RuntimeException(
                    "Gemini API returned HTTP " + status + ": " + detail
            );
        }

        if (response == null || response.statusCode() < 200 ||
                response.statusCode() >= 300) {
            throw new RuntimeException("Gemini request failed after retries.");
        }

        JsonNode root = M.readTree(response.body());

        JsonNode parts = root.path("candidates")
                .path(0)
                .path("content")
                .path("parts");

        if (!parts.isArray() || parts.isEmpty()) {
            throw new RuntimeException(
                    "Gemini returned an empty response. Please try again."
            );
        }

        String text = parts.get(0).path("text").asText("").trim();

        if (text.isBlank()) {
            throw new RuntimeException(
                    "Gemini returned no text. Please try again."
            );
        }

        text = text.replaceAll("(?s)^```(?:json)?\\s*", "")
                .replaceAll("\\s*```$", "")
                .trim();

        return M.readTree(text);
    }

    // ---------- Question generation ----------

    public JsonNode questions(
            String role,
            String exp,
            String diff,
            List<String> topics,
            int count
    ) {

        try {

            JsonNode generated = askJson(
                    "You are a senior technical interviewer. " +
                            "Create clear, practical, distinct interview questions. " +
                            "Return exactly the requested number of questions as JSON.",

                    "Role: " + role +
                            "\nExperience: " + exp +
                            "\nDifficulty: " + diff +
                            "\nTopics: " + String.join(", ", topics) +
                            "\nGenerate exactly " + count +
                            " questions distributed across the topics, without duplicates. " +
                            "Use this JSON shape: " +
                            "{\"questions\":[{\"topic\":\"topic name\",\"text\":\"question\"}]}",

                    Math.min(4096, Math.max(1200, count * 180))
            );

            JsonNode result = generated.path("questions");

            if (result.isArray() && result.size() >= count) {
                return result;
            }

            log.warn(
                    "Gemini returned an unexpected question format. Using built-in questions."
            );

        } catch (Exception e) {

            log.warn(
                    "Gemini question generation failed; using built-in questions. Reason: {}",
                    safeMessage(e)
            );
        }

        return fallbackQuestions(role, diff, topics, count);
    }

    // ---------- Built-in question fallback ----------

    private ArrayNode fallbackQuestions(
            String role,
            String difficulty,
            List<String> topics,
            int count
    ) {

        String[] templates = {
                "Explain the core concepts of %s and why they are important in a %s role.",
                "Describe a real-world problem where you would use %s. Explain your approach.",
                "What are the common mistakes or challenges when working with %s, and how would you avoid them?",
                "Compare two important concepts or approaches in %s. When would you choose each one?",
                "How would you debug a problem related to %s? Explain your steps."
        };

        ArrayNode questions = M.createArrayNode();

        if (topics == null || topics.isEmpty()) {
            return questions;
        }

        for (int i = 0; i < count; i++) {

            String topic = topics.get(i % topics.size());

            String questionText = String.format(
                    templates[i % templates.length],
                    topic,
                    role
            );

            if ("Advanced".equalsIgnoreCase(difficulty) && i % 2 == 0) {

                questionText = "For a " + role + " application, " +
                        questionText +
                        " Include trade-offs, edge cases, and performance considerations.";

            } else if ("Beginner".equalsIgnoreCase(difficulty) && i % 2 == 0) {

                questionText = "In simple terms, " + questionText;
            }

            ObjectNode item = questions.addObject();

            item.put("topic", topic);
            item.put("text", questionText);
        }

        return questions;
    }

    // ---------- Answer evaluation ----------

    public JsonNode evaluate(
            String role,
            String exp,
            String diff,
            String topic,
            String question,
            String answer
    ) throws Exception {

        return askJson(

                "You are a strict but fair technical interviewer. " +
                        "Score each criterion from 0 to 10 as integers. " +
                        "technical = factual correctness; " +
                        "completeness = covers key points; " +
                        "conceptual = depth; " +
                        "relevance = answers the question; " +
                        "communication = clarity. " +
                        "Judge against the stated experience level.",

                "Role: " + role +
                        " | Experience: " + exp +
                        " | Difficulty: " + diff +
                        " | Topic: " + topic +
                        "\nQuestion: " + question +
                        "\nCandidate answer: " +
                        (answer == null || answer.isBlank()
                                ? "(no answer)" : answer) +

                        "\nReturn JSON: " +
                        "{\"scores\":{\"technical\":0,\"completeness\":0," +
                        "\"conceptual\":0,\"relevance\":0,\"communication\":0}," +
                        "\"missing\":[\"missed concept\"]," +
                        "\"model_answer\":\"ideal concise answer\"," +
                        "\"feedback\":\"1-2 sentence feedback\"," +
                        "\"followup\":\"one probing follow-up question or null\"}",

                1800
        );
    }

    // ---------- Final interview report ----------

    public JsonNode report(
            String role,
            String exp,
            Object topicAverages
    ) throws Exception {

        return askJson(

                "You are an interview coach. Give practical, specific advice.",

                "Role: " + role +
                        " | Experience: " + exp +
                        "\nPer-topic average scores (0-10): " +
                        M.writeValueAsString(topicAverages) +

                        "\nReturn JSON: " +
                        "{\"suggestions\":[\"3-5 specific improvement tips\"]," +
                        "\"next_questions\":[\"5 recommended practice questions\"]}",

                1800
        );
    }

    // ---------- Safe error message ----------

    private String safeMessage(Exception e) {

        String message = e.getMessage();

        if (message == null || message.isBlank()) {
            return e.getClass().getSimpleName();
        }

        return message.length() > 300
                ? message.substring(0, 300)
                : message;
    }
}
