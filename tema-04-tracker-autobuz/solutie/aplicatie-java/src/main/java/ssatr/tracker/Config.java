package ssatr.tracker;

public class Config {

    public static final String API_URL =
            "https://control.aut.utcluj.ro/publictransport";

    public static final String API_KEY =
            System.getenv("CHEIE_API");

    public static final String RABBIT_HOST =
            "control.aut.utcluj.ro";

    public static final int RABBIT_PORT = 11156;

    public static final String RABBIT_USER =
            System.getenv("RABBIT_USER");

    public static final String RABBIT_PASS =
            System.getenv("RABBIT_PASS");

    public static final String RABBIT_EXCHANGE =
            "cluj.vehicles";

    public static final String MQTT_BROKER =
            "tcp://control.aut.utcluj.ro:11188";

    public static final String STUDENT =
            "dragos-alexandru";

    public static final String MQTT_TOPIC =
            "ssatr/" + STUDENT + "/tracker";
}