package org.studentdiscounts.search.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.confluent.kafka.schemaregistry.json.JsonSchemaUtils;
import io.confluent.kafka.serializers.json.KafkaJsonSchemaSerializer;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.ConfluentKafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.kafka.listener.auto-startup=true",
                "spring.kafka.consumer.group-id=search-kafka-it",
                "search.kafka.catalog-topic=catalog.search.events"
        }
)
@DirtiesContext
@Import(CatalogEventListenerIntegrationTest.KafkaTestConfiguration.class)
class CatalogEventListenerIntegrationTest {

    private static final String TOPIC = "catalog.search.events";
    private static final String REGISTRY_URL = "mock://search-kafka-it";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Container
    static final ConfluentKafkaContainer kafka = new ConfluentKafkaContainer("confluentinc/cp-kafka:8.0.0");

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres")
    ).withCreateContainerCmdModifier(cmd -> cmd.withPlatform("linux/amd64"));

    @DynamicPropertySource
    static void configureConnections(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.consumer.properties[schema.registry.url]", () -> REGISTRY_URL);
    }

    @Autowired
    private JdbcClient jdbc;

    @Test
    void persistsPlaceAndOfferFromOneKafkaRecord() throws Exception {
        var placeId = UUID.randomUUID();
        var offerId = UUID.randomUUID();
        var data = JSON.createObjectNode();
        data.set("place", place());
        data.putArray("offers").add(offer(offerId, 15));

        publish(placeId, data);

        awaitOfferInDatabase(placeId, offerId, new BigDecimal("15.00"));
    }

    @Test
    void persistsOfferWhenPlaceWasSentInAnEarlierKafkaRecord() throws Exception {
        var placeId = UUID.randomUUID();
        var offerId = UUID.randomUUID();
        var placeData = JSON.createObjectNode();
        placeData.set("place", place());
        var offerData = JSON.createObjectNode();
        offerData.putArray("offers").add(offer(offerId, 20));

        publish(placeId, placeData, offerData);

        awaitOfferInDatabase(placeId, offerId, new BigDecimal("20.00"));
    }

    private static void publish(UUID placeId, JsonNode... payloads) throws Exception {
        var schema = JSON.readTree(new ClassPathResource("contracts/catalog-changed.schema.json")
                .getContentAsString(StandardCharsets.UTF_8));

        try (var producer = new KafkaProducer<String, JsonNode>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, KafkaJsonSchemaSerializer.class,
                "schema.registry.url", REGISTRY_URL
        ))) {
            for (var payload : payloads) {
                var event = JSON.createObjectNode()
                        .put("eventId", UUID.randomUUID().toString())
                        .put("eventType", "CatalogChanged")
                        .put("occurredAt", Instant.now().toString())
                        .put("placeId", placeId.toString());
                event.set("data", payload);

                producer.send(new ProducerRecord<>(
                        TOPIC, placeId.toString(), JsonSchemaUtils.envelope(schema, event)
                )).get(10, TimeUnit.SECONDS);
            }
        }
    }

    private void awaitOfferInDatabase(UUID placeId, UUID offerId, BigDecimal discount) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(jdbc.sql("""
                        SELECT o.discount_value
                        FROM search_places p
                        JOIN search_offers o USING (place_id)
                        WHERE p.place_id = :placeId AND o.offer_id = :offerId
                          AND p.place_name = 'Кофейня «Маяк»'
                        """)
                        .param("placeId", placeId)
                        .param("offerId", offerId)
                        .query(BigDecimal.class)
                        .list()).containsExactly(discount)
        );
    }

    private static JsonNode place() throws Exception {
        return JSON.readTree("""
                {
                  "revision": 0,
                  "placeName": "Кофейня «Маяк»",
                  "city": "Казань",
                  "addressLine": "Тестовый адрес",
                  "location": {"latitude": 55.79, "longitude": 49.12},
                  "categoryCode": "coffee",
                  "categoryName": "Кофейни",
                  "timezone": "Europe/Moscow"
                }
                """);
    }

    private static JsonNode offer(UUID offerId, int discount) throws Exception {
        return JSON.readTree("""
                {
                  "offerId": "%s",
                  "revision": 0,
                  "status": "ACTIVE",
                  "discountType": "PERCENT",
                  "discountValue": %d,
                  "lastVerifiedAt": "2026-11-25T12:00:00Z",
                  "validFrom": null,
                  "validUntil": null,
                  "schedule": []
                }
                """.formatted(offerId, discount));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class KafkaTestConfiguration {
        @Bean
        NewTopic catalogEventsTopic() {
            return new NewTopic(TOPIC, 1, (short) 1);
        }
    }
}
