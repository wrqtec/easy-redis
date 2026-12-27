package consumer;

import org.junit.jupiter.api.Test;

class Boot2ConsumerTests {

    @Test
    void publishedStarterStartsWithoutRedis() {
        Boot2Consumer.main(new String[0]);
    }

}
