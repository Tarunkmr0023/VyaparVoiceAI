package com.vyaparvoice.common;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI vyaparVoiceOpenApi() {
        return new OpenAPI()
            .info(new Info()
                .title("VyaparVoice AI Backend API")
                .version("v1")
                .description("Core domain REST APIs for store settings, inventory, sales, udhaar ledger, purchase orders, approvals, and audit activity.")
            );
    }
}
