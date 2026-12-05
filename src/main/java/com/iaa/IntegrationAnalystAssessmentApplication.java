package com.iaa;

import com.iaa.feign.FineractClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableFeignClients(clients = FineractClient.class)
public class IntegrationAnalystAssessmentApplication {

    public static void main(String[] args) {
        SpringApplication.run(IntegrationAnalystAssessmentApplication.class, args);
    }
}
