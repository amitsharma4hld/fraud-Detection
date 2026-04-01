package com.example.frauddetection.fraud.model

enum class FraudSource(val displayName: String, val isFraud: Boolean) {
    REAL_VEHICLE("Real Vehicle", false),
    SCREEN("Screen / Display", true),
    PRINTED_PAPER("Printed Paper", true),
    PHOTOCOPY("Photocopy", true),
    PHOTO_OF_PHOTO("Re-photographed Image", true),
    UNKNOWN("Unknown", false)
}
