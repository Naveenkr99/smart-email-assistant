package com.email.email_writer.controller;

import com.email.email_writer.data.EmailRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.email.email_writer.service.EmailGenerator;

@RestController
@RequestMapping("/api/email")
public class EmailGeneratorController {

    private final EmailGenerator emailGenerator;

    public EmailGeneratorController(EmailGenerator emailGenerator) {
        this.emailGenerator = emailGenerator;
    }

    @PostMapping("/generate")
    public ResponseEntity<String> generateEmail(@RequestBody EmailRequest emailRequest){

        String response = emailGenerator.generateEmailReply(emailRequest);
        return ResponseEntity.ok(response);
    }

}
