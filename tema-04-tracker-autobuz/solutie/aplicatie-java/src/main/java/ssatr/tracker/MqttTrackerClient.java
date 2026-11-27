package ssatr.tracker;

import com.google.gson.JsonObject;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

public class MqttTrackerClient implements AutoCloseable {

    private MqttClient client;

    public void connect(Runnable onBoarded) throws MqttException {

        String clientId = "tracker-java-" + UUID.randomUUID();

        client = new MqttClient(
                Config.MQTT_BROKER,
                clientId,
                new MemoryPersistence()
        );

        MqttConnectOptions options = new MqttConnectOptions();

        options.setCleanSession(true);
        options.setAutomaticReconnect(true);
        options.setConnectionTimeout(10);

        client.setCallback(new MqttCallbackExtended() {

            @Override
            public void connectComplete(
                    boolean reconnect, String serverURI) {

                try {
                    client.subscribe(
                            Config.MQTT_TOPIC + "/event", 1
                    );

                    System.out.println("[MQTT] Conectat!");
                    System.out.println("[MQTT] Abonat la evenimente.");

                } catch (MqttException e) {
                    System.err.println(e.getMessage());
                }
            }

            @Override
            public void connectionLost(Throwable cause) {

                System.out.println("[MQTT] Conexiune pierduta.");
            }

            @Override
            public void messageArrived(
                    String topic, MqttMessage message) {

                String payload = new String(
                        message.getPayload(),
                        StandardCharsets.UTF_8
                );

                System.out.println("[MQTT RX] " + payload);

                if ("BOARDED".equals(payload.trim())
                        && !message.isRetained()) {

                    onBoarded.run();
                }
            }

            @Override
            public void deliveryComplete(
                    IMqttDeliveryToken token) {
            }
        });

        client.connect(options);
    }

    public void publishStatus(JsonObject status)
            throws MqttException {

        if (client == null || !client.isConnected()) {
            return;
        }

        MqttMessage message = new MqttMessage(
                status.toString().getBytes(
                        StandardCharsets.UTF_8
                )
        );

        message.setQos(1);
        message.setRetained(false);

        client.publish(
                Config.MQTT_TOPIC + "/status",
                message
        );

        System.out.println("[MQTT TX] " + status);
    }

    @Override
    public void close() throws MqttException {

        if (client != null) {
            if (client.isConnected()) {
                client.disconnect();
            }
            client.close();
        }
    }
}