package com.email.email_writer.controller;

import com.email.email_writer.data.EmailRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.email.email_writer.service.EmailGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@RestController
@RequestMapping("/api/email")
public class EmailGeneratorController {

    private final EmailGenerator emailGenerator;

    // Use constructor injection so Spring will provide the EmailGenerator bean
    public EmailGeneratorController(EmailGenerator emailGenerator) {
        this.emailGenerator = emailGenerator;
    }

    @PostMapping("/generate")
    public ResponseEntity<String> generateEmail(@RequestBody EmailRequest emailRequest){

        String response = emailGenerator.generateEmailReply(emailRequest);
        return ResponseEntity.ok(response);
    }

}
