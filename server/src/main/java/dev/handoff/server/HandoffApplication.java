package dev.handoff.server;

import dev.handoff.engine.CheapestPairMatcher;
import dev.handoff.engine.GreedyMatcher;
import dev.handoff.engine.Matcher;
import dev.handoff.engine.OptimalMatcher;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class HandoffApplication {

    public static void main(String[] args) {
        SpringApplication.run(HandoffApplication.class, args);
    }

    @Bean
    Matcher matcher(DispatchProperties properties) {
        return switch (properties.matcher()) {
            case OPTIMAL -> new OptimalMatcher();
            case CHEAPEST_PAIR -> new CheapestPairMatcher();
            case GREEDY -> new GreedyMatcher();
        };
    }

    @Bean
    NewTopic orderEvents() {
        return TopicBuilder.name(OrderEvent.TOPIC).partitions(6).replicas(1).build();
    }

    /** Retries forever. The default gives up after ten tries and skips the events, which would leave totals wrong. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(1_000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
