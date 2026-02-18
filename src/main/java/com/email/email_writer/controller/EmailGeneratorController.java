package com.email.email_writer.controller;

import com.email.email_writer.data.EmailRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.email.email_writer.service.EmailGenerator;
import reactor.core.publisher.Mono;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestController
@RequestMapping("/api/email")
@CrossOrigin(origins = "*")
public class EmailGeneratorController {

    private static final Logger log = LoggerFactory.getLogger(EmailGeneratorController.class);

    private final EmailGenerator emailGenerator;

    public EmailGeneratorController(EmailGenerator emailGenerator) {
        this.emailGenerator = emailGenerator;
    }

    @PostMapping("/generate")
    public Mono<ResponseEntity<String>> generateEmail(@RequestBody EmailRequest emailRequest) {
        return emailGenerator.generateEmailReplyReactive(emailRequest)
                .map(ResponseEntity::ok)
                .onErrorResume(throwable -> {
                    log.warn("Error from email generation service: {}", throwable.getClass().getName());

                    // Check if it's the custom TooManyRequests exception (from retry exhaustion)
                    if (throwable.getClass().getSimpleName().contains("TooManyRequests")) {
                        return Mono.just(ResponseEntity
                                .status(HttpStatus.TOO_MANY_REQUESTS)
                                .body("Upstream rate limit: please retry later"));
                    }

                    // Check if it's a WebClient exception with 429 status
                    if (throwable instanceof WebClientResponseException) {
                        WebClientResponseException w = (WebClientResponseException) throwable;
                        if (w.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                            return Mono.just(ResponseEntity
                                    .status(HttpStatus.TOO_MANY_REQUESTS)
                                    .body("Upstream rate limit: please retry later"));
                        }
                        return Mono.just(ResponseEntity
                                .status(HttpStatus.BAD_GATEWAY)
                                .body("Upstream error: " + w.getStatusCode()));
                    }

                    // All other errors
                    return Mono.just(ResponseEntity
                            .status(HttpStatus.BAD_GATEWAY)
                            .body("Error generating email: " + throwable.getMessage()));
                });
    }

}


