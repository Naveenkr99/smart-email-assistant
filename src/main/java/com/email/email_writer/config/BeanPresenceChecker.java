package com.email.email_writer.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Optional;

@Component
public class BeanPresenceChecker implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(BeanPresenceChecker.class);

    @Autowired(required = false)
    private WebClient.Builder webClientBuilder;

    @Autowired(required = false)
    private WebClient webClient;

    @Override
    public void run(String... args) {
        log.info("Bean presence check: WebClient.Builder is {}", webClientBuilder != null ? "available" : "MISSING");
        log.info("Bean presence check: WebClient is {}", webClient != null ? "available" : "MISSING");
    }
}

