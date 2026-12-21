package io.github.amandev101.httpserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MimeTypesTest {
    @Test
    void knownExtensionsAreCaseInsensitive() {
        assertEquals("text/html; charset=utf-8", MimeTypes.forFileName("index.html"));
        assertEquals("image/png", MimeTypes.forFileName("LOGO.PNG"));
    }

    @Test
    void unknownOrMissingExtensionFallsBackToOctetStream() {
        assertEquals("application/octet-stream", MimeTypes.forFileName("data.unknown"));
        assertEquals("application/octet-stream", MimeTypes.forFileName("Makefile"));
        assertEquals("application/octet-stream", MimeTypes.forFileName("trailingdot."));
    }
}