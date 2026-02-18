package com.email.email_writer.service;

import com.email.email_writer.data.EmailRequest;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;
import java.time.Duration;


@Service
public class EmailGenerator {

    private static final Logger log = LoggerFactory.getLogger(EmailGenerator.class);
    private final WebClient webClient;

    @Value("${gemini.api.url}")
    private String geminiApiUrl;
    @Value("${gemini.api.key}")
    private String geminiApiKey;

    @Autowired
    public EmailGenerator(WebClient webClient) {
        this.webClient = webClient;
    }

    // Custom exception to trigger retry on 429
    private static class TooManyRequestsException extends RuntimeException {
        private final int retryAfterSeconds;
        public TooManyRequestsException(String message, int retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = retryAfterSeconds;
        }
        public int getRetryAfterSeconds() { return retryAfterSeconds; }
    }

    // Reactive method - used by controller
    public Mono<String> generateEmailReplyReactive(EmailRequest emailRequest) {
        String prompt = buildPrompt(emailRequest);

        Map<String, Object> requestBody = Map.of(
                "contents", new Object[]{
                        Map.of("parts", new Object[]{
                                Map.of("text", prompt)
                        })
                }
        );

        String targetUrl = buildTargetUrl();
        log.debug("Calling Gemini API at {}", redactUriForLogging(targetUrl));

        final int maxRetries = 3;

        return webClient.post()
                .uri(targetUrl)
                .header("Content-Type", "application/json")
                .bodyValue(requestBody)
                .exchangeToMono(clientResponse -> {
                    int code = clientResponse.statusCode().value();
                    if (code == 429) {
                        String retryAfter = clientResponse.headers().asHttpHeaders().getFirst("Retry-After");
                        int retrySecs = -1;
                        try {
                            if (retryAfter != null && !retryAfter.isBlank()) {
                                retrySecs = Integer.parseInt(retryAfter.trim());
                            }
                        } catch (Exception ignored) {
                            // fallback to exponential backoff
                        }
                        final int finalRetrySecs = retrySecs;
                        return clientResponse.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(ignored -> Mono.error(new TooManyRequestsException("429 from Gemini API", finalRetrySecs)));
                    } else if (clientResponse.statusCode().isError()) {
                        return clientResponse.createException().flatMap(Mono::error);
                    } else {
                        return clientResponse.bodyToMono(String.class);
                    }
                })
                .retryWhen(Retry.from(retrySignals -> retrySignals.flatMap(signal -> {
                    Throwable failure = signal.failure();
                    if (!(failure instanceof TooManyRequestsException)) {
                        return Mono.error(failure);
                    }
                    if (signal.totalRetriesInARow() >= maxRetries) {
                        return Mono.error(failure);
                    }

                    TooManyRequestsException t = (TooManyRequestsException) failure;
                    int retryAfterSecs = t.getRetryAfterSeconds();
                    Duration delay;
                    if (retryAfterSecs > 0) {
                        delay = Duration.ofSeconds(retryAfterSecs);
                    } else {
                        // exponential backoff: 1s, 2s, 4s... capped at 60s
                        long secs = (long) Math.min(60, Math.pow(2, signal.totalRetriesInARow()));
                        delay = Duration.ofSeconds(Math.max(1, secs));
                    }

                    log.warn("Retrying Gemini API after {}s (attempt {}/{})", delay.getSeconds(), signal.totalRetriesInARow() + 1, maxRetries);
                    return Mono.delay(delay);
                })))
                .flatMap(response -> Mono.just(extractResponseContent(response)));
    }

    // Blocking wrapper for backward compatibility
    public String generateEmailReply(EmailRequest emailRequest) {
        return generateEmailReplyReactive(emailRequest)
                .onErrorResume(throwable -> {
                    log.error("Error calling Gemini API (blocking): {}", throwable.toString());
                    return Mono.just("Error from Gemini API: " + throwable.getMessage());
                })
                .block();
    }

