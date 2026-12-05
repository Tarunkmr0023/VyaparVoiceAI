package com.vyaparvoice;

import com.vyaparvoice.common.AppCorsProperties;
import com.vyaparvoice.security.AuthProperties;
import com.vyaparvoice.voice.VoiceProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({VoiceProperties.class, AuthProperties.class, AppCorsProperties.class})
public class VyaparVoiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(VyaparVoiceApplication.class, args);
    }
}
