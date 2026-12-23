package consumer;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies Boot-managed Jackson3 alongside the unchanged Jackson2 easy-redis envelope. */
@SpringBootTest(classes = Boot4Consumer.class,
        properties = { "spring.main.web-application-type=none", "easy.redis.mode=standalone",
                "easy.redis.nodes=127.0.0.1:6379" })
class Boot4JacksonCoexistenceTests {

    private static final byte[] GOLDEN_ENVELOPE = Base64.getDecoder()
            .decode("eyJ2IjoxLCJzIjoiamFja3NvbiIsInQiOiJqYXZhLmxhbmcuU3RyaW5nIiwicCI6ImhlbGxvIn0=");

    private final ObjectMapper jackson3;

    @Autowired
    Boot4JacksonCoexistenceTests(ObjectMapper jackson3) {
        this.jackson3 = jackson3;
    }

    @Test
    void jackson2GoldenEnvelopeIsUnchangedAndReadableByBothJacksonGenerations() throws Exception {
        JacksonEasyRedisSerializer serializer = JacksonEasyRedisSerializer.builder().allowedTypePackages("java.lang").build();
        byte[] serialized = serializer.serialize("hello");
        assertThat(serialized).isEqualTo(GOLDEN_ENVELOPE);
        assertThat(new String(serialized, StandardCharsets.UTF_8))
                .isEqualTo("{\"v\":1,\"s\":\"jackson\",\"t\":\"java.lang.String\",\"p\":\"hello\"}");
        String deserialized = serializer.deserialize(serialized, String.class);
        assertThat(deserialized).isEqualTo("hello");

        JsonNode jackson3Envelope = jackson3.readTree(serialized);
        assertThat(jackson3Envelope.get("v").asInt()).isEqualTo(1);
        assertThat(jackson3Envelope.get("s").asText()).isEqualTo("jackson");
        assertThat(jackson3Envelope.get("t").asText()).isEqualTo("java.lang.String");
        assertThat(jackson3Envelope.get("p").asText()).isEqualTo("hello");
        byte[] jackson3Bytes = jackson3.writeValueAsBytes(jackson3Envelope);
        assertThat(jackson3Bytes).isEqualTo(GOLDEN_ENVELOPE);

        com.fasterxml.jackson.databind.ObjectMapper jackson2 = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(jackson2.readTree(jackson3Bytes)).isEqualTo(jackson2.readTree(GOLDEN_ENVELOPE));
        assertThat(jackson3.readTree(jackson2.writeValueAsBytes(jackson2.readTree(GOLDEN_ENVELOPE))))
                .isEqualTo(jackson3Envelope);
    }
}
