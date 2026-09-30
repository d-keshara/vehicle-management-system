package com.lankaautocare.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AutocareApiApplication {

	public static void main(String[] args) {
		SpringApplication.run(AutocareApiApplication.class, args);
	}
}low