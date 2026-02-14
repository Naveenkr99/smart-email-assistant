package com.email.email_writer;

import com.email.email_writer.data.EmailRequest;
import com.email.email_writer.service.EmailGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

@SpringBootTest
@AutoConfigureMockMvc
public class EmailGeneratorControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private EmailGenerator emailGenerator; // mock the service to isolate wiring

    @Test
    public void generateEmail_endpoint_shouldReturnGeneratedText() throws Exception {
        when(emailGenerator.generateEmailReply(any(EmailRequest.class))).thenReturn("generated reply");

        String payload = "{\"emailContent\": \"Hello\", \"tone\": \"friendly\"}";

        mockMvc.perform(post("/api/email/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(content().string("generated reply"));
    }
}

