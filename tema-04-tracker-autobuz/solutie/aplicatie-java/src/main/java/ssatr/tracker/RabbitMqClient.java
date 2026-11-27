package ssatr.tracker;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import java.io.IOException;
import java.util.function.Consumer;
import java.util.Map;

public class RabbitMqClient implements AutoCloseable {

    private Connection connection;
    private Channel channel;

    private static final String QUEUE_NAME =
            "dragos-alexandru-tracker";

    public void connect(Consumer<JsonObject> handler)
            throws Exception {

        //configurarea conexiunii
        ConnectionFactory factory = new ConnectionFactory();

        factory.setHost(Config.RABBIT_HOST);
        factory.setPort(Config.RABBIT_PORT);
        factory.setUsername(Config.RABBIT_USER);
        factory.setPassword(Config.RABBIT_PASS);

        //conectarea la broker
        connection = factory.newConnection();
        channel = connection.createChannel();

        //exchange-ul pus la dispozitie
        channel.exchangeDeclare(
                Config.RABBIT_EXCHANGE,
                "fanout",
                false
        );

        //creez propria coada permanenta
        channel.queueDeclare(
                QUEUE_NAME,
                true,
                false,
                false,
                Map.of("x-message-ttl", 60000)
        );

        //leg coada la exchange
        channel.queueBind(
                QUEUE_NAME,
                Config.RABBIT_EXCHANGE,
                ""
        );

        System.out.println("[RabbitMQ] Conectat!");
        System.out.println("[RabbitMQ] Coada: " + QUEUE_NAME);

        //receptionarea mesajelor
        channel.basicConsume(QUEUE_NAME, true, (tag, message) -> {

            String json = new String(
                    message.getBody(),
                    StandardCharsets.UTF_8
            );

            try {

                JsonObject vehicle = JsonParser
                        .parseString(json)
                        .getAsJsonObject();

                handler.accept(vehicle);

            } catch (Exception e) {

                System.err.println(
                        "[RabbitMQ] Mesaj invalid: " + e.getMessage()
                );
            }

        }, tag -> { });
    }

    @Override
    public void close() throws IOException, TimeoutException {

        try {

            if (channel != null && channel.isOpen()) {
                channel.close();
            }

        } finally {

            if (connection != null && connection.isOpen()) {
                connection.close();
            }
        }
    }
}