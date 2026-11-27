package ssatr.tracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Scanner;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class Main {

    public static void main(String[] args) throws Exception {

        Scanner scanner = new Scanner(System.in);
        CtpApiClient api = new CtpApiClient();

        System.out.println("=== SSATR - Tema 04 ===");
        System.out.println("Tracker personal de autobuz");

        // Descarcam liniile CTP
        JsonObject response = api.getLines();
        JsonArray lines = response.getAsJsonArray("lines");

        System.out.println("\nLinii disponibile: " + lines.size());

        for (JsonElement element : lines) {

            JsonObject line = element.getAsJsonObject();

            System.out.printf(
                    "ID: %d | Linia %s | %s%n",
                    line.get("route_id").getAsInt(),
                    line.get("line").getAsString(),
                    line.get("name").getAsString()
            );
        }

        //selectare linie
        JsonObject selectedLine = null;
        int routeId = -1;

        while (selectedLine == null) {

            routeId = readInt(scanner, "\nIntrodu ID-ul liniei: ");

            for (JsonElement element : lines) {

                JsonObject line = element.getAsJsonObject();

                if (line.get("route_id").getAsInt() == routeId) {
                    selectedLine = line;
                    break;
                }
            }

            if (selectedLine == null) {
                System.out.println("ID invalid. Incearca din nou.");
            }
        }

        String lineNumber = selectedLine.get("line").getAsString();

        System.out.println("\nLinia selectata: " + lineNumber);

        //descarcare traseu si statii
        JsonObject route = api.getLine(routeId);

        JsonArray directions = route.getAsJsonArray("directions");

        if (directions == null || directions.isEmpty()) {
            System.out.println("Linia nu are sensuri disponibile.");
            return;
        }

        System.out.println("\nSensuri disponibile:");

        for (int i = 0; i < directions.size(); i++) {

            JsonObject direction =
                    directions.get(i).getAsJsonObject();

            System.out.printf(
                    "%d. %s%n",
                    i + 1,
                    direction.get("headsign").getAsString()
            );
        }

        //selectarea sensului
        int directionIndex = readChoice(
                scanner, "Alege sensul: ", directions.size()
        ) - 1;

        JsonObject selectedDirection =
                directions.get(directionIndex).getAsJsonObject();

        String tripId =
                selectedDirection.get("trip_id").getAsString();

        String headsign =
                selectedDirection.get("headsign").getAsString();

        //afisarea statiilor
        JsonArray stops = selectedDirection.getAsJsonArray("stops");

        if (stops == null || stops.isEmpty()) {
            System.out.println("Nu exista statii disponibile.");
            return;
        }

        System.out.println("\nStatii disponibile:");

        for (int i = 0; i < stops.size(); i++) {

            JsonObject stop = stops.get(i).getAsJsonObject();

            System.out.printf(
                    "%d. %s%n",
                    i + 1,
                    stop.get("name").getAsString()
            );
        }

        //selectarea statiei
        int stopIndex = readChoice(
                scanner, "Alege statia: ", stops.size()
        ) - 1;

        JsonObject selectedStop =
                stops.get(stopIndex).getAsJsonObject();

        int stopId = selectedStop.get("id").getAsInt();

        String stopName = selectedStop.get("name").getAsString();

        double stopLat = selectedStop.get("lat").getAsDouble();
        double stopLon = selectedStop.get("lon").getAsDouble();

        //afisarea configuratiei trackerului
        System.out.println("\n=== CONFIGURATIE TRACKER ===");
        System.out.println("Linia: " + lineNumber);
        System.out.println("Route ID: " + routeId);
        System.out.println("Sens: " + headsign);
        System.out.println("Trip ID: " + tripId);
        System.out.println("Statia: " + stopName);
        System.out.println("Stop ID: " + stopId);
        System.out.println("Latitudine: " + stopLat);
        System.out.println("Longitudine: " + stopLon);

        System.out.println("\nConfigurare finalizata!");


        //initializare tracker


        final int trackedRouteId = routeId;

        JsonArray shape = selectedDirection.getAsJsonArray("shape");

        if (shape == null || shape.size() < 2) {
            System.out.println("Traseul GPS nu este disponibil.");
            return;
        }

        BusTracker tracker = new BusTracker(
                shape,
                stopLat,
                stopLon
        );

        System.out.println("\n[TRACKER] Initializat!");
        System.out.println("[TRACKER] Puncte GPS traseu: "
                + shape.size());

        AtomicBoolean boarded = new AtomicBoolean(false);

        ScheduledExecutorService scheduler =
                Executors.newSingleThreadScheduledExecutor();

        try (
                RabbitMqClient rabbit = new RabbitMqClient();
                MqttTrackerClient mqtt = new MqttTrackerClient()
        ) {

            //conectare MQTT

            System.out.println("\nSe conecteaza la MQTT...");

            mqtt.connect(() -> {

                if (boarded.compareAndSet(false, true)) {

                    System.out.println(
                            "\n[TRACKER] Urcare confirmata!"
                    );

                    System.out.println(
                            "[TRACKER] Urmarire oprita."
                    );
                }
            });


            //conectare RABBITMQ

            System.out.println("\nSe conecteaza la RabbitMQ...");

            rabbit.connect(vehicle -> {

                if (boarded.get()) {
                    return;
                }

                // Verificam linia vehiculului
                if (!vehicle.has("route_id")
                        || vehicle.get("route_id").isJsonNull()) {
                    return;
                }

                if (vehicle.get("route_id").getAsInt()
                        != trackedRouteId) {
                    return;
                }

                // Verificam sensul de mers
                if (!vehicle.has("trip_id")
                        || vehicle.get("trip_id").isJsonNull()) {
                    return;
                }

                if (!tripId.equals(
                        vehicle.get("trip_id").getAsString())) {
                    return;
                }

                tracker.update(vehicle);
            });

            //publicare periodidca MQTT

            scheduler.scheduleAtFixedRate(() -> {

                try {

                    JsonObject status;

                    if (boarded.get()) {

                        status = new JsonObject();

                        status.addProperty(
                                "status", "BOARDED"
                        );

                        status.addProperty(
                                "distance", -1
                        );

                    } else {

                        status = tracker.getNearest();
                    }

                    status.addProperty("line", lineNumber);
                    status.addProperty("stop", stopName);

                    mqtt.publishStatus(status);

                } catch (Exception e) {

                    System.err.println(
                            "[MQTT] Eroare: " + e.getMessage()
                    );
                }

            }, 0, 5, TimeUnit.SECONDS);

            System.out.println("\nTracker activ!");
            System.out.println("Apasa ENTER pentru oprire.");

            try {
                scanner.nextLine();

            } finally {

                scheduler.shutdownNow();
                scheduler.awaitTermination(10, TimeUnit.SECONDS);

                JsonObject stopped = new JsonObject();

                stopped.addProperty("status", "STOPPED");
                stopped.addProperty("distance", -1);

                mqtt.publishStatus(stopped);
            }

        } finally {

            scheduler.shutdownNow();
        }

        System.out.println("\nTracker oprit.");
    }

    //citirea unui numar intreg
    private static int readInt(Scanner scanner, String message) {

        while (true) {

            System.out.print(message);

            try {
                return Integer.parseInt(scanner.nextLine().trim());
            } catch (NumberFormatException e) {
                System.out.println("Introdu un numar valid.");
            }
        }
    }

    //citirea unei optiuni valide
    private static int readChoice(
            Scanner scanner, String message, int max) {

        while (true) {

            int value = readInt(scanner, message);

            if (value >= 1 && value <= max) {
                return value;
            }

            System.out.println("Optiune invalida.");
        }
    }
}