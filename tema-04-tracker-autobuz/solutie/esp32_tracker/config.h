#pragma once

#include <Arduino.h>
#include "wifi_secrets.h"

//brokerul MQTT
const char* const BROKER_URI =
    "mqtt://control.aut.utcluj.ro:11188";

//serverul NTP
const char* const NTP_SERVER = "pool.ntp.org";

//identificatorul studentului
const char* const STUDENT = "dragos-alexandru";

extern const char* const DEVICE_ID;

//pinii ESP32-C3 Super Mini
const int BUTTON_PIN = 9;
const int LED_PIN = 8;

//perioadele taskurilor
const uint32_t COMM_PERIOD_MS = 20;
const uint32_t LED_PERIOD_MS = 50;

//debounce buton
const uint32_t MIN_INTERARRIVAL_MS = 1000;

//timeout comunicatie Java
const uint32_t STATUS_TIMEOUT_MS = 15000;

//construirea topicurilor MQTT
inline void make_topic(
    char* buf, size_t size, const char* kind) {

    snprintf(
        buf,
        size,
        "ssatr/%s/tracker/%s",
        STUDENT,
        kind
    );
}