    private String buildTargetUrl() {
        String rawUrl = geminiApiUrl == null ? "" : geminiApiUrl;
        String rawKey = geminiApiKey == null ? "" : geminiApiKey;

        // decode and clean
        String url = sanitize(rawUrl);
        String key = sanitize(rawKey);

        // detect combined url+key in single field (common copy-paste mistake)
        if (!url.isBlank() && url.contains(" ") && key.isBlank()) {
            String[] parts = url.split("\\s+");
            if (parts.length >= 2 && parts[0].matches("(?i)^https?://.*")) {
                String _first = sanitize(parts[0]);
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < parts.length; i++) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(parts[i]);
                }
                String _key = sanitize(sb.toString());
                log.warn("Detected combined gemini.api.url value; parsed URL='{}' and key='[REDACTED]'", _first);
                url = _first;
                key = _key;
            }
        }

        if (url.isBlank()) {
            throw new IllegalStateException("gemini.api.url is not configured or is empty");
        }

        String result;
        if (key.isBlank()) {
            result = url;
        } else {
            if (key.startsWith("?")) {
                result = url + key;
            } else if (key.contains("=")) {
                result = url + (url.contains("?") ? "&" : "?") + key;
            } else {
                result = url + (url.contains("?") ? "&" : "?") + "key=" + key;
            }
        }

        // validate
        try {
            URI uri = URI.create(result);
            if (uri.getScheme() == null || (!uri.getScheme().equalsIgnoreCase("http") && !uri.getScheme().equalsIgnoreCase("https"))) {
                throw new IllegalArgumentException("Invalid URI scheme: " + uri.getScheme());
            }
        } catch (Exception e) {
            log.error("Invalid target URI constructed from gemini.api.url/key: {}", result);
            throw new IllegalArgumentException("Invalid URI for Gemini API: " + e.getMessage());
        }

        return result;
    }

    private String redactUriForLogging(String uri) {
        if (uri == null) return null;
        try {
            URI u = URI.create(uri);
            String query = u.getQuery();
            if (query == null) return u.getScheme() + "://" + u.getHost() + (u.getPath() != null ? u.getPath() : "");
            // remove key parameter values
            String redactedQuery = query.replaceAll("(?i)(key=)[^&]*", "$1[REDACTED]");
            return u.getScheme() + "://" + u.getHost() + (u.getPath() != null ? u.getPath() : "") + "?" + redactedQuery;
        } catch (Exception e) {
            // fallback: don't reveal original
            return "[redacted]";
        }
    }

    private String sanitize(String s) {
        if (s == null) return "";
        String t = s.trim();
        try {
            t = URLDecoder.decode(t, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        t = t.trim();
        // remove quotes
        t = t.replace("\"", "").replace("'", "").trim();
        return t;
    }

    private String extractResponseContent(String response){
        if (response == null || response.isBlank()) {
            return "Empty response from API";
        }

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode rootNode = mapper.readTree(response);

            // Primary: look for candidates -> first -> (content | contents) -> parts -> first -> text
            JsonNode candidates = rootNode.path("candidates");
            if (candidates.isArray() && candidates.size() > 0) {
                JsonNode firstCandidate = candidates.get(0);

                // candidate may directly contain 'content' or 'contents'
                JsonNode contentNode = firstCandidate.has("content") ? firstCandidate.path("content") : firstCandidate.path("contents");

                // Sometimes the structure places role/content differently: try contentNode, then fallback to firstCandidate
                if (contentNode.isMissingNode() || contentNode.isNull()) {
                    contentNode = firstCandidate;
                }

                // parts may be under contentNode.parts or contentNode.contents.parts
                JsonNode partsNode = contentNode.path("parts");
                if ((partsNode == null || partsNode.isMissingNode() || !partsNode.isArray()) && contentNode.has("contents")) {
                    partsNode = contentNode.path("contents").path(0).path("parts");
                }

                if (partsNode != null && partsNode.isArray() && partsNode.size() > 0) {
                    // find first part that contains 'text'
                    for (JsonNode part : partsNode) {
                        if (part.has("text")) {
                            String text = part.path("text").asText("");
                            return cleanExtractedText(text);
                        }
                    }
                }

                // some responses may nest differently: try candidate.content.parts[0].text
                JsonNode altParts = firstCandidate.path("content").path("parts");
                if (altParts.isArray() && altParts.size() > 0) {
                    String text = altParts.get(0).path("text").asText("");
                    return cleanExtractedText(text);
                }
            }

            // Secondary fallbacks: look for top-level fields that might contain text
            if (rootNode.has("outputText")) {
                return cleanExtractedText(rootNode.path("outputText").asText(""));
            }
            if (rootNode.has("text")) {
                return cleanExtractedText(rootNode.path("text").asText(""));
            }

            // As a last resort, try to find any "text" field anywhere in the JSON tree (depth-first)
            JsonNode textNode = findFirstTextField(rootNode);
            if (textNode != null) {
                return cleanExtractedText(textNode.asText(""));
            }

            // If nothing found, return the raw response as a fallback (but trimmed)
            return response.trim();
        } catch (Exception e) {
            return "Error processing request: " + e.getMessage();
        }
    }

    // Utility: clean up extracted text (trim, normalize whitespace)
    private String cleanExtractedText(String text) {
        if (text == null) return "";
        // Normalize whitespace: replace multiple blank lines with two, trim leading/trailing
        String cleaned = text.replaceAll("\r\n", "\n").replaceAll("\n{3,}", "\n\n");
        cleaned = cleaned.replaceAll("[ \t]+\n", "\n");
        return cleaned.trim();
    }

    // Utility: depth-first search for the first 'text' field
    private JsonNode findFirstTextField(JsonNode node) {
        if (node == null || node.isMissingNode()) return null;
        if (node.has("text") && node.path("text").isTextual()) return node.path("text");
        if (node.isObject()) {
            for (var itr = node.fieldNames(); itr.hasNext(); ) {
                String field = itr.next();
                JsonNode child = node.get(field);
                JsonNode found = findFirstTextField(child);
                if (found != null) return found;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                JsonNode found = findFirstTextField(child);
                if (found != null) return found;
            }
        }
        return null;
    }

    private String buildPrompt(EmailRequest emailRequest){
        StringBuilder prompt= new StringBuilder();
        String tone = (emailRequest.getTone() != null && !emailRequest.getTone().isBlank()) ? emailRequest.getTone() : "professional";
        prompt.append("Generate a professional email reply for the following email content. Please don't generate a subject line. ");
        if (emailRequest.getTone() != null && !emailRequest.getTone().isBlank()) {
            prompt.append("Use a ").append(emailRequest.getTone()).append(" tone. ");
        }
        prompt.append("\nOriginal Email:\n").append(emailRequest.getEmailContent());
        prompt.append("\n\nPlease write a ").append(tone).append(" reply to the above email.");
        return prompt.toString();
    }
}
