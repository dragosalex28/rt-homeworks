package ssatr.tracker;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public class CtpApiClient {

    private final HttpClient client =
            HttpClient.newHttpClient();

    private JsonObject get(String endpoint) throws Exception {

        if (Config.API_KEY == null || Config.API_KEY.isBlank()) {
            throw new IllegalStateException("Cheia API lipseste!");
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(Config.API_URL + endpoint))
                .header("X-API-Key", Config.API_KEY)
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();

        HttpResponse<String> response = client.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new RuntimeException(
                    "Eroare HTTP: " + response.statusCode()
            );
        }

        return JsonParser.parseString(response.body())
                .getAsJsonObject();
    }

    public JsonObject getLines() throws Exception {
        return get("/api/lines");
    }

    public JsonObject getLine(int routeId) throws Exception {
        return get("/api/line?route_id=" + routeId);
    }
}