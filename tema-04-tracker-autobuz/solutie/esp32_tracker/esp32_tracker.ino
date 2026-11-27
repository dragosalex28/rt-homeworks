#include <Arduino.h>

#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/queue.h"
#include "freertos/semphr.h"

#include "cJSON.h"

#include "config.h"
#include "connection.h"


//starile  TRACKERULUI
enum TrackerMode {
    NO_BUS,
    TRACKING,
    BOARDED,
    STOPPED
};

struct TrackerState {
    TrackerMode mode;
    int distance;
    uint32_t lastUpdate;
};

struct MqttCommand {
    char text[COMMAND_MAX_LEN];
};

//starea partajata intre taskuri
TrackerState trackerState = {
    STOPPED,
    -1,
    0
};

//mutex si cozi FreeRTOS
SemaphoreHandle_t stateMutex;

QueueHandle_t buttonQueue;
QueueHandle_t mqttQueue;
QueueHandle_t publishQueue;


//functii auxiliare
void setLed(bool on) {

    //LED-ul integrat este activ pe LOW
    digitalWrite(LED_PIN, on ? LOW : HIGH);
}

TrackerState readState() {

    TrackerState copy;

    xSemaphoreTake(stateMutex, portMAX_DELAY);

    copy = trackerState;

    xSemaphoreGive(stateMutex);

    return copy;
}

void updateState(TrackerMode mode, int distance) {

    xSemaphoreTake(stateMutex, portMAX_DELAY);

    trackerState.mode = mode;
    trackerState.distance = distance;
    trackerState.lastUpdate = millis();

    xSemaphoreGive(stateMutex);
}


//ISR - INTRERUPEREA BUTONULUI BOOT
void IRAM_ATTR buttonISR() {

    BaseType_t higherPriorityTaskWoken = pdFALSE;

    TickType_t timestamp = xTaskGetTickCountFromISR();

    xQueueSendFromISR(
    buttonQueue,
    &timestamp,
    &higherPriorityTaskWoken
    );

    if (higherPriorityTaskWoken) {
        portYIELD_FROM_ISR();
    }
}


//CALLBACK MQTT
void command_received(const char* text) {

    MqttCommand command;

    snprintf(
    command.text,
    sizeof(command.text),
    "%s",
    text
    );

    //pastrez cea mai recenta stare primita
    xQueueOverwrite(mqttQueue, &command);
}


//TASK 1 - cumunicatie periodica
void communicationTask(void* parameter) {

    TickType_t lastWake = xTaskGetTickCount();

    uint8_t event;
    uint32_t lastAttempt = millis() - 1000;

    while (true) {

        if (xQueuePeek(
        publishQueue,
        &event,
        0) == pdTRUE) {

            if (millis() - lastAttempt >= 1000) {

                lastAttempt = millis();

                if (mqtt_publish("event", "BOARDED")) {

                    xQueueReceive(
                    publishQueue,
                    &event,
                    0
                    );

                    Serial.println(
                    "[MQTT TX] BOARDED"
                    );
                }
            }
        }

        vTaskDelayUntil(
        &lastWake,
        pdMS_TO_TICKS(COMM_PERIOD_MS)
        );
    }
}


//TASK 2 - control LED periodic
void ledTask(void* parameter) {

    TickType_t lastWake = xTaskGetTickCount();

    while (true) {

        TrackerState state = readState();

        bool expired =
        millis() - state.lastUpdate
        >= STATUS_TIMEOUT_MS;

        if (expired ||
        state.mode != TRACKING ||
        state.distance < 0) {

            setLed(false);

        } else if (state.distance <= 100) {

            //autobuz foarte aproape
            setLed(true);

        } else {

            uint32_t period;

            if (state.distance <= 500) {

                period = 400;

            } else if (state.distance <= 1000) {

                period = 1000;

            } else {

                period = 2000;
            }

            // Factor de umplere de 50%
            bool ledOn =
            (millis() % period) < (period / 2);

            setLed(ledOn);
        }

        vTaskDelayUntil(
        &lastWake,
        pdMS_TO_TICKS(LED_PERIOD_MS)
        );
    }
}


//TASK 3 - buton sporadic
void buttonTask(void* parameter) {

    TickType_t timestamp;

    TickType_t lastAccepted = 0;

    bool firstPress = true;

    while (true) {

        //taskul asteapta o intrerupere BOOT
        if (xQueueReceive(
        buttonQueue,
        &timestamp,
        portMAX_DELAY) == pdTRUE) {

            //debounce: minimum 1000 ms
            if (!firstPress &&
            timestamp - lastAccepted <
            pdMS_TO_TICKS(MIN_INTERARRIVAL_MS)) {

                continue;
            }

            firstPress = false;
            lastAccepted = timestamp;

            TrackerState state = readState();

            bool expired =
            millis() - state.lastUpdate
            >= STATUS_TIMEOUT_MS;

            //accept butonul doar in timpul urmaririi
            if (expired ||
            (state.mode != TRACKING &&
            state.mode != NO_BUS)) {

                Serial.println(
                "[BUTTON] Tracker inactiv."
                );

                continue;
            }

            //trimit evenimentul catre taskul MQTT
            uint8_t event = 1;

            xQueueOverwrite(
            publishQueue,
            &event
            );

            Serial.println(
            "[BUTTON] Urcare confirmata."
            );
        }
    }
}

