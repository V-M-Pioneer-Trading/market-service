package de.vnm.market;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;

/** The client is built by {@code config/MongoConfig}, so Spring Boot's own Mongo setup is off. */
@SpringBootApplication(exclude = MongoAutoConfiguration.class)
public class MarketServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MarketServiceApplication.class, args);
    }
}
