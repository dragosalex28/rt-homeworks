package ssatr.tracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

public class BusTracker {

    private static final double EARTH_RADIUS = 6371000;
    private static final long MAX_AGE_SECONDS = 90;

    private final JsonArray shape;
    private final double stopPosition;

    private final Map<Integer, Vehicle> vehicles =
            new HashMap<>();

    private record Vehicle(
            String label,
            double distance,
            Instant timestamp
    ) {}

    private record Projection(
            double position,
            double error
    ) {}

    public BusTracker(
            JsonArray shape,
            double stopLat,
            double stopLon) {

        if (shape == null || shape.size() < 2) {
            throw new IllegalArgumentException(
                    "Traseul nu este disponibil."
            );
        }

        this.shape = shape;

        this.stopPosition =
                project(stopLat, stopLon).position();
    }

    //distanta dintre doua coordonate GPS
    private double distance(
            double lat1, double lon1,
            double lat2, double lon2) {

        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);

        double a =
                Math.sin(dLat / 2) * Math.sin(dLat / 2)
                        + Math.cos(Math.toRadians(lat1))
                        * Math.cos(Math.toRadians(lat2))
                        * Math.sin(dLon / 2)
                        * Math.sin(dLon / 2);

        a = Math.max(0, Math.min(1, a));

        return 2 * EARTH_RADIUS
                * Math.atan2(
                Math.sqrt(a),
                Math.sqrt(1 - a)
        );
    }

    //proiectarea coordonatelor GPS pe traseu
    private Projection project(double lat, double lon) {

        double bestError = Double.MAX_VALUE;
        double bestPosition = 0;
        double accumulated = 0;

        for (int i = 0; i < shape.size() - 1; i++) {

            JsonArray p1 = shape.get(i).getAsJsonArray();
            JsonArray p2 = shape.get(i + 1).getAsJsonArray();

            double lat1 = p1.get(0).getAsDouble();
            double lon1 = p1.get(1).getAsDouble();

            double lat2 = p2.get(0).getAsDouble();
            double lon2 = p2.get(1).getAsDouble();

            double scale =
                    Math.cos(Math.toRadians(lat1));

            double dx = (lon2 - lon1) * scale;
            double dy = lat2 - lat1;

            double px = (lon - lon1) * scale;
            double py = lat - lat1;

            double lengthSquared = dx * dx + dy * dy;

            if (lengthSquared == 0) {
                continue;
            }

            double t = (px * dx + py * dy)
                    / lengthSquared;

            t = Math.max(0, Math.min(1, t));

            double projectedLat =
                    lat1 + t * (lat2 - lat1);

            double projectedLon =
                    lon1 + t * (lon2 - lon1);

            double error = distance(
                    lat, lon,
                    projectedLat, projectedLon
            );

            double segmentLength = distance(
                    lat1, lon1, lat2, lon2
            );

            if (error < bestError) {

                bestError = error;

                bestPosition =
                        accumulated + t * segmentLength;
            }

            accumulated += segmentLength;
        }

        return new Projection(bestPosition, bestError);
    }

    //prelucrare mesaje RabbitMQ
    public synchronized void update(JsonObject vehicle) {

        String[] fields = {
                "id", "label", "lat", "lon", "timestamp"
        };

        for (String field : fields) {
            if (!vehicle.has(field)
                    || vehicle.get(field).isJsonNull()) {
                return;
            }
        }

        int id = vehicle.get("id").getAsInt();

        String label = vehicle.get("label").getAsString();

        double lat = vehicle.get("lat").getAsDouble();
        double lon = vehicle.get("lon").getAsDouble();

        Instant timestamp = Instant.parse(
                vehicle.get("timestamp").getAsString()
        );

        //ignor pozitiile expirate
        if (timestamp.isBefore(
                Instant.now().minusSeconds(MAX_AGE_SECONDS))) {
            return;
        }

        Vehicle previous = vehicles.get(id);

        if (previous != null
                && !timestamp.isAfter(previous.timestamp())) {
            return;
        }

        Projection projection = project(lat, lon);

        double remainingDistance =
                stopPosition - projection.position();

        //ignor autobuzele care au trecut de statie
        //sau care sunt prea departe de traseu
        if (projection.error() > 150
                || remainingDistance < -30) {

            vehicles.put(id, new Vehicle(
                    label, Double.POSITIVE_INFINITY, timestamp
            ));

            return;
        }

        remainingDistance =
                Math.max(0, remainingDistance);

        vehicles.put(id, new Vehicle(
                label, remainingDistance, timestamp
        ));

        System.out.printf(
                "[AUTOBUZ %s] Distanta ramasa: %.0f m%n",
                label, remainingDistance
        );
    }

    //returneaza cel mai apropiat autobuz in format JSON
    public synchronized JsonObject getNearest() {

        Instant limit =
                Instant.now().minusSeconds(MAX_AGE_SECONDS);

        vehicles.entrySet().removeIf(entry ->
                entry.getValue().timestamp().isBefore(limit)
        );

        Vehicle nearest = null;

        for (Vehicle vehicle : vehicles.values()) {

            if (!Double.isFinite(vehicle.distance())) {
                continue;
            }

            if (nearest == null
                    || vehicle.distance() < nearest.distance()) {

                nearest = vehicle;
            }
        }

        JsonObject result = new JsonObject();

        if (nearest == null) {

            result.addProperty("status", "NO_BUS");
            result.addProperty("distance", -1);

        } else {

            result.addProperty("status", "TRACKING");

            result.addProperty(
                    "bus", nearest.label()
            );

            result.addProperty(
                    "distance", Math.round(nearest.distance())
            );
        }

        return result;
    }
}