//TASK 4 - evenimente MQTT aperiodice
void eventTask(void* parameter) {

    MqttCommand command;

    while (true) {

        //asteapta receptionarea unui mesaj MQTT
        if (xQueueReceive(
        mqttQueue,
        &command,
        portMAX_DELAY) != pdTRUE) {

            continue;
        }

        Serial.printf(
        "[MQTT RX] %s\n",
        command.text
        );

        //interpretarea mesajului JSON
        cJSON* root = cJSON_Parse(command.text);

        if (root == NULL) {

            Serial.println("[MQTT] JSON invalid.");

            continue;
        }

        cJSON* status = cJSON_GetObjectItem(
        root,
        "status"
        );

        cJSON* distance = cJSON_GetObjectItem(
        root,
        "distance"
        );

        if (cJSON_IsString(status)) {

            const char* value = status->valuestring;

            if (strcmp(value, "TRACKING") == 0) {

                if (cJSON_IsNumber(distance) &&
                distance->valueint >= 0) {

                    updateState(
                    TRACKING,
                    distance->valueint
                    );

                    Serial.printf(
                    "[TRACKER] Distanta: %d m\n",
                    distance->valueint
                    );
                }

            } else if (strcmp(value, "NO_BUS") == 0) {

                updateState(NO_BUS, -1);

                Serial.println(
                "[TRACKER] Niciun autobuz."
                );

            } else if (strcmp(value, "BOARDED") == 0) {

                updateState(BOARDED, -1);

                Serial.println(
                "[TRACKER] Urcare confirmata de Java."
                );

            } else if (strcmp(value, "STOPPED") == 0) {

                updateState(STOPPED, -1);

                Serial.println(
                "[TRACKER] Urmarire oprita."
                );
            }
        }

        //eliberez memoria alocata pentru JSON
        cJSON_Delete(root);
    }
}

void setup() {

    Serial.begin(115200);

    delay(1500);

    Serial.println();
    Serial.println("==========================");
    Serial.println("SSATR - Tema 04");
    Serial.println("Tracker personal de autobuz");
    Serial.println("==========================");

    //configurarea pinilor
    pinMode(LED_PIN, OUTPUT);

    setLed(false);

    pinMode(BUTTON_PIN, INPUT_PULLUP);

    //crearea mutexului si a cozilor
    stateMutex = xSemaphoreCreateMutex();

    buttonQueue = xQueueCreate(
    10,
    sizeof(TickType_t)
    );

    mqttQueue = xQueueCreate(
    1,
    sizeof(MqttCommand)
    );

    publishQueue = xQueueCreate(
    1,
    sizeof(uint8_t)
    );

    if (stateMutex == NULL ||
    buttonQueue == NULL ||
    mqttQueue == NULL ||
    publishQueue == NULL) {

        Serial.println(
        "[ERROR] Mutex sau cozi indisponibile."
        );

        while (true) {
            delay(1000);
        }
    }

    Serial.println("[SETUP] Mutex si cozi create.");

    //conectarea la Wi-Fi
    wifi_connect();

    //sincronizarea orei
    time_sync();

    //pornirea clientului MQTT
    mqtt_start();

    //crearea taskurilor FreeRTOS
    BaseType_t commResult = xTaskCreate(
    communicationTask,
    "Communication",
    8192,
    NULL,
    2,
    NULL
    );

    BaseType_t ledResult = xTaskCreate(
    ledTask,
    "LED",
    4096,
    NULL,
    2,
    NULL
    );

    BaseType_t buttonResult = xTaskCreate(
    buttonTask,
    "Button",
    4096,
    NULL,
    3,
    NULL
    );

    BaseType_t eventResult = xTaskCreate(
    eventTask,
    "Event",
    8192,
    NULL,
    2,
    NULL
    );

    if (commResult != pdPASS ||
    ledResult != pdPASS ||
    buttonResult != pdPASS ||
    eventResult != pdPASS) {

        Serial.println(
        "[ERROR] Crearea taskurilor a esuat."
        );

        ESP.restart();
    }

    //activarea intreruperii butonului
    attachInterrupt(
    digitalPinToInterrupt(BUTTON_PIN),
    buttonISR,
    FALLING
    );

    Serial.println("[SETUP] Taskuri create.");
    Serial.println("[SETUP] Intrerupere BOOT activa.");
    Serial.println("[SETUP] Tracker pregatit.");
}

void loop() {

    vTaskDelay(pdMS_TO_TICKS(5000));